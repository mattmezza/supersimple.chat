package chat.supersimple.app

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import chat.supersimple.app.chat.ChatConversation
import chat.supersimple.app.chat.ChatKind

internal data class IncomingShare(val text: String, val files: List<Uri>, val nonces: List<String>)

@Composable
internal fun ShareDialog(
    share: IncomingShare,
    conversations: List<ChatConversation>,
    sending: Boolean,
    notice: String,
    onDismiss: () -> Unit,
    onSend: (Long) -> Unit,
) {
    var selected by remember(share) { mutableLongStateOf(0) }
    val available = conversations.filter { it.joined && it.canPost }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Share to a conversation") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (share.files.isNotEmpty()) {
                    Text(if (share.files.size == 1) "1 attachment" else "${share.files.size} attachments")
                }
                if (share.text.isNotBlank()) {
                    Text(share.text, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3,
                        overflow = TextOverflow.Ellipsis)
                }
                if (available.isEmpty()) Text("There are no conversations you can post in.")
                LazyColumn(Modifier.heightIn(max = 235.dp).selectableGroup()) {
                    items(available, key = { it.id }) { conversation ->
                        val checked = selected == conversation.id
                        ListItem(
                            headlineContent = {
                                Text(if (conversation.kind == ChatKind.Direct) conversation.name else "#${conversation.name}",
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            },
                            leadingContent = { RadioButton(selected = checked, onClick = null) },
                            modifier = Modifier.fillMaxWidth().selectable(checked, !sending, Role.RadioButton) {
                                selected = conversation.id
                            },
                        )
                    }
                }
                if (notice.isNotEmpty()) Text(notice, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            Button({ onSend(selected) }, enabled = !sending && available.any { it.id == selected }) {
                Text(if (sending) "Sending…" else "Send")
            }
        },
        dismissButton = { TextButton(onDismiss, enabled = !sending) { Text("Cancel") } },
    )
}
