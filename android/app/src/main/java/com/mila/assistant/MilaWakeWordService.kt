package com.mila.assistant

import android.app.*
import android.content.Intent
import android.os.*
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

class MilaWakeWordService : Service(), TextToSpeech.OnInitListener {
 companion object {
  const val ACTION_STOP="com.mila.assistant.STOP_WAKE_WORD"
  private const val CHANNEL="mila_wake_word"
  private const val FOREGROUND_ID=7401
  private const val WAKE_ID=7402
 }
 private val handler=Handler(Looper.getMainLooper())
 private var recognizer:SpeechRecognizer?=null
 private var tts:TextToSpeech?=null
 private var listening=false
 private var triggered=false
 private var awaitingCommand=false
 private var restarting=false
 private var wakePhraseCount=0
 private var firstWakePhraseAt=0L
 private var lastWakePhraseAt=0L
 private var speechStartedAt=0L
 private var maxSpeechLevel=0f
 private var wakeLock:PowerManager.WakeLock?=null

 override fun onCreate(){
  super.onCreate()
  val manager=getSystemService(NOTIFICATION_SERVICE) as NotificationManager
  if(Build.VERSION.SDK_INT>=26) manager.createNotificationChannel(NotificationChannel(CHANNEL,"Активация MILA",NotificationManager.IMPORTANCE_HIGH))
  val open=Intent(this,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
  val pending=PendingIntent.getActivity(this,7401,open,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
  val notification=Notification.Builder(this,CHANNEL).setSmallIcon(android.R.drawable.ic_btn_speak_now).setContentTitle("MILA слушает").setContentText("Скажи «Привет, Мила»").setContentIntent(pending).setOngoing(true).build()
  if(Build.VERSION.SDK_INT>=29) startForeground(FOREGROUND_ID,notification,android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) else startForeground(FOREGROUND_ID,notification)
  try{wakeLock=(getSystemService(POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"MILA:WakeWord").apply{setReferenceCounted(false);acquire()}}catch(_:Exception){}
  tts=TextToSpeech(this,this)
  updateWakeProgress()
 }
 override fun onInit(status:Int){if(status==TextToSpeech.SUCCESS)try{tts?.language=Locale("ru","RU")}catch(_:Exception){}}
 override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int{
  if(intent?.action==ACTION_STOP){stopAll();stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();return START_NOT_STICKY}
  if(!SpeechRecognizer.isRecognitionAvailable(this)){notify("На телефоне нет службы распознавания речи");stopSelf();return START_NOT_STICKY}
  createRecognizer();startListening();return START_STICKY
 }
 private fun createRecognizer(){
  stopRecognizer()
  try{
   recognizer=if(Build.VERSION.SDK_INT>=31&&SpeechRecognizer.isOnDeviceRecognitionAvailable(this)) SpeechRecognizer.createOnDeviceSpeechRecognizer(this) else SpeechRecognizer.createSpeechRecognizer(this)
   recognizer?.setRecognitionListener(object:RecognitionListener{
    override fun onReadyForSpeech(params:Bundle?){listening=true}
    override fun onBeginningOfSpeech(){speechStartedAt=System.currentTimeMillis();maxSpeechLevel=0f}
    override fun onRmsChanged(rmsdB:Float){if(rmsdB>maxSpeechLevel)maxSpeechLevel=rmsdB}
    override fun onBufferReceived(buffer:ByteArray?){}
    override fun onEndOfSpeech(){listening=false}
    override fun onError(error:Int){listening=false;scheduleRestart(if(error==SpeechRecognizer.ERROR_RECOGNIZER_BUSY)1500 else 900)}
    override fun onResults(results:Bundle?){
     listening=false
     val now=System.currentTimeMillis()
     val speechDuration=now-speechStartedAt
     val clearSpeech=speechDuration>=700L&&maxSpeechLevel>=6.0f
     val words=results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
     val scores=results?.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES)
     val confidenceOk=scores==null||scores.isEmpty()||scores.any{it>=0.80f}
     if(awaitingCommand){
      val command=words.firstOrNull().orEmpty().trim()
      if(command.isNotBlank())deliverCommand(command)else rearmWakeWord(500)
     }else{
      val phrase=clearSpeech&&confidenceOk&&words.any{isExactWake(it)}
      if(phrase){
       if(wakePhraseCount==0||now-firstWakePhraseAt>18000L){
        wakePhraseCount=0
        firstWakePhraseAt=now
       }
       val gap=if(lastWakePhraseAt==0L)Long.MAX_VALUE else now-lastWakePhraseAt
       if(gap in 1200L..7000L || wakePhraseCount==0){
        wakePhraseCount++
        lastWakePhraseAt=now
        updateWakeProgress()
        if(wakePhraseCount>=3)wakeUp() else scheduleRestart(450)
       }else{
        wakePhraseCount=1
        firstWakePhraseAt=now
        lastWakePhraseAt=now
        updateWakeProgress()
        scheduleRestart(450)
       }
      }else{
       resetWakeVerification()
       scheduleRestart(500)
      }
     }
    }
    override fun onPartialResults(results:Bundle?){/* Partial transcripts never activate MILA. */}
    override fun onEvent(eventType:Int,params:Bundle?){}
   })
  }catch(_:Exception){recognizer=null;scheduleRestart(2000)}
 }
 private fun resetWakeVerification(){
  wakePhraseCount=0
  firstWakePhraseAt=0L
  lastWakePhraseAt=0L
  updateWakeProgress()
 }
 private fun updateWakeProgress(){
  val text=if(wakePhraseCount==0) "Скажи «Привет, Мила» три раза подряд" else "Проверка активации: $wakePhraseCount из 3"
  val n=Notification.Builder(this,CHANNEL)
   .setSmallIcon(android.R.drawable.ic_btn_speak_now)
   .setContentTitle("MILA ожидает голосовую проверку")
   .setContentText(text)
   .setOngoing(true)
   .build()
  (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(FOREGROUND_ID,n)
 }
 private fun isExactWake(value:String):Boolean{
  val v=value.lowercase(Locale("ru")).replace('ё','е').replace(Regex("[^а-я\\s]")," ").replace(Regex("\\s+")," ").trim()
  return v=="привет мила"||v=="приветмила"
 }
 private fun startListening(){
  if((triggered&&!awaitingCommand)||listening||recognizer==null)return
  speechStartedAt=0L;maxSpeechLevel=0f
  val req=Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply{
   putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
   putExtra(RecognizerIntent.EXTRA_LANGUAGE,"ru-RU")
   putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS,true)
   putExtra(RecognizerIntent.EXTRA_MAX_RESULTS,3)
   putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE,true)
   putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS,1000)
   putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS,700)
  }
  try{listening=true;recognizer?.startListening(req)}catch(_:Exception){listening=false;scheduleRestart(1200)}
 }
 private fun scheduleRestart(delay:Long){
  if((triggered&&!awaitingCommand)||restarting)return
  restarting=true
  handler.postDelayed({restarting=false;if(!triggered){createRecognizer();startListening()}},delay)
 }
 private fun wakeUp(){
  if(triggered||awaitingCommand)return
  resetWakeVerification()
  triggered=true
  stopRecognizer()
  try{
   tts?.setOnUtteranceProgressListener(object:UtteranceProgressListener(){
    override fun onStart(id:String?){}
    override fun onError(id:String?){handler.post{beginCommandListening()}}
    override fun onDone(id:String?){handler.post{beginCommandListening()}}
   })
   if(tts!=null&&tts?.speak("Да, я слушаю",TextToSpeech.QUEUE_FLUSH,null,"mila_wake")!=TextToSpeech.SUCCESS)beginCommandListening()
   else if(tts==null)beginCommandListening()
  }catch(_:Exception){beginCommandListening()}
 }
 private fun beginCommandListening(){
  if(!triggered)return
  awaitingCommand=true
  triggered=false
  createRecognizer()
  handler.postDelayed({if(awaitingCommand&&!listening)startListening()},250)
 }
 private fun deliverCommand(command:String){
  awaitingCommand=false
  triggered=true
  stopRecognizer()
  getSharedPreferences("mila_preferences",MODE_PRIVATE).edit().putString("pending_voice_command",command).putLong("pending_voice_command_at",System.currentTimeMillis()).apply()
  sendBroadcast(Intent("com.mila.assistant.VOICE_COMMAND").setPackage(packageName).putExtra("command",command))
  val open=Intent(this,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
  val pending=PendingIntent.getActivity(this,WAKE_ID,open,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
  val n=Notification.Builder(this,CHANNEL).setSmallIcon(android.R.drawable.ic_btn_speak_now).setContentTitle("MILA услышала команду").setContentText(command.take(90)).setContentIntent(pending).setAutoCancel(true).build()
  (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(WAKE_ID,n)
  stopForeground(STOP_FOREGROUND_REMOVE)
  stopSelf()
 }
 private fun rearmWakeWord(delay:Long){awaitingCommand=false;triggered=false;scheduleRestart(delay)}
 private fun notify(message:String){
  val n=Notification.Builder(this,CHANNEL).setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle("MILA").setContentText(message).setAutoCancel(true).build()
  (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(WAKE_ID,n)
 }
 private fun stopRecognizer(){try{recognizer?.cancel()}catch(_:Exception){};try{recognizer?.destroy()}catch(_:Exception){};recognizer=null;listening=false}
 private fun stopAll(){handler.removeCallbacksAndMessages(null);stopRecognizer();restarting=false}
 override fun onDestroy(){stopAll();try{tts?.stop();tts?.shutdown()}catch(_:Exception){};try{wakeLock?.let{if(it.isHeld)it.release()}}catch(_:Exception){};super.onDestroy()}
 override fun onBind(intent:Intent?):IBinder?=null
}