package chat.supersimple.app.chat

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import chat.supersimple.app.ChatApplication
import chat.supersimple.app.data.objects
import kotlinx.coroutines.delay
import java.io.IOException

internal data class ChatMention(val token: String, val label: String, val detail: String = "", val person: ChatPerson? = null)

private val AccountMention = Regex("""@\[(.*)]\((user|group):(\d+)\)""")

private fun mentionToken(name: String, kind: String, id: Long): String {
    val safeName = name.replace("]", "").replace('\r', ' ').replace('\n', ' ')
    return "@[$safeName]($kind:$id)"
}

@Composable
internal fun chatMentions(scope: ChatScope, state: ChatUiState, query: String): List<ChatMention> {
    val app = LocalContext.current.applicationContext as ChatApplication
    val api = app.api.value
    val workspace = state.workspace?.id ?: return emptyList()
    val session = api.sessionBinding ?: return emptyList()
    if (api.origin != state.messageLinkBase) return emptyList()
    val cached = remember(state.mentions, query) {
        state.mentions.asSequence().filter { it.name.contains(query, ignoreCase = true) }.take(5)
            .map { ChatMention(mentionToken(it.name, "user", it.id), it.name, person = it) }.toList()
    }
    var loaded by remember(api, session, workspace, scope, query) { mutableStateOf<List<ChatMention>?>(null) }
    LaunchedEffect(api, session, workspace, scope, query, state.online) {
        if (!state.online || query.encodeToByteArray().size > 80) return@LaunchedEffect
        delay(150)
        try {
            val url = "/w/$workspace/c/${scope.conversationId}/mentions?data=1&q=${Uri.encode(query)}"
            val rows = api.array(url).objects()
            if (app.api.value !== api || api.sessionBinding != session) return@LaunchedEffect
            loaded = rows.mapNotNull { row ->
                val token = row.optString("token")
                val label = row.optString("label")
                val detail = row.optString("detail")
                val match = AccountMention.matchEntire(token)
                if (match == null) {
                    if (token == "@all" || token == "@here") ChatMention(token, label, detail) else null
                } else {
                    val id = match.groupValues[3].toLongOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null
                    val kind = match.groupValues[2]
                    val person = if (kind == "user") state.mentions.firstOrNull { it.id == id } ?: ChatPerson(id, label) else null
                    ChatMention(mentionToken(match.groupValues[1], kind, id), label, detail, person)
                }
            }
        } catch (_: IOException) {
            loaded = null
        }
    }
    return loaded ?: cached
}
