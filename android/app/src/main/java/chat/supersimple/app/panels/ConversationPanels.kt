package chat.supersimple.app.panels

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccessTime
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import chat.supersimple.app.chat.ChatAvatar
import chat.supersimple.app.chat.ChatConversationIcon
import chat.supersimple.app.chat.ChatIconButton
import chat.supersimple.app.chat.ChatSchedulePicker
import chat.supersimple.app.chat.ChatWorkspace
import chat.supersimple.app.chat.chatDateTime
import chat.supersimple.app.data.ChatApi
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

internal typealias PanelOpen = (workspace: Long, channel: Long, thread: Long, message: Long) -> Unit

@Composable
internal fun RecentPanel(workspace: Long, api: ChatApi, visited: List<Long>, open: PanelOpen) {
    val feed = rememberPanelFeed(workspace, visited) { _ ->
        if (visited.isEmpty()) PanelPage(emptyList()) else {
            val requested = JSONArray(visited.distinct().take(12))
            PanelPage(api.array(panelPath("/recent-chats", "channels" to requested)).objects())
        }
    }
    PanelFeedList(feed, Icons.Outlined.AccessTime, "No recent chats", "Conversations you open will appear here.") { row ->
        val work = row.optLong("workspace", workspace)
        val channel = row.optJSONObject("channel")?.directoryConversation(api, work) ?: return@PanelFeedList
        PanelRow(
            channel.name, row.panelText("workspace_name"),
            onClick = { open(work, channel.id, 0, 0) },
            leading = { ChatConversationIcon(channel) },
            trailing = { Icon(Icons.Outlined.ChevronRight, null) },
        )
    }
}

@Composable
internal fun ActivityPanel(workspace: Long, api: ChatApi, workspaces: List<ChatWorkspace>, open: PanelOpen) {
    var filter by rememberSaveable { mutableStateOf("") }
    var selectedWorkspace by rememberSaveable(workspace) { mutableStateOf(workspace) }
    var supportsWorkspaceFilter by remember(api) { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var snooze by remember { mutableStateOf(false) }
    var custom by remember { mutableStateOf(false) }
    val coroutine = rememberCoroutineScope()
    val scope = if (selectedWorkspace == 0L || workspaces.any { it.id == selectedWorkspace }) selectedWorkspace else workspace
    val feed = rememberPanelFeed(workspace, scope, filter) { cursor ->
        val data = api.get(panelPath("/w/$workspace/activity", "workspace" to scope, "before" to cursor,
            "unread" to if (filter == "unread") 1 else 0))
        supportsWorkspaceFilter = data.has("workspace")
        val rows = data.optJSONArray("rows").objects()
        PanelPage(rows.take(40), rows.getOrNull(40)?.let { rows[39].optLong("id") } ?: 0, data)
    }
    val until = feed.data.optLong("snoozed_until")
    val snoozed = until > Instant.now().epochSecond
    fun runUpdate(update: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = ""
        coroutine.launch {
            try {
                update()
                feed.reload()
            } catch (problem: CancellationException) {
                throw problem
            } catch (problem: Exception) {
                error = problem.localizedMessage ?: "Couldn’t update activity."
            } finally {
                busy = false
            }
        }
    }
    fun setSnooze(through: Long) {
        snooze = false
        custom = false
        runUpdate { api.post("/w/$workspace/account/snooze", panelObject("until" to through)) }
    }
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            TextButton(enabled = !busy, onClick = { if (snoozed) setSnooze(0) else snooze = true }) {
                Text(if (snoozed) "Resume notifications" else "Snooze notifications")
            }
            TextButton(enabled = !busy && feed.data.has("rows"), onClick = {
                val route = if (scope != 0L && supportsWorkspaceFilter) "/w/$scope/activity" else "/activity"
                runUpdate { api.post(route, panelObject("id" to 0)) }
            }) { Text("Mark all as read") }
        }
        if (snoozed) Text(
            "Notifications are snoozed until ${chatDateTime(until)}.",
            Modifier.padding(horizontal = 14.dp, vertical = 5.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
        )
        PanelFilters(listOf("" to "All activity", "unread" to "Unread"), filter) {
            filter = it
            error = ""
        }
        if (supportsWorkspaceFilter && workspaces.isNotEmpty()) {
            Column(Modifier.padding(horizontal = 14.dp)) {
                val options = listOf("0" to "All workspaces") + workspaces.map { it.id.toString() to it.name }
                ManageChoice("Workspace", scope.toString(), options) {
                    selectedWorkspace = it.toLong()
                    error = ""
                }
            }
        }
        if (error.isNotBlank()) PanelError(error)
        PanelFeedList(
            feed, Icons.Outlined.NotificationsNone,
            if (filter == "unread") "You’re all caught up" else "No activity yet",
            "New activity will appear here.",
        ) { row ->
            val author = row.panelText("author", "Teammate")
            val description = ActivityReason.getOrElse(row.optInt("reason")) { ActivityReason[0] }
            val work = row.optLong("workspace_id", workspace)
            val message = row.optLong("message_id")
            val read = row.optLong("read_at") > 0
            val person = JSONObject(row.toString()).apply {
                put("id", row.optLong("avatar_user"))
                put("name", author)
            }.directoryPerson(api, work, false)
            PanelRow(
                "$author $description",
                listOf(row.panelText("workspace"), row.panelText("conversation"), panelDate(row.optLong("created")))
                    .filter { it.isNotBlank() }.joinToString(" · "),
                row.panelText("preview"),
                onClick = {
                    coroutine.launch {
                        if (!read) {
                            try {
                                api.post("/activity", panelObject("id" to row.optLong("id")))
                            } catch (problem: CancellationException) {
                                throw problem
                            } catch (problem: Exception) {
                                error = problem.localizedMessage ?: "Couldn’t mark activity as read."
                            }
                        }
                        open(work, row.optLong("channel_id"), row.optLong("thread_id"), message)
                    }
                },
                leading = { ChatAvatar(person) },
                emphasized = !read,
            )
        }
    }
    if (snooze) {
        AlertDialog(
            onDismissRequest = { snooze = false },
            title = { Text("Snooze notifications") },
            text = {
                Column {
                    listOf(1800L to "30 minutes", 3600L to "1 hour", 7200L to "2 hours", 86400L to "1 day").forEach { (duration, label) ->
                        TextButton(onClick = { setSnooze(Instant.now().epochSecond + duration) }) { Text(label) }
                    }
                    TextButton(onClick = {
                        snooze = false
                        custom = true
                    }) { Text("Custom time…") }
                }
            },
            confirmButton = { TextButton(onClick = { snooze = false }) { Text("Close") } },
        )
    }
    if (custom) {
        ChatSchedulePicker(
            initial = Instant.now().epochSecond + 3600,
            editing = true,
            dismiss = { custom = false },
            picked = ::setSnooze,
            title = "Snooze notifications",
            description = "Choose when notifications resume.",
        )
    }
}

@Composable
internal fun ThreadsPanel(workspace: Long, api: ChatApi, channels: List<Pair<String, String>>, open: PanelOpen) {
    var filter by rememberSaveable { mutableStateOf("") }
    var chosenChannel by rememberSaveable { mutableStateOf("") }
    val channel = chosenChannel.takeIf { chosen -> channels.any { it.first == chosen } }.orEmpty()
    var pending by remember { mutableStateOf(0L) }
    var error by remember { mutableStateOf("") }
    var through by remember(workspace, filter, channel) { mutableStateOf(0L) }
    val coroutine = rememberCoroutineScope()
    val feed = rememberPanelFeed(workspace, filter, channel) { cursor ->
        val data = api.get(panelPath(
            "/w/$workspace/insights/threads",
            "filter" to filter, "channel" to channel, "before" to cursor, "through" to if (cursor == 0L) 0 else through,
        ))
        if (cursor == 0L) through = data.optLong("through")
        data.panelPage("messages")
    }
    Column(Modifier.fillMaxSize()) {
        PanelFilters(listOf("" to "All threads", "unread" to "Unread", "read" to "Read"), filter) { filter = it }
        PanelChannelFilter(channels, channel) { chosenChannel = it }
        if (error.isNotBlank()) PanelError(error)
        PanelFeedList(feed, Icons.Outlined.ChatBubbleOutline, "No matching threads", "Follow a thread to keep up with its replies.") { row ->
            val channel = row.optLong("channel_id")
            val thread = row.optLong("id")
            val reply = row.optLong("latest_reply")
            val unread = row.panelFlag("unread")
            val replies = row.optInt("replies")
            val subtitle = listOf(
                row.channelLabel(),
                panelDate(row.optLong("last_reply_at")),
                "$replies ${if (replies == 1) "reply" else "replies"}",
                if (unread) "Unread" else "",
            ).filter { it.isNotBlank() }.joinToString(" · ")
            PanelRow(
                row.panelText("author", "Thread"), subtitle, row.panelText("body", "Attachment"),
                onClick = { open(workspace, channel, thread, reply) },
                leading = { PanelGlyph(Icons.Outlined.ChatBubbleOutline) },
                trailing = {
                    if (unread) ChatIconButton(Icons.Outlined.Check, "Mark thread as read", {
                        pending = thread
                        coroutine.launch {
                            try {
                                api.post("/w/$workspace/c/$channel/thread-read", panelObject("thread" to thread, "through" to reply))
                                feed.reload()
                            } catch (problem: CancellationException) {
                                throw problem
                            } catch (problem: Exception) {
                                error = problem.localizedMessage ?: "Couldn’t mark the thread as read."
                            } finally {
                                pending = 0
                            }
                        }
                    }, enabled = pending == 0L)
                },
                emphasized = unread,
            )
        }
    }
}

@Composable
internal fun SavedPanel(workspace: Long, api: ChatApi, open: PanelOpen) {
    val feed = rememberPanelFeed(workspace) { cursor ->
        val data = api.get(panelPath("/w/$workspace/insights/saved", "before" to cursor))
        val rows = data.optJSONArray("messages").objects()
        PanelPage(rows, rows.lastOrNull()?.optLong("id")?.takeIf { rows.size == 40 } ?: 0)
    }
    PanelFeedList(feed, Icons.Outlined.BookmarkBorder, "No saved messages", "Save a message from its actions menu to find it here.") { row ->
        PanelRow(
            row.panelText("author", "Message"),
            listOf(row.channelLabel(), panelDate(row.optLong("created"))).filter { it.isNotBlank() }.joinToString(" · "),
            row.panelText("body", "Attachment"),
            onClick = { open(workspace, row.optLong("channel_id"), row.optLong("thread_id"), row.optLong("id")) },
            leading = { PanelGlyph(Icons.Outlined.BookmarkBorder) },
        )
    }
}

@Composable
internal fun ArchivedPanel(workspace: Long, api: ChatApi, open: (Long) -> Unit) {
    val feed = rememberPanelFeed(workspace) { cursor ->
        api.get(panelPath("/w/$workspace/panels/archived", "after" to cursor)).panelPage("rows")
    }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val coroutine = rememberCoroutineScope()
    Column(Modifier.fillMaxSize()) {
        if (error.isNotBlank()) PanelError(error)
        PanelFeedList(feed, Icons.Outlined.FolderOpen, "No archived conversations", "Archived channels and closed direct messages appear here.") { row ->
            val channel = row.directoryConversation(api, workspace)
            val direct = row.panelText("kind") == "dm"
            PanelRow(
                channel.name, if (direct) "Closed direct message" else "Archived channel",
                leading = { ChatConversationIcon(channel) },
                trailing = {
                    TextButton(enabled = !busy, onClick = {
                        if (!direct) open(channel.id) else {
                            busy = true
                            coroutine.launch {
                                try {
                                    api.post("/w/$workspace/c/${channel.id}/details/restore")
                                    open(channel.id)
                                } catch (problem: CancellationException) {
                                    throw problem
                                } catch (problem: Exception) {
                                    error = problem.localizedMessage ?: "Couldn’t reopen the conversation."
                                } finally {
                                    busy = false
                                }
                            }
                        }
                    }) { Text(if (direct) "Reopen" else "Open") }
                },
            )
        }
    }
}

@Composable
internal fun PanelGlyph(icon: ImageVector) {
    Icon(icon, null, Modifier.size(23.dp), MaterialTheme.colorScheme.primary)
}

internal fun panelDate(seconds: Long): String = if (seconds > 0) chatDateTime(seconds) else ""

private fun JSONObject.channelLabel(): String {
    val name = panelText("channel")
    return if (panelText("kind") == "dm" || name == "Direct message" || name.isBlank()) name else "#$name"
}

private val ActivityReason = listOf(
    "posted in a channel", "posted in a channel", "replied in a thread you follow",
    "sent a direct message", "mentioned the channel", "mentioned your group", "mentioned you",
)
