package chat.supersimple.app.panels

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.Tag
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import chat.supersimple.app.chat.ChatAvatar
import chat.supersimple.app.chat.ChatConversation
import chat.supersimple.app.chat.ChatConversationIcon
import chat.supersimple.app.chat.ChatIconButton
import chat.supersimple.app.chat.ChatKind
import chat.supersimple.app.chat.ChatPerson
import chat.supersimple.app.data.ChatApi
import chat.supersimple.app.data.person
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

@Composable
internal fun RecipientPanel(workspace: Long, api: ChatApi, self: ChatPerson?, open: (Long) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var pickedIds by rememberSaveable { mutableStateOf(longArrayOf()) }
    var pickedNames by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var body by rememberSaveable { mutableStateOf("") }
    var attemptKey by rememberSaveable { mutableStateOf("") }
    var nonce by rememberSaveable { mutableStateOf("") }
    var conversation by remember { mutableStateOf(0L) }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val coroutine = rememberCoroutineScope()
    val feed = rememberPanelFeed(workspace, query, debounce = 180) { cursor ->
        api.get(panelPath("/w/$workspace/members/dm", "q" to query.trim(), "after" to cursor)).panelPage("members")
    }
    LaunchedEffect(pickedIds) {
        conversation = 0
        if (pickedIds.isNotEmpty()) {
            try {
                conversation = api.post(
                    "/w/$workspace/direct-messages/lookup",
                    panelObject("users" to JSONArray(pickedIds.sorted())),
                ).optLong("id")
            } catch (problem: CancellationException) {
                throw problem
            } catch (_: Exception) {
                // Opening the conversation retries recipient validation.
            }
        }
    }
    Column(Modifier.fillMaxSize()) {
        if (self != null && self.id > 0 && pickedIds.isEmpty()) {
            PanelRow(
                "Message yourself", "Keep notes and files for yourself",
                onClick = if (busy) null else ({
                    busy = true
                    error = ""
                    coroutine.launch {
                        try {
                            val result = api.post("/w/$workspace/settings/dm", panelObject("user" to self.id))
                            open(result.getLong("id"))
                        } catch (problem: CancellationException) {
                            throw problem
                        } catch (problem: Exception) {
                            error = problem.localizedMessage ?: "Couldn’t open your personal conversation."
                        } finally {
                            busy = false
                        }
                    }
                }),
                leading = { ChatAvatar(self) },
                trailing = { Icon(Icons.Outlined.ChevronRight, null) },
            )
        }
        PanelSearch(query, { query = it.take(80) }, "Find a teammate")
        if (pickedIds.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                pickedNames.forEachIndexed { index, name ->
                    FilterChip(
                        selected = true,
                        enabled = !busy,
                        onClick = {
                            pickedIds = pickedIds.filterIndexed { i, _ -> i != index }.toLongArray()
                            pickedNames = ArrayList(pickedNames.filterIndexed { i, _ -> i != index })
                            error = ""
                        },
                        label = { Text(name) },
                        trailingIcon = { Icon(Icons.Outlined.Close, "Remove $name", Modifier.size(14.dp)) },
                    )
                }
            }
        }
        PanelFeedList(feed, Icons.Outlined.Group, "No matching teammates", modifier = Modifier.weight(1f).fillMaxWidth()) { row ->
            val person = row.directoryPerson(api, workspace, feed.data.panelFlag("show_display"))
            val selected = person.id in pickedIds
            PanelRow(
                person.name,
                row.panelText("job_title", "Workspace member"),
                onClick = if (busy) null else ({
                    error = ""
                    if (selected) {
                        val index = pickedIds.indexOf(person.id)
                        pickedIds = pickedIds.filterIndexed { i, _ -> i != index }.toLongArray()
                        pickedNames = ArrayList(pickedNames.filterIndexed { i, _ -> i != index })
                    } else if (pickedIds.size < 8) {
                        pickedIds += person.id
                        pickedNames = ArrayList(pickedNames + person.name)
                        query = ""
                    } else {
                        error = "A group message can have up to nine people."
                    }
                }),
                leading = { ChatAvatar(person, showPresence = true) },
                trailing = {
                    if (selected) Icon(Icons.Outlined.Check, "Selected")
                    else Icon(Icons.Outlined.Add, null, tint = MaterialTheme.colorScheme.primary)
                },
            )
        }
        if (pickedIds.isNotEmpty()) {
            OutlinedTextField(
                body, { body = it.take(32000) },
                Modifier.fillMaxWidth().padding(horizontal = 14.dp),
                enabled = !busy,
                placeholder = { Text("Write a message") },
                maxLines = 4,
            )
        }
        if (error.isNotBlank()) PanelError(error)
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        Button(
            enabled = pickedIds.isNotEmpty() && !busy,
            modifier = Modifier.align(Alignment.End).padding(14.dp),
            onClick = {
                val users = pickedIds.sorted()
                val message = body.trim()
                val signature = users.joinToString(",") + "\n" + message
                if (signature != attemptKey) {
                    attemptKey = signature
                    nonce = UUID.randomUUID().toString()
                }
                busy = true
                error = ""
                coroutine.launch {
                    try {
                        val channel = api.post("/w/$workspace/settings/dm", panelObject("users" to JSONArray(users))).optLong("id")
                        check(channel > 0) { "Couldn’t open the conversation." }
                        if (message.isNotBlank()) {
                            api.post("/w/$workspace/c/$channel/messages/send", panelObject("body" to message, "nonce" to nonce))
                        }
                        open(channel)
                    } catch (problem: CancellationException) {
                        throw problem
                    } catch (problem: Exception) {
                        error = problem.localizedMessage ?: "Couldn’t start the conversation."
                    } finally {
                        busy = false
                    }
                }
            },
        ) {
            Text(if (body.isNotBlank()) "Send message" else if (conversation > 0) "Open conversation" else "Start conversation")
        }
    }
}

@Composable
internal fun NewChannelPanel(workspace: Long, api: ChatApi, open: (Long) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    var topic by rememberSaveable { mutableStateOf("") }
    var private by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val valid = NewChannelName.matches(name.trim())
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(13.dp),
    ) {
        OutlinedTextField(
            value = name,
            onValueChange = { name = it.trimStart('#').take(80) },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Channel name") },
            prefix = { Text("#") },
            supportingText = { Text("Use lowercase letters, numbers, hyphens, or underscores.") },
            singleLine = true,
            enabled = !busy,
            isError = name.isNotEmpty() && !valid,
        )
        OutlinedTextField(
            topic, { topic = it.take(300) },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Description") },
            minLines = 2,
            maxLines = 4,
            enabled = !busy,
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("Private channel", style = MaterialTheme.typography.titleSmall)
                Text("Only invited teammates can find and join it.", style = MaterialTheme.typography.bodyMedium)
            }
            Switch(checked = private, onCheckedChange = { private = it }, enabled = !busy)
        }
        if (error.isNotBlank()) PanelError(error)
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        Button(
            modifier = Modifier.align(Alignment.End),
            enabled = valid && !busy,
            onClick = {
                busy = true
                error = ""
                scope.launch {
                    try {
                        val id = api.post(
                            "/w/$workspace/settings/channel",
                            panelObject("name" to name.trim(), "topic" to topic.trim(), "private" to private),
                        ).optLong("id")
                        check(id > 0) { "Couldn’t create the channel." }
                        open(id)
                    } catch (problem: CancellationException) {
                        throw problem
                    } catch (problem: Exception) {
                        error = problem.localizedMessage ?: "Couldn’t create the channel."
                    } finally {
                        busy = false
                    }
                }
            },
        ) { Text("Create channel") }
    }
}

@Composable
internal fun DirectoryPanel(workspace: Long, api: ChatApi, channels: Boolean, open: (Long) -> Unit, auxiliary: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf("all") }
    var isGuest by remember { mutableStateOf(true) }
    LaunchedEffect(api, workspace, channels) {
        try {
            isGuest = api.get(panelPath("/w/$workspace/panels/${if (channels) "channels" else "people"}")).panelText("role") == "guest"
        } catch (problem: CancellationException) {
            throw problem
        } catch (_: Exception) {
            // Leave management actions hidden until workspace access is known.
        }
    }
    val feed = rememberPanelFeed(workspace, channels, query, filter, debounce = 180) { cursor ->
        val endpoint = if (channels) "/w/$workspace/channels" else "/w/$workspace/members/people"
        api.get(panelPath(endpoint, "q" to query.trim(), "after" to cursor, "filter" to filter)).panelPage("members")
    }
    Column(Modifier.fillMaxSize()) {
        PanelSearch(query, { query = it.take(80) }, if (channels) "Find a channel" else "Find a teammate")
        if (!isGuest) {
            TextButton(onClick = auxiliary, modifier = Modifier.align(Alignment.End).padding(horizontal = 14.dp)) {
                Text(if (channels) "Create channel" else "User groups")
            }
        }
        if (channels) {
            PanelFilters(listOf("all" to "All", "joined" to "Joined", "public" to "Public", "private" to "Private"), filter) { filter = it }
        }
        PanelFeedList(
            feed,
            if (channels) Icons.Outlined.Tag else Icons.Outlined.Group,
            if (channels) "No matching channels" else "No matching teammates",
        ) { row ->
            val id = row.optLong("id")
            if (channels) {
                val channel = row.directoryConversation(api, workspace)
                PanelRow(
                    channel.name,
                    channel.topic.ifBlank { if (channel.kind == ChatKind.Private) "Private channel" else "Public channel" },
                    onClick = { open(id) },
                    leading = { ChatConversationIcon(channel) },
                    trailing = {
                        if (channel.joined) Icon(Icons.Outlined.Check, "Joined", tint = MaterialTheme.colorScheme.primary)
                        else Icon(Icons.Outlined.ChevronRight, null)
                    },
                )
            } else {
                val person = row.directoryPerson(api, workspace, feed.data.panelFlag("show_display"))
                PanelRow(
                    person.name,
                    row.panelText("job_title", if (row.panelText("role") == "guest") "Guest" else "Workspace member"),
                    onClick = { open(id) },
                    leading = { ChatAvatar(person, showPresence = true) },
                    trailing = { Icon(Icons.Outlined.ChevronRight, null) },
                )
            }
        }
    }
}

@Composable
internal fun GroupDirectoryPanel(workspace: Long, api: ChatApi, group: Long, onGroup: (Long) -> Unit, onPerson: (Long) -> Unit) {
    val feed = rememberPanelFeed(workspace, group) { cursor ->
        if (group == 0L) api.get(panelPath("/w/$workspace/panels/groups", "after" to cursor)).panelPage("groups")
        else api.get(panelPath("/w/$workspace/members/group", "after" to cursor, "target" to group)).panelPage("members")
    }
    PanelFeedList(feed, Icons.Outlined.Group, if (group > 0) "No group members" else "No user groups") { row ->
        if (group == 0L) {
            val count = row.optInt("members")
            val canOpen = feed.data.panelFlag("can_manage")
            PanelRow(
                "@${row.panelText("name")}", "$count ${if (count == 1) "member" else "members"}",
                onClick = if (canOpen) ({ onGroup(row.optLong("id")) }) else null,
                leading = { Icon(Icons.Outlined.Group, null, tint = MaterialTheme.colorScheme.primary) },
                trailing = { if (canOpen) Icon(Icons.Outlined.ChevronRight, null) },
            )
        } else {
            val person = row.directoryPerson(api, workspace, feed.data.panelFlag("show_display"))
            PanelRow(
                person.name, row.panelText("job_title", "Workspace member"),
                onClick = { onPerson(person.id) },
                leading = { ChatAvatar(person, showPresence = true) },
            )
        }
    }
}

@Composable
internal fun PanelError(error: String) {
    Text(
        error, Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
        color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium,
    )
}

internal fun JSONObject.directoryPerson(api: ChatApi, workspace: Long, preferDisplay: Boolean): ChatPerson {
    val id = optLong("id")
    val profileWorkspace = optLong("profile_ws", workspace).takeIf { it > 0 } ?: workspace
    val realName = panelText("name", "Teammate")
    val name = if (preferDisplay) panelText("display_name", realName) else realName
    return api.person(this, profileWorkspace, id).copy(name = name)
}

internal fun JSONObject.directoryConversation(api: ChatApi, workspace: Long): ChatConversation {
    val name = panelText("name", "Conversation")
    val kind = when (panelText("kind")) {
        "dm" -> ChatKind.Direct
        "private" -> ChatKind.Private
        else -> ChatKind.Channel
    }
    val avatar = optLong("avatar_user").takeIf { it > 0 }?.let { api.person(this, workspace, it).copy(name = name) }
    return ChatConversation(
        id = optLong("id"), name = name, kind = kind, topic = panelText("topic"),
        joined = panelFlag("joined"), directPerson = avatar,
    )
}

private val NewChannelName = Regex("[a-z0-9][a-z0-9_-]{0,79}")
