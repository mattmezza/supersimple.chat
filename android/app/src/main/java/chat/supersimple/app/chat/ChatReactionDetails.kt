package chat.supersimple.app.chat

import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import chat.supersimple.app.ChatApplication
import chat.supersimple.app.data.strings
import java.io.IOException

@Composable
internal fun ChatReactionChip(
    reaction: ChatReaction,
    canReact: Boolean,
    canView: Boolean,
    onReact: () -> Unit,
    onPeople: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(8.dp)
    val background = if (reaction.mine) colors.secondaryContainer else colors.surface
    Surface(shape = shape, color = background, border = BorderStroke(1.dp, colors.outlineVariant)) {
        Text(
            "${reaction.emoji}  ${reaction.total}",
            Modifier.combinedClickable(
                enabled = canReact || canView,
                role = Role.Button,
                onClickLabel = when {
                    !canReact -> "View people who reacted"
                    reaction.mine -> "Remove reaction"
                    else -> "Add reaction"
                },
                onClick = if (canReact) onReact else onPeople,
                onLongClickLabel = "View people who reacted",
                onLongClick = onPeople.takeIf { canReact && canView },
            ).semantics { selected = reaction.mine }.padding(horizontal = 10.dp, vertical = 8.dp),
            color = if (reaction.mine) colors.onSecondaryContainer else colors.onSurface,
            style = MaterialTheme.typography.labelLarge,
        )
    }
}

@Composable
internal fun ChatReactionPeople(
    workspace: Long,
    conversation: Long,
    origin: String,
    message: Long,
    emoji: String,
    onDismiss: () -> Unit,
) {
    val app = LocalContext.current.applicationContext as ChatApplication
    val api = app.api.value
    var names by remember(api, workspace, conversation, message, emoji) { mutableStateOf(emptyList<String>()) }
    var after by remember(api, workspace, conversation, message, emoji) { mutableLongStateOf(0) }
    var request by remember(api, workspace, conversation, message, emoji) { mutableLongStateOf(0) }
    var loading by remember(api, workspace, conversation, message, emoji) { mutableStateOf(true) }
    var failed by remember(api, workspace, conversation, message, emoji) { mutableStateOf(false) }
    LaunchedEffect(api, workspace, conversation, message, emoji, request) {
        val binding = api.sessionBinding
        if (api.origin != origin || binding == null || workspace <= 0) {
            onDismiss()
            return@LaunchedEffect
        }
        loading = true
        failed = false
        try {
            val route = "/w/$workspace/c/$conversation/reactions"
            val result = api.get("$route?data=1&id=$message&emoji=${Uri.encode(emoji)}&after=$after")
            if (app.api.value !== api || api.sessionBinding != binding) {
                onDismiss()
                return@LaunchedEffect
            }
            names = names + result.optJSONArray("people").strings()
            after = result.optLong("after")
        } catch (_: IOException) {
            failed = true
        } finally {
            loading = false
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Reactions $emoji") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (names.isNotEmpty()) {
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 270.dp),
                        verticalArrangement = Arrangement.spacedBy(9.dp)) {
                        items(names) { Text(it, style = MaterialTheme.typography.bodyMedium) }
                    }
                } else if (!loading && !failed) Text("No reactions yet.")
                if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (failed) Text("Couldn’t load reactions.", color = MaterialTheme.colorScheme.error)
                if (!loading && (failed || after > 0)) TextButton(onClick = { request++ }) {
                    Text(if (failed) "Try again" else "Show more")
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}
