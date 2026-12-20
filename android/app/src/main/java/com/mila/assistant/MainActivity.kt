package com.mila.assistant

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MoreVert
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
import androidx.core.content.ContextCompat

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = android.graphics.Color.rgb(5, 9, 17)
        window.navigationBarColor = android.graphics.Color.rgb(5, 9, 17)
        setContent { MilaTheme { MilaChatScreen() } }
    }
}

private val Night = Color(0xFF050911)
private val Panel = Color(0xFF0D1725)
private val Raised = Color(0xFF132236)
private val Aqua = Color(0xFF63E6F5)
private val MainText = Color(0xFFEAF4FF)
private val Muted = Color(0xFF8296AD)

@Composable
private fun MilaTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(primary = Aqua, background = Night, surface = Panel,
            onPrimary = Night, onBackground = MainText, onSurface = MainText),
        content = content
    )
}

private data class ChatMessage(val text: String, val fromUser: Boolean)

@Composable
private fun MilaChatScreen() {
    val context = LocalContext.current
    var draft by remember { mutableStateOf("") }
    var listening by remember { mutableStateOf(false) }
    val messages = remember {
        mutableStateListOf(ChatMessage(
            "Привет. Я MILA — твой персональный помощник. Напиши мне или нажми на микрофон, чтобы продиктовать сообщение.", false
        ))
    }
    val speechLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        listening = false
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            draft = result.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull().orEmpty()
        }
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) launchSpeech(speechLauncher) else listening = false
    }
    val transition = rememberInfiniteTransition(label = "mila-core")
    val pulse by transition.animateFloat(
        initialValue = 0.94f, targetValue = 1.06f,
        animationSpec = infiniteRepeatable(tween(1900, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "core-pulse"
    )

    fun sendMessage() {
        val value = draft.trim()
        if (value.isBlank()) return
        messages.add(ChatMessage(value, true))
        draft = ""
        messages.add(ChatMessage(
            "Сообщение принято. ИИ-ядро ещё не подключено — сейчас я не могу сформировать полноценный ответ.",
            false
        ))
    }

    Surface(Modifier.fillMaxSize(), color = Night) {
        Column(
            Modifier.fillMaxSize()
                .background(Brush.verticalGradient(listOf(Color(0xFF0B1A2A), Night, Color(0xFF080F1B))))
                .statusBarsPadding().navigationBarsPadding().imePadding()
                .padding(horizontal = 18.dp)
        ) {
            Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 16.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(42.dp).clip(CircleShape).background(Color(0xFF102C3B))
                    .border(1.dp, Color(0xFF2C8192), CircleShape), contentAlignment = Alignment.Center) {
                    Text("M", color = Aqua, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.width(11.dp))
                Column(Modifier.weight(1f)) {
                    Text("MILA", color = MainText, fontSize = 21.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp)
                    Text("ПЕРСОНАЛЬНЫЙ ИИ-АССИСТЕНТ", color = Muted, fontSize = 8.sp, letterSpacing = 1.4.sp)
                }
                Row(Modifier.clip(RoundedCornerShape(50)).background(Color(0xFF172638))
                    .border(1.dp, Color(0xFF51452F), RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(6.dp).background(Color(0xFFFFC46B), CircleShape))
                    Spacer(Modifier.width(6.dp))
                    Text("PREVIEW", color = Color(0xFFFFD18B), fontSize = 9.sp, letterSpacing = 1.sp)
                }
                IconButton(onClick = {}) { Icon(Icons.Default.MoreVert, contentDescription = "Меню", tint = Muted) }
            }

            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
                .background(Brush.horizontalGradient(listOf(Color(0xFF102C3B), Color(0xFF101B2C))))
                .border(1.dp, Color(0xFF24485B), RoundedCornerShape(20.dp)).padding(14.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(76.dp).scale(pulse), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(72.dp).alpha(0.13f).background(Aqua, CircleShape))
                    Box(Modifier.size(58.dp).border(1.dp, Color(0xFF4CCBDF), CircleShape).padding(7.dp)
                        .border(1.dp, Color(0x8855DDED), CircleShape), contentAlignment = Alignment.Center) {
                        Box(Modifier.size(30.dp).background(
                            Brush.radialGradient(listOf(Color(0xFFB7F9FF), Color(0xFF28A6C0), Color(0xFF123047))),
                            CircleShape))
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(if (listening) "Я слушаю…" else "На связи", color = MainText, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text(if (listening) "Говори, я распознаю речь" else "Голосовой ввод через сервис Android", color = Muted, fontSize = 11.sp)
                }
            }

            Row(Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("ДИАЛОГ", color = Muted, fontSize = 10.sp, letterSpacing = 1.8.sp, modifier = Modifier.weight(1f))
                Text(messages.size.toString() + " сообщений", color = Muted, fontSize = 10.sp)
            }
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 14.dp)) {
                items(messages) { MessageBubble(it) }
            }

            Row(Modifier.fillMaxWidth().padding(bottom = 9.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                QuickAction("Напоминание") { draft = "Напомни мне " }
                QuickAction("Открыть приложение") { draft = "Открой приложение " }
                QuickAction("Таймер") { draft = "Поставь таймер на " }
            }
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Raised)
                .border(1.dp, Color(0xFF2A4057), RoundedCornerShape(22.dp))
                .padding(start = 16.dp, end = 7.dp, top = 7.dp, bottom = 7.dp),
                verticalAlignment = Alignment.CenterVertically) {
                BasicTextField(value = draft, onValueChange = { draft = it },
                    modifier = Modifier.weight(1f).padding(vertical = 10.dp), singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = MainText, fontSize = 14.sp),
                    decorationBox = { inner ->
                        Box {
                            if (draft.isEmpty()) Text("Сообщение для MILA…", color = Muted, fontSize = 13.sp)
                            inner()
                        }
                    })
                IconButton(onClick = {
                    if (!listening) {
                        listening = true
                        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                            launchSpeech(speechLauncher)
                        } else permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    }
                }) { Icon(Icons.Default.Mic, contentDescription = "Голосовой ввод", tint = if (listening) Aqua else Muted) }
                IconButton(onClick = { sendMessage() },
                    modifier = Modifier.size(42.dp).clip(CircleShape).background(Aqua)) {
                    Icon(Icons.Default.ArrowUpward, contentDescription = "Отправить", tint = Night)
                }
            }
            Text("ГОЛОСОВОЙ ВВОД • ИСТОРИЯ В СЕССИИ • ИИ-ЯДРО В РАЗРАБОТКЕ",
                color = Color(0xFF53677D), fontSize = 8.sp, letterSpacing = 0.8.sp,
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 8.dp))
        }
    }
}

@Composable
private fun MessageBubble(message: ChatMessage) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (message.fromUser) Arrangement.End else Arrangement.Start) {
        Column(Modifier.widthIn(max = 300.dp).clip(RoundedCornerShape(
            topStart = 18.dp, topEnd = 18.dp,
            bottomStart = if (message.fromUser) 18.dp else 5.dp,
            bottomEnd = if (message.fromUser) 5.dp else 18.dp))
            .background(if (message.fromUser) Color(0xFF12394A) else Panel)
            .border(1.dp, if (message.fromUser) Color(0xFF236174) else Color(0xFF1C3045), RoundedCornerShape(18.dp))
            .padding(horizontal = 14.dp, vertical = 11.dp)) {
            Text(if (message.fromUser) "ТЫ" else "MILA", color = if (message.fromUser) Aqua else Muted, fontSize = 8.sp, letterSpacing = 1.4.sp)
            Spacer(Modifier.height(4.dp))
            Text(message.text, color = MainText, fontSize = 13.sp, lineHeight = 19.sp)
        }
    }
}

@Composable
private fun QuickAction(label: String, onClick: () -> Unit) {
    Text(label, color = Muted, fontSize = 9.sp,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(Panel)
            .border(1.dp, Color(0xFF25384D), RoundedCornerShape(50))
            .clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 8.dp))
}

private fun launchSpeech(launcher: androidx.activity.result.ActivityResultLauncher<Intent>) {
    val intent = Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
        putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "Говори, MILA слушает")
    }
    try { launcher.launch(intent) } catch (_: Exception) { }
}
