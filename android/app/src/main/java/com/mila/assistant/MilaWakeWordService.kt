package com.mila.assistant

import android.app.*
import android.content.Intent
import android.os.*
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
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
    override fun onBeginningOfSpeech(){}
    override fun onRmsChanged(rmsdB:Float){}
    override fun onBufferReceived(buffer:ByteArray?){}
    override fun onEndOfSpeech(){listening=false}
    override fun onError(error:Int){listening=false;scheduleRestart(if(error==SpeechRecognizer.ERROR_RECOGNIZER_BUSY)1500 else 900)}
    override fun onResults(results:Bundle?){listening=false;val words=results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty();if(awaitingCommand){val command=words.firstOrNull().orEmpty();if(command.isNotBlank())deliverCommand(command)else scheduleRestart(350)}else if(awaitingCommand){val command=words.firstOrNull().orEmpty();if(command.isNotBlank())deliverCommand(command)}else if(words.any{isWake(it)})wakeUp() else scheduleRestart(400)}
    override fun onPartialResults(results:Bundle?){val words=results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty();if(words.any{isWake(it)})wakeUp()}
    override fun onEvent(eventType:Int,params:Bundle?){}
   })
  }catch(_:Exception){recognizer=null;scheduleRestart(2000)}
 }
 private fun isWake(value:String):Boolean{
  val v=value.lowercase(Locale("ru")).replace('ё','е').replace(Regex("[^а-я\\s]")," ").replace(Regex("\\s+")," ").trim()
  return v.contains("привет мила")||v.contains("приветмила")
 }
 private fun startListening(){
  if(triggered||listening||recognizer==null)return
  val req=Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply{
   putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
   putExtra(RecognizerIntent.EXTRA_LANGUAGE,"ru-RU")
   putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS,true)
   putExtra(RecognizerIntent.EXTRA_MAX_RESULTS,3)
   putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE,true)
  }
  try{listening=true;recognizer?.startListening(req)}catch(_:Exception){listening=false;scheduleRestart(1200)}
 }
 private fun scheduleRestart(delay:Long){
  if(triggered||restarting)return
  restarting=true
  handler.postDelayed({restarting=false;if(!triggered){createRecognizer();startListening()}},delay)
 }
 private fun wakeUp(){
  if(triggered)return
  triggered=true;awaitingCommand=true;stopRecognizer()
  MainActivity.wakeRequested=true
  sendBroadcast(Intent("com.mila.assistant.WAKE_DETECTED").setPackage(packageName))
  val launch=Intent(this,MainActivity::class.java).apply{action="com.mila.assistant.WAKE_DIALOG";putExtra("mila_wake_dialog",true);addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)}
  val pending=PendingIntent.getActivity(this,WAKE_ID,launch,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
  val n=Notification.Builder(this,CHANNEL).setSmallIcon(android.R.drawable.ic_btn_speak_now).setContentTitle("Мила услышала тебя").setContentText("Нажми, чтобы открыть голосовой диалог").setContentIntent(pending).setAutoCancel(true).setCategory(Notification.CATEGORY_REMINDER).build()
  (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(WAKE_ID,n)
  try{tts?.speak("Да, я слушаю",TextToSpeech.QUEUE_FLUSH,null,"mila_wake")}catch(_:Exception){}
  handler.postDelayed({if(awaitingCommand&&!isDestroyed){triggered=false;createRecognizer();startListening()}},900)
 }
 private fun deliverCommand(command:String){
  awaitingCommand=false
  triggered=true
  stopRecognizer()
  getSharedPreferences("mila_preferences",MODE_PRIVATE).edit().putString("pending_voice_command",command).putLong("pending_voice_command_at",System.currentTimeMillis()).apply()
  sendBroadcast(Intent("com.mila.assistant.VOICE_COMMAND").setPackage(packageName).putExtra("command",command))
  val open=Intent(this,MainActivity::class.java).apply{putExtra("mila_wake_dialog",true);addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)}
  val pending=PendingIntent.getActivity(this,WAKE_ID,open,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
  val n=Notification.Builder(this,CHANNEL).setSmallIcon(android.R.drawable.ic_btn_speak_now).setContentTitle("MILA услышала команду").setContentText(command).setContentIntent(pending).setAutoCancel(true).build()
  (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(WAKE_ID,n)
  stopForeground(STOP_FOREGROUND_REMOVE)
  stopSelf()
 }
 private fun notify(message:String){
  val n=Notification.Builder(this,CHANNEL).setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle("MILA").setContentText(message).setAutoCancel(true).build()
  (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(WAKE_ID,n)
 }
 private fun stopRecognizer(){try{recognizer?.cancel()}catch(_:Exception){};try{recognizer?.destroy()}catch(_:Exception){};recognizer=null;listening=false}
 private fun stopAll(){handler.removeCallbacksAndMessages(null);stopRecognizer();restarting=false}
 override fun onDestroy(){stopAll();try{tts?.stop();tts?.shutdown()}catch(_:Exception){};try{wakeLock?.let{if(it.isHeld)it.release()}}catch(_:Exception){};super.onDestroy()}
 override fun onBind(intent:Intent?):IBinder?=null
}