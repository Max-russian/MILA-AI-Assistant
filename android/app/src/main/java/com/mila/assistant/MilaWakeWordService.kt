package com.mila.assistant

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import org.json.JSONArray
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors
import kotlinx.coroutines.runBlocking
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipInputStream

/**
 * One continuous AudioRecord stream.
 * Vosk performs local phrase spotting and command transcription on the same PCM stream.
 * Android SpeechRecognizer is deliberately not used in this service.
 */
class MilaWakeWordService : Service() {
    companion object {
        const val ACTION_STOP = "com.mila.assistant.STOP_WAKE_WORD"
        const val ACTION_RESUME_COMMAND = "com.mila.assistant.RESUME_COMMAND_LISTENING"
        const val ACTION_RESUME_WAKE = "com.mila.assistant.RESUME_WAKE_LISTENING"
        private const val CHANNEL = "mila_wake_word"
        private const val FOREGROUND_ID = 7401
        private const val WAKE_ID = 7402
        private const val ACTION_VOICE_COMMAND = "com.mila.assistant.VOICE_COMMAND"
        private const val SAMPLE_RATE = 16000
        private const val MODEL_URL = "https://alphacephei.com/vosk/models/vosk-model-small-ru-0.22.zip"
        private const val MODEL_ZIP = "vosk-model-small-ru-0.22.zip"
        private const val MODEL_DIR = "vosk-model-small-ru-0.22"
    }

    private enum class Phase { WAKE, SPEAKING, COMMAND, STOPPED }

    private val resumeReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context?, intent: Intent?) {
            when (intent?.action) {
                ACTION_RESUME_COMMAND -> if (running.get()) {
                    phase = Phase.COMMAND
                    updateNotification("Слушаю твою команду")
                }
                ACTION_RESUME_WAKE -> if (running.get()) {
                    phase = Phase.WAKE
                    updateNotification("Скажи «Привет, Мила»")
                }
            }
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    private val commandExecutor = Executors.newSingleThreadExecutor()
    private val running = AtomicBoolean(false)
    @Volatile private var phase = Phase.WAKE
    private var tts: android.speech.tts.TextToSpeech? = null
    private var ttsReady = false
    private var wakeLock: PowerManager.WakeLock? = null
    @Volatile private var audioRecord: AudioRecord? = null
    private var noiseSuppressor: NoiseSuppressor? = null
    private var gainControl: AutomaticGainControl? = null
    private var echoCanceler: AcousticEchoCanceler? = null
    private var model: Model? = null
    private var pendingAck = false
    private var lastWakeAt = 0L

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        androidx.core.content.ContextCompat.registerReceiver(this, resumeReceiver,
            android.content.IntentFilter().apply { addAction(ACTION_RESUME_COMMAND); addAction(ACTION_RESUME_WAKE) },
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
        startForegroundCompat("Подготавливаю локальное распознавание")
        try {
            wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MILA:ContinuousAudio")
                .apply { setReferenceCounted(false); acquire() }
        } catch (_: Exception) { }

        tts = android.speech.tts.TextToSpeech(this) { status ->
            handler.post {
                ttsReady = status == android.speech.tts.TextToSpeech.SUCCESS
                if (ttsReady) {
                    try {
                        val russianResult = tts?.setLanguage(Locale("ru", "RU"))
                            ?: android.speech.tts.TextToSpeech.LANG_NOT_SUPPORTED
                        if (russianResult < android.speech.tts.TextToSpeech.LANG_AVAILABLE) {
                            tts?.setLanguage(Locale.getDefault())
                        }
                        tts?.setSpeechRate(0.98f)
                        tts?.setPitch(1.06f)
                        tts?.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
                            override fun onStart(utteranceId: String?) { }
                            override fun onDone(utteranceId: String?) {
                                if (utteranceId == "mila_wake_ack") handler.post {
                                    if (phase == Phase.SPEAKING) phase = Phase.COMMAND
                                    updateNotification("Слушаю твою команду")
                                }
                                if (utteranceId == "mila_background_reply") handler.post {
                                    phase = Phase.WAKE
                                    updateNotification("Готова. Скажи «Привет, Мила»")
                                }
                            }
                            override fun onError(utteranceId: String?) {
                                if (utteranceId == "mila_wake_ack") handler.post {
                                    if (phase == Phase.SPEAKING) phase = Phase.COMMAND
                                    updateNotification("Слушаю твою команду")
                                }
                                if (utteranceId == "mila_background_reply") handler.post {
                                    phase = Phase.WAKE
                                    updateNotification("Ответ не озвучен. Скажи «Привет, Мила»")
                                }
                            }
                        })
                    } catch (_: Exception) { ttsReady = false }
                    if (pendingAck && phase == Phase.SPEAKING) speakAcknowledgement()
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopAll()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_RESUME_COMMAND && running.get()) {
            phase = Phase.COMMAND
            updateNotification("Слушаю твою команду")
            return START_STICKY
        }
        if (intent?.action == ACTION_RESUME_WAKE && running.get()) {
            phase = Phase.WAKE
            updateNotification("Скажи «Привет, Мила»")
            return START_STICKY
        }
        if (running.compareAndSet(false, true)) {
            phase = if (intent?.action == ACTION_RESUME_COMMAND) Phase.COMMAND else Phase.WAKE
            executor.execute {
                try {
                    val modelFolder = ensureModel()
                    if (!running.get()) return@execute
                    updateNotification("Загружаю локальную русскую модель")
                    model = Model(modelFolder.absolutePath)
                    updateNotification("Модель готова. Скажи «Привет, Мила»")
                    runContinuousAudio()
                } catch (e: Exception) {
                    updateNotification("Ошибка голосового движка: ${e.message?.take(90) ?: "неизвестно"}")
                    running.set(false)
                    stopSelf()
                }
            }
        }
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

    private fun startForegroundCompat(message: String) {
        val open = Intent(this, MainActivity::class.java).apply {
            putExtra("mila_wake_dialog", true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val pending = PendingIntent.getActivity(this, FOREGROUND_ID, open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("MILA · голосовая активация")
            .setContentText(message)
            .setContentIntent(pending)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(FOREGROUND_ID, notification,
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else startForeground(FOREGROUND_ID, notification)
    }

    private fun updateNotification(message: String) {
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val open = Intent(this, MainActivity::class.java).apply {
            putExtra("mila_wake_dialog", true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val pending = PendingIntent.getActivity(this, FOREGROUND_ID, open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        manager.notify(FOREGROUND_ID, Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("MILA · голосовая активация")
            .setContentText(message)
            .setContentIntent(pending)
            .setOngoing(true)
            .build())
    }

    private fun ensureModel(): File {
        val target = File(filesDir, MODEL_DIR)
        if (File(target, "conf/model.conf").exists() && File(target, "am").exists()) return target

        val zipFile = File(filesDir, MODEL_ZIP)
        if (!zipFile.exists() || zipFile.length() < 5_000_000L) downloadModel(zipFile)
        val temp = File(filesDir, "${MODEL_DIR}.extracting")
        if (temp.exists()) temp.deleteRecursively()
        temp.mkdirs()

        ZipInputStream(BufferedInputStream(zipFile.inputStream())).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                if (!running.get()) throw InterruptedException("Загрузка остановлена")
                val raw = entry.name.replace('\\', '/')
                val relative = raw.substringAfter('/', "")
                if (relative.isNotBlank()) {
                    val out = File(temp, relative)
                    val canonicalRoot = temp.canonicalPath + File.separator
                    if (!out.canonicalPath.startsWith(canonicalRoot)) throw SecurityException("Некорректный путь модели")
                    if (entry.isDirectory) out.mkdirs() else {
                        out.parentFile?.mkdirs()
                        FileOutputStream(out).use { output -> zip.copyTo(output, 64 * 1024) }
                    }
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
        if (!File(temp, "conf/model.conf").exists() || !File(temp, "am").exists()) {
            temp.deleteRecursively()
            throw IllegalStateException("Архив русской модели повреждён")
        }
        if (target.exists()) target.deleteRecursively()
        if (!temp.renameTo(target)) throw IllegalStateException("Не удалось установить голосовую модель")
        return target
    }

    private fun downloadModel(file: File) {
        var attempt = 0
        while (attempt < 3 && running.get()) {
            attempt++
            val existing = if (file.exists()) file.length() else 0L
            val connection = (URL(MODEL_URL).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20000
                readTimeout = 60000
                if (existing > 0) setRequestProperty("Range", "bytes=$existing-")
            }
            try {
                connection.connect()
                val code = connection.responseCode
                if (code != HttpURLConnection.HTTP_OK && code != HttpURLConnection.HTTP_PARTIAL) {
                    throw IllegalStateException("Сервер модели ответил HTTP $code")
                }
                val append = code == HttpURLConnection.HTTP_PARTIAL && existing > 0
                val total = if (append) {
                    connection.getHeaderField("Content-Range")?.substringAfterLast('/')?.toLongOrNull() ?: -1L
                } else connection.contentLengthLong
                if (!append && file.exists()) file.delete()
                BufferedInputStream(connection.inputStream).use { input ->
                    FileOutputStream(file, append).use { output ->
                        val buffer = ByteArray(128 * 1024)
                        var read: Int
                        var lastUpdate = 0L
                        while (input.read(buffer).also { read = it } >= 0) {
                            if (!running.get()) throw InterruptedException("Загрузка остановлена")
                            output.write(buffer, 0, read)
                            val now = System.currentTimeMillis()
                            if (now - lastUpdate > 1200L) {
                                lastUpdate = now
                                val downloaded = file.length()
                                val pct = if (total > 0) (downloaded * 100 / total).toInt().coerceIn(0, 99) else -1
                                updateNotification(if (pct >= 0) "Скачиваю русскую модель: $pct%" else "Скачиваю русскую модель…")
                            }
                        }
                    }
                }
                if (total > 0 && file.length() < total) throw java.io.IOException("Загрузка модели оборвалась")
                if (file.length() < 5_000_000L) throw java.io.IOException("Слишком маленький файл модели")
                return
            } catch (e: Exception) {
                if (e is InterruptedException) throw e
                if (attempt >= 3) throw e
                Thread.sleep(1000L * attempt)
            } finally {
                connection.disconnect()
            }
        }
        throw java.io.IOException("Не удалось скачать русскую модель")
    }

    @SuppressLint("MissingPermission")
    private fun runContinuousAudio() {
        val minBytes = AudioRecord.getMinBufferSize(SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minBytes <= 0) throw IllegalStateException("Телефон не поддерживает аудиоформат 16 кГц")
        val bufferSamples = maxOf(2048, minBytes / 2)
        val recorder = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION,
            SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
            bufferSamples * 2)
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            throw IllegalStateException("Не удалось открыть микрофон. Проверь разрешение и другие приложения.")
        }
        audioRecord = recorder
        try {
            if (NoiseSuppressor.isAvailable()) {
                noiseSuppressor = NoiseSuppressor.create(recorder.audioSessionId)?.apply { enabled = true }
            }
            if (AutomaticGainControl.isAvailable()) {
                gainControl = AutomaticGainControl.create(recorder.audioSessionId)?.apply { enabled = true }
            }
            if (AcousticEchoCanceler.isAvailable()) {
                echoCanceler = AcousticEchoCanceler.create(recorder.audioSessionId)?.apply { enabled = true }
            }
        } catch (_: Exception) { }

        var activeRecognizer: Recognizer? = null
        var recognizerPhase: Phase? = null
        var commandBuffer = StringBuilder()
        var lastCommandPartAt = 0L
        val samples = ShortArray(bufferSamples)
        try {
            recorder.startRecording()
            while (running.get() && phase != Phase.STOPPED) {
                val count = recorder.read(samples, 0, samples.size)
                if (count <= 0) {
                    if (count == AudioRecord.ERROR_DEAD_OBJECT) throw IllegalStateException("Аудиопоток был отключён системой")
                    continue
                }
                val currentPhase = phase
                if (currentPhase == Phase.SPEAKING || currentPhase == Phase.STOPPED) continue
                if (recognizerPhase != currentPhase) {
                    try { activeRecognizer?.close() } catch (_: Exception) { }
                    val currentModel = model ?: throw IllegalStateException("Модель не загружена")
                    activeRecognizer = if (currentPhase == Phase.WAKE) {
                        try {
                            Recognizer(currentModel, SAMPLE_RATE.toFloat(), JSONArray().put("привет мила").toString())
                        } catch (_: Exception) {
                            // Some packaged Russian graphs do not support runtime grammar.
                            // Fall back to the full offline graph and still require an exact phrase.
                            Recognizer(currentModel, SAMPLE_RATE.toFloat())
                        }
                    } else {
                        commandBuffer = StringBuilder()
                        lastCommandPartAt = 0L
                        Recognizer(currentModel, SAMPLE_RATE.toFloat())
                    }
                    recognizerPhase = currentPhase
                }
                val recognizer = activeRecognizer ?: continue
                if (recognizer.acceptWaveForm(samples.copyOf(count), count)) {
                    val result = JSONObject(recognizer.result).optString("text").trim()
                    if (currentPhase == Phase.WAKE) {
                        if (isWakePhrase(result)) {
                            val now = System.currentTimeMillis()
                            if (now - lastWakeAt > 2500L) {
                                lastWakeAt = now
                                phase = Phase.SPEAKING
                                handler.post { onWakeDetected() }
                            }
                        }
                    } else if (currentPhase == Phase.COMMAND && result.isNotBlank()) {
                        if (commandBuffer.isNotEmpty()) commandBuffer.append(' ')
                        commandBuffer.append(result)
                        lastCommandPartAt = System.currentTimeMillis()
                    }
                }
                if (currentPhase == Phase.COMMAND && commandBuffer.isNotEmpty() &&
                    System.currentTimeMillis() - lastCommandPartAt >= 1200L) {
                    val completeCommand = commandBuffer.toString().trim()
                    commandBuffer = StringBuilder()
                    if (completeCommand.isNotBlank()) {
                        phase = Phase.SPEAKING
                        handler.post { deliverCommand(completeCommand) }
                    }
                }
            }
        } finally {
            try { activeRecognizer?.close() } catch (_: Exception) { }
            try { recorder.stop() } catch (_: Exception) { }
            recorder.release()
            audioRecord = null
            releaseAudioEffects()
        }
    }

    private fun isWakePhrase(value: String): Boolean {
        val normalized = value.lowercase(Locale("ru"))
            .replace('ё', 'е')
            .replace(Regex("[^а-я\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        return normalized == "привет мила"
    }

    private fun onWakeDetected() {
        if (phase != Phase.SPEAKING) return
        pendingAck = true
        updateNotification("Услышала тебя. Отвечаю…")
        if (ttsReady) speakAcknowledgement()
        else handler.postDelayed({
            if (phase == Phase.SPEAKING && pendingAck && !ttsReady) {
                pendingAck = false
                phase = Phase.COMMAND
                updateNotification("Слушаю твою команду")
            }
        }, 3500L)
    }

    private fun speakAcknowledgement() {
        if (phase != Phase.SPEAKING || !pendingAck) return
        val engine = tts
        if (!ttsReady || engine == null) return
        pendingAck = false
        val result = try {
            engine.speak("Да, я слушаю", android.speech.tts.TextToSpeech.QUEUE_FLUSH,
                null, "mila_wake_ack")
        } catch (_: Exception) { android.speech.tts.TextToSpeech.ERROR }
        if (result == android.speech.tts.TextToSpeech.ERROR) {
            phase = Phase.COMMAND
            updateNotification("Слушаю твою команду")
        }
    }

    private fun deliverCommand(command: String) {
        if (command.isBlank()) return
        val prefs = getSharedPreferences("mila_preferences", MODE_PRIVATE)
        prefs.edit()
            .putString("pending_voice_command", command)
            .putLong("pending_voice_command_at", System.currentTimeMillis())
            .apply()
        if (MainActivity.voiceReceiverRegistered) {
            sendBroadcast(Intent(ACTION_VOICE_COMMAND).setPackage(packageName).putExtra("command", command))
        } else {
            // If Android destroyed the Activity, answer in this foreground service.
            commandExecutor.execute {
                try {
                    val stored = JSONArray(prefs.getString("chat_history", "[]"))
                    val history = mutableListOf<MilaTurn>()
                    for (index in 0 until stored.length()) {
                        val item = stored.optJSONObject(index) ?: continue
                        val text = item.optString("text").trim()
                        if (text.isNotBlank()) history.add(MilaTurn(text, item.optBoolean("user")))
                    }
                    val answer = runBlocking {
                        if (!MilaLocalAi.isLoaded()) MilaLocalAi.initialize(this@MilaWakeWordService, history.takeLast(8))
                        MilaLocalAi.reply(command)
                    }
                    val updated = JSONArray()
                    history.takeLast(98).forEach { turn ->
                        updated.put(JSONObject().put("text", turn.text).put("user", turn.isUser))
                    }
                    updated.put(JSONObject().put("text", command).put("user", true))
                    updated.put(JSONObject().put("text", answer).put("user", false))
                    prefs.edit().putString("chat_history", updated.toString())
                        .remove("pending_voice_command").remove("pending_voice_command_at").apply()
                    handler.post {
                        phase = Phase.SPEAKING
                        updateNotification("Готовлю голосовой ответ")
                        val result = tts?.speak(answer, android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, "mila_background_reply")
                            ?: android.speech.tts.TextToSpeech.ERROR
                        if (result == android.speech.tts.TextToSpeech.ERROR) {
                            phase = Phase.WAKE
                            updateNotification("Ответ готов. Скажи «Привет, Мила»")
                        }
                    }
                } catch (error: Exception) {
                    handler.post {
                        phase = Phase.WAKE
                        updateNotification("Команда сохранена. Открой MILA для ответа")
                    }
                }
            }
        }
        val open = Intent(this, MainActivity::class.java).apply {
            putExtra("mila_wake_dialog", true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val pending = PendingIntent.getActivity(this, WAKE_ID, open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("MILA услышала команду")
            .setContentText(command.take(90))
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(WAKE_ID, notification)
        phase = Phase.WAKE
        updateNotification("Команда передана. Скажи «Привет, Мила»")
    }

    private fun releaseAudioEffects() {
        try { noiseSuppressor?.release() } catch (_: Exception) { }
        try { gainControl?.release() } catch (_: Exception) { }
        try { echoCanceler?.release() } catch (_: Exception) { }
        noiseSuppressor = null
        gainControl = null
        echoCanceler = null
    }

    private fun stopAll() {
        phase = Phase.STOPPED
        running.set(false)
        try { audioRecord?.stop() } catch (_: Exception) { }
        releaseAudioEffects()
        try { tts?.stop() } catch (_: Exception) { }
    }

    override fun onDestroy() {
        try { unregisterReceiver(resumeReceiver) } catch (_: Exception) { }
        stopAll()
        try { tts?.shutdown() } catch (_: Exception) { }
        try { model?.close() } catch (_: Exception) { }
        try { wakeLock?.let { if (it.isHeld) it.release() } } catch (_: Exception) { }
        executor.shutdownNow()
        commandExecutor.shutdownNow()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
