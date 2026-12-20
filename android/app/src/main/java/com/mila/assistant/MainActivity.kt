package com.mila.assistant

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = android.graphics.Color.rgb(7, 11, 20)
        window.navigationBarColor = android.graphics.Color.rgb(7, 11, 20)
        setContent {
            MaterialTheme {
                MilaHomeScreen()
            }
        }
    }
}

private val Background = Color(0xFF070B14)
private val Panel = Color(0xFF111A2A)
private val Cyan = Color(0xFF55DDF5)
private val Muted = Color(0xFF8A9AAF)

@Composable
private fun MilaHomeScreen() {
    var message by remember { mutableStateOf("") }
    val transition = rememberInfiniteTransition(label = "mila-orb")
    val pulse by transition.animateFloat(
        initialValue = 0.96f,
        targetValue = 1.05f,
        animationSpec = infiniteRepeatable(
            animation = tween(2200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "orb-pulse"
    )

    Surface(modifier = Modifier.fillMaxSize(), color = Background) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(Color(0xFF101D31), Background, Color(0xFF080D18))
                    )
                )
                .padding(horizontal = 24.dp, vertical = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("MILA", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Bold, letterSpacing = 4.sp)
                    Text("PERSONAL AI ASSISTANT", color = Muted, fontSize = 9.sp, letterSpacing = 2.sp)
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(Color(0xFF10283A))
                        .border(1.dp, Color(0xFF24566A), RoundedCornerShape(50))
                        .padding(horizontal = 12.dp, vertical = 7.dp)
                ) {
                    Text("●  ONLINE", color = Cyan, fontSize = 10.sp, letterSpacing = 1.sp)
                }
            }

            Spacer(Modifier.weight(1f))

            Box(
                modifier = Modifier
                    .size(236.dp)
                    .scale(pulse),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    Modifier
                        .size(226.dp)
                        .alpha(0.10f)
                        .background(Cyan, CircleShape)
                )
                Box(
                    Modifier
                        .size(184.dp)
                        .border(1.dp, Color(0x664DDCF5), CircleShape)
                        .padding(12.dp)
                        .border(1.dp, Color(0x554DDCF5), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        Modifier
                            .size(132.dp)
                            .background(
                                Brush.radialGradient(
                                    listOf(Color(0xFF65E8FF), Color(0xFF147C9D), Color(0xFF10243B))
                                ),
                                CircleShape
                            )
                            .border(2.dp, Color(0xFF8CEEFF), CircleShape)
                    )
                }
            }

            Spacer(Modifier.height(30.dp))
            Text("Привет. Я MILA.", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            Text(
                "Твой персональный ИИ-помощник",
                color = Muted,
                fontSize = 14.sp
            )
            Spacer(Modifier.height(12.dp))
            Text(
                "Слушаю тебя и готова помочь.",
                color = Color(0xFFB8C7D8),
                fontSize = 13.sp
            )

            Spacer(Modifier.weight(1f))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(Panel)
                    .border(1.dp, Color(0xFF24374D), RoundedCornerShape(22.dp))
                    .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                BasicTextField(
                    value = message,
                    onValueChange = { message = it },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = Color.White),
                    decorationBox = { inner ->
                        Box {
                            if (message.isEmpty()) {
                                Text("Напиши сообщение MILA…", color = Muted, fontSize = 13.sp)
                            }
                            inner()
                        }
                    }
                )
                IconButton(onClick = { /* Chat engine is added in the next milestone. */ }) {
                    Icon(Icons.Default.Mic, contentDescription = "Голосовой ввод", tint = Cyan)
                }
                IconButton(onClick = { message = "" }) {
                    Icon(Icons.Default.Send, contentDescription = "Отправить", tint = Cyan)
                }
            }
            Spacer(Modifier.height(10.dp))
            Text("HYBRID AI  •  VOICE  •  MEMORY", color = Color(0xFF52677E), fontSize = 9.sp, letterSpacing = 1.5.sp)
        }
    }
}
