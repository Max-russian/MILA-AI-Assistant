package com.mila.assistant
import android.Manifest
import android.graphics.Bitmap
import android.app.Activity
import android.content.Context
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.net.Uri
import android.content.pm.PackageManager
import androidx.core.app.ActivityCompat
import android.speech.RecognizerIntent
import android.speech.RecognitionListener
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import androidx.compose.foundation.Image
import androidx.compose.ui.viewinterop.AndroidView
import androidx.camera.view.PreviewView
import androidx.camera.view.LifecycleCameraController
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

class MainActivity : ComponentActivity() {
 companion object { @Volatile var wakeRequested=false; @Volatile var voiceReceiverRegistered=false }
 private fun configureWakeWindow(show:Boolean){if(android.os.Build.VERSION.SDK_INT>=27){setShowWhenLocked(show);setTurnScreenOn(show)};if(show)window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or android.view.WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON) else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or android.view.WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)}
 override fun onCreate(savedInstanceState: Bundle?) { super.onCreate(savedInstanceState); window.statusBarColor=android.graphics.Color.rgb(8,9,13); window.navigationBarColor=android.graphics.Color.rgb(8,9,13); val wake=intent?.getBooleanExtra("mila_wake_dialog",false)==true;configureWakeWindow(wake);setContent { ThemeMila { AppMila() } } }
 override fun onNewIntent(intent:Intent) { super.onNewIntent(intent); setIntent(intent); val wake=intent.getBooleanExtra("mila_wake_dialog",false);configureWakeWindow(wake);if(wake){recreate()} }
}
private val bg=Color(0xFF08090D); private val panel=Color(0xFF14161D); private val violet=Color(0xFFB69CFF); private val blue=Color(0xFFB7A2FF); private val white=Color(0xFFF5F3FA); private val muted=Color(0xFF92909D); private val line=Color(0xFF292833)
private fun pref(c:Context)=c.getSharedPreferences("mila_preferences",Context.MODE_PRIVATE)
private data class Msg(val text:String,val user:Boolean)
private enum class Page { HOME, CHAT, SCREEN, CAMERA, COMMANDS, SETTINGS }
@Composable private fun ThemeMila(content:@Composable ()->Unit){ MaterialTheme(colorScheme=darkColorScheme(primary=violet,secondary=blue,background=bg,surface=panel,onBackground=white,onSurface=white),content=content) }

@Composable private fun AppMila(){
 val c= LocalContext.current; val p=remember{pref(c)}; var page by remember{mutableStateOf(Page.HOME)}; var draft by remember{mutableStateOf("")}; var voice by remember{mutableStateOf(p.getBoolean("voice_enabled",true))}; var voiceStyle by remember{mutableStateOf(p.getString("voice_style","auto")?:"auto")}; var screenQuestion by remember{mutableStateOf("Опиши, что сейчас открыто на экране, и помоги разобраться.")}; var voiceSession by remember{mutableStateOf(false)}; var voiceInput by remember{mutableStateOf("")}; var busy by remember{mutableStateOf(false)}; var note by remember{mutableStateOf(p.getString("quick_note","")?: "")}; var status by remember{mutableStateOf("ГОТОВА")}; var localModelReady by remember{mutableStateOf(MilaLocalAi.isModelDownloaded(c))}; var localAiReady by remember{mutableStateOf(false)}; var localAiBusy by remember{mutableStateOf(false)}; var localAiProgress by remember{mutableStateOf(0)}; var localAiStatus by remember{mutableStateOf(if(localModelReady)"Модель уже скачана" else "Модель ещё не загружена")}
 val scope=rememberCoroutineScope()
 val msgs=remember { val a=mutableListOf<Msg>(); try { val j=JSONArray(p.getString("chat_history","[]")); for(i in 0 until j.length()) a.add(Msg(j.getJSONObject(i).optString("text"),j.getJSONObject(i).optBoolean("user"))) }catch(_:Exception){}; mutableStateListOf<Msg>().also{it.addAll(a)} }
 lateinit var launchListening: () -> Unit
 lateinit var say: (String) -> Unit
 var pendingCallName by remember{mutableStateOf("")}
 var pendingCallNumber by remember{mutableStateOf("")}
 var pendingCallQuery by remember{mutableStateOf("")}
 val callPhonePermission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){granted->
  if(granted&&pendingCallNumber.isNotBlank()){
   try{c.startActivity(Intent(Intent.ACTION_CALL,Uri.parse("tel:"+Uri.encode(pendingCallNumber))));msgs.add(Msg("Звоню контакту "+pendingCallName+".",false))}
   catch(_:Exception){msgs.add(Msg("Не удалось начать звонок. Проверь SIM-карту и настройки телефона.",false))}
  }else if(!granted){msgs.add(Msg("Для прямого звонка нужно разрешить MILA совершать звонки.",false))}
  pendingCallName="";pendingCallNumber="";pendingCallQuery="";if(voiceSession)android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({if(voiceSession)launchListening()},1200)
 }
 fun placeMilaCall(){
  val number=pendingCallNumber
  val name=pendingCallName
  if(number.isBlank())return
  try{
   if(androidx.core.content.ContextCompat.checkSelfPermission(c,Manifest.permission.CALL_PHONE)==PackageManager.PERMISSION_GRANTED){
    c.startActivity(Intent(Intent.ACTION_CALL,Uri.parse("tel:"+Uri.encode(number))))
    msgs.add(Msg("Звоню контакту "+name+".",false))
    pendingCallName="";pendingCallNumber="";pendingCallQuery="";if(voiceSession)android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({if(voiceSession)launchListening()},1800)
   }else{callPhonePermission.launch(Manifest.permission.CALL_PHONE)}
  }catch(_:Exception){msgs.add(Msg("Android не разрешил начать звонок. Проверь разрешение на звонки и SIM-карту.",false));pendingCallName="";pendingCallNumber="";pendingCallQuery=""}
 }
 val contactsPermission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){granted->
  val query=pendingCallQuery
  if(granted&&query.isNotBlank()){
   val found=findMilaContact(c,query)
   if(found!=null){pendingCallName=found.first;pendingCallNumber=found.second;placeMilaCall()}
   else{msgs.add(Msg("Не нашла контакт «"+query+"» в телефонной книге. Проверь имя в контактах.",false));pendingCallQuery=""}
  }else if(!granted&&query.isNotBlank()){
   msgs.add(Msg("Чтобы найти человека по имени, разреши MILA доступ к контактам.",false));pendingCallQuery="";if(voiceSession)android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({if(voiceSession)launchListening()},900)
  }
 }
 var cameraFrame by remember{mutableStateOf<Bitmap?>(null)}; var ttsReady by remember{mutableStateOf(false)}; var pendingSpeech by remember{mutableStateOf<String?>(null)}; val tts=remember{TextToSpeech(c){initStatus->ttsReady=initStatus==TextToSpeech.SUCCESS;if(initStatus!=TextToSpeech.SUCCESS)status="ОЗВУЧИВАНИЕ НЕДОСТУПНО"}}
 DisposableEffect(tts){onDispose{tts.stop();tts.shutdown()}}
 LaunchedEffect(ttsReady){if(ttsReady){val languageResult=runCatching{tts.setLanguage(Locale("ru"))}.getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED);if(languageResult==TextToSpeech.LANG_MISSING_DATA || languageResult==TextToSpeech.LANG_NOT_SUPPORTED){status="РУССКИЙ ГОЛОС НЕ УСТАНОВЛЕН";Toast.makeText(c,"Установи русский голос в настройках синтеза речи Android. Пока попробую системный голос.",Toast.LENGTH_LONG).show();runCatching{tts.setLanguage(Locale.getDefault())}}}}
  LaunchedEffect(ttsReady,pendingSpeech,voice,voiceSession){if(ttsReady&&(voice||voiceSession)&&!pendingSpeech.isNullOrBlank()){val queued=pendingSpeech!!;pendingSpeech=null;say(queued)}}
 LaunchedEffect(msgs.size){val a=JSONArray();msgs.takeLast(100).forEach{a.put(JSONObject().put("text",it.text).put("user",it.user))};p.edit().putString("chat_history",a.toString()).apply()}
 var preferOnDevice by remember { mutableStateOf(android.os.Build.VERSION.SDK_INT >= 31 && runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(c) }.getOrDefault(false)) }
 var recognitionActive by remember { mutableStateOf(false) }
 val recognizer=remember(preferOnDevice){if(!SpeechRecognizer.isRecognitionAvailable(c))null else runCatching { if(preferOnDevice && android.os.Build.VERSION.SDK_INT >= 31) SpeechRecognizer.createOnDeviceSpeechRecognizer(c) else SpeechRecognizer.createSpeechRecognizer(c) }.getOrNull()}
 launchListening = {
  if(voiceSession && p.getBoolean("wake_word_enabled",false)){
   try{c.sendBroadcast(Intent(MilaWakeWordService.ACTION_RESUME_COMMAND).setPackage(c.packageName));status="СЛУШАЮ ТЕБЯ"}
   catch(_:Exception){status="НЕ УДАЛОСЬ ВОЗОБНОВИТЬ ФОНОВОЕ СЛУШАНИЕ"}
  }else if(voiceSession && !recognitionActive){
   val r=recognizer
   if(r==null){status="РАСПОЗНАВАНИЕ НЕДОСТУПНО";Toast.makeText(c,"Не найдена служба распознавания речи. Проверь приложение Google и разрешение микрофона.",Toast.LENGTH_LONG).show()}
   else{
    val i=Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply{
     putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
     putExtra(RecognizerIntent.EXTRA_LANGUAGE,"ru-RU")
     putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE,"ru-RU")
     putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE,true)
     putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS,true)
     putExtra(RecognizerIntent.EXTRA_MAX_RESULTS,5)
     putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS,3500)
     putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS,2200)
     putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS,1000)
    }
    try{recognitionActive=true;r.startListening(i);status="СЛУШАЮ"}
    catch(e:Exception){recognitionActive=false;status="ПЕРЕЗАПУСКАЮ РАСПОЗНАВАНИЕ";android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({if(voiceSession)launchListening()},1200)}
   }
  }
 }
 fun stopWakeListener(){
  try{c.stopService(Intent(c,MilaWakeWordService::class.java).setAction(MilaWakeWordService.ACTION_STOP))}catch(_:Exception){}
 }
 fun startWakeListener(){
  if(!p.getBoolean("wake_word_enabled",false))return
  if(androidx.core.content.ContextCompat.checkSelfPermission(c,Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED)return
  try{androidx.core.content.ContextCompat.startForegroundService(c,Intent(c,MilaWakeWordService::class.java).setAction(MilaWakeWordService.ACTION_RESUME_WAKE))}
  catch(e:Exception){status="ФОНОВОЕ ПРОБУЖДЕНИЕ НЕ ЗАПУЩЕНО"}
 }
 DisposableEffect(c){
  val receiver=object:BroadcastReceiver(){
   override fun onReceive(context:Context?,intent:Intent?){
    if(intent?.action=="com.mila.assistant.VOICE_COMMAND"){val cmd=intent.getStringExtra("command").orEmpty();if(cmd.isNotBlank()){p.edit().remove("pending_voice_command").remove("pending_voice_command_at").apply();page=Page.CHAT;voiceSession=true;status="КОМАНДА РАСПОЗНАНА";voiceInput=cmd}}else if(intent?.action=="com.mila.assistant.WAKE_DETECTED"){
     MainActivity.wakeRequested=false
     page=Page.CHAT
     voiceSession=true
     status="МИЛА УСЛЫШАЛА ТЕБЯ"
     tts.setOnUtteranceProgressListener(object:android.speech.tts.UtteranceProgressListener(){override fun onStart(id:String?){};override fun onError(id:String?){android.os.Handler(android.os.Looper.getMainLooper()).post{stopWakeListener();if(voiceSession)launchListening()}};override fun onDone(id:String?){android.os.Handler(android.os.Looper.getMainLooper()).post{stopWakeListener();if(voiceSession)launchListening()}}})
     say("Да, я слушаю")
    }
   }
  }
  androidx.core.content.ContextCompat.registerReceiver(c,receiver,IntentFilter().apply{addAction("com.mila.assistant.WAKE_DETECTED");addAction("com.mila.assistant.VOICE_COMMAND")},androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
  MainActivity.voiceReceiverRegistered=true
  onDispose{MainActivity.voiceReceiverRegistered=false;try{c.unregisterReceiver(receiver)}catch(_:Exception){}}
 }
 DisposableEffect(recognizer){recognizer?.setRecognitionListener(object:RecognitionListener{
   override fun onReadyForSpeech(params:Bundle?){if(voiceSession)status="СЛУШАЮ"}
   override fun onBeginningOfSpeech(){if(voiceSession)status="СЛЫШУ ТЕБЯ"}
   override fun onRmsChanged(rmsdB:Float){}
   override fun onBufferReceived(buffer:ByteArray?){}
   override fun onEndOfSpeech(){if(voiceSession)status="РАСПОЗНАЮ РЕЧЬ"}
   override fun onError(error:Int){
    recognitionActive=false
    if(!voiceSession)return
    if(error==SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS){voiceSession=false;status="НЕТ ДОСТУПА К МИКРОФОНУ";Toast.makeText(c,"Разреши MILA доступ к микрофону в настройках Android.",Toast.LENGTH_LONG).show();return}
    if(preferOnDevice && (error==SpeechRecognizer.ERROR_SERVER || error==SpeechRecognizer.ERROR_SERVER_DISCONNECTED || error==SpeechRecognizer.ERROR_NETWORK || error==SpeechRecognizer.ERROR_NETWORK_TIMEOUT)){preferOnDevice=false;status="ПЕРЕКЛЮЧАЮ РАСПОЗНАВАНИЕ";android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({if(voiceSession)launchListening()},700);return}
    status=when(error){SpeechRecognizer.ERROR_NO_MATCH->"НЕ РАССЛЫШАЛА, ПОВТОРИ";SpeechRecognizer.ERROR_SPEECH_TIMEOUT->"ЖДУ ТВОЮ РЕЧЬ";SpeechRecognizer.ERROR_RECOGNIZER_BUSY->"ВОССТАНАВЛИВАЮ МИКРОФОН";SpeechRecognizer.ERROR_NETWORK,SpeechRecognizer.ERROR_NETWORK_TIMEOUT->"НЕТ СВЯЗИ С РАСПОЗНАВАНИЕМ";SpeechRecognizer.ERROR_AUDIO->"ПРОБЛЕМА С АУДИО";else->"ПОВТОРЯЮ ЗАПУСК"}
    android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({if(voiceSession)launchListening()},if(error==SpeechRecognizer.ERROR_RECOGNIZER_BUSY)1400 else 650)
   }
   override fun onResults(results:Bundle?){
    recognitionActive=false
    val heard=results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty().trim()
    if(heard.isNotBlank()&&voiceSession){voiceInput=heard;if(page!=Page.CAMERA)page=Page.CHAT}
    else if(voiceSession){status="НЕ РАССЛЫШАЛА, СЛУШАЮ ЕЩЁ";android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({if(voiceSession)launchListening()},500)}
   }
   override fun onPartialResults(partialResults:Bundle?){val partial=partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty();if(partial.isNotBlank()&&voiceSession&&page!=Page.CAMERA){draft=partial;status="РАСПОЗНАЮ: "+partial.take(45)}}
   override fun onEvent(eventType:Int,params:Bundle?){}
  });onDispose{recognitionActive=false;recognizer?.cancel();recognizer?.destroy()}}
val mic=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){ok->if(ok){stopWakeListener();recognitionActive=false;voiceSession=true;if(page!=Page.CAMERA)page=Page.CHAT;android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({if(voiceSession)launchListening()},650)}else{voiceSession=false;status="НЕТ ДОСТУПА К МИКРОФОНУ";Toast.makeText(c,"Разреши доступ к микрофону",Toast.LENGTH_LONG).show()}}
 val wakePermission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){ok->if(ok){try{androidx.core.content.ContextCompat.startForegroundService(c,Intent(c,MilaWakeWordService::class.java));p.edit().putBoolean("wake_word_enabled",true).apply();Toast.makeText(c,"Активация «Привет, Мила» включена",Toast.LENGTH_LONG).show()}catch(e:Exception){Toast.makeText(c,"Не удалось включить фоновое прослушивание: "+(e.message?:"ошибка"),Toast.LENGTH_LONG).show()}}else Toast.makeText(c,"Для активации нужен доступ к микрофону",Toast.LENGTH_LONG).show()}
 LaunchedEffect(Unit){if(MainActivity.wakeRequested){MainActivity.wakeRequested=false;page=Page.CHAT;voiceSession=true;status="ПРОБУЖДЕНА ПО ФРАЗЕ";tts.setOnUtteranceProgressListener(object:android.speech.tts.UtteranceProgressListener(){override fun onStart(id:String?){};override fun onError(id:String?){android.os.Handler(android.os.Looper.getMainLooper()).post{stopWakeListener();if(voiceSession)launchListening()}};override fun onDone(id:String?){android.os.Handler(android.os.Looper.getMainLooper()).post{stopWakeListener();if(voiceSession)launchListening()}}});say("Да, я слушаю")}else if(!voiceSession){startWakeListener()}}
 say = { s ->
   if(!voice&&!voiceSession){if(voiceSession)android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({if(voiceSession)launchListening()},250)}
   else if(!ttsReady){pendingSpeech=s;status="ГОТОВЛЮ ГОЛОСОВОЙ ОТВЕТ"}
   else{
    val autoStyle=when{Regex("(?i)(опасн|срочно|ошибк|нельзя|предупрежд|внимани)").containsMatchIn(s)->"serious";Regex("[!?]").containsMatchIn(s)&&Regex("(?i)(здорово|отлично|ура|класс|супер|рада)").containsMatchIn(s)->"cheerful";Regex("(?i)(не переживай|спокойно|давай разберём|понимаю|всё получится)").containsMatchIn(s)->"calm";else->"mita_soft"}
    val style=if(voiceStyle=="auto")autoStyle else voiceStyle
    val pitch=when(style){"mita_soft"->1.10f;"cheerful"->1.18f;"serious"->0.94f;"calm"->1.00f;else->1.06f}
    val rate=when(style){"mita_soft"->0.96f;"cheerful"->1.08f;"serious"->0.91f;"calm"->0.88f;else->1.0f}
    tts.setPitch(pitch);tts.setSpeechRate(rate)
    tts.setOnUtteranceProgressListener(object:android.speech.tts.UtteranceProgressListener(){
     override fun onStart(id:String?){}
     override fun onError(id:String?){android.os.Handler(android.os.Looper.getMainLooper()).post{status="ОШИБКА ОЗВУЧИВАНИЯ";if(voiceSession)launchListening()}}
     override fun onDone(id:String?){android.os.Handler(android.os.Looper.getMainLooper()).post{if(voiceSession){status="СЛУШАЮ ТЕБЯ";launchListening()}else status="ГОТОВА"}}
    })
    val speakResult=runCatching{tts.speak(s,TextToSpeech.QUEUE_FLUSH,null,"mila_"+System.currentTimeMillis())}.getOrDefault(TextToSpeech.ERROR)
    if(speakResult==TextToSpeech.ERROR){status="НЕ УДАЛОСЬ ЗАПУСТИТЬ ГОЛОС";if(voiceSession)android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({if(voiceSession)launchListening()},500)}
    else status="ОТВЕЧАЮ ГОЛОСОМ"
   }
  }

 fun send(input:String?=null){
 val q=(input?:draft).trim();if(q.isEmpty()||busy)return
 val callText=q.replace(Regex("(?i)^\\s*(?:мила|mila)[,!:;]?\\s*"),"").trim();val call=Regex("(?i)^(?:позвони|набери|вызови)(?:\\s+(?:контакту|человеку))?\\s+(.+)$").find(callText)
 if(call!=null){
  msgs.add(Msg(q,true));draft="";page=Page.CHAT
  val query=call.groupValues[1].trim();pendingCallQuery=query
  if(androidx.core.content.ContextCompat.checkSelfPermission(c,Manifest.permission.READ_CONTACTS)==PackageManager.PERMISSION_GRANTED){
   val found=findMilaContact(c,query)
   if(found!=null){pendingCallName=found.first;pendingCallNumber=found.second;placeMilaCall()}
   else{msgs.add(Msg("Не нашла контакт «"+query+"» в телефонной книге. Проверь, как записано имя.",false));pendingCallQuery=""}
  }else contactsPermission.launch(Manifest.permission.READ_CONTACTS)
  return
 }
 msgs.add(Msg(q,true));draft="";page=Page.CHAT;busy=true;status="ДУМАЮ";scope.launch{
  var streamedVoiceReply=false
  val action=phoneCommand(c,q)
  val reply=if(action!=null)action else {
   val localReply=if(localModelReady)runCatching{
    if(!localAiReady){MilaLocalAi.initialize(c,msgs.dropLast(1).takeLast(20).map{MilaTurn(it.text,it.user)});localAiReady=true}
    val needsFreshInfo=Regex("(?i)(сегодня|сейчас|последн|новост|курс|погод|цена|стоимост|актуальн|завтра|на этой неделе|на этой недел|202[5-9])").containsMatchIn(q);val webContext=if(needsFreshInfo)withContext(Dispatchers.IO){searchMilaWeb(q)}else ""
    val prompt=if(webContext.isBlank())q else "Вопрос: $q\n\nРезультаты веб-поиска:\n$webContext\n\nИспользуй результаты как контекст, не выдумывай факты и ответь по-русски."
    if(voiceSession&&ttsReady){
     val streamedCount=java.util.concurrent.atomic.AtomicInteger(0)
     val answer=MilaLocalAi.replyStreaming(prompt){chunk,isFinal->
      val chunkIndex=streamedCount.incrementAndGet()
      android.os.Handler(android.os.Looper.getMainLooper()).post{
       if(voiceSession){
        if(isFinal){
         tts.setOnUtteranceProgressListener(object:android.speech.tts.UtteranceProgressListener(){
          override fun onStart(id:String?){}
          override fun onError(id:String?){android.os.Handler(android.os.Looper.getMainLooper()).post{if(voiceSession)launchListening()}}
          override fun onDone(id:String?){android.os.Handler(android.os.Looper.getMainLooper()).post{if(voiceSession){status="СЛУШАЮ ТЕБЯ";launchListening()}}}
         })
        }
        val utteranceId=if(isFinal)"mila_stream_final" else "mila_stream_"+System.nanoTime()
        val result=tts.speak(chunk,if(chunkIndex==1)TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD,null,utteranceId)
        if(result==TextToSpeech.ERROR){status="ОШИБКА ПОТОКОВОГО ГОЛОСА"}
       }
      }
     }
     streamedVoiceReply=streamedCount.get()>0
     answer
    }else MilaLocalAi.reply(prompt)
   }.getOrElse{"Ошибка локальной модели: "+(it.message?.take(160)?:"неизвестная ошибка")} else "Сначала скачай локальную модель Qwen3 в настройках MILA."
   localReply
  }
  msgs.add(Msg(reply,false));busy=false;status=if(voiceSession)"ОТВЕЧАЮ" else "ГОТОВА"
  if(streamedVoiceReply)status="ОТВЕЧАЮ ГОЛОСОМ" else say(reply)
 }
 }
 // Process commands delivered while MILA was in the background. The voiceInput effect
 // waits for busy=false, preventing a recognized command from being dropped mid-response.
 LaunchedEffect(Unit){
  val pending=p.getString("pending_voice_command",null)
  val at=p.getLong("pending_voice_command_at",0L)
  if(!pending.isNullOrBlank()&&System.currentTimeMillis()-at<120000L){
   p.edit().remove("pending_voice_command").remove("pending_voice_command_at").apply()
   page=Page.CHAT;voiceSession=true;status="КОМАНДА ПОЛУЧЕНА";voiceInput=pending
  }
 }
 val commandLifecycleOwner=LocalLifecycleOwner.current
 DisposableEffect(commandLifecycleOwner){
  val observer=androidx.lifecycle.LifecycleEventObserver{_,event->
   if(event==androidx.lifecycle.Lifecycle.Event.ON_RESUME){
    val pending=p.getString("pending_voice_command",null)
    val at=p.getLong("pending_voice_command_at",0L)
    if(!pending.isNullOrBlank()&&System.currentTimeMillis()-at<120000L){
     p.edit().remove("pending_voice_command").remove("pending_voice_command_at").apply()
     page=Page.CHAT;voiceSession=true;status="КОМАНДА ПОЛУЧЕНА";voiceInput=pending
    }
   }
  }
  commandLifecycleOwner.lifecycle.addObserver(observer)
  onDispose{commandLifecycleOwner.lifecycle.removeObserver(observer)}
 }
 fun loadLocalAi(){
  if(!localModelReady||localAiReady||localAiBusy)return
  scope.launch{
   localAiBusy=true
   localAiStatus="Загружаю нейросеть в память телефона..."
   try{
    MilaLocalAi.initialize(c,msgs.takeLast(8).map{MilaTurn(it.text,it.user)})
    localAiReady=true
    localAiStatus="Локальная нейросеть готова. Работает без интернета."
   }catch(e:Exception){
    localAiStatus="Не удалось загрузить модель: "+(e.message?.take(140)?:"ошибка")
   }finally{localAiBusy=false}
  }
 }
 fun downloadLocalAi(){
  if(localAiBusy||localModelReady)return
  scope.launch{
   localAiBusy=true
   localAiProgress=0
   localAiStatus="Скачиваю Qwen3 1.7B. При обрыве загрузка продолжится с сохранённого места."
   try{
    MilaLocalAi.download(c){percent->localAiProgress=percent}
    localModelReady=true
    localAiStatus="Модель скачана. Загружаю..."
    MilaLocalAi.initialize(c,msgs.takeLast(8).map{MilaTurn(it.text,it.user)})
    localAiReady=true
    localAiStatus="Локальная нейросеть готова. Работает без интернета."
   }catch(e:Exception){
    localAiStatus="Ошибка: "+(e.message?.take(140)?:"не удалось скачать или загрузить модель")
   }finally{localAiBusy=false}
  }
 }

 LaunchedEffect(voiceInput,busy){if(voiceInput.isNotBlank()&&!busy){val spoken=voiceInput;voiceInput="";if(page==Page.CAMERA){val answer="Локальная Qwen3 сейчас работает с текстом. В MILA пока нет установленной офлайн-модели зрения, поэтому я не могу честно описать кадр камеры.";msgs.add(Msg(spoken,true));msgs.add(Msg(answer,false));if(voiceSession){say(answer);launchListening()}}else{send(spoken)}}}
 Column(Modifier.fillMaxSize().background(bg).statusBarsPadding().navigationBarsPadding()){
   Row(Modifier.fillMaxWidth().padding(horizontal=20.dp, vertical=14.dp),verticalAlignment=Alignment.CenterVertically){Orb(38);Spacer(Modifier.width(11.dp));Column(Modifier.weight(1f)){Text("mila",color=white,fontSize=22.sp,fontWeight=FontWeight.Bold,letterSpacing=(-0.6).sp);Text(if(status=="ГОТОВА")"PERSONAL AI  ·  READY" else status,color=muted,fontSize=9.sp,letterSpacing=1.1.sp)};Box(Modifier.size(36.dp).clip(CircleShape).background(panel),contentAlignment=Alignment.Center){Icon(Icons.Default.MoreHoriz,null,tint=muted)}}; Box(Modifier.weight(1f).fillMaxWidth()){
   when(page){
    Page.HOME->Home(onVoice={mic.launch(Manifest.permission.RECORD_AUDIO)},onWake={val stop=Intent(c,MilaWakeWordService::class.java).setAction(MilaWakeWordService.ACTION_STOP);if(p.getBoolean("wake_word_enabled",false)){c.startService(stop);p.edit().putBoolean("wake_word_enabled",false).apply();Toast.makeText(c,"Активация отключена",Toast.LENGTH_SHORT).show()}else{if(androidx.core.content.ContextCompat.checkSelfPermission(c,Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED){try{androidx.core.content.ContextCompat.startForegroundService(c,Intent(c,MilaWakeWordService::class.java));p.edit().putBoolean("wake_word_enabled",true).apply();Toast.makeText(c,"Скажи «Привет, Мила» один раз. После ответа сразу произнеси команду",Toast.LENGTH_LONG).show()}catch(e:Exception){Toast.makeText(c,"Не удалось запустить микрофон: "+(e.message?:"ошибка"),Toast.LENGTH_LONG).show()}}else wakePermission.launch(Manifest.permission.RECORD_AUDIO)}},onChat={page=Page.CHAT},onCmd={draft=it;send()},onScreen={page=Page.SCREEN},note=note,setNote={note=it;p.edit().putString("quick_note",it).apply()})
    Page.CHAT->Chat(msgs,draft,{draft=it},busy,voiceSession,{send()},{if(voiceSession){voiceSession=false;status="ГОТОВА";tts.stop();recognizer?.cancel();startWakeListener()}else mic.launch(Manifest.permission.RECORD_AUDIO)})
    Page.CAMERA->CameraPage(onFrame={cameraFrame=it},onMic={if(voiceSession){voiceSession=false;status="КАМЕРА АКТИВНА";tts.stop();recognizer?.cancel();startWakeListener()}else mic.launch(Manifest.permission.RECORD_AUDIO)})
    Page.SCREEN->Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),horizontalAlignment=Alignment.CenterHorizontally){Spacer(Modifier.height(10.dp));Orb(110);Text("SCREEN INTELLIGENCE",color=blue,fontSize=10.sp);Text("MILA видит экран",color=white,fontSize=23.sp);Text("Локальная Qwen3 сейчас является текстовой моделью и пока не анализирует изображения. Я не буду притворяться, что вижу экран. Для этой функции нужна отдельная локальная модель компьютерного зрения.",color=muted,fontSize=12.sp,lineHeight=18.sp,modifier=Modifier.padding(12.dp));OutlinedButton(onClick={c.startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))},modifier=Modifier.fillMaxWidth()){Text("Настроить управление телефоном")}}
    Page.COMMANDS->Commands(onCmd={draft=it;send()},onAlarm={try{c.startActivity(Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_MESSAGE,"MILA"))}catch(_:Exception){}},onReminder={try{c.startActivity(Intent(Intent.ACTION_INSERT).setData(CalendarContract.Events.CONTENT_URI).putExtra(CalendarContract.Events.TITLE,"Напоминание MILA").putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME,System.currentTimeMillis()+3600000))}catch(_:Exception){}})
    Page.SETTINGS->Settings(voice,{voice=it;p.edit().putBoolean("voice_enabled",it).apply()},voiceStyle,{voiceStyle=it;p.edit().putString("voice_style",it).apply()},{try{c.startActivity(Intent("com.android.settings.TTS_SETTINGS"))}catch(_:Exception){c.startActivity(Intent(android.provider.Settings.ACTION_SETTINGS))}},{msgs.clear();p.edit().remove("chat_history").apply()},localModelReady,localAiReady,localAiBusy,localAiProgress,localAiStatus,{downloadLocalAi()},{loadLocalAi()})
   }
  }

  Row(Modifier.fillMaxWidth().background(Color(0xFF101116)).padding(horizontal=4.dp, vertical=9.dp),horizontalArrangement=Arrangement.SpaceEvenly,verticalAlignment=Alignment.CenterVertically){
   Nav("Главная",Icons.Default.Home,page==Page.HOME){page=Page.HOME};Nav("Чат",Icons.Default.Forum,page==Page.CHAT){page=Page.CHAT};Nav("Экран",Icons.Default.CenterFocusStrong,page==Page.SCREEN){page=Page.SCREEN};Nav("Камера",Icons.Default.Videocam,page==Page.CAMERA){page=Page.CAMERA};Nav("Команды",Icons.Default.Bolt,page==Page.COMMANDS){page=Page.COMMANDS};Nav("Профиль",Icons.Default.Tune,page==Page.SETTINGS){page=Page.SETTINGS}
  }
 }
}

private fun findMilaContact(c:Context,query:String):Pair<String,String>?{
 val projection=arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,ContactsContract.CommonDataKinds.Phone.NUMBER)
 c.contentResolver.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI,projection,null,null,null)?.use{cur->while(cur.moveToNext()){val name=cur.getString(0)?:continue;val number=cur.getString(1)?:continue;if(name.contains(query,true)||query.contains(name,true))return name to number}}
 return null
}
private fun phoneCommand(c:Context,raw:String):String?{
 val q=raw.lowercase(Locale("ru","RU"))
 if(q.contains("включи управление телефоном")||q.contains("настрой управление")){c.startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS));return "Открыла специальные возможности. Найди MILA и включи службу вручную."}
 val service=MilaAccessibilityService.instance
 if(q=="назад"||q.contains("нажми назад"))return if(service?.global("back")==true)"Возвращаюсь назад." else "Чтобы управлять экраном, включи службу MILA в специальных возможностях."
 if(q=="домой"||q.contains("на главный экран"))return if(service?.global("home")==true)"Перехожу на главный экран." else "Сначала включи службу MILA в специальных возможностях."
 if(q.contains("открой уведомления"))return if(service?.global("notifications")==true)"Открываю уведомления." else "Сначала включи службу MILA в специальных возможностях."
 if(q.contains("прокрути вниз"))return if(service?.global("scroll_down")==true)"Прокручиваю вниз." else "Не удалось прокрутить. Проверь, включена ли служба MILA."
 if(q.contains("прокрути вверх"))return if(service?.global("scroll_up")==true)"Прокручиваю вверх." else "Не удалось прокрутить. Проверь, включена ли служба MILA."
 val click=Regex("(?:нажми|выбери)\\s+(.+)").find(q)
 if(click!=null){val target=click.groupValues[1].trim();return if(service?.clickText(target)==true)"Нажала «"+target+"»." else "Не нашла на экране элемент «"+target+"» или служба управления не включена."}
 val t=Regex("(?:таймер|засеки)(?:\\s+на)?\\s+(\\d+)\\s*(секунд|сек|минут|мин|час|часа|часов)").find(q)
 if(t!=null){val n=t.groupValues[1].toIntOrNull()?:return "Не поняла длительность";val u=t.groupValues[2];val sec=n*when{u.startsWith("сек")->1;u.startsWith("час")->3600;else->60};return try{c.startActivity(Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH,sec).putExtra(AlarmClock.EXTRA_MESSAGE,"Таймер MILA").putExtra(AlarmClock.EXTRA_SKIP_UI,false));"Открыла системный таймер на "+n+" "+u+". Подтверди запуск."}catch(_:Exception){"Не удалось открыть часы."}}
 val a=Regex("(?:будильник|разбуди)(?:\\s+на)?\\s+(\\d{1,2})[:.](\\d{2})").find(q)
 if(a!=null){val h=a.groupValues[1].toInt();val m=a.groupValues[2].toInt();if(h !in 0..23||m !in 0..59)return "Проверь время";return try{c.startActivity(Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR,h).putExtra(AlarmClock.EXTRA_MINUTES,m).putExtra(AlarmClock.EXTRA_MESSAGE,"MILA")); "Передала время "+h+":"+ "%02d".format(m)+" в приложение часов. Подтверди будильник."}catch(_:Exception){"Не удалось открыть часы."}}
 if(q.contains("напомни")||q.contains("напоминание")){val title=raw.replace(Regex("(?i)напомни(\\s+мне)?"),"").trim().ifBlank{"Напоминание MILA"};return try{c.startActivity(Intent(Intent.ACTION_INSERT).setData(CalendarContract.Events.CONTENT_URI).putExtra(CalendarContract.Events.TITLE,title).putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME,System.currentTimeMillis()+3600000));"Открыла календарь с событием «"+title+"». Выбери дату и время и сохрани."}catch(_:Exception){"Не удалось открыть календарь."}}
 if(q.contains("будильник") && (q.contains("открой") || q.contains("запусти"))){return try{c.startActivity(Intent(AlarmClock.ACTION_SHOW_ALARMS));"Открываю список будильников."}catch(_:Exception){"Не удалось открыть приложение часов."}}
 val apps=listOf("youtube" to ("YouTube" to "com.google.android.youtube"),"ютуб" to ("YouTube" to "com.google.android.youtube"),"ю туб" to ("YouTube" to "com.google.android.youtube"),"телеграм" to ("Telegram" to "org.telegram.messenger"),"telegram" to ("Telegram" to "org.telegram.messenger"),"whatsapp" to ("WhatsApp" to "com.whatsapp"),"ватсап" to ("WhatsApp" to "com.whatsapp"),"chrome" to ("Chrome" to "com.android.chrome"),"хром" to ("Chrome" to "com.android.chrome"),"spotify" to ("Spotify" to "com.spotify.music"))
 if(q.contains("открой")||q.contains("запусти")){val app=apps.firstOrNull{q.contains(it.first)};if(app!=null){val i=c.packageManager.getLaunchIntentForPackage(app.second.second);if(i!=null){c.startActivity(i);return "Открываю "+app.second.first+"."};return app.second.first+" не найдено на телефоне."};if(q.contains("настройки")){c.startActivity(Intent(android.provider.Settings.ACTION_SETTINGS));return "Открываю настройки."}}
 return null
}
private fun searchMilaWeb(query:String):String{
 if(query.length<12 || query.lowercase(Locale("ru")).matches(Regex(".*(привет|спасибо|как дела|пока|доброе утро|добрый вечер).*"))) return ""
 return try{
  val url=URL("https://html.duckduckgo.com/html/?q="+java.net.URLEncoder.encode(query,"UTF-8"))
  val conn=(url.openConnection() as HttpURLConnection).apply{
   connectTimeout=7000
   readTimeout=9000
   instanceFollowRedirects=true
   setRequestProperty("User-Agent","Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36")
  }
  try{
   val html=conn.inputStream.bufferedReader(Charsets.UTF_8).use{it.readText().take(400000)}
   val titleRegex=Regex("(?s)<a[^>]*class=\"result__a\"[^>]*>(.*?)</a>")
   val snippetRegex=Regex("(?s)<(?:a|div)[^>]*class=\"result__snippet\"[^>]*>(.*?)</(?:a|div)>")
   val titles=titleRegex.findAll(html).take(5).map{it.groupValues[1]}.toList()
   val snippets=snippetRegex.findAll(html).take(5).map{it.groupValues[1]}.toList()
   fun cleanHtml(value:String):String{
    return value.replace(Regex("<[^>]+>")," ")
     .replace("&amp;","&").replace("&quot;","\"")
     .replace("&#x27;","'").replace("&lt;","<").replace("&gt;",">")
     .replace("&#39;","'").replace("&nbsp;"," ")
     .replace(Regex("\\s+")," ").trim()
   }
   titles.mapIndexedNotNull{index,title->
    val t=cleanHtml(title)
    val d=snippets.getOrNull(index)?.let{cleanHtml(it)}.orEmpty()
    if(t.isBlank()&&d.isBlank())null else (t+" — "+d).take(500)
   }.joinToString("\n").take(2200)
  }finally{conn.disconnect()}
 }catch(_:Exception){""}
}
private fun offline(q:String):String{val s=q.lowercase(Locale("ru","RU"));return when{ s.contains("привет")||s.contains("здравств")->"Привет 🙂 Я здесь. Чтобы общаться без интернета, скачай локальную нейросеть в разделе «Профиль».";s.contains("время")->"Сейчас "+java.text.SimpleDateFormat("HH:mm",Locale.getDefault()).format(java.util.Date())+".";s.contains("умеешь")||s.contains("помощь")->"Я могу открывать приложения, запускать таймер и будильник, создавать события календаря и сохранять заметки. Для свободного офлайн-диалога скачай локальную нейросеть в разделе «Профиль».";s.contains("спасибо")->"Пожалуйста 🙂";s.contains("как дела")->"Всё хорошо, я на связи. А у тебя как?";else->"Пока нет доступной нейросети. Открой «Профиль» и скачай локальную модель Qwen3."}}
@Composable
private fun Orb(size:Int){
 Image(painter=painterResource(R.drawable.mila_logo),contentDescription="Логотип MILA",modifier=Modifier.size(size.dp))
}
@Composable private fun CameraPage(onFrame:(Bitmap)->Unit,onMic:()->Unit){
 val context=LocalContext.current
 val owner=LocalLifecycleOwner.current
 var granted by remember{mutableStateOf(androidx.core.content.ContextCompat.checkSelfPermission(context,Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED)}
 val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){granted=it}
 val controller=remember{LifecycleCameraController(context).apply{cameraSelector=CameraSelector.DEFAULT_BACK_CAMERA;setEnabledUseCases(LifecycleCameraController.IMAGE_CAPTURE)}}
 var cameraReady by remember{mutableStateOf(false)}
 var taking by remember{mutableStateOf(false)}
 DisposableEffect(controller,granted){onDispose{cameraReady=false;try{controller.unbind()}catch(_:Exception){}}}
 LaunchedEffect(granted,cameraReady){
  if(granted&&cameraReady) while(true){
   if(!taking){taking=true;try{
    val file=java.io.File(context.cacheDir,"mila_live_frame.jpg")
    val options=ImageCapture.OutputFileOptions.Builder(file).build()
    controller.takePicture(options,context.mainExecutor,object:ImageCapture.OnImageSavedCallback{
     override fun onImageSaved(result:ImageCapture.OutputFileResults){val bitmap=android.graphics.BitmapFactory.decodeFile(file.absolutePath);android.os.Handler(android.os.Looper.getMainLooper()).post{taking=false;if(bitmap!=null)onFrame(bitmap)}}
     override fun onError(error:ImageCaptureException){android.os.Handler(android.os.Looper.getMainLooper()).post{taking=false}}
    })
   }catch(_:Exception){taking=false}}
   kotlinx.coroutines.delay(2200)
  }
 }
 Column(Modifier.fillMaxSize().padding(16.dp),horizontalAlignment=Alignment.CenterHorizontally){
  Text("MILA VISION",color=blue,fontSize=10.sp,letterSpacing=2.sp)
  Text("Покажи мне, что происходит",color=white,fontSize=22.sp,fontWeight=FontWeight.SemiBold)
  Text("Я смотрю на изображение с камеры. Задай вопрос голосом — я проанализирую текущий кадр.",color=muted,fontSize=11.sp,modifier=Modifier.padding(vertical=10.dp))
  if(granted){
   AndroidView(factory={ctx->PreviewView(ctx).apply{this.controller=controller;try{controller.bindToLifecycle(owner);cameraReady=true}catch(_:Exception){cameraReady=false}}},modifier=Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(26.dp)).border(1.dp,Color(0x6672CFFF),RoundedCornerShape(26.dp)))
   Row(Modifier.fillMaxWidth().padding(top=12.dp),horizontalArrangement=Arrangement.spacedBy(10.dp)){Button(onClick=onMic,modifier=Modifier.weight(1f)){Icon(Icons.Default.Mic,null);Spacer(Modifier.width(6.dp));Text("Говорить с MILA")};OutlinedButton(onClick={controller.cameraSelector=if(controller.cameraSelector==CameraSelector.DEFAULT_BACK_CAMERA)CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA}){Icon(Icons.Default.Cameraswitch,null)}}
  }else{Spacer(Modifier.weight(1f));Orb(90);Text("Разреши доступ к камере",color=white,modifier=Modifier.padding(12.dp));Button(onClick={permission.launch(Manifest.permission.CAMERA)}){Text("Разрешить камеру")};Spacer(Modifier.weight(1f))}
 }
}
@Composable private fun Home(onVoice:()->Unit,onWake:()->Unit,onChat:()->Unit,onCmd:(String)->Unit,onScreen:()->Unit,note:String,setNote:(String)->Unit){
  Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal=20.dp)){
   Spacer(Modifier.height(8.dp))
   Text("ТВОЙ ЛИЧНЫЙ AI",color=muted,fontSize=10.sp,letterSpacing=2.sp)
   Text("Добро пожаловать.",color=white,fontSize=27.sp,fontWeight=FontWeight.SemiBold,letterSpacing=(-0.7).sp)
   Text("Я рядом. Что будем делать?",color=muted,fontSize=13.sp,modifier=Modifier.padding(top=4.dp))
   Spacer(Modifier.height(26.dp))
   Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(30.dp)).background(Color(0xFF15131D)).border(1.dp,Color(0xFF30283E),RoundedCornerShape(30.dp)).padding(22.dp),horizontalAlignment=Alignment.CenterHorizontally){
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){Box(Modifier.size(7.dp).clip(CircleShape).background(Color(0xFF8BE0BD)));Spacer(Modifier.width(8.dp));Text("MILA ONLINE",color=Color(0xFF9BDCC1),fontSize=9.sp,letterSpacing=1.5.sp);Spacer(Modifier.weight(1f));Text("0.9.11",color=muted,fontSize=9.sp)}
    Spacer(Modifier.height(22.dp));Orb(142);Spacer(Modifier.height(16.dp))
    Text("Привет. Я Мила.",color=white,fontSize=25.sp,fontWeight=FontWeight.SemiBold,letterSpacing=(-0.5).sp)
    Text("Готова помочь с делами, вопросами и управлением телефоном.",color=muted,fontSize=12.sp,lineHeight=18.sp,textAlign=androidx.compose.ui.text.style.TextAlign.Center,modifier=Modifier.padding(top=7.dp))
    Spacer(Modifier.height(22.dp))
    Button(onClick=onVoice,modifier=Modifier.fillMaxWidth().height(56.dp),shape=RoundedCornerShape(18.dp),colors=ButtonDefaults.buttonColors(containerColor=Color(0xFFB69CFF),contentColor=Color(0xFF17121F))){Icon(Icons.Default.Mic,null);Spacer(Modifier.width(9.dp));Text("Начать разговор",fontWeight=FontWeight.SemiBold)}
    Spacer(Modifier.height(9.dp))
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(9.dp)){
     OutlinedButton(onClick=onChat,modifier=Modifier.weight(1f).height(48.dp),shape=RoundedCornerShape(15.dp),border=androidx.compose.foundation.BorderStroke(1.dp,line)){Icon(Icons.Default.Chat,null,Modifier.size(17.dp));Spacer(Modifier.width(6.dp));Text("Открыть чат")}
     OutlinedButton(onClick=onWake,modifier=Modifier.weight(1f).height(48.dp),shape=RoundedCornerShape(15.dp),border=androidx.compose.foundation.BorderStroke(1.dp,line)){Icon(Icons.Default.RecordVoiceOver,null,Modifier.size(17.dp));Spacer(Modifier.width(6.dp));Text("Активация")}
    }
   }
   Spacer(Modifier.height(28.dp));Text("БЫСТРЫЕ ДЕЙСТВИЯ",color=muted,fontSize=10.sp,letterSpacing=1.7.sp)
   Spacer(Modifier.height(12.dp))
   Row(horizontalArrangement=Arrangement.spacedBy(10.dp)){Tile("Таймер","Поставить время",Icons.Default.Timer,Modifier.weight(1f)){onCmd("Таймер на 5 минут")};Tile("Будильник","Создать сигнал",Icons.Default.Alarm,Modifier.weight(1f)){onCmd("Открой будильник")}}
   Spacer(Modifier.height(10.dp));Row(horizontalArrangement=Arrangement.spacedBy(10.dp)){Tile("Экран","Настройки доступа",Icons.Default.ScreenshotMonitor,Modifier.weight(1f),onScreen);Tile("YouTube","Запустить приложение",Icons.Default.PlayCircle,Modifier.weight(1f)){onCmd("Открой YouTube")}}
   Spacer(Modifier.height(26.dp));Text("БЫСТРАЯ ЗАМЕТКА",color=muted,fontSize=10.sp,letterSpacing=1.7.sp);Spacer(Modifier.height(10.dp))
   Glass{BasicTextField(value=note,onValueChange=setNote,modifier=Modifier.fillMaxWidth().heightIn(min=58.dp),textStyle=MaterialTheme.typography.bodyMedium.copy(color=white,fontSize=13.sp),decorationBox={inner->Box{if(note.isEmpty())Text("Запиши мысль, чтобы не забыть…",color=muted,fontSize=12.sp);inner()}});Text("Хранится только на этом устройстве",color=muted,fontSize=9.sp,modifier=Modifier.padding(top=9.dp))}
   Spacer(Modifier.height(22.dp))
  }
}@Composable private fun Tile(title:String,sub:String,icon:androidx.compose.ui.graphics.vector.ImageVector,mod:Modifier=Modifier,onClick:()->Unit){Column(mod.clip(RoundedCornerShape(20.dp)).background(panel).border(1.dp,line,RoundedCornerShape(20.dp)).clickable(onClick=onClick).padding(15.dp)){Icon(icon,null,tint=violet,modifier=Modifier.size(21.dp));Spacer(Modifier.height(13.dp));Text(title,color=white,fontSize=14.sp,fontWeight=FontWeight.SemiBold);Text(sub,color=muted,fontSize=10.sp)}}@Composable private fun Chat(messages:List<Msg>,draft:String,setDraft:(String)->Unit,busy:Boolean,voiceActive:Boolean,send:()->Unit,mic:()->Unit){
 Column(Modifier.fillMaxSize().padding(horizontal=16.dp)){Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(panel).border(1.dp,line,RoundedCornerShape(18.dp)).padding(12.dp),verticalAlignment=Alignment.CenterVertically){Orb(40);Spacer(Modifier.width(10.dp));Column{Text(if(busy)"Думаю…" else "Мила на связи",color=white,fontSize=14.sp,fontWeight=FontWeight.SemiBold);Text("Голосовой и текстовый режим",color=muted,fontSize=10.sp)}}
 LazyColumn(Modifier.weight(1f).padding(top=12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){items(messages){m->Row(Modifier.fillMaxWidth(),horizontalArrangement=if(m.user)Arrangement.End else Arrangement.Start){Column(Modifier.widthIn(max=310.dp).clip(RoundedCornerShape(18.dp)).background(if(m.user)Color(0xFF292333) else panel).border(1.dp,line,RoundedCornerShape(18.dp)).padding(13.dp)){Text(if(m.user)"ТЫ" else "MILA",color=if(m.user)blue else violet,fontSize=8.sp);Text(m.text,color=white,fontSize=13.sp,lineHeight=19.sp)}}};if(busy)item{Text("MILA печатает…",color=blue,fontSize=11.sp)}}
 if(voiceActive)Text("ГОЛОСОВОЙ ДИАЛОГ АКТИВЕН · нажми Stop, чтобы закончить",color=blue,fontSize=9.sp,modifier=Modifier.padding(vertical=5.dp));Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(panel).border(1.dp,line,RoundedCornerShape(22.dp)).padding(start=12.dp,end=4.dp),verticalAlignment=Alignment.CenterVertically){BasicTextField(draft,setDraft,Modifier.weight(1f).padding(vertical=12.dp),textStyle=MaterialTheme.typography.bodyMedium.copy(color=white),decorationBox={inner->Box{if(draft.isEmpty())Text("Напиши сообщение…",color=muted);inner()}});IconButton(onClick=mic){Icon(if(voiceActive)Icons.Default.Stop else Icons.Default.Mic,null,tint=if(voiceActive)Color(0xFFFF7B88)else blue)};IconButton(onClick=send){Icon(Icons.Default.Send,null,tint=violet)}}
 }
}
@Composable private fun Commands(onCmd:(String)->Unit,onAlarm:()->Unit,onReminder:()->Unit){
 Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp)){Text("КОМАНДНЫЙ ЦЕНТР",color=white,fontSize=22.sp,fontWeight=FontWeight.SemiBold);Text("Команды выполняются средствами Android.",color=muted,fontSize=11.sp,modifier=Modifier.padding(vertical=10.dp))
 Glass{Text("ЗАПУСК ПРИЛОЖЕНИЙ",color=blue,fontSize=10.sp);listOf("Открой YouTube","Открой Telegram","Открой WhatsApp","Открой Chrome","Открой Spotify","Открой настройки").forEach{Row(Modifier.fillMaxWidth().clickable{onCmd(it)}.padding(vertical=11.dp)){Text(it,color=white,modifier=Modifier.weight(1f));Icon(Icons.Default.ChevronRight,null,tint=muted)}}}
 Spacer(Modifier.height(12.dp));Glass{Text("ТАЙМЕРЫ И НАПОМИНАНИЯ",color=blue,fontSize=10.sp);Row(Modifier.fillMaxWidth().clickable(onClick=onAlarm).padding(vertical=12.dp)){Text("Установить будильник",color=white)};Row(Modifier.fillMaxWidth().clickable(onClick=onReminder).padding(vertical=12.dp)){Text("Создать событие в календаре",color=white)};Row(Modifier.fillMaxWidth().clickable{onCmd("Таймер на 5 минут")}.padding(vertical=12.dp)){Text("Таймер на 5 минут",color=white)}}
  Spacer(Modifier.height(12.dp));Glass{Text("ПРИМЕРЫ",color=blue,fontSize=10.sp);Text("«Открой Telegram»\n«Таймер на 15 минут»\n«Будильник на 07:30»\n«Напомни купить продукты»",color=muted,fontSize=12.sp,lineHeight=22.sp,modifier=Modifier.padding(top=8.dp))}
 }
}
@Composable private fun Settings(voice:Boolean,setVoice:(Boolean)->Unit,voiceStyle:String,setVoiceStyle:(String)->Unit,openTtsSettings:()->Unit,clear:()->Unit,localModelReady:Boolean,localAiReady:Boolean,localAiBusy:Boolean,localAiProgress:Int,localAiStatus:String,downloadLocalModel:()->Unit,loadLocalModel:()->Unit){
 Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp)){Text("ПЕРСОНАЛИЗАЦИЯ",color=white,fontSize=22.sp,fontWeight=FontWeight.SemiBold)
 Glass{Row(verticalAlignment=Alignment.CenterVertically){Column(Modifier.weight(1f)){Text("Озвучивать ответы",color=white);Text("Голос русского движка Android. Тембр зависит от установленных голосов.",color=muted,fontSize=10.sp)};Switch(voice,setVoice)}}
 Spacer(Modifier.height(12.dp));Glass{Text("НЕЙРОСЕТЕВОЙ РУССКИЙ ГОЛОС",color=blue,fontSize=10.sp);Text("Чтобы MILA говорила естественнее, установи RuVoice TTS и выбери в нём голос Ксения. После установки открой системные настройки синтеза речи и назначь RuVoice движком по умолчанию. Затем полностью перезапусти MILA. Это самостоятельный голос, не копия актрисы MiSide.",color=muted,fontSize=11.sp,lineHeight=16.sp,modifier=Modifier.padding(vertical=8.dp));Button(onClick=openTtsSettings,modifier=Modifier.fillMaxWidth()){Text("Настроить движок и голос Android")};Text("Профиль манеры речи",color=blue,fontSize=10.sp,modifier=Modifier.padding(top=10.dp));val styles=listOf("auto" to "Автоматически","mita_soft" to "Мягкая","cheerful" to "Весёлая","calm" to "Спокойная","serious" to "Серьёзная");styles.forEach{(id,title)->Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable{setVoiceStyle(id)}.padding(vertical=9.dp,horizontal=8.dp),verticalAlignment=Alignment.CenterVertically){Text(title,color=if(voiceStyle==id)blue else white,modifier=Modifier.weight(1f));if(voiceStyle==id)Icon(Icons.Default.Check,null,tint=blue)}}};Spacer(Modifier.height(12.dp));Glass{Text("ЛОКАЛЬНАЯ НЕЙРОСЕТЬ · ОФЛАЙН",color=blue,fontSize=10.sp);Text("Qwen3 1.7B · около 977 МБ. Более крупная модель лучше справляется с контекстом и сложными запросами. Нужен запас свободной памяти; первый запуск скачивает файл один раз.",color=muted,fontSize=11.sp,lineHeight=16.sp,modifier=Modifier.padding(vertical=8.dp));Text(localAiStatus,color=if(localAiReady)Color(0xFF91E5B5)else muted,fontSize=11.sp);if(localAiBusy)Text("Загрузка модели: $localAiProgress% · 977 МБ. При повторной попытке продолжится с места остановки.",color=blue,fontSize=10.sp,modifier=Modifier.padding(top=6.dp));Button(onClick=downloadLocalModel,enabled=!localAiBusy&&!localModelReady,modifier=Modifier.fillMaxWidth().padding(top=8.dp)){Text(if(localModelReady)"Модель скачана" else "Скачать модель · 977 МБ")};if(localModelReady&&!localAiReady)OutlinedButton(onClick=loadLocalModel,enabled=!localAiBusy,modifier=Modifier.fillMaxWidth()){Text("Загрузить нейросеть")};Text("Локальная Qwen3 обрабатывает текст. Для анализа камеры и экрана понадобится отдельная модель компьютерного зрения.",color=muted,fontSize=9.sp,lineHeight=14.sp,modifier=Modifier.padding(top=8.dp))};Spacer(Modifier.height(12.dp));Glass{Text("ИНТЕРНЕТ И ПАМЯТЬ",color=blue,fontSize=10.sp);Text("Когда сеть доступна, MILA получает справочные результаты веб-поиска и передаёт их локальной Qwen3. Без интернета использует локальную модель и сохранённую историю разговоров.",color=muted,fontSize=11.sp,lineHeight=16.sp,modifier=Modifier.padding(vertical=8.dp))}
 Spacer(Modifier.height(12.dp));Glass{Text("ПАМЯТЬ",color=blue,fontSize=10.sp);Text("История чата и заметка хранятся на телефоне.",color=muted,fontSize=11.sp,modifier=Modifier.padding(vertical=8.dp));OutlinedButton(onClick=clear,modifier=Modifier.fillMaxWidth()){Text("Очистить историю")}}
 Text("MILA ANDROID · 0.9.11",color=muted,fontSize=9.sp,modifier=Modifier.padding(12.dp))
 }
}
private fun saveSecret(c:Context,name:String,value:String):Boolean{ return try{val prefs=pref(c);if(value.isBlank()){prefs.edit().remove(name).apply();true}else{val ks=java.security.KeyStore.getInstance("AndroidKeyStore").apply{load(null)};val alias="mila_"+name;var key=ks.getKey(alias,null) as? javax.crypto.SecretKey;if(key==null){val gen=javax.crypto.KeyGenerator.getInstance(android.security.keystore.KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");gen.init(android.security.keystore.KeyGenParameterSpec.Builder(alias,android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or android.security.keystore.KeyProperties.PURPOSE_DECRYPT).setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE).setRandomizedEncryptionRequired(true).build());key=gen.generateKey()};val cipher=javax.crypto.Cipher.getInstance("AES/GCM/NoPadding");cipher.init(javax.crypto.Cipher.ENCRYPT_MODE,key);val encrypted=cipher.doFinal(value.toByteArray(Charsets.UTF_8));val packed=cipher.iv+encrypted;prefs.edit().putString(name,android.util.Base64.encodeToString(packed,android.util.Base64.NO_WRAP)).apply();true}}catch(_:Exception){false}}
private fun loadSecret(c:Context,name:String):String{return try{val packed=android.util.Base64.decode(pref(c).getString(name,"")?:return "",android.util.Base64.NO_WRAP);if(packed.size<=12)return "";val ks=java.security.KeyStore.getInstance("AndroidKeyStore").apply{load(null)};val key=ks.getKey("mila_"+name,null) as? javax.crypto.SecretKey?:return "";val cipher=javax.crypto.Cipher.getInstance("AES/GCM/NoPadding");cipher.init(javax.crypto.Cipher.DECRYPT_MODE,key,javax.crypto.spec.GCMParameterSpec(128,packed.copyOfRange(0,12)));String(cipher.doFinal(packed.copyOfRange(12,packed.size)),Charsets.UTF_8)}catch(_:Exception){""}}
@Composable private fun SecretField(value:String,change:(String)->Unit,hint:String){BasicTextField(value,change,singleLine=true,modifier=Modifier.fillMaxWidth().padding(top=5.dp).background(bg,RoundedCornerShape(12.dp)).border(1.dp,line,RoundedCornerShape(12.dp)).padding(12.dp),textStyle=MaterialTheme.typography.bodyMedium.copy(color=white,fontSize=12.sp),visualTransformation=androidx.compose.ui.text.input.PasswordVisualTransformation(),decorationBox={inner->Box{if(value.isEmpty())Text(hint,color=muted);inner()}})}
@Composable private fun Field(value:String,change:(String)->Unit,hint:String){BasicTextField(value,change,singleLine=true,modifier=Modifier.fillMaxWidth().padding(top=5.dp).background(bg,RoundedCornerShape(12.dp)).border(1.dp,line,RoundedCornerShape(12.dp)).padding(12.dp),textStyle=MaterialTheme.typography.bodyMedium.copy(color=white,fontSize=12.sp),decorationBox={inner->Box{if(value.isEmpty())Text(hint,color=muted);inner()}})}
@Composable private fun Glass(content:@Composable ColumnScope.()->Unit){Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(panel).border(1.dp,line,RoundedCornerShape(20.dp)).padding(16.dp),content=content)}@Composable private fun Nav(label:String,icon:androidx.compose.ui.graphics.vector.ImageVector,selected:Boolean,click:()->Unit){Column(Modifier.clip(RoundedCornerShape(14.dp)).clickable(onClick=click).background(if(selected)Color(0xFF292333)else Color.Transparent).padding(horizontal=9.dp,vertical=7.dp),horizontalAlignment=Alignment.CenterHorizontally){Icon(icon,null,tint=if(selected)violet else muted,modifier=Modifier.size(20.dp));Text(label,color=if(selected)white else muted,fontSize=9.sp,fontWeight=if(selected)FontWeight.SemiBold else FontWeight.Normal)}}