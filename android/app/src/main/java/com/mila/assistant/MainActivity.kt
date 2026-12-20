package com.mila.assistant

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.ScreenshotMonitor
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = android.graphics.Color.rgb(7, 10, 18)
        window.navigationBarColor = android.graphics.Color.rgb(7, 10, 18)
        setContent { MilaTheme { MilaApp() } }
    }
}

private val Background = Color(0xFF070A12)
private val Glass = Color(0xCC111827)
private val GlassLight = Color(0xFF182235)
private val Accent = Color(0xFF8C7BFF)
private val Cyan = Color(0xFF67DDF2)
private val Foreground = Color(0xFFF1F2FA)
private val Secondary = Color(0xFF929BB0)
private val Stroke = Color(0xFF29344A)

private fun milaPrefs(context: Context) =
    context.getSharedPreferences("mila_preferences", Context.MODE_PRIVATE)

@Composable
private fun MilaTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Accent, secondary = Cyan, background = Background,
            surface = GlassLight, onPrimary = Color.White, onBackground = Foreground,
            onSurface = Foreground
        ),
        content = content
    )
}

private data class ChatMessage(val text: String, val fromUser: Boolean)

private enum class MilaPage(val title: String) {
    CHAT("Чат"), SCREEN("Экран"), TOOLS("Инструменты"), SETTINGS("Настройки")
}

@Composable
private fun MilaApp() {
    val context = LocalContext.current
    val prefs = remember { milaPrefs(context) }
    var page by remember { mutableStateOf(MilaPage.CHAT) }
    var draft by remember { mutableStateOf("") }
    var endpoint by remember { mutableStateOf(prefs.getString("ollama_url", "http://192.168.1.100:11434") ?: "") }
    var model by remember { mutableStateOf(prefs.getString("ollama_model", "qwen2.5:3b") ?: "qwen2.5:3b") }
    var voiceEnabled by remember { mutableStateOf(prefs.getBoolean("voice_enabled", true)) }
    var busy by remember { mutableStateOf(false) }
    var listening by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf(prefs.getString("quick_note", "") ?: "") }
    var timerSeconds by remember { mutableIntStateOf(0) }
    var timerRunning by remember { mutableStateOf(false) }
    var timerFinished by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val messages = remember {
        val restored = mutableListOf<ChatMessage>()
        try {
            val array = JSONArray(prefs.getString("chat_history", "[]"))
            for (i in 0 until array.length()) {
                val item = array.getJSONObject(i)
                restored.add(ChatMessage(item.optString("text"), item.optBoolean("user")))
            }
        } catch (_: Exception) { }
        mutableStateListOf<ChatMessage>().also { list ->
            if (restored.isEmpty()) list.add(ChatMessage("Привет. Я MILA. Могу отвечать через подключённое ИИ-ядро, принимать голосовые команды и помогать с задачами.", false))
            else list.addAll(restored)
        }
    }

    var ttsReady by remember { mutableStateOf(false) }
    val tts = remember {
        TextToSpeech(context) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
        }
    }
    DisposableEffect(tts) {
        onDispose { tts.stop(); tts.shutdown() }
    }
    LaunchedEffect(ttsReady) {
        if (ttsReady) {
            tts.language = Locale("ru", "RU")
            val female = tts.voices?.firstOrNull {
                it.locale.language == "ru" && (it.name.contains("female", true) || it.name.contains("woman", true))
            }
            if (female != null) tts.voice = female
        }
    }

    val speechLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        listening = false
        if (result.resultCode == Activity.RESULT_OK) {
            draft = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull().orEmpty()
        }
    }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startRussianSpeech(speechLauncher) else Toast.makeText(context, "Нужен доступ к микрофону", Toast.LENGTH_SHORT).show()
    }
    val screenPermission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val message = if (result.resultCode == Activity.RESULT_OK) {
            "Разрешение на захват экрана получено. Следующий этап — подключение распознавания изображения."
        } else "Захват экрана отменён."
        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
    }

    LaunchedEffect(messages.size) {
        val array = JSONArray()
        messages.takeLast(80).forEach { array.put(JSONObject().put("text", it.text).put("user", it.fromUser)) }
        prefs.edit().putString("chat_history", array.toString()).apply()
    }
    LaunchedEffect(timerRunning) {
        while (timerRunning && timerSeconds > 0) {
            delay(1000)
            timerSeconds -= 1
        }
        if (timerRunning && timerSeconds == 0) {
            timerRunning = false
            timerFinished = true
            if (voiceEnabled && ttsReady) tts.speak("Время вышло", TextToSpeech.QUEUE_FLUSH, null, "mila_timer")
        }
    }

    fun speak(text: String) {
        if (voiceEnabled && ttsReady) tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "mila_reply")
    }

    fun sendMessage() {
        val prompt = draft.trim()
        if (prompt.isEmpty() || busy) return
        messages.add(ChatMessage(prompt, true))
        draft = ""
        busy = true
        scope.launch {
            val reply = try {
                withContext(Dispatchers.IO) { askOllama(endpoint, model, messages.takeLast(18)) }
            } catch (e: Exception) {
                "Не удалось связаться с ИИ-ядром. Проверь адрес Ollama на компьютере, подключение к одной Wi-Fi сети и доступ через брандмауэр.\n\nПодробности: ${e.message ?: "ошибка соединения"}"
            }
            messages.add(ChatMessage(reply, false))
            speak(reply)
            busy = false
        }
    }

    Surface(Modifier.fillMaxSize(), color = Background) {
        Box(Modifier.fillMaxSize().background(
            Brush.linearGradient(listOf(Color(0xFF17162D), Background, Color(0xFF0A1B2A)))
        )) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                MilaTopBar(page)
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    when (page) {
                        MilaPage.CHAT -> ChatPage(
                            messages, draft, { draft = it }, busy, listening,
                            onSend = { sendMessage() },
                            onMic = {
                                listening = true
                                micPermission.launch(Manifest.permission.RECORD_AUDIO)
                            },
                            onPrompt = { draft = it }
                        )
                        MilaPage.SCREEN -> ScreenPage {
                            val manager = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                            screenPermission.launch(manager.createScreenCaptureIntent())
                        }
                        MilaPage.TOOLS -> ToolsPage(
                            note, { note = it; prefs.edit().putString("quick_note", it).apply() },
                            timerSeconds, timerRunning, timerFinished,
                            onTimer = { seconds -> timerSeconds = seconds; timerFinished = false; timerRunning = true },
                            onStopTimer = { timerRunning = false; timerSeconds = 0 },
                            onDismissTimer = { timerFinished = false },
                            onOpenSettings = {
                                context.startActivity(Intent(android.provider.Settings.ACTION_SETTINGS))
                            }
                        )
                        MilaPage.SETTINGS -> SettingsPage(
                            endpoint, { endpoint = it }, model, { model = it }, voiceEnabled,
                            { voiceEnabled = it; prefs.edit().putBoolean("voice_enabled", it).apply() },
                            onSave = {
                                prefs.edit().putString("ollama_url", endpoint.trim().trimEnd('/'))
                                    .putString("ollama_model", model.trim()).apply()
                                Toast.makeText(context, "Настройки сохранены", Toast.LENGTH_SHORT).show()
                            },
                            onClearHistory = {
                                messages.clear()
                                messages.add(ChatMessage("История очищена. Я снова готова к работе.", false))
                            }
                        )
                    }
                }
                BottomNavigation(page) { page = it }
            }
        }
    }
}

private fun startRussianSpeech(launcher: androidx.activity.result.ActivityResultLauncher<Intent>) {
    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
        putExtra(RecognizerIntent.EXTRA_PROMPT, "Говори, MILA слушает")
    }
    try { launcher.launch(intent) } catch (_: Exception) { }
}

private fun askOllama(baseUrl: String, model: String, history: List<ChatMessage>): String {
    val cleanUrl = baseUrl.trim().trimEnd('/')
    require(cleanUrl.startsWith("http://") || cleanUrl.startsWith("https://")) { "Укажи полный адрес, начиная с http://" }
    require(model.isNotBlank()) { "Не указана модель Ollama" }
    val conversation = JSONArray()
    conversation.put(JSONObject().put("role", "system").put(
        "content", "Ты MILA, русскоязычный персональный ИИ-ассистент. Отвечай естественно, ясно и по делу. Если не знаешь — честно скажи."
    ))
    history.forEach { message ->
        conversation.put(JSONObject()
            .put("role", if (message.fromUser) "user" else "assistant")
            .put("content", message.text))
    }
    val payload = JSONObject().put("model", model).put("messages", conversation).put("stream", false)
    val connection = (URL("$cleanUrl/api/chat").openConnection() as HttpURLConnection).apply {
        requestMethod = "POST"
        connectTimeout = 7000
        readTimeout = 120000
        doOutput = true
        setRequestProperty("Content-Type", "application/json")
    }
    try {
        connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
        val code = connection.responseCode
        val stream = if (code in 200..299) connection.inputStream else connection.errorStream
        val body = stream.bufferedReader().use { it.readText() }
        if (code !in 200..299) throw IllegalStateException("Ollama вернула HTTP $code: $body")
        return JSONObject(body).optJSONObject("message")?.optString("content")
            ?.takeIf { it.isNotBlank() } ?: "Модель вернула пустой ответ."
    } finally {
        connection.disconnect()
    }
}

@Composable
private fun MilaTopBar(page: MilaPage) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        MilaOrb(38)
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Text("MILA", color = Foreground, fontSize = 19.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp)
            Text("PERSONAL INTELLIGENCE  /  ${page.title.uppercase()}", color = Secondary, fontSize = 8.sp, letterSpacing = 1.1.sp)
        }
        Row(
            Modifier.clip(CircleShape).background(Color(0xFF172338)).border(1.dp, Stroke, CircleShape)
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.size(6.dp).background(Color(0xFF67E6B1), CircleShape))
            Spacer(Modifier.width(6.dp))
            Text("READY", color = Color(0xFF9BEAC9), fontSize = 9.sp, letterSpacing = 1.sp)
        }
    }
}

@Composable
private fun MilaOrb(size: Int) {
    val transition = rememberInfiniteTransition(label = "orb")
    val pulse by transition.animateFloat(
        0.92f, 1.08f,
        infiniteRepeatable(tween(2100, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "pulse"
    )
    Box(Modifier.size(size.dp).scale(pulse), contentAlignment = Alignment.Center) {
        Box(Modifier.fillMaxSize().alpha(0.13f).background(Accent, CircleShape))
        Box(Modifier.fillMaxSize(0.76f).border(1.dp, Color(0xFF9C91FF), CircleShape)
            .background(Brush.radialGradient(listOf(Color(0xFF6CE3F4), Color(0xFF6555C7), Color(0xFF161A36))), CircleShape),
            contentAlignment = Alignment.Center) {
            Box(Modifier.size((size * 0.24f).dp).background(Color(0xFFE7FDFF), CircleShape))
        }
    }
}

@Composable
private fun ChatPage(
    messages: List<ChatMessage>, draft: String, onDraft: (String) -> Unit,
    busy: Boolean, listening: Boolean, onSend: () -> Unit, onMic: () -> Unit,
    onPrompt: (String) -> Unit
) {
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp))
                .background(Brush.horizontalGradient(listOf(Color(0xFF29254B), Color(0xFF142B3A))))
                .border(1.dp, Color(0xFF4A4775), RoundedCornerShape(22.dp)).padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            MilaOrb(72)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(if (busy) "Обрабатываю запрос" else if (listening) "Слушаю тебя" else "Я рядом", color = Foreground, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                Text(if (busy) "Подключаюсь к модели…" else "Голос • текст • локальный ИИ", color = Secondary, fontSize = 11.sp)
            }
            Icon(Icons.Default.GraphicEq, contentDescription = null, tint = Cyan, modifier = Modifier.size(22.dp))
        }
        Row(Modifier.fillMaxWidth().padding(top = 19.dp, bottom = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("ДИАЛОГ", color = Secondary, fontSize = 10.sp, letterSpacing = 1.8.sp, modifier = Modifier.weight(1f))
            Text("${messages.size} сообщений", color = Secondary, fontSize = 10.sp)
        }
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(bottom = 14.dp)
        ) {
            items(messages) { MessageCard(it) }
            if (busy) item { Text("MILA печатает…", color = Cyan, fontSize = 11.sp, modifier = Modifier.padding(8.dp)) }
        }
        Text("БЫСТРЫЙ ДОСТУП", color = Secondary, fontSize = 9.sp, letterSpacing = 1.5.sp)
        Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            QuickChip("Объясни тему") { onPrompt("Объясни мне простыми словами: ") }
            QuickChip("Идеи") { onPrompt("Предложи несколько идей для ") }
            QuickChip("План") { onPrompt("Помоги составить план: ") }
        }
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(GlassLight)
                .border(1.dp, Stroke, RoundedCornerShape(22.dp)).padding(start = 15.dp, end = 7.dp, top = 7.dp, bottom = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BasicTextField(
                value = draft, onValueChange = onDraft, modifier = Modifier.weight(1f).padding(vertical = 11.dp),
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = Foreground, fontSize = 14.sp),
                decorationBox = { inner ->
                    Box {
                        if (draft.isEmpty()) Text("Спроси что-нибудь…", color = Secondary, fontSize = 13.sp)
                        inner()
                    }
                }
            )
            IconButton(onClick = onMic) { Icon(Icons.Default.Mic, contentDescription = "Голосовой ввод", tint = if (listening) Cyan else Secondary) }
            IconButton(onClick = onSend, enabled = !busy, modifier = Modifier.size(42.dp).clip(CircleShape).background(Accent)) {
                Icon(Icons.Default.Send, contentDescription = "Отправить", tint = Color.White, modifier = Modifier.size(18.dp))
            }
        }
        Spacer(Modifier.height(9.dp))
    }
}

@Composable
private fun MessageCard(message: ChatMessage) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (message.fromUser) Arrangement.End else Arrangement.Start) {
        Column(
            Modifier.widthIn(max = 310.dp).clip(RoundedCornerShape(18.dp))
                .background(if (message.fromUser) Color(0xFF282448) else Glass)
                .border(1.dp, if (message.fromUser) Color(0xFF514A82) else Stroke, RoundedCornerShape(18.dp))
                .padding(horizontal = 14.dp, vertical = 11.dp)
        ) {
            Text(if (message.fromUser) "ТЫ" else "MILA", color = if (message.fromUser) Cyan else Accent, fontSize = 8.sp, letterSpacing = 1.5.sp)
            Spacer(Modifier.height(5.dp))
            Text(message.text, color = Foreground, fontSize = 13.sp, lineHeight = 19.sp)
        }
    }
}

@Composable
private fun QuickChip(text: String, onClick: () -> Unit) {
    Text(
        text, color = Secondary, fontSize = 10.sp,
        modifier = Modifier.clip(CircleShape).background(Glass)
            .border(1.dp, Stroke, CircleShape).clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 8.dp)
    )
}

@Composable
private fun ScreenPage(onCapture: () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.height(20.dp))
        Box(
            Modifier.size(156.dp).clip(CircleShape)
                .background(Brush.radialGradient(listOf(Color(0xFF51468B), Color(0xFF1C2944), Background)))
                .border(1.dp, Color(0xFF6C66A5), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Default.ScreenshotMonitor, contentDescription = null, tint = Color(0xFFD8D3FF), modifier = Modifier.size(62.dp))
        }
        Spacer(Modifier.height(24.dp))
        Text("РЕЖИМ ЭКРАНА", color = Foreground, fontSize = 20.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
        Spacer(Modifier.height(9.dp))
        Text(
            "Выделяй область экрана, чтобы MILA могла помочь разобрать текст, задачу, изображение или ошибку.",
            color = Secondary, fontSize = 13.sp, lineHeight = 20.sp
        )
        Spacer(Modifier.height(22.dp))
        GlassPanel {
            Text("Как это будет работать", color = Foreground, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Spacer(Modifier.height(12.dp))
            FeatureLine("01", "Разреши захват экрана средствами Android")
            FeatureLine("02", "Выбери нужную область или изображение")
            FeatureLine("03", "Отправь фрагмент в чат для анализа")
        }
        Spacer(Modifier.height(16.dp))
        Button(onClick = onCapture, modifier = Modifier.fillMaxWidth().height(52.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Accent), shape = RoundedCornerShape(16.dp)) {
            Icon(Icons.Default.ScreenshotMonitor, contentDescription = null)
            Spacer(Modifier.width(9.dp))
            Text("Разрешить захват экрана")
        }
        Text("Система всегда спросит разрешение. Захват не запускается скрытно.", color = Secondary, fontSize = 10.sp, modifier = Modifier.padding(top = 10.dp))
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
private fun FeatureLine(number: String, label: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(number, color = Cyan, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.width(12.dp))
        Text(label, color = Secondary, fontSize = 12.sp)
    }
}

@Composable
private fun ToolsPage(
    note: String, onNote: (String) -> Unit, timerSeconds: Int, timerRunning: Boolean, timerFinished: Boolean,
    onTimer: (Int) -> Unit, onStopTimer: () -> Unit, onDismissTimer: () -> Unit, onOpenSettings: () -> Unit
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(17.dp)) {
        Text("ИНСТРУМЕНТЫ", color = Foreground, fontSize = 19.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.3.sp)
        Text("Небольшие помощники на каждый день", color = Secondary, fontSize = 12.sp, modifier = Modifier.padding(top = 5.dp, bottom = 17.dp))
        GlassPanel {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("ТАЙМЕР", color = Foreground, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text(if (timerRunning) "РАБОТАЕТ" else "ГОТОВ", color = if (timerRunning) Cyan else Secondary, fontSize = 9.sp)
            }
            Spacer(Modifier.height(12.dp))
            Text("%02d:%02d".format(timerSeconds / 60, timerSeconds % 60), color = Foreground, fontSize = 42.sp, fontWeight = FontWeight.Light)
            if (timerFinished) {
                Text("Время вышло", color = Cyan, fontSize = 12.sp)
                Text("Закрыть", color = Accent, modifier = Modifier.clickable { onDismissTimer() }.padding(top = 8.dp))
            } else if (timerRunning) {
                Text("Таймер запущен", color = Secondary, fontSize = 11.sp)
                Text("Остановить", color = Color(0xFFFF9B9B), modifier = Modifier.clickable { onStopTimer() }.padding(top = 8.dp))
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(60, 300, 600).forEach { seconds ->
                        QuickChip(if (seconds < 60) "$seconds сек" else "${seconds / 60} мин") { onTimer(seconds) }
                    }
                }
            }
        }
        Spacer(Modifier.height(13.dp))
        GlassPanel {
            Text("БЫСТРАЯ ЗАМЕТКА", color = Foreground, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(10.dp))
            BasicTextField(
                value = note, onValueChange = onNote, modifier = Modifier.fillMaxWidth().heightIn(min = 90.dp),
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = Foreground, fontSize = 13.sp, lineHeight = 19.sp),
                decorationBox = { inner ->
                    Box {
                        if (note.isEmpty()) Text("Запиши мысль, чтобы не забыть…", color = Secondary, fontSize = 12.sp)
                        inner()
                    }
                }
            )
            Text("Сохраняется автоматически на устройстве", color = Secondary, fontSize = 9.sp, modifier = Modifier.padding(top = 10.dp))
        }
        Spacer(Modifier.height(13.dp))
        GlassPanel {
            Text("СИСТЕМА", color = Foreground, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth().clickable { onOpenSettings() }, verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Settings, contentDescription = null, tint = Cyan)
                Spacer(Modifier.width(10.dp))
                Text("Открыть настройки Android", color = Secondary, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun SettingsPage(
    endpoint: String, onEndpoint: (String) -> Unit, model: String, onModel: (String) -> Unit,
    voiceEnabled: Boolean, onVoice: (Boolean) -> Unit, onSave: () -> Unit, onClearHistory: () -> Unit
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(17.dp)) {
        Text("НАСТРОЙКИ MILA", color = Foreground, fontSize = 19.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
        Text("Подключение ИИ и поведение помощника", color = Secondary, fontSize = 12.sp, modifier = Modifier.padding(top = 5.dp, bottom = 17.dp))
        GlassPanel {
            Text("ЛОКАЛЬНОЕ ИИ-ЯДРО · OLLAMA", color = Foreground, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text("Адрес компьютера в той же Wi-Fi сети", color = Secondary, fontSize = 10.sp, modifier = Modifier.padding(top = 9.dp, bottom = 6.dp))
            SettingsField(endpoint, onEndpoint, "http://192.168.1.100:11434")
            Text("Название установленной модели", color = Secondary, fontSize = 10.sp, modifier = Modifier.padding(top = 12.dp, bottom = 6.dp))
            SettingsField(model, onModel, "qwen2.5:3b")
            Text("На компьютере Ollama должна принимать соединения из локальной сети. Не открывай порт 11434 в интернет.", color = Secondary, fontSize = 10.sp, lineHeight = 15.sp, modifier = Modifier.padding(top = 10.dp))
            Button(onClick = onSave, modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Accent), shape = RoundedCornerShape(13.dp)) {
                Text("Сохранить подключение")
            }
        }
        Spacer(Modifier.height(13.dp))
        GlassPanel {
            Text("ГОЛОС", color = Foreground, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Озвучивать ответы", color = Foreground, fontSize = 12.sp)
                    Text("Используется голосовой движок телефона; женский голос зависит от установленных голосов.", color = Secondary, fontSize = 10.sp, lineHeight = 15.sp)
                }
                Switch(checked = voiceEnabled, onCheckedChange = onVoice)
            }
        }
        Spacer(Modifier.height(13.dp))
        GlassPanel {
            Text("ДАННЫЕ", color = Foreground, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text("История диалога хранится локально на телефоне.", color = Secondary, fontSize = 10.sp, modifier = Modifier.padding(top = 7.dp, bottom = 10.dp))
            OutlinedButton(onClick = onClearHistory, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(13.dp)) {
                Icon(Icons.Default.Close, contentDescription = null)
                Spacer(Modifier.width(7.dp))
                Text("Очистить историю")
            }
        }
    }
}

@Composable
private fun SettingsField(value: String, onValue: (String) -> Unit, placeholder: String) {
    BasicTextField(
        value = value, onValueChange = onValue, singleLine = true,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .background(Color(0xFF0B1220)).border(1.dp, Stroke, RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 13.dp),
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = Foreground, fontSize = 12.sp),
        decorationBox = { inner ->
            Box {
                if (value.isEmpty()) Text(placeholder, color = Secondary, fontSize = 12.sp)
                inner()
            }
        }
    )
}

@Composable
private fun GlassPanel(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
            .background(Glass).border(1.dp, Stroke, RoundedCornerShape(20.dp))
            .padding(16.dp),
        content = content
    )
}

@Composable
private fun BottomNavigation(current: MilaPage, onSelect: (MilaPage) -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(Color(0xF20C111D))
            .border(width = 1.dp, color = Color(0xFF202A3D))
            .padding(horizontal = 8.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.SpaceEvenly
    ) {
        NavItem("Чат", Icons.Default.ChatBubbleOutline, current == MilaPage.CHAT) { onSelect(MilaPage.CHAT) }
        NavItem("Экран", Icons.Default.ScreenshotMonitor, current == MilaPage.SCREEN) { onSelect(MilaPage.SCREEN) }
        NavItem("Инструменты", Icons.Default.Tune, current == MilaPage.TOOLS) { onSelect(MilaPage.TOOLS) }
        NavItem("Настройки", Icons.Default.Settings, current == MilaPage.SETTINGS) { onSelect(MilaPage.SETTINGS) }
    }
}

@Composable
private fun NavItem(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, selected: Boolean, onClick: () -> Unit) {
    Column(
        Modifier.clip(RoundedCornerShape(13.dp)).clickable(onClick = onClick)
            .background(if (selected) Color(0xFF292448) else Color.Transparent)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(icon, contentDescription = label, tint = if (selected) Cyan else Secondary, modifier = Modifier.size(19.dp))
        Spacer(Modifier.height(3.dp))
        Text(label, color = if (selected) Foreground else Secondary, fontSize = 9.sp)
    }
}
