package chat.supersimple.app.panels

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.text.HtmlCompat
import chat.supersimple.app.chat.ChatAvatar
import chat.supersimple.app.chat.ChatConversationIcon
import chat.supersimple.app.chat.ChatIconButton
import chat.supersimple.app.chat.ChatWorkspaceIcon
import chat.supersimple.app.chat.appsPath
import chat.supersimple.app.data.ChatApi
import chat.supersimple.app.data.ChatApiException
import chat.supersimple.app.data.conversation
import chat.supersimple.app.data.flag
import chat.supersimple.app.data.obj as fields
import chat.supersimple.app.data.text
import chat.supersimple.app.data.objects as wireObjects
import chat.supersimple.app.data.person
import chat.supersimple.app.data.workspace
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WorkspaceManagement(data: JSONObject, workspaceName: String, base: String, api: ChatApi, actions: ManageActions) {
    val workspace = data.values("workspace").firstOrNull() ?: JSONObject()
    val workspaceId = workspace.optLong("id")
    val context = LocalContext.current
    var web by remember(api, workspaceId) { mutableStateOf("/?w=$workspaceId&view=settings&tab=") }
    LaunchedEffect(api, workspaceId) {
        try {
            val state = api.get("$base/state?presence=0")
            val key = state.values("workspaces").firstOrNull { it.optLong("id") == workspaceId }?.text("url_key")
            if (key?.matches(Regex("[a-f0-9]{10}")) == true) web = "/app/$key/settings/"
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Workspace navigation also accepts the numeric ID in the query string.
        }
    }
    var name by remember(workspace) { mutableStateOf(workspace.text("name", workspaceName)) }
    var color by remember(workspace) { mutableStateOf(workspace.text("color", "harbor")) }
    var editMinutes by remember(workspace) { mutableStateOf(workspace.optLong("message_edit_minutes").toString()) }
    var inviteEmail by remember { mutableStateOf("") }
    var inviteLink by remember { mutableStateOf<String?>(null) }
    val icon = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) actions.run("Workspace icon updated") {
            api.upload("$base/icon", context.contentResolver, uri, 1024L * 1024, multipart = false)
        }
    }
    ManageCard("Workspace appearance") {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            ChatWorkspaceIcon(api.workspace(workspace, 0), 50.dp)
            Column {
                Text(workspace.text("name", workspaceName), style = MaterialTheme.typography.titleMedium)
                Text("Workspace icon", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        FlowRow {
            TextButton(enabled = !actions.busy, onClick = { icon.launch("image/*") }) { Text("Change icon") }
            if (workspace.optLong("icon_version") > 0) TextButton(enabled = !actions.busy, onClick = {
                actions.run("Workspace icon removed") { api.post("$base/settings/icon-remove") }
            }) { Text("Remove icon") }
        }
        ManageField("Workspace name", name, { name = it }, 80)
        ManageChoice("Accent color", color, palettes) { color = it }
        Button(enabled = !actions.busy && name.isNotBlank(), onClick = {
            actions.run("Workspace appearance updated") { api.post("$base/settings/appearance", fields("name" to name.trim(), "color" to color)) }
        }) { Text("Save appearance") }
    }
    ManageCard("Invite a teammate") {
        ManageField("Email address", inviteEmail, { inviteEmail = it }, 254, keyboard = KeyboardType.Email)
        Button(enabled = !actions.busy && inviteEmail.isNotBlank(), onClick = {
            actions.run("Invitation ready", refresh = false) {
                val result = api.post("$base/settings/invite", fields("email" to inviteEmail.trim(), "role" to "member"))
                inviteLink = api.url(result.getString("url"))
                inviteEmail = ""
            }
        }) { Text("Create invitation link") }
        inviteLink?.let { link ->
            Text("The link expires in seven days.")
            TextButton(onClick = {
                val share = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, link)
                context.startActivity(Intent.createChooser(share, "Share invitation"))
            }) { Text("Share link") }
        }
    }
    ManageCard("Message editing") {
        ManageField("Edit window in minutes", editMinutes, { editMinutes = it.filter(Char::isDigit) }, 10,
            keyboard = KeyboardType.Number)
        Text("Enter 0 to disable message editing.", style = MaterialTheme.typography.bodySmall)
        Button(enabled = !actions.busy && editMinutes.toIntOrNull() != null, onClick = {
            actions.run("Message edit window updated") {
                api.post("$base/settings/edit-window", fields("minutes" to editMinutes.toInt()))
            }
        }) { Text("Save edit window") }
    }
    ManageCard("More workspace settings on the web") {
        listOf("members" to "Members and roles", "invitations" to "Pending invitations", "signup" to "Signup links",
            "apps" to "Apps", "integrations" to "Integrations", "data" to "Data management", "audit" to "Audit log").forEach { (tab, title) ->
            ManageLink(title) { actions.browse(context, api.url(web + tab)) }
        }
        Text(api.origin, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
    }
}

private data class ChannelConfirmation(val title: String, val detail: String, val button: String, val apply: () -> Unit)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChannelManagement(
    data: JSONObject,
    workspace: Long,
    workspaceKey: String,
    id: Long,
    base: String,
    api: ChatApi,
    actions: ManageActions,
    onOpenConversation: (Long) -> Unit,
    onOpenMessage: (Long, Long) -> Unit,
    onOpenThread: (Long, Long, Long) -> Unit,
    onOpenProfile: (Long) -> Unit,
    onBack: () -> Unit,
) {
    val channel = data.optJSONObject("channel") ?: JSONObject()
    val path = "$base/c/$id"
    val context = LocalContext.current
    val dm = channel.text("kind") == "dm"
    val privateChannel = channel.text("kind") == "private"
    val archived = channel.optLong("archived") > 0
    val joined = channel.flag("joined")
    val locked = channel.optLong("auto_join") == 1L
    val manage = data.flag("can_manage") && !dm
    val canAdmin = data.flag("can_admin")
    val title = channel.text("name", "Conversation")
    val conversation = api.conversation(channel, workspace, emptyMap(), canAdmin)
    val viewer = data.optLong("viewer")
    val showDisplayName = data.flag("show_display")
    fun openProfile(user: Long) = onOpenProfile(if (user == viewer) 0 else user)
    var editing by remember(id) { mutableStateOf(false) }
    var confirm by remember(id) { mutableStateOf<ChannelConfirmation?>(null) }
    var members by remember(id) { mutableStateOf<String?>(null) }
    var showPins by remember(id) { mutableStateOf(false) }
    var newName by remember(channel) { mutableStateOf(title) }
    var topic by remember(channel) { mutableStateOf(channel.text("topic")) }
    var posting by remember(channel) { mutableStateOf(channel.text("posting", "everyone")) }
    var muted by remember(api, id) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(api, id, joined, archived) {
        if (!joined || archived) return@LaunchedEffect
        try {
            muted = api.get("$path/notification").optBoolean("muted")
        } catch (error: CancellationException) {
            throw error
        } catch (_: ChatApiException) {
            // Conversation notification settings may be unavailable on older servers.
        } catch (_: java.io.IOException) {
            // This control requires a connection to load the current value.
        }
    }
    fun change(action: String, message: String, leave: Boolean = false, values: JSONObject = JSONObject()) {
        actions.run(message, refresh = !leave) {
            api.post("$path/details/$action", values)
            if (leave) onBack()
        }
    }
    ManageCard("") {
        val person = conversation.directPerson
        val profileLink = if (person != null) {
            Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClickLabel = "View profile", role = Role.Button) {
                openProfile(person.id)
            }.padding(vertical = 4.dp)
        } else Modifier
        Row(
            Modifier.fillMaxWidth().then(profileLink),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ChatConversationIcon(conversation, 48.dp)
            Column(Modifier.weight(1f)) {
                Text(if (dm) title else "#$title", style = MaterialTheme.typography.titleLarge)
                Text(when {
                    dm && channel.flag("group_dm") -> "Group message"
                    dm -> "Direct message"
                    archived -> "Archived channel"
                    privateChannel -> "Private channel"
                    else -> "Public channel"
                }, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            }
            if (person != null) ProfileChevron()
        }
        channel.text("topic").takeIf { it.isNotBlank() }?.let { Text(it) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (joined || dm || archived) TextButton(onClick = { onOpenConversation(id) }) { Text("Open conversation") }
            if (joined) TextButton(enabled = !actions.busy, onClick = { change("mark-read", "Marked as read") }) { Text("Mark as read") }
            if (!joined && !dm && !privateChannel && !archived && data.text("role") != "guest") {
                Button(enabled = !actions.busy, onClick = { change("join", "Joined channel") }) { Text("Join channel") }
            }
        }
    }
    if (joined && !archived) muted?.let { value ->
        ManageCard("Notifications") {
            ManageSwitch("Mute conversation", value) { enabled ->
                actions.run(message = null, refresh = false) {
                    api.post("$path/notification", fields("muted" to enabled))
                    muted = enabled
                }
            }
        }
    }
    if (joined && !archived && !dm) appsPath(workspaceKey,id)?.let { appPath ->
        ManageCard("Apps") {
            ManageLink("Apps in this channel") { actions.browse(context,api.url(appPath)) }
        }
    }
    ManageCard("Members · ${data.optLong("member_count")}") {
        data.values("members").forEach { person ->
            ConversationMember(person, workspace, api, showDisplayName, viewer, ::openProfile)
        }
        if (data.optLong("member_count") > data.values("members").size || manage) {
            FlowRow {
                TextButton(onClick = { members = "channel" }) { Text("View members") }
                if (manage && !archived) TextButton(onClick = { members = "channel-add" }) { Text("Add people") }
            }
        }
    }
    val resources = data.optJSONObject("resources")
    if (joined && !archived && resources != null) {
        val entries = resources.values("items")
        ManageCard("Links and pins") {
            TextButton(onClick = { showPins = true }) { Text("Pinned messages · ${resources.optInt("pins")}") }
            if (!dm) ChannelBookmarks(entries, "$path/resources", api, actions)
        }
    }
    val recordings = data.values("recordings")
    if (recordings.isNotEmpty()) ManageCard("Call recordings") {
        recordings.forEach { file ->
            val name = file.text("name", "Call recording")
            TextButton(enabled = !actions.busy, onClick = {
                actions.run(message = null, refresh = false) {
                    val target = api.cacheFile(context, "/files/${file.getString("public_id")}", name)
                    val intent = Intent(Intent.ACTION_VIEW).setDataAndType(target, "video/webm")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    context.startActivity(intent)
                }
            }) { Text(name) }
        }
    }
    if (manage || dm || (joined && !locked)) ManageCard("Conversation settings") {
        if (manage && !archived) TextButton(onClick = { editing = true }) { Text("Edit channel") }
        if (data.flag("can_convert") && !archived) TextButton(onClick = {
            newName = ""
            editing = true
        }) { Text("Convert to private channel") }
        if (manage && canAdmin && !privateChannel && !archived && !locked) TextButton(onClick = {
            confirm = ChannelConfirmation("Make channel private?", "Only members will be able to open this channel.", "Make private") {
                change("make-private", "Channel is now private")
            }
        }) { Text("Make channel private") }
        if (dm) TextButton(onClick = {
            confirm = ChannelConfirmation("Close direct message?", "You can still find the conversation in search.", "Close") {
                change("hide", "Direct message closed", leave = true)
            }
        }) { Text("Close direct message") }
        if (!dm && joined && !archived && !locked) TextButton(onClick = {
            confirm = ChannelConfirmation("Leave #$title?", "The channel will be removed from your conversations.", "Leave") {
                change("leave", "Channel left", leave = true)
            }
        }) { Text("Leave channel") }
        if (manage && !archived && !locked) TextButton(onClick = {
            confirm = ChannelConfirmation("Archive #$title?", "Members will still be able to read its history.", "Archive") {
                change("archive", "Channel archived")
            }
        }) { Text("Archive channel") }
        if (manage && archived) TextButton(onClick = { change("restore", "Channel restored") }) { Text("Restore channel") }
        if (manage && archived && canAdmin) TextButton(onClick = {
            confirm = ChannelConfirmation("Delete #$title?", "This permanently deletes the channel and its messages.", "Delete") {
                change("delete", "Channel deleted", leave = true)
            }
        }) { Text("Delete channel", color = MaterialTheme.colorScheme.error) }
    }
    confirm?.let { entry ->
        ManageConfirmation(entry.title, entry.detail, entry.button, { confirm = null }) {
            confirm = null
            entry.apply()
        }
    }
    if (editing) AlertDialog(onDismissRequest = { editing = false }, title = { Text(if (dm) "Convert to private channel" else "Edit channel") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ManageField("Channel name", newName, { newName = it }, 80)
                if (dm) Text("New members will be able to see the conversation history.") else {
                    ManageField("Description", topic, { topic = it }, 300, multiline = true)
                    ManageChoice("Who can post", posting, listOf("everyone" to "Everyone", "managers" to "Managers",
                        "selected" to "Selected members")) { posting = it }
                }
            }
        }, confirmButton = {
            Button(enabled = !actions.busy && newName.matches(Regex("[a-z0-9][a-z0-9_-]{0,79}")), onClick = {
                val payload = if (dm) fields("name" to newName) else fields("name" to newName, "topic" to topic, "posting" to posting)
                actions.run(if (dm) "Private channel created" else "Channel updated") {
                    api.post("$path/details/${if (dm) "convert" else "update"}", payload)
                    editing = false
                }
            }) { Text(if (dm) "Convert" else "Save") }
        }, dismissButton = { TextButton(onClick = { editing = false }) { Text("Cancel") } })
    members?.let { mode ->
        ChannelMembers(mode, base, id, workspace, viewer, showDisplayName, manage && !archived, locked, api, actions,
            onOpenProfile = ::openProfile) { members = null }
    }
    if (showPins) ChannelPins(path, api, actions, onClose = { showPins = false }) { message, thread ->
        showPins = false
        if (thread > 0) onOpenThread(id, thread, message) else onOpenMessage(id, message)
    }
}

@Composable
private fun ProfileChevron() {
    Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, Modifier.size(20.dp),
        tint = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun ConversationMember(
    row: JSONObject,
    workspace: Long,
    api: ChatApi,
    showDisplayName: Boolean,
    viewer: Long,
    onOpenProfile: (Long) -> Unit,
    onManage: (() -> Unit)? = null,
) {
    val person = api.person(row, workspace)
    val name = if (showDisplayName) row.text("display_name").ifBlank { person.name } else person.name
    val role = when {
        row.flag("manager") -> "Manager"
        row.text("role") == "guest" -> "Guest"
        else -> ""
    }
    PanelRow(
        title = if (person.id == viewer) "$name (you)" else name,
        subtitle = role,
        onClick = { onOpenProfile(person.id) },
        leading = { ChatAvatar(person, 34.dp, showPresence = true) },
        trailing = {
            if (onManage != null) ChatIconButton(Icons.Outlined.MoreVert, "Manage $name", onManage)
            else ProfileChevron()
        },
    )
}

@Composable
private fun ChannelMembers(
    mode: String,
    base: String,
    id: Long,
    workspace: Long,
    viewer: Long,
    showDisplayName: Boolean,
    manage: Boolean,
    locked: Boolean,
    api: ChatApi,
    actions: ManageActions,
    onOpenProfile: (Long) -> Unit,
    close: () -> Unit,
) {
    var query by remember(mode, id) { mutableStateOf("") }
    var page by remember(mode, id) { mutableStateOf(0L) }
    var next by remember(mode, id) { mutableStateOf(0L) }
    var changed by remember(mode, id) { mutableStateOf(0) }
    var result by remember(mode, id) { mutableStateOf(emptyList<JSONObject>()) }
    var error by remember(mode, id) { mutableStateOf<String?>(null) }
    var selected by remember(mode, id) { mutableStateOf<JSONObject?>(null) }
    val adding = mode == "channel-add"
    LaunchedEffect(mode, id, query, page, changed) {
        error = null
        delay(180)
        try {
            val data = api.get("$base/members/$mode?data=1&target=$id&after=$page&q=${Uri.encode(query.trim())}")
            val entries = data.values("members")
            result = if (page > 0 && entries.none { entry -> result.any { it.optLong("id") == entry.optLong("id") } })
                result + entries else entries
            next = data.optLong("next")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            error = failure.message ?: "Members could not be loaded."
        }
    }
    fun update(action: String, user: Long, manager: Boolean? = null) {
        val body = fields("user" to user)
        if (manager != null) body.put("manager", manager)
        actions.run("Channel members updated") {
            api.post("$base/c/$id/details/$action", body)
            selected = null
            page = 0
            changed++
        }
    }
    AlertDialog(onDismissRequest = close, title = { Text(if (adding) "Add people" else "Channel members") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            ManageField("Find a teammate", query, { query = it; page = 0 }, 160)
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Column(Modifier.heightIn(max = 335.dp).verticalScroll(rememberScrollState())) {
                result.forEach { person ->
                    val own = person.optLong("id") == viewer
                    if (adding) {
                        val name = person.text("display_name").ifBlank { person.text("name", "Member") }
                        TextButton(enabled = !actions.busy && !own, onClick = { update("add", person.optLong("id")) }) {
                            Text(name)
                        }
                    } else {
                        ConversationMember(person, workspace, api, showDisplayName, viewer, onOpenProfile,
                            onManage = if (!actions.busy && !own && manage) ({ selected = person }) else null)
                    }
                }
            }
            if (next > 0) TextButton(onClick = { page = next }) { Text("Load more") }
        }
    }, confirmButton = { TextButton(onClick = close) { Text("Done") } })
    selected?.let { person ->
        val user = person.optLong("id")
        AlertDialog(onDismissRequest = { selected = null }, title = { Text(person.text("name", "Member")) }, text = {
            Column {
                if (person.text("role") != "guest") TextButton(enabled = !actions.busy, onClick = {
                    update("manager", user, !person.flag("manager"))
                }) { Text(if (person.flag("manager")) "Remove manager role" else "Make channel manager") }
                if (!locked) TextButton(enabled = !actions.busy, onClick = { update("remove", user) }) { Text("Remove from channel") }
            }
        }, confirmButton = { TextButton(onClick = { selected = null }) { Text("Done") } })
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChannelBookmarks(entries: List<JSONObject>, path: String, api: ChatApi, actions: ManageActions) {
    val context = LocalContext.current
    var editing by remember(path) { mutableStateOf<JSONObject?>(null) }
    val folders = entries.filter { it.text("kind") == "folder" }
    entries.forEach { entry ->
        val label = entry.text("label", "Bookmark")
        if (entry.text("kind") == "folder") {
            TextButton(onClick = { editing = entry }) { Text("Folder · $label") }
        } else {
            val url = entry.text("url").toHttpUrlOrNull()
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(enabled = url != null, onClick = { if (url != null) actions.browse(context, url.toString()) }) { Text(label) }
                TextButton(onClick = { editing = entry }) { Text("Edit") }
            }
        }
    }
    FlowRow {
        TextButton(onClick = { editing = fields("kind" to "link") }) { Text("Add bookmark") }
        TextButton(onClick = { editing = fields("kind" to "folder") }) { Text("Add folder") }
    }
    editing?.let { entry ->
        val id = entry.optLong("id")
        val folder = entry.text("kind") == "folder"
        var title by remember(entry) { mutableStateOf(entry.text("label")) }
        var url by remember(entry) { mutableStateOf(entry.text("url")) }
        var parent by remember(entry) { mutableStateOf(entry.optLong("parent").toString()) }
        var deleting by remember(entry) { mutableStateOf(false) }
        AlertDialog(onDismissRequest = { editing = null }, title = { Text(if (folder) "Bookmark folder" else "Bookmark") }, text = {
            Column {
                ManageField("Title", title, { title = it }, 160)
                if (!folder) {
                    ManageField("Web address", url, { url = it }, 2048, keyboard = KeyboardType.Uri)
                    if (folders.isNotEmpty()) ManageChoice("Folder", parent, listOf("0" to "None") + folders.map {
                        it.optLong("id").toString() to it.text("label", "Folder")
                    }) { parent = it }
                }
                if (id > 0) TextButton(onClick = { deleting = true }) { Text("Remove") }
            }
        }, confirmButton = {
            Button(enabled = !actions.busy && title.isNotBlank() && (folder || url.toHttpUrlOrNull() != null), onClick = {
                actions.run("Bookmark saved") {
                    api.post(path, fields("action" to "save", "id" to id, "kind" to entry.text("kind"), "title" to title.trim(),
                        "parent" to parent.toLong()).apply { if (!folder) put("url", url.trim()) })
                    editing = null
                }
            }) { Text("Save") }
        }, dismissButton = { TextButton(onClick = { editing = null }) { Text("Cancel") } })
        if (deleting) ManageConfirmation("Remove ${if (folder) "folder" else "bookmark"}?", "This removes it from the channel.",
            "Remove", { deleting = false }) {
            actions.run("Bookmark removed") {
                api.post(path, fields("action" to "delete", "id" to id))
                editing = null
            }
        }
    }
}

@Composable
private fun ChannelPins(path: String, api: ChatApi, actions: ManageActions, onClose: () -> Unit, open: (Long, Long) -> Unit) {
    var pins by remember(path) { mutableStateOf<List<JSONObject>?>(null) }
    var error by remember(path) { mutableStateOf<String?>(null) }
    LaunchedEffect(path) {
        try {
            pins = api.array("$path/resources?data=1&view=pins").wireObjects().take(20)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            error = failure.message ?: "Pins could not be loaded."
        }
    }
    AlertDialog(onDismissRequest = onClose, title = { Text("Pinned messages") }, text = {
        Column(Modifier.heightIn(max = 385.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val entries = pins
            if (entries == null) Text(error ?: "Loading pins…")
            else if (entries.isEmpty()) Text("No pinned messages yet.")
            else entries.forEach { pin ->
                val message = pin.optLong("message_id")
                Text(pin.text("author", "Teammate"), style = MaterialTheme.typography.titleSmall)
                Text(HtmlCompat.fromHtml(pin.text("body_html"), HtmlCompat.FROM_HTML_MODE_COMPACT).toString().trim())
                Row {
                    TextButton(onClick = { open(message, pin.optLong("thread_id")) }) { Text("View") }
                    TextButton(enabled = !actions.busy, onClick = {
                        actions.run("Message unpinned") {
                            api.post("$path/messages/unpin", fields("id" to message))
                            pins = pins?.filterNot { it.optLong("message_id") == message }
                        }
                    }) { Text("Unpin") }
                }
            }
        }
    }, confirmButton = { TextButton(onClick = onClose) { Text("Done") } })
}
