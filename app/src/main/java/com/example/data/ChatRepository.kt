package com.example.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import com.example.ai.AiSpeedMode
import com.example.ai.DiscoveryAiService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

class ChatRepository(
    private val context: Context,
    private val chatDao: ChatDao,
    private val aiService: DiscoveryAiService
) {
    fun observeConversations(): Flow<List<ConversationEntity>> =
        chatDao.observeConversations()

    fun observeMessages(conversationId: Long): Flow<List<MessageEntity>> =
        chatDao.observeMessages(conversationId)

    suspend fun getMessagesSnapshot(conversationId: Long): List<MessageEntity> =
        chatDao.getMessagesSnapshot(conversationId)

    suspend fun createConversation(initialTitle: String): Long {
        val now = System.currentTimeMillis()
        val cleanTitle = initialTitle.trim().replace("\n", " ").take(48)
            .ifBlank { "محادثة جديدة" }
        return chatDao.insertConversation(
            ConversationEntity(title = cleanTitle, createdAt = now, updatedAt = now)
        )
    }

    suspend fun touchConversation(conversationId: Long) {
        chatDao.touchConversation(conversationId, System.currentTimeMillis())
    }

    suspend fun deleteConversation(conversationId: Long) {
        chatDao.deleteConversation(conversationId)
    }

    suspend fun insertMessage(
        conversationId: Long,
        role: String,
        text: String,
        imagePath: String? = null,
        isError: Boolean = false
    ): Long {
        val id = chatDao.insertMessage(
            MessageEntity(
                conversationId = conversationId,
                role = role,
                text = text,
                imagePath = imagePath,
                timestamp = System.currentTimeMillis(),
                isError = isError
            )
        )
        chatDao.touchConversation(conversationId, System.currentTimeMillis())
        return id
    }

    suspend fun deleteMessage(messageId: Long) {
        chatDao.deleteMessage(messageId)
    }

    suspend fun saveResizedImage(uri: Uri): Pair<String, Bitmap> = withContext(Dispatchers.IO) {
        val sourceBitmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            ImageDecoder.decodeBitmap(source) { decoder, _, _ ->
                decoder.isMutableRequired = false
            }
        } else {
            @Suppress("DEPRECATION")
            MediaStore.Images.Media.getBitmap(context.contentResolver, uri)
        }

        val maxDim = 1024
        val width = sourceBitmap.width
        val height = sourceBitmap.height
        val scale = if (width > maxDim || height > maxDim) {
            minOf(maxDim.toFloat() / width, maxDim.toFloat() / height)
        } else {
            1f
        }
        val scaledBitmap = if (scale < 1f) {
            Bitmap.createScaledBitmap(
                sourceBitmap,
                (width * scale).toInt().coerceAtLeast(1),
                (height * scale).toInt().coerceAtLeast(1),
                true
            )
        } else {
            sourceBitmap
        }

        val dir = File(context.filesDir, "chat_images").apply { mkdirs() }
        val file = File(dir, "${UUID.randomUUID()}.jpg")
        FileOutputStream(file).use { out ->
            scaledBitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)
        }

        file.absolutePath to scaledBitmap
    }

    suspend fun loadBitmapFromPath(path: String?): Bitmap? = withContext(Dispatchers.IO) {
        if (path.isNullOrBlank()) return@withContext null
        runCatching { BitmapFactory.decodeFile(path) }.getOrNull()
    }

    suspend fun streamAiReply(
        historyMessages: List<MessageEntity>,
        promptText: String,
        attachedImage: Bitmap?,
        mode: AiSpeedMode,
        onAccumulatedText: (String) -> Unit
    ): String {
        return aiService.streamReply(
            historyMessages = historyMessages,
            promptText = promptText,
            attachedImage = attachedImage,
            mode = mode,
            onAccumulatedText = onAccumulatedText
        )
    }
}
