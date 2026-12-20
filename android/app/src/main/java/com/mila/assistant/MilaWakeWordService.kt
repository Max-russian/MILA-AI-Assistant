package com.mila.assistant

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/**
 * Background wake-word listener.
 *
 * SpeechRecognizer accepts one utterance at a time. We reuse the same instance and
 * restart it after each result instead of destroying/recreating it every second.
 * The wake phrase is accepted once; requiring three repetitions made the microphone
 * cycle repeatedly and was unnecessarily difficult to use.
 */
class MilaWakeWordService : Service(), TextToSpeech.OnInitListener {
    companion object {
        const val ACTION_STOP = "com.mila.assistant.STOP_WAKE_WORD"
        private const val CHANNEL = "mila_wake_word"
        private const val FOREGROUND_ID = 7401
        private const val WAKE_ID = 7402
        private const val ACTION_VOICE_COMMAND = "com.mila.assistant.VOICE_COMMAND"
    }

    private enum class Phase { WAKE, SPEAKING, COMMAND, STOPPED }

    private val handler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var phase = Phase.WAKE
    private var ttsReady = false
    private var recognizerReady = false
    private var restartPending = false
    private var commandErrors = 0
    private var lastWakeAt = 0L
    private var pendingWakeSpeech = false

    private val restartRunnable = Runnable {
        restartPending = false
        when (phase) {
            Phase.WAKE, Phase.COMMAND -> startListening()
            else -> Unit
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startForegroundCompat()
        try {
            wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MILA:WakeWord")
                .apply { setReferenceCounted(false); acquire() }
        } catch (_: Exception) { }

        tts = TextToSpeech(this, this)
        createRecognizer()
        updateNotification("Скажи «Привет, Мила»")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopAll()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            notifyUser("На телефоне недоступно распознавание речи")
            stopSelf()
            return START_NOT_STICKY
        }
        if (recognizer == null) createRecognizer()
        if (phase == Phase.WAKE) scheduleRestart(350)
        return START_STICKY
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "Активация MILA", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    private fun startForegroundCompat() {
        val open = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val pending = PendingIntent.getActivity(
            this, FOREGROUND_ID, open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("MILA активна")
            .setContentText("Ожидаю фразу «Привет, Мила»")
            .setContentIntent(pending)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(
                FOREGROUND_ID,
                notification,
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
        } else {
            startForeground(FOREGROUND_ID, notification)
        }
    }

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) {
            ttsReady = false
            if (pendingWakeSpeech && phase == Phase.SPEAKING) beginCommandListening()
            return
        }
        ttsReady = true
        try {
            tts?.language = Locale("ru", "RU")
            tts?.setSpeechRate(0.98f)
            tts?.setPitch(1.06f)
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) { }
                override fun onDone(utteranceId: String?) {
                    if (utteranceId == "mila_wake_ack") handler.post { beginCommandListening() }
                }
                override fun onError(utteranceId: String?) {
                    if (utteranceId == "mila_wake_ack") handler.post { beginCommandListening() }
                }
            })
        } catch (_: Exception) {
            ttsReady = false
        }
        if (pendingWakeSpeech && phase == Phase.SPEAKING) speakWakeAcknowledgement()
    }

    private fun createRecognizer() {
        destroyRecognizer()
        try {
            recognizer = if (
                Build.VERSION.SDK_INT >= 31 &&
                SpeechRecognizer.isOnDeviceRecognitionAvailable(this)
            ) {
                SpeechRecognizer.createOnDeviceSpeechRecognizer(this)
            } else {
                SpeechRecognizer.createSpeechRecognizer(this)
            }
            recognizer?.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: android.os.Bundle?) {
                    recognizerReady = true
                }
                override fun onBeginningOfSpeech() { }
                override fun onRmsChanged(rmsdB: Float) { }
                override fun onBufferReceived(buffer: ByteArray?) { }
                override fun onEndOfSpeech() { }
                override fun onError(error: Int) {
                    recognizerReady = false
                    if (phase == Phase.WAKE || phase == Phase.COMMAND) {
                        if (phase == Phase.COMMAND) {
                            commandErrors++
                            if (commandErrors >= 3) {
                                returnToWakeMode("Не расслышала команду. Скажи «Привет, Мила» ещё раз")
                                return
                            }
                        }
                        val delay = if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) 1300L else 750L
                        if (error == SpeechRecognizer.ERROR_CLIENT ||
                            error == SpeechRecognizer.ERROR_SERVER ||
                            error == SpeechRecognizer.ERROR_SERVER_DISCONNECTED
                        ) {
                            scheduleRecreate(delay)
                        } else {
                            scheduleRestart(delay)
                        }
                    }
                }
                override fun onResults(results: android.os.Bundle?) {
                    recognizerReady = false
                    val phrases = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        .orEmpty()
                    val heard = phrases.firstOrNull().orEmpty().trim()
                    when (phase) {
                        Phase.WAKE -> {
                            if (phrases.any { isExactWake(it) }) {
                                val now = System.currentTimeMillis()
                                if (now - lastWakeAt > 2500L) {
                                    lastWakeAt = now
                                    onWakeDetected()
                                } else {
                                    scheduleRestart(450)
                                }
                            } else {
                                scheduleRestart(350)
                            }
                        }
                        Phase.COMMAND -> {
                            if (heard.isNotBlank()) {
                                commandErrors = 0
                                deliverCommand(heard)
                            } else {
                                commandErrors++
                                if (commandErrors >= 3) {
                                    returnToWakeMode("Не расслышала. Когда будешь готов, скажи «Привет, Мила»")
                                } else {
                                    scheduleRestart(450)
                                }
                            }
                        }
                        else -> Unit
                    }
                }
                override fun onPartialResults(results: android.os.Bundle?) {
                    // Partial transcripts are intentionally ignored to avoid false activation.
                }
                override fun onEvent(eventType: Int, params: android.os.Bundle?) { }
            })
        } catch (_: Exception) {
            recognizer = null
            recognizerReady = false
            scheduleRecreate(1500)
        }
    }

    private fun buildRecognitionIntent(): Intent =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1100L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 750L)
        }

    private fun startListening() {
        if (phase != Phase.WAKE && phase != Phase.COMMAND) return
        val current = recognizer
        if (current == null) {
            scheduleRecreate(900)
            return
        }
        if (recognizerReady) return
        try {
            current.startListening(buildRecognitionIntent())
        } catch (_: Exception) {
            scheduleRestart(1100)
        }
    }

    private fun scheduleRestart(delayMs: Long) {
        if (phase != Phase.WAKE && phase != Phase.COMMAND) return
        if (restartPending) return
        restartPending = true
        handler.postDelayed(restartRunnable, delayMs)
    }

    private fun scheduleRecreate(delayMs: Long) {
        if (phase == Phase.STOPPED || restartPending) return
        restartPending = true
        handler.postDelayed({
            restartPending = false
            if (phase == Phase.WAKE || phase == Phase.COMMAND) {
                createRecognizer()
                startListening()
            }
        }, delayMs)
    }

    private fun onWakeDetected() {
        if (phase != Phase.WAKE) return
        phase = Phase.SPEAKING
        handler.removeCallbacks(restartRunnable)
        restartPending = false
        destroyRecognizer()
        commandErrors = 0
        pendingWakeSpeech = true
        updateNotification("Услышала тебя. Отвечаю…")
        if (ttsReady) speakWakeAcknowledgement()
        else handler.postDelayed({
            if (phase == Phase.SPEAKING && pendingWakeSpeech && !ttsReady) {
                // Do not leave the user waiting forever if this device's TTS engine is slow.
                beginCommandListening()
            }
        }, 3000L)
    }

    private fun speakWakeAcknowledgement() {
        if (phase != Phase.SPEAKING || !pendingWakeSpeech) return
        val engine = tts
        if (!ttsReady || engine == null) return
        pendingWakeSpeech = false
        val result = try {
            engine.speak("Да, я слушаю", TextToSpeech.QUEUE_FLUSH, null, "mila_wake_ack")
        } catch (_: Exception) {
            TextToSpeech.ERROR
        }
        if (result == TextToSpeech.ERROR) beginCommandListening()
    }

    private fun beginCommandListening() {
        if (phase != Phase.SPEAKING) return
        pendingWakeSpeech = false
        phase = Phase.COMMAND
        commandErrors = 0
        createRecognizer()
        updateNotification("Слушаю команду")
        scheduleRestart(500)
    }

    private fun returnToWakeMode(message: String) {
        if (phase == Phase.STOPPED) return
        try { tts?.speak(message, TextToSpeech.QUEUE_FLUSH, null, "mila_retry") } catch (_: Exception) { }
        phase = Phase.WAKE
        commandErrors = 0
        createRecognizer()
        updateNotification("Ожидаю «Привет, Мила»")
        scheduleRestart(1600)
    }

    private fun deliverCommand(command: String) {
        phase = Phase.STOPPED
        handler.removeCallbacksAndMessages(null)
        destroyRecognizer()
        try { tts?.stop() } catch (_: Exception) { }
        getSharedPreferences("mila_preferences", MODE_PRIVATE).edit()
            .putString("pending_voice_command", command)
            .putLong("pending_voice_command_at", System.currentTimeMillis())
            .apply()
        sendBroadcast(
            Intent(ACTION_VOICE_COMMAND)
                .setPackage(packageName)
                .putExtra("command", command)
        )
        val open = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val pending = PendingIntent.getActivity(
            this, WAKE_ID, open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("MILA услышала команду")
            .setContentText(command.take(90))
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(WAKE_ID, notification)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun isExactWake(value: String): Boolean {
        val normalized = value.lowercase(Locale("ru"))
            .replace('ё', 'е')
            .replace(Regex("[^а-я\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        return normalized == "привет мила" || normalized == "приветмила"
    }

    private fun updateNotification(message: String) {
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("MILA активна")
            .setContentText(message)
            .setOngoing(true)
            .build()
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager)
            .notify(FOREGROUND_ID, notification)
    }

    private fun notifyUser(message: String) {
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("MILA")
            .setContentText(message)
            .setAutoCancel(true)
            .build()
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(WAKE_ID, notification)
    }

    private fun destroyRecognizer() {
        try { recognizer?.cancel() } catch (_: Exception) { }
        try { recognizer?.destroy() } catch (_: Exception) { }
        recognizer = null
        recognizerReady = false
    }

    private fun stopAll() {
        phase = Phase.STOPPED
        handler.removeCallbacksAndMessages(null)
        restartPending = false
        destroyRecognizer()
        try { tts?.stop() } catch (_: Exception) { }
    }

    override fun onDestroy() {
        stopAll()
        try { tts?.shutdown() } catch (_: Exception) { }
        try { wakeLock?.let { if (it.isHeld) it.release() } } catch (_: Exception) { }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}