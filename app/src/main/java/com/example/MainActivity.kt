package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ai.configureAppCheck
import com.example.ui.AppScreen
import com.example.ui.MainViewModel
import com.example.ui.components.AppDrawerContent
import com.example.ui.screens.AboutUsScreen
import com.example.ui.screens.ChatScreen
import com.example.ui.theme.DiscoveryAiTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Configure Firebase App Check with launch intent before rendering UI or creating ViewModels
        configureAppCheck(this, intent)

        enableEdgeToEdge()

        setContent {
            val viewModel: MainViewModel = viewModel()
            val isDarkTheme by viewModel.isDarkTheme.collectAsStateWithLifecycle()

            DiscoveryAiTheme(darkTheme = isDarkTheme) {
                DiscoveryAiApp(viewModel = viewModel)
            }
        }
    }
}

@Composable
private fun DiscoveryAiApp(viewModel: MainViewModel) {
    val conversations by viewModel.conversations.collectAsStateWithLifecycle()
    val activeConversationId by viewModel.activeConversationId.collectAsStateWithLifecycle()
    val messages by viewModel.messages.collectAsStateWithLifecycle()
    val streamingText by viewModel.streamingText.collectAsStateWithLifecycle()
    val isGenerating by viewModel.isGenerating.collectAsStateWithLifecycle()
    val isWaitingFirstToken by viewModel.isWaitingFirstToken.collectAsStateWithLifecycle()
    val errorMessage by viewModel.errorMessage.collectAsStateWithLifecycle()
    val aiMode by viewModel.aiMode.collectAsStateWithLifecycle()
    val pendingImageUri by viewModel.pendingImageUri.collectAsStateWithLifecycle()
    val currentScreen by viewModel.currentScreen.collectAsStateWithLifecycle()
    val isDarkTheme by viewModel.isDarkTheme.collectAsStateWithLifecycle()

    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val scope = rememberCoroutineScope()

    BackHandler(enabled = drawerState.isOpen) {
        scope.launch { drawerState.close() }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isExpandedScreen = maxWidth >= 840.dp

        val drawerContent: @Composable () -> Unit = {
            AppDrawerContent(
                conversations = conversations,
                activeConversationId = activeConversationId,
                currentScreen = currentScreen,
                isDarkTheme = isDarkTheme,
                onNewChat = {
                    viewModel.startNewChat()
                    scope.launch { drawerState.close() }
                },
                onSelectConversation = { id ->
                    viewModel.selectConversation(id)
                    scope.launch { drawerState.close() }
                },
                onDeleteConversation = { id ->
                    viewModel.deleteConversation(id)
                },
                onToggleTheme = {
                    viewModel.toggleTheme()
                },
                onOpenAboutUs = {
                    viewModel.navigateTo(AppScreen.AboutUs)
                    scope.launch { drawerState.close() }
                }
            )
        }

        val activeContent: @Composable (onOpenDrawer: () -> Unit) -> Unit = { onOpenDrawer ->
            when (currentScreen) {
                AppScreen.Chat -> {
                    ChatScreen(
                        messages = messages,
                        streamingText = streamingText,
                        isGenerating = isGenerating,
                        isWaitingFirstToken = isWaitingFirstToken,
                        errorMessage = errorMessage,
                        aiMode = aiMode,
                        pendingImageUri = pendingImageUri,
                        showMenuButton = !isExpandedScreen,
                        onOpenDrawer = onOpenDrawer,
                        onNewChat = { viewModel.startNewChat() },
                        onToggleAiMode = { viewModel.setAiMode(it) },
                        onAttachImage = { viewModel.attachImage(it) },
                        onClearImage = { viewModel.clearAttachedImage() },
                        onSendMessage = { viewModel.sendMessage(it) },
                        onStopGeneration = { viewModel.stopGeneration() },
                        onRegenerateLast = { viewModel.regenerateLastReply() },
                        onDismissError = { viewModel.dismissError() }
                    )
                }

                AppScreen.AboutUs -> {
                    AboutUsScreen(
                        onBack = { viewModel.navigateTo(AppScreen.Chat) }
                    )
                }
            }
        }

        if (isExpandedScreen) {
            Row(modifier = Modifier.fillMaxSize()) {
                drawerContent()
                activeContent { /* Drawer is persistently visible on expanded screens */ }
            }
        } else {
            ModalNavigationDrawer(
                drawerState = drawerState,
                drawerContent = drawerContent
            ) {
                activeContent {
                    scope.launch { drawerState.open() }
                }
            }
        }
    }
}
