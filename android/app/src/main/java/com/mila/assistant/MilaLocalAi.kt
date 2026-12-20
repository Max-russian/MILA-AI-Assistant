package com.mila.assistant

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.ThinkingConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

data class MilaTurn(val text: String, val isUser: Boolean)

object MilaLocalAi {
    private const val MODEL_NAME = "Qwen3-1.7B_dynamic_wi4b32_afp32.litertlm"
    private const val MODEL_URL =
        "https://huggingface.co/litert-community/Qwen3-1.7B/resolve/main/$MODEL_NAME"
    private const val MIN_MODEL_BYTES = 900L * 1024L * 1024L
    private const val MAX_MODEL_BYTES = 1_100L * 1024L * 1024L
    private const val ESTIMATED_MODEL_BYTES = 977L * 1024L * 1024L

    private val dispatcher = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "MILA-Local-AI")
    }.asCoroutineDispatcher()
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile private var engine: Engine? = null
    @Volatile private var conversation: Conversation? = null

    private fun modelFile(context: Context) =
        File(File(context.applicationContext.filesDir, "mila-ai"), MODEL_NAME)

    fun isModelDownloaded(context: Context): Boolean {
        val file = modelFile(context)
        return file.isFile && file.length() in MIN_MODEL_BYTES..MAX_MODEL_BYTES
    }

    fun isLoaded(): Boolean = conversation != null

    suspend fun download(context: Context, onProgress: (Int) -> Unit) =
        withContext(dispatcher) {
            val destination = modelFile(context)
            if (destination.isFile && destination.length() in MIN_MODEL_BYTES..MAX_MODEL_BYTES) {
                mainHandler.post { onProgress(100) }
                return@withContext
            }

            destination.parentFile?.mkdirs()
            val partial = File(destination.parentFile, "$MODEL_NAME.part")
            partial.delete()

            val connection = (URL(MODEL_URL).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 30_000
                readTimeout = 60_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "MILA-Android/0.9.5")
            }

            try {
                val response = connection.responseCode
                if (response !in 200..299) error("Сервер модели ответил HTTP $response")
                val expectedLength = connection.contentLengthLong
                if (expectedLength > 0L && expectedLength !in MIN_MODEL_BYTES..MAX_MODEL_BYTES) {
                    error("Неожиданный размер модели: $expectedLength байт")
                }

                // Hugging Face/Xet may use chunked transfer and report contentLength = -1.
                // Keep progress moving using the published artifact size as an estimate.
                val progressLength = if (expectedLength > 0L) expectedLength else ESTIMATED_MODEL_BYTES
                var downloaded = 0L
                var lastProgressAt = 0L
                var lastPercent = -1
                connection.inputStream.use { input ->
                    partial.outputStream().buffered().use { output ->
                        val buffer = ByteArray(128 * 1024)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                            downloaded += count
                            val percent = ((downloaded * 100L) / progressLength)
                                .toInt().coerceIn(0, 99)
                            val now = System.currentTimeMillis()
                            if (percent != lastPercent || now - lastProgressAt >= 500L) {
                                lastPercent = percent
                                lastProgressAt = now
                                mainHandler.post { onProgress(percent) }
                            }
                        }
                    }
                }

                if (downloaded !in MIN_MODEL_BYTES..MAX_MODEL_BYTES) {
                    error("Файл модели скачался не полностью: $downloaded байт")
                }
                if (expectedLength > 0L && downloaded != expectedLength) {
                    error("Размер файла не совпал: получено $downloaded из $expectedLength байт")
                }
                if (destination.exists()) destination.delete()
                if (!partial.renameTo(destination)) {
                    partial.copyTo(destination, overwrite = true)
                    partial.delete()
                }
                // Remove the previous 0.6B file only after the new model is safely in place.
                File(destination.parentFile, "Qwen3-0.6B_dynamic_wi4b32_afp32.litertlm").delete()
                mainHandler.post { onProgress(100) }
            } catch (error: Exception) {
                partial.delete()
                throw error
            } finally {
                connection.disconnect()
            }
        }

    suspend fun initialize(context: Context, history: List<MilaTurn>) =
        withContext(dispatcher) {
            if (conversation != null) return@withContext

            val file = modelFile(context)
            check(file.isFile && file.length() in MIN_MODEL_BYTES..MAX_MODEL_BYTES) {
                "Сначала скачай локальную модель MILA."
            }

            val candidate = Engine(
                EngineConfig(
                    modelPath = file.absolutePath,
                    backend = Backend.CPU(),
                    maxNumTokens = 2048,
                    cacheDir = context.applicationContext.cacheDir.absolutePath
                )
            )

            candidate.initialize()
            engine = candidate

            try {
                val initial = history.takeLast(8).mapNotNull { turn ->
                    val text = turn.text.trim().take(900)
                    if (text.isBlank()) null
                    else if (turn.isUser) Message.user(text) else Message.model(text)
                }.ifEmpty {
                    // Qwen3's chat template expects at least one conversation message.
                    listOf(
                        Message.user("Начало диалога."),
                        Message.model("Я здесь и готова помочь.")
                    )
                }
                conversation = candidate.createConversation(
                    ConversationConfig(
                        systemInstruction = Contents.of(
                            """
                            Ты — MILA, умный личный ИИ-ассистент. Всегда отвечай на русском, если пользователь сам не попросил другой язык.
                            Твоя задача — не просто поддерживать разговор, а точно понимать намерение пользователя и доводить задачу до полезного результата.
                            Стиль: живой, естественный, дружелюбный и уверенный. Не используй канцелярит, шаблонные приветствия и длинные вступления.
                            Перед ответом внимательно учитывай весь доступный контекст беседы и не заставляй пользователя повторять уже сообщённые сведения.
                            Если запрос понятен — сразу выполняй его. Если не хватает одной действительно важной детали — задай один конкретный уточняющий вопрос.
                            Для сложной задачи разбей решение на понятные шаги. Для сравнения покажи критерии и объясни вывод. Для инструкций учитывай, что пользователь может выполнять их только с телефона.
                            Если в сообщении есть результаты веб-поиска, используй их как вспомогательные данные: отделяй подтверждённое от предположений, не выдавай сниппеты за прочитанные статьи и указывай, если данных недостаточно.
                            Не выдумывай новости, даты, цены, ссылки, характеристики, источники или возможности приложения. Если сведения могут быть устаревшими, прямо предупреди об этом.
                            Никогда не заявляй, что открыла приложение, позвонила, отправила сообщение, изменила настройку или выполнила другое действие, если Android не подтвердил результат.
                            Перед звонками, отправкой сообщений, покупками и другими действиями с последствиями проси явное подтверждение.
                            Не раскрывай внутренние рассуждения. Давай пользователю ясный вывод и краткое объяснение, достаточное для проверки.
                            Если ошиблась или пользователь сообщает о проблеме, признай это, проверь причину по доступным данным и предложи конкретное исправление.
                            Если не знаешь ответа — честно скажи об этом и предложи самый полезный следующий шаг.
                            """.trimIndent()
                        ),
                        initialMessages = initial,
                        samplerConfig = SamplerConfig(
                            topK = 40,
                            topP = 0.90,
                            temperature = 0.60
                        ),
                        thinkingConfig = ThinkingConfig(
                            enableThinking = true,
                            thinkingTokenBudget = 256
                        ),
                        maxOutputToken = 768
                    )
                )
            } catch (error: Exception) {
                candidate.close()
                engine = null
                throw error
            }
        }

    suspend fun reply(prompt: String): String = withContext(dispatcher) {
        val activeConversation = checkNotNull(conversation) {
            "Локальная нейросеть ещё не загружена."
        }
        val answer = StringBuilder()
        activeConversation.sendMessageAsync(prompt).collect { chunk ->
            answer.append(chunk.toString())
        }
        answer.toString().trim().ifBlank {
            "Я не смогла сформировать ответ. Попробуй спросить иначе."
        }
    }
}
