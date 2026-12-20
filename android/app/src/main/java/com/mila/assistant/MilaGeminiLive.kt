package com.mila.assistant

import android.graphics.Bitmap
import android.util.Base64
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.Executors

/** Gemini Live camera stream: JPEG video frames at 1 FPS and text prompts from Android speech recognition. */
class MilaGeminiLive {
    private val client = OkHttpClient.Builder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    @Volatile private var socket: WebSocket? = null
    @Volatile private var ready = false
    @Volatile private var closedByUser = false
    @Volatile private var processingFrame = false
    private val frameExecutor = Executors.newSingleThreadExecutor()
    private val responseBuffer = StringBuilder()

    fun connect(apiKey: String, onText: (String) -> Unit, onStatus: (String) -> Unit) {
        close()
        closedByUser = false
        ready = false
        synchronized(responseBuffer) { responseBuffer.setLength(0) }

        val url = HttpUrl.Builder()
            .scheme("https")
            .host("generativelanguage.googleapis.com")
            .addPathSegments("ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent")
            .addQueryParameter("key", apiKey)
            .build()

        socket = client.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val setup = JSONObject().put("setup", JSONObject()
                    .put("model", "models/gemini-3.8-live")
                    .put("responseModalities", org.json.JSONArray().put("TEXT"))
                    .put("systemInstruction", JSONObject().put("parts",
                        org.json.JSONArray().put(JSONObject().put("text",
                            "Ты — MILA, русскоязычный голосовой помощник. Ты постоянно получаешь последовательность кадров с камеры пользователя. " +
                            "Отвечай естественно, кратко и по-человечески. Когда пользователь задаёт вопрос, анализируй последние кадры и контекст предыдущих кадров, " +
                            "описывай только то, что действительно видно. Не называй видеопоток фотографией или скриншотом. Не выдумывай детали. " +
                            "Если пользователь молчит, не генерируй ответы без запроса. Отвечай на русском языке."
                        )))
                    )
                )
                webSocket.send(setup.toString())
                onStatus("ОЖИДАЮ GEMINI LIVE")
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                try {
                    val root = JSONObject(text)
                    if (root.has("setupComplete")) {
                        ready = true
                        onStatus("КАМЕРА ПОДКЛЮЧЕНА · GEMINI LIVE")
                    }
                    val error = root.optJSONObject("error")
                    if (error != null) {
                        ready = false
                        onStatus("ОШИБКА GEMINI: " + error.optString("message", "неизвестная ошибка").take(130))
                    }
                    val serverContent = root.optJSONObject("serverContent") ?: return
                    val parts = serverContent.optJSONObject("modelTurn")?.optJSONArray("parts")
                    if (parts != null) {
                        synchronized(responseBuffer) {
                            for (i in 0 until parts.length()) {
                                val partText = parts.optJSONObject(i)?.optString("text").orEmpty()
                                if (partText.isNotBlank()) responseBuffer.append(partText)
                            }
                            if (serverContent.optBoolean("turnComplete", false)) {
                                val answer = responseBuffer.toString().trim()
                                responseBuffer.setLength(0)
                                if (answer.isNotBlank()) onText(answer)
                            }
                        }
                    }
                } catch (e: Exception) {
                    onStatus("ОШИБКА GEMINI: " + (e.message ?: "ошибка ответа").take(120))
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                ready = false
                if (!closedByUser) onStatus("ОШИБКА GEMINI: " + (t.message ?: "нет соединения").take(120))
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                ready = false
                if (!closedByUser) onStatus("СОЕДИНЕНИЕ GEMINI ЗАКРЫТО")
            }
        })
    }

    fun sendVideoFrame(bitmap: Bitmap) {
        if (!ready || processingFrame) return
        processingFrame = true
        frameExecutor.execute {
            try {
                if (!ready) return@execute
                val maxSide = 768
                val scale = minOf(1f, maxSide.toFloat() / maxOf(bitmap.width, bitmap.height))
                val frame = if (scale < 1f) Bitmap.createScaledBitmap(
                    bitmap,
                    (bitmap.width * scale).toInt().coerceAtLeast(1),
                    (bitmap.height * scale).toInt().coerceAtLeast(1),
                    true
                ) else bitmap
                val output = ByteArrayOutputStream()
                frame.compress(Bitmap.CompressFormat.JPEG, 65, output)
                if (frame !== bitmap) frame.recycle()
                val encoded = Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP)
                val message = JSONObject().put("realtimeInput", JSONObject().put("video",
                    JSONObject().put("data", encoded).put("mimeType", "image/jpeg")
                ))
                socket?.send(message.toString())
            } catch (_: Exception) {
                // A dropped frame should not interrupt the live session.
            } finally {
                processingFrame = false
            }
        }
    }

    fun sendText(text: String): Boolean {
        if (!ready || text.isBlank()) return false
        return try {
            socket?.send(JSONObject().put("realtimeInput", JSONObject().put("text", text)).toString()) == true
        } catch (_: Exception) {
            false
        }
    }

    fun close() {
        closedByUser = true
        ready = false
        socket?.close(1000, "Camera closed")
        socket = null
    }
}
