package chat.supersimple.app.chat

import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import chat.supersimple.app.ChatApplication
import chat.supersimple.app.data.objects
import kotlinx.coroutines.delay
import java.io.IOException

private val CommandPrefix = Regex("/[a-z0-9_-]{0,80}")
private data class CommandSuggestion(val command: String, val name: String, val hint: String)

@Composable
internal fun ChatCommandSuggestions(workspace: Long, scope: ChatScope, origin: String, prefix: String, onCommand: (String) -> Unit) {
    if (workspace <= 0 || !CommandPrefix.matches(prefix)) return
    val app = LocalContext.current.applicationContext as ChatApplication
    val api = app.api.value
    if (api.origin != origin) return
    var suggestions by remember(api, workspace, scope, prefix) { mutableStateOf(emptyList<CommandSuggestion>()) }
    LaunchedEffect(api, workspace, scope, prefix) {
        delay(150)
        val binding = api.sessionBinding
        try {
            val options = api.array("/w/$workspace/c/${scope.conversationId}/commands?q=${Uri.encode(prefix)}")
            if (app.api.value === api && api.sessionBinding == binding) suggestions = options.objects().mapNotNull {
                val command = it.optString("command")
                if (CommandPrefix.matches(command) && command.length > 1) {
                    CommandSuggestion(command, it.optString("name"), it.optString("hint"))
                } else null
            }
        } catch (_: IOException) {
            suggestions = emptyList()
        }
    }
    if (suggestions.isEmpty()) return
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 185.dp)) {
        items(suggestions, key = { it.command }) { item ->
            Column(Modifier.fillMaxWidth().clickable(role = Role.Button) { onCommand(item.command) }
                .padding(horizontal = 14.dp, vertical = 8.dp)) {
                Text(listOf(item.command, item.hint).filter(String::isNotBlank).joinToString(" "),
                    style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                if (item.name.isNotBlank()) Text(item.name, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
