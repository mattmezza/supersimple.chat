package chat.supersimple.app.chat

import android.content.ActivityNotFoundException
import android.net.Uri
import android.widget.Toast
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccessTime
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tag
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatHome(state: ChatUiState, hasReleaseNotes: Boolean, onAction: (ChatAction) -> Unit) {
    var workspaceMenu by remember { mutableStateOf(false) }
    var profileMenu by remember { mutableStateOf(false) }
    var moreMenu by remember { mutableStateOf(false) }
    var organizeSections by remember { mutableStateOf(false) }
    var moveConversation by remember { mutableStateOf<ChatConversation?>(null) }
    var directOnly by rememberSaveable { mutableStateOf(false) }
    var collapsed by rememberSaveable { mutableStateOf(longArrayOf()) }
    val work = state.workspace
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val unreadOnly = state.presentation.unreadOnly
    val list = state.conversations.filter { !it.archived && (!unreadOnly || it.unread > 0) }
    val customSectionIds = state.sections.mapTo(mutableSetOf()) { it.id }

    Column(modifier = Modifier.fillMaxSize()) {
        ChatToolbar(dark = true, title = {
            Box {
                Row(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp))
                        .clickable(
                            enabled = state.workspaces.isNotEmpty(),
                            role = Role.Button,
                            onClickLabel = "Switch workspace",
                            onClick = { workspaceMenu = true },
                        )
                        .heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(9.dp),
                ) {
                    if (work != null) ChatWorkspaceIcon(work)
                    Text(
                        work?.name ?: "Super Simple Chat",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (state.workspaces.isNotEmpty()) {
                        Icon(Icons.Outlined.ExpandMore, null, Modifier.size(18.dp))
                    }
                }
                DropdownMenu(workspaceMenu, { workspaceMenu = false }) {
                    state.workspaces.forEach { workspace ->
                        DropdownMenuItem(
                            text = { Text(workspace.name) },
                            leadingIcon = { ChatWorkspaceIcon(workspace, 28.dp) },
                            trailingIcon = {
                                if (workspace.id == work?.id) Icon(Icons.Outlined.Check, "Current workspace")
                                else ChatBadge(workspace.unread)
                            },
                            onClick = {
                                workspaceMenu = false
                                onAction(ChatAction.SelectWorkspace(workspace.id))
                            },
                        )
                    }
                }
            }
        }, actions = {
            ChatIconButton(Icons.Outlined.Search, "Search workspace", { onAction(ChatAction.OpenSearch) })
            if (state.me != null) {
                Box {
                    IconButton(onClick = { profileMenu = true }) {
                        Box(Modifier.semantics { contentDescription = "Account menu" }) {
                            ChatAvatar(state.me, 32.dp, showPresence = true)
                        }
                    }
                    DropdownMenu(profileMenu, { profileMenu = false }) {
                        Text(
                            state.me.name,
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        )
                        listOf(
                            ChatPanel.Profile, ChatPanel.Status, ChatPanel.Preferences,
                            ChatPanel.Scheduled, ChatPanel.Archived, ChatPanel.WhatsNew, ChatPanel.Help,
                        ).filter { hasReleaseNotes || it != ChatPanel.WhatsNew }.forEach { panel ->
                            DropdownMenuItem(
                                text = { Text(panel.label) },
                                onClick = {
                                    profileMenu = false
                                    onAction(ChatAction.OpenPanel(panel))
                                },
                            )
                        }
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text(ChatPanel.SignOut.label) },
                            onClick = {
                                profileMenu = false
                                onAction(ChatAction.OpenPanel(ChatPanel.SignOut))
                            },
                        )
                    }
                }
            }
        })

        PullToRefreshBox(
            isRefreshing = state.loading && list.isNotEmpty(),
            onRefresh = { onAction(ChatAction.Refresh) },
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) {
            if (state.loading && list.isEmpty()) {
                CircularProgressIndicator(Modifier.align(Alignment.Center), strokeWidth = 2.5.dp)
            } else {
                val groups = if (directOnly) listOf(DirectSection) else state.sections + ChannelSection + DirectSection
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 14.dp, bottom = 12.dp),
                ) {
                    if (!directOnly && work != null) {
                        item("shortcuts") {
                            Column(Modifier.padding(bottom = 12.dp)) {
                                Shortcut(ChatPanel.Recent, Icons.Outlined.AccessTime, onAction)
                                Shortcut(ChatPanel.Threads, Icons.Outlined.ChatBubbleOutline, onAction)
                                HorizontalDivider(Modifier.padding(horizontal = 8.dp, vertical = 6.dp), color = colors.outlineVariant)
                            }
                        }
                    }
                    groups.forEach { group ->
                        val grouped = when {
                            directOnly -> list.filter { it.kind == ChatKind.Direct }
                            group == ChannelSection -> list.filter { it.sectionId !in customSectionIds && it.kind != ChatKind.Direct }
                            group == DirectSection -> list.filter { it.sectionId !in customSectionIds && it.kind == ChatKind.Direct }
                            else -> list.filter { it.sectionId == group.id }
                        }
                        val add = when {
                            group == DirectSection -> ChatPanel.NewMessage
                            group == ChannelSection && state.canCreateChannel -> ChatPanel.NewChannel
                            else -> null
                        }
                        val expanded = when {
                            directOnly -> true
                            group == DirectSection -> !state.directMessagesCollapsed
                            else -> group.id !in collapsed
                        }
                        item("section:${group.id}") {
                            Row(
                                Modifier.fillMaxWidth().padding(start = 4.dp, top = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    Modifier.weight(1f).heightIn(min = 48.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable(
                                            enabled = !directOnly,
                                            onClickLabel = if (expanded) "Collapse ${group.name}" else "Expand ${group.name}",
                                        ) {
                                            if (group == DirectSection) {
                                                onAction(ChatAction.SetDirectMessagesCollapsed(expanded))
                                            } else {
                                                collapsed = if (expanded) collapsed + group.id
                                                else collapsed.filterNot { it == group.id }.toLongArray()
                                            }
                                        }
                                        .padding(horizontal = 6.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    if (!directOnly) {
                                        Icon(
                                            if (expanded) Icons.Outlined.ExpandMore else Icons.Outlined.ChevronRight,
                                            null,
                                            Modifier.size(18.dp),
                                            colors.onSurfaceVariant,
                                        )
                                    }
                                    Text(
                                        group.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = colors.onSurfaceVariant,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    if (!expanded) ChatBadge(grouped.sumOf { it.unread })
                                }
                                if (add != null && work != null) {
                                    ChatIconButton(Icons.Outlined.Add, add.label, { onAction(ChatAction.OpenPanel(add)) })
                                }
                            }
                        }
                        if (expanded) {
                            items(grouped, key = { it.id }) { conversation ->
                                ConversationRow(
                                    conversation,
                                    open = { onAction(ChatAction.OpenConversation(conversation.id)) },
                                    move = { moveConversation = conversation }.takeIf { state.sections.isNotEmpty() },
                                )
                            }
                        }
                    }
                    if (list.isEmpty() || directOnly && list.none { it.kind == ChatKind.Direct }) {
                        item("empty") {
                            val title = when {
                                unreadOnly && directOnly -> "No unread direct messages"
                                unreadOnly -> "No unread conversations"
                                directOnly -> "No direct messages yet"
                                else -> "No conversations yet"
                            }
                            ChatEmpty(
                                if (directOnly) Icons.Outlined.ChatBubbleOutline else Icons.Outlined.Group,
                                title,
                                if (directOnly) "Start a message to a teammate." else "Join a channel or start a direct message.",
                                if (directOnly) "New message" else "Browse channels",
                                work?.let { { onAction(ChatAction.OpenPanel(if (directOnly) ChatPanel.NewMessage else ChatPanel.Channels)) } },
                            )
                        }
                    }
                }
            }
        }

        NavigationBar(containerColor = colors.surfaceContainerLow, tonalElevation = 0.dp) {
            NavigationBarItem(
                selected = !directOnly,
                onClick = { directOnly = false },
                icon = { Icon(Icons.Outlined.Home, null) },
                label = { Text("Home") },
            )
            NavigationBarItem(
                selected = directOnly,
                onClick = { directOnly = true },
                icon = { Icon(Icons.Outlined.ChatBubbleOutline, null) },
                label = { Text("DMs") },
            )
            NavigationBarItem(
                selected = false,
                onClick = { onAction(ChatAction.OpenPanel(ChatPanel.Activity)) },
                icon = {
                    Box {
                        Icon(Icons.Outlined.NotificationsNone, null)
                        ChatBadge(state.unreadActivity, Modifier.align(Alignment.TopEnd))
                    }
                },
                label = { Text("Activity") },
            )
            NavigationBarItem(
                selected = false,
                onClick = { onAction(ChatAction.OpenPanel(ChatPanel.Saved)) },
                icon = { Icon(Icons.Outlined.BookmarkBorder, null) },
                label = { Text("Saved") },
            )
            NavigationBarItem(
                selected = moreMenu,
                onClick = { moreMenu = true },
                icon = {
                    Box {
                        Icon(Icons.Outlined.MoreHoriz, null)
                        DropdownMenu(moreMenu, { moreMenu = false }) {
                            MoreItem(ChatPanel.NewMessage, Icons.Outlined.Edit, onAction) { moreMenu = false }
                            MoreItem(ChatPanel.People, Icons.Outlined.Group, onAction) { moreMenu = false }
                            MoreItem(ChatPanel.Channels, Icons.Outlined.Tag, onAction) { moreMenu = false }
                            MoreItem(ChatPanel.Files, Icons.Outlined.FolderOpen, onAction) { moreMenu = false }
                            work?.let { workspace -> appsPath(workspace.urlKey) }?.let { path ->
                                DropdownMenuItem(
                                    text = { Text("Apps") },
                                    leadingIcon = { Icon(Icons.Outlined.Apps, null) },
                                    onClick = {
                                        moreMenu = false
                                        try {
                                            CustomTabsIntent.Builder().build().launchUrl(context, Uri.parse(state.messageLinkBase + path))
                                        } catch (_: ActivityNotFoundException) {
                                            Toast.makeText(context, "Install a browser to open Apps.", Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                )
                            }
                            if (work != null) {
                                DropdownMenuItem(
                                    text = { Text("Organize sections") },
                                    leadingIcon = { Icon(Icons.Outlined.FolderOpen, null) },
                                    onClick = {
                                        moreMenu = false
                                        organizeSections = true
                                    },
                                )
                            }
                            if (state.admin) {
                                MoreItem(ChatPanel.WorkspaceSettings, Icons.Outlined.Settings, onAction) { moreMenu = false }
                            }
                        }
                    }
                },
                label = { Text("More") },
            )
        }
    }
    if (organizeSections || moveConversation != null) {
        ChatSections(state, moveConversation, onDismiss = {
            organizeSections = false
            moveConversation = null
        }, onChanged = { onAction(ChatAction.Refresh) })
    }
}

private val ChannelSection = ChatSection(-1, "Channels")
private val DirectSection = ChatSection(-2, "Direct messages")

@Composable
private fun Shortcut(panel: ChatPanel, icon: ImageVector, onAction: (ChatAction) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp).clip(RoundedCornerShape(8.dp))
            .clickable { onAction(ChatAction.OpenPanel(panel)) }.padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val color = MaterialTheme.colorScheme.onSurfaceVariant
        Icon(icon, null, Modifier.size(21.dp), color)
        Text(panel.label, style = MaterialTheme.typography.bodyMedium, color = color)
    }
}

@Composable
private fun MoreItem(panel: ChatPanel, icon: ImageVector, onAction: (ChatAction) -> Unit, dismiss: () -> Unit) {
    DropdownMenuItem(
        text = { Text(panel.label) },
        leadingIcon = { Icon(icon, null) },
        onClick = {
            dismiss()
            onAction(ChatAction.OpenPanel(panel))
        },
    )
}

@Composable
private fun ConversationRow(conversation: ChatConversation, open: () -> Unit, move: (() -> Unit)?) {
    val colors = MaterialTheme.colorScheme
    val unread = conversation.unread > 0
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(9.dp))
            .background(colors.surface)
            .combinedClickable(role = Role.Button, onClick = open, onLongClick = move,
                onLongClickLabel = "Move to section").padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ChatConversationIcon(conversation, 33.dp)
        Spacer(Modifier.width(12.dp))
        Text(
            conversation.name,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (unread) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (conversation.callRoom.isNotBlank()) {
            Icon(Icons.Outlined.Videocam, "Call in progress", Modifier.padding(start = 5.dp).size(20.dp), colors.primary)
        }
        ChatBadge(conversation.unread, Modifier.padding(start = 8.dp))
    }
}
