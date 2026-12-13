package chat.supersimple.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import chat.supersimple.app.chat.ChatPanel
import chat.supersimple.app.data.ChatApi

@Composable
internal fun AppPanels(
    panel: String,
    workspace: Long,
    workspaceName: String,
    api: ChatApi,
    id: Long,
    onBack: () -> Unit,
    onOpenConversation: (Long) -> Unit,
    onOpenMessage: (Long, Long) -> Unit,
    onOpenThread: (Long, Long, Long) -> Unit,
    onSignOut: () -> Unit,
    onChangeServer: () -> Unit,
    notificationsEnabled: Boolean,
    onNotificationsChange: (Boolean) -> Unit,
) {
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        TextButton(onBack) { Text("Back") }
        Text(ChatPanel.valueOf(panel).label, style = MaterialTheme.typography.headlineMedium)
        Text(workspaceName, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Chat notifications")
            Switch(notificationsEnabled, onNotificationsChange)
        }
        Button(onChangeServer) { Text("Change server") }
        TextButton(onSignOut) { Text("Sign out") }
    }
}
