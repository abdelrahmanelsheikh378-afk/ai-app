package com.example.ui

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.AiSpeedMode
import com.example.ai.DiscoveryAiService
import com.example.data.ChatRepository
import com.example.data.ConversationEntity
import com.example.data.DiscoveryDatabase
import com.example.data.MessageEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

private const val TAG = "MainViewModel"

enum class AppScreen {
    Chat,
    AboutUs
}

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val repository: ChatRepository by lazy {
        val db = DiscoveryDatabase.getInstance(application.applicationContext)
        ChatRepository(
            context = application.applicationContext,
            chatDao = db.chatDao(),
            aiService = DiscoveryAiService()
        )
    }

    private val _currentScreen = MutableStateFlow(AppScreen.Chat)
    val currentScreen: StateFlow<AppScreen> = _currentScreen.asStateFlow()

    private val _isDarkTheme = MutableStateFlow(true)
    val isDarkTheme: StateFlow<Boolean> = _isDarkTheme.asStateFlow()

    private val _aiMode = MutableStateFlow(AiSpeedMode.BALANCED)
    val aiMode: StateFlow<AiSpeedMode> = _aiMode.asStateFlow()

    private val _activeConversationId = MutableStateFlow<Long?>(null)
    val activeConversationId: StateFlow<Long?> = _activeConversationId.asStateFlow()

    val conversations: StateFlow<List<ConversationEntity>> = repository.observeConversations()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    val messages: StateFlow<List<MessageEntity>> = _activeConversationId
        .flatMapLatest { id ->
            if (id == null) flowOf(emptyList()) else repository.observeMessages(id)
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    private val _pendingImageUri = MutableStateFlow<Uri?>(null)
    val pendingImageUri: StateFlow<Uri?> = _pendingImageUri.asStateFlow()

    private val _isGenerating = MutableStateFlow(false)
    val isGenerating: StateFlow<Boolean> = _isGenerating.asStateFlow()

    private val _isWaitingFirstToken = MutableStateFlow(false)
    val isWaitingFirstToken: StateFlow<Boolean> = _isWaitingFirstToken.asStateFlow()

    private val _streamingText = MutableStateFlow("")
    val streamingText: StateFlow<String> = _streamingText.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    private var generationJob: Job? = null
    private var userCancelledGeneration = false

    fun navigateTo(screen: AppScreen) {
        _currentScreen.value = screen
    }

    fun toggleTheme() {
        _isDarkTheme.value = !_isDarkTheme.value
    }

    fun setAiMode(mode: AiSpeedMode) {
        _aiMode.value = mode
    }

    fun attachImage(uri: Uri?) {
        _pendingImageUri.value = uri
    }

    fun clearAttachedImage() {
        _pendingImageUri.value = null
    }

    fun dismissError() {
        _errorMessage.value = null
    }

    fun startNewChat() {
        stopGeneration()
        _activeConversationId.value = null
        _pendingImageUri.value = null
        _errorMessage.value = null
        _currentScreen.value = AppScreen.Chat
    }

    fun selectConversation(conversationId: Long) {
        if (_activeConversationId.value != conversationId) {
            stopGeneration()
            _activeConversationId.value = conversationId
            _errorMessage.value = null
        }
        _currentScreen.value = AppScreen.Chat
    }

    fun deleteConversation(conversationId: Long) {
        viewModelScope.launch {
            if (_activeConversationId.value == conversationId) {
                stopGeneration()
                _activeConversationId.value = null
            }
            repository.deleteConversation(conversationId)
        }
    }

    fun stopGeneration() {
        if (_isGenerating.value) {
            userCancelledGeneration = true
            generationJob?.cancel()
        }
    }

    fun sendMessage(rawPrompt: String) {
        val prompt = rawPrompt.trim()
        val imageUri = _pendingImageUri.value
        if (prompt.isBlank() && imageUri == null) return
        if (_isGenerating.value) return

        _pendingImageUri.value = null
        _errorMessage.value = null
        userCancelledGeneration = false

        generationJob = viewModelScope.launch {
            _isGenerating.value = true
            _isWaitingFirstToken.value = true
            _streamingText.value = ""

            var targetConversationId = _activeConversationId.value
            try {
                var savedImagePath: String? = null
                var bitmapForAi: Bitmap? = null
                if (imageUri != null) {
                    val (path, bmp) = repository.saveResizedImage(imageUri)
                    savedImagePath = path
                    bitmapForAi = bmp
                }

                val effectivePrompt = prompt.ifBlank { "حلل هذه الصورة واشرح ما فيها بدقة." }

                if (targetConversationId == null) {
                    targetConversationId = repository.createConversation(effectivePrompt)
                    _activeConversationId.value = targetConversationId
                }

                val historyBeforeTurn = repository.getMessagesSnapshot(targetConversationId)

                repository.insertMessage(
                    conversationId = targetConversationId,
                    role = "user",
                    text = effectivePrompt,
                    imagePath = savedImagePath
                )

                streamAssistantTurn(
                    conversationId = targetConversationId,
                    historyBeforeTurn = historyBeforeTurn,
                    promptText = effectivePrompt,
                    bitmap = bitmapForAi
                )
            } catch (e: CancellationException) {
                if (userCancelledGeneration) {
                    val partial = _streamingText.value.trim()
                    if (partial.isNotEmpty() && targetConversationId != null) {
                        repository.insertMessage(
                            conversationId = targetConversationId,
                            role = "model",
                            text = partial
                        )
                    }
                } else {
                    throw e
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "AI generation timed out", e)
                _errorMessage.value = "انتهت مهلة الاتصال بالخادم. يرجى المحاولة مرة أخرى."
            } catch (e: Exception) {
                Log.e(TAG, "AI generation failed", e)
                _errorMessage.value = e.localizedMessage?.takeIf { it.isNotBlank() }
                    ?: "حدث خطأ أثناء الاتصال بـ Discovery AI. يرجى المحاولة مرة أخرى."
            } finally {
                _isGenerating.value = false
                _isWaitingFirstToken.value = false
                _streamingText.value = ""
                userCancelledGeneration = false
            }
        }
    }

    fun regenerateLastReply() {
        val convId = _activeConversationId.value ?: return
        if (_isGenerating.value) return

        _errorMessage.value = null
        userCancelledGeneration = false

        generationJob = viewModelScope.launch {
            _isGenerating.value = true
            _isWaitingFirstToken.value = true
            _streamingText.value = ""

            try {
                val snapshot = repository.getMessagesSnapshot(convId)
                val lastUserIndex = snapshot.indexOfLast { it.role == "user" }
                if (lastUserIndex == -1) return@launch

                val lastUserMsg = snapshot[lastUserIndex]
                // Remove any model messages after the last user message
                for (i in (lastUserIndex + 1) until snapshot.size) {
                    repository.deleteMessage(snapshot[i].id)
                }

                val historyBeforeTurn = snapshot.subList(0, lastUserIndex)
                val bitmap = repository.loadBitmapFromPath(lastUserMsg.imagePath)

                streamAssistantTurn(
                    conversationId = convId,
                    historyBeforeTurn = historyBeforeTurn,
                    promptText = lastUserMsg.text,
                    bitmap = bitmap
                )
            } catch (e: CancellationException) {
                if (userCancelledGeneration) {
                    val partial = _streamingText.value.trim()
                    if (partial.isNotEmpty()) {
                        repository.insertMessage(
                            conversationId = convId,
                            role = "model",
                            text = partial
                        )
                    }
                } else {
                    throw e
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Regenerate timed out", e)
                _errorMessage.value = "انتهت مهلة الاتصال بالخادم. يرجى المحاولة مرة أخرى."
            } catch (e: Exception) {
                Log.e(TAG, "Regenerate failed", e)
                _errorMessage.value = e.localizedMessage?.takeIf { it.isNotBlank() }
                    ?: "تعذر إعادة توليد الإجابة. يرجى المحاولة مرة أخرى."
            } finally {
                _isGenerating.value = false
                _isWaitingFirstToken.value = false
                _streamingText.value = ""
                userCancelledGeneration = false
            }
        }
    }

    private suspend fun streamAssistantTurn(
        conversationId: Long,
        historyBeforeTurn: List<MessageEntity>,
        promptText: String,
        bitmap: Bitmap?
    ) {
        val fullText = repository.streamAiReply(
            historyMessages = historyBeforeTurn,
            promptText = promptText,
            attachedImage = bitmap,
            mode = _aiMode.value
        ) { accumulated ->
            if (accumulated.isNotEmpty()) {
                _isWaitingFirstToken.value = false
                _streamingText.value = accumulated
            }
        }

        if (fullText.isNotBlank()) {
            repository.insertMessage(
                conversationId = conversationId,
                role = "model",
                text = fullText
            )
        } else {
            _errorMessage.value = "لم يرسل النموذج أي استجابة. حاول إعادة صياغة سؤالك."
        }
    }
}
