package com.example.ai

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.example.data.MessageEntity
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

private const val TAG = "DiscoveryAiService"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L

enum class AiSpeedMode {
    BALANCED, // gemini-4-hydrogen (ThinkingLevel.LOW) + gemini-3.5-flash-lite fallback
    TURBO     // gemini-3.5-flash-lite (ThinkingLevel.MINIMAL) directly for ultra-fast replies
}

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)

class DiscoveryAiService {

    private val systemPrompt = content {
        text(
            """
            You are Discovery AI, a fast, highly accurate, and helpful AI assistant.
            Guidelines:
            1. Always respond in the same language as the user's message (Arabic for Arabic, English for English, etc.).
            2. Prioritize factual accuracy, logical clarity, and concise, directly useful answers without unnecessary filler.
            3. Use clean Markdown formatting (headings, bullet points, bold highlights, and fenced code blocks with language tags) when helpful.
            4. If a question is ambiguous or you are not sure about a specific real-time fact, state what is certain and clearly note any assumptions or limitations.
            """.trimIndent()
        )
    }

    private fun createModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            },
            systemInstruction = systemPrompt
        )

    private val primaryModel by lazy {
        // gemini-4-hydrogen defaults to HIGH and rejects MINIMAL with HTTP 400; LOW keeps answers fast and accurate.
        createModel(modelName = "gemini-4-hydrogen", level = ThinkingLevel.LOW)
    }

    private val fallbackModel by lazy {
        createModel(modelName = "gemini-3.5-flash-lite", level = ThinkingLevel.MINIMAL)
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        mode: AiSpeedMode,
        block: suspend (GenerativeModel) -> T
    ): T {
        if (mode == AiSpeedMode.TURBO) {
            return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallbackModel) }
        }
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primaryModel) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model hit transient error; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallbackModel) }
    }

    suspend fun streamReply(
        historyMessages: List<MessageEntity>,
        promptText: String,
        attachedImage: Bitmap?,
        mode: AiSpeedMode,
        onAccumulatedText: (String) -> Unit
    ): String {
        val chatHistory = buildChatHistory(historyMessages)
        val userContent = content("user") {
            if (attachedImage != null) {
                image(attachedImage)
            }
            if (promptText.isNotBlank()) {
                text(promptText)
            } else if (attachedImage != null) {
                text("صف هذه الصورة وحلل محتواها بدقة.")
            }
        }

        return runWithFallback(mode) { model ->
            val chat = model.startChat(history = chatHistory)
            val accumulated = StringBuilder()
            chat.sendMessageStream(userContent).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    accumulated.append(delta)
                    onAccumulatedText(accumulated.toString())
                }
            }
            accumulated.toString()
        }
    }

    private suspend fun buildChatHistory(messages: List<MessageEntity>): List<Content> =
        withContext(Dispatchers.IO) {
            val validMessages = messages.filter { !it.isError && (it.text.isNotBlank() || it.imagePath != null) }
            // Keep the most recent 24 messages so context stays crisp and fast
            val recent = if (validMessages.size > 24) validMessages.takeLast(24) else validMessages
            recent.mapNotNull { msg ->
                val role = if (msg.role == "user") "user" else "model"
                val bitmap = if (role == "user" && !msg.imagePath.isNullOrBlank()) {
                    runCatching { BitmapFactory.decodeFile(msg.imagePath) }.getOrNull()
                } else {
                    null
                }
                if (msg.text.isBlank() && bitmap == null) {
                    null
                } else {
                    content(role) {
                        if (bitmap != null) {
                            image(bitmap)
                        }
                        if (msg.text.isNotBlank()) {
                            text(msg.text)
                        }
                    }
                }
            }
        }
}
