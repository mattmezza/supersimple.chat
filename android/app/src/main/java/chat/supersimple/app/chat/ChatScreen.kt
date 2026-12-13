package chat.supersimple.app.chat

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun ChatScreen(
    state: ChatUiState,
    minimizedCall: (@Composable () -> Unit)? = null,
    hasReleaseNotes: Boolean = false,
    onAction: (ChatAction) -> Unit,
) {
    val action = rememberUpdatedState(onAction)
    val saved = rememberSaveableStateHolder()
    val snackbar = remember { SnackbarHostState() }
    val workspaceKey = "${state.messageLinkBase}:${state.me?.id}:${state.workspace?.id}"
    BackHandler(enabled = state.destination != ChatDestination.Home) { onAction(ChatAction.Back) }
    LaunchedEffect(state.notice) {
        if (state.notice.isNotBlank()) {
            snackbar.showSnackbar(state.notice, withDismissAction = true)
            action.value(ChatAction.DismissNotice)
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize().imePadding(),
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
            if (!state.online) {
                Box(
                    Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant)
                        .padding(vertical = 5.dp, horizontal = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("Offline", style = MaterialTheme.typography.labelMedium)
                }
            }
            Box(Modifier.fillMaxSize()) {
                when (val destination = state.destination) {
                    ChatDestination.Home -> saved.SaveableStateProvider("home:$workspaceKey") {
                        ChatHome(state, hasReleaseNotes, onAction)
                        minimizedCall?.invoke()
                    }
                    ChatDestination.Search -> saved.SaveableStateProvider("search:$workspaceKey") {
                        ChatSearchScreen(state.search, state.workspace?.name.orEmpty(), onAction)
                        minimizedCall?.invoke()
                    }
                    is ChatDestination.Conversation -> saved.SaveableStateProvider("chat:$workspaceKey:${destination.id}") {
                        ChatConversationScreen(state, ChatScope(destination.id), destination.messageId, minimizedCall, onAction)
                    }
                    is ChatDestination.Thread -> saved.SaveableStateProvider("thread:$workspaceKey:${destination.id}:${destination.threadId}") {
                        ChatConversationScreen(state, ChatScope(destination.id, destination.threadId), destination.messageId, minimizedCall, onAction)
                    }
                }
                if (state.workspace == null && !state.loading && !state.online) {
                    ChatEmpty(
                        Icons.Outlined.CloudOff,
                        "Can’t reach your workspace",
                        "Check your connection and try again.",
                        "Try again",
                        { onAction(ChatAction.Refresh) },
                        Modifier.align(Alignment.Center),
                    )
                }
            }
        }
    }
}
