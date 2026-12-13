package chat.supersimple.app.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import chat.supersimple.app.ChatApplication
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.IOException
import java.util.Collections

@Composable
internal fun ChatSections(
    state: ChatUiState,
    conversation: ChatConversation?,
    onDismiss: () -> Unit,
    onChanged: () -> Unit,
) {
    val workspace = state.workspace?.id ?: return
    val app = LocalContext.current.applicationContext as ChatApplication
    val api = app.api.value
    val session = api.sessionBinding ?: return
    if (api.origin != state.messageLinkBase) return
    val scope = rememberCoroutineScope()
    var sections by remember(workspace) { mutableStateOf(state.sections) }
    var editing by remember(workspace) { mutableStateOf<ChatSection?>(null) }
    var deleting by remember(workspace) { mutableStateOf(false) }
    var name by remember(workspace) { mutableStateOf("") }
    var error by remember(workspace) { mutableStateOf("") }
    var busy by remember(workspace) { mutableStateOf(false) }
    LaunchedEffect(state.sections) { sections = state.sections }

    fun write(action: String, fields: JSONObject, done: (JSONObject) -> Unit) {
        if (busy || !state.online || app.api.value !== api || api.sessionBinding != session) return
        busy = true
        error = ""
        scope.launch {
            try {
                val result = api.post("/w/$workspace/settings/$action", fields)
                if (app.api.value === api && api.sessionBinding == session) {
                    done(result)
                    onChanged()
                }
            } catch (failure: IOException) {
                error = failure.message ?: "Couldn’t update the section."
            } finally {
                busy = false
            }
        }
    }

    val selected = editing
    val title = when {
        conversation != null -> "Move ${conversation.name} to section"
        deleting -> "Delete section?"
        selected?.id == 0L -> "New section"
        selected != null -> "Rename section"
        else -> "Organize sections"
    }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when {
                    conversation != null -> {
                        val choices = listOf(ChatSection(0, "Default section")) + sections
                        LazyColumn(Modifier.heightIn(max = 300.dp)) {
                            itemsIndexed(choices, key = { _, section -> section.id }) { _, section ->
                                val current = conversation.sectionId == section.id
                                Row(Modifier.fillMaxWidth().clickable(enabled = !busy, role = Role.Button) {
                                    if (current) onDismiss()
                                    else write("place", JSONObject().put("channel", conversation.id).put("id", section.id)) { onDismiss() }
                                }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(section.name, Modifier.weight(1f))
                                    if (current) Icon(Icons.Outlined.Check, "Current section")
                                }
                            }
                        }
                    }
                    deleting -> Text("Conversations in ${selected?.name} will return to their default sections.")
                    selected != null -> OutlinedTextField(name, { name = it.take(50) }, enabled = !busy,
                        label = { Text("Section name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    sections.isEmpty() -> Text("Create a section to group conversations on Home.")
                    else -> LazyColumn(Modifier.heightIn(max = 300.dp)) {
                        itemsIndexed(sections, key = { _, section -> section.id }) { index, section ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(section.name, Modifier.weight(1f).clickable(enabled = !busy, role = Role.Button,
                                    onClickLabel = "Rename ${section.name}") {
                                    editing = section
                                    name = section.name
                                    error = ""
                                }.padding(vertical = 12.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                                listOf(-1, 1).forEach { direction ->
                                    val target = index + direction
                                    val up = direction < 0
                                    IconButton(enabled = target in sections.indices && !busy, onClick = {
                                        write("section-order", JSONObject().put("id", section.id).put("direction", direction)) {
                                            val order = sections.toMutableList()
                                            if (index in order.indices && target in order.indices && order[index].id == section.id) {
                                                Collections.swap(order, index, target)
                                                sections = order
                                            }
                                        }
                                    }) {
                                        Icon(if (up) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
                                            "Move ${section.name} ${if (up) "up" else "down"}")
                                    }
                                }
                            }
                        }
                    }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
                if (!state.online) Text("Connect to update sections.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            when {
                conversation != null -> TextButton(onClick = onDismiss, enabled = !busy) { Text("Done") }
                deleting && selected != null -> TextButton(enabled = !busy && state.online, onClick = {
                    write("section-delete", JSONObject().put("id", selected.id)) {
                        sections = sections.filterNot { it.id == selected.id }
                        editing = null
                        deleting = false
                    }
                }) { Text("Delete section", color = MaterialTheme.colorScheme.error) }
                selected != null -> TextButton(enabled = name.isNotBlank() && !busy && state.online, onClick = {
                    val label = name.trim()
                    write("section", JSONObject().put("id", selected.id).put("name", label)) { result ->
                        if (selected.id == 0L) {
                            val id = result.optLong("id")
                            if (id > 0) sections = sections + ChatSection(id, label)
                        } else sections = sections.map { if (it.id == selected.id) it.copy(name = label) else it }
                        editing = null
                    }
                }) { Text(if (selected.id == 0L) "Create" else "Save") }
                else -> TextButton(enabled = !busy && state.online, onClick = {
                    editing = ChatSection(0, "")
                    name = ""
                    error = ""
                }) { Text("New section") }
            }
        },
        dismissButton = {
            when {
                conversation != null -> Unit
                deleting -> TextButton(enabled = !busy, onClick = { deleting = false; error = "" }) { Text("Cancel") }
                selected != null -> Row {
                    if (selected.id > 0) TextButton(enabled = !busy && state.online, onClick = { deleting = true; error = "" }) {
                        Text("Delete", color = MaterialTheme.colorScheme.error)
                    }
                    TextButton(enabled = !busy, onClick = { editing = null; error = "" }) { Text("Cancel") }
                }
                else -> TextButton(enabled = !busy, onClick = onDismiss) { Text("Done") }
            }
        },
    )
}
