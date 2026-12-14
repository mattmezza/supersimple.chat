package chat.supersimple.app.chat

import android.content.pm.ShortcutManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.AddToHomeScreen
import androidx.compose.material.icons.outlined.AccessTime
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.MicNone
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.getSelectedDate
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

@Composable
internal fun ChatConversationScreen(
    state: ChatUiState,
    scope: ChatScope,
    focus: Long,
    minimizedCall: (@Composable () -> Unit)?,
    onAction: (ChatAction) -> Unit,
) {
    val conversation = state.conversation?.takeIf { it.id == scope.conversationId }
    val thread = scope.threadId > 0
    val timeline = state.timeline
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val zone = ZoneId.systemDefault()
    val draft = rememberChatDraft(state, scope)
    val audio = rememberChatAudioPlayback(scope)
    val scroll = rememberLazyListState()
    val coroutine = rememberCoroutineScope()
    val action by rememberUpdatedState(onAction)
    val nowMillis by produceState(0L, state.presentation.relativeTimestamps) {
        value = 0L
        if (state.presentation.relativeTimestamps) {
            while (true) {
                value = System.currentTimeMillis()
                delay(15_000)
            }
        }
    }
    val supportsShortcuts = remember(context) {
        context.getSystemService(ShortcutManager::class.java)?.isRequestPinShortcutSupported == true
    }
    var callMenu by remember { mutableStateOf(false) }
    var toolsMenu by remember { mutableStateOf(false) }
    var jumpDate by rememberSaveable(scope) { mutableStateOf<LocalDate?>(null) }
    var highlighted by remember { mutableLongStateOf(0) }
    var positioned by rememberSaveable { mutableLongStateOf(0) }
    val entries = remember(timeline.messages, timeline.parent, timeline.before, timeline.after, timeline.firstUnread, thread) {
        timelineEntries(timeline, zone, thread)
    }
    val newest = timeline.messages.lastOrNull()?.key().orEmpty()
    var lastNewest by rememberSaveable { mutableStateOf("") }
    var followsNewest by remember { mutableStateOf(true) }
    val reload = { onAction(ChatAction.Page(scope, ChatPageDirection.Refresh)) }

    LaunchedEffect(scroll) {
        snapshotFlow { scroll.firstVisibleItemIndex == 0 && scroll.firstVisibleItemScrollOffset < 32 }
            .collect { followsNewest = it }
    }
    LaunchedEffect(entries, focus, timeline.focus, timeline.firstUnread, newest) {
        if (entries.isEmpty()) return@LaunchedEffect
        val target = timeline.focus.takeIf { it > 0 } ?: focus.takeIf { it > 0 } ?: timeline.firstUnread
        if (target > 0 && target != positioned) {
            val index = entries.indexOfFirst { it is TimelineEntry.Message && it.message.id == target }
            if (index >= 0) {
                scroll.scrollToItem(index)
                positioned = target
                if (target != timeline.firstUnread) highlighted = target
            }
        } else if (newest != lastNewest && newest.isNotBlank() && followsNewest && timeline.after == 0L) {
            scroll.scrollToItem(0)
        }
        lastNewest = newest
    }
    LaunchedEffect(highlighted) {
        if (highlighted > 0) {
            delay(3000)
            highlighted = 0
        }
    }
    LaunchedEffect(scroll, entries, state.autoRead, state.online, scope) {
        if (!state.autoRead || !state.online || conversation?.joined != true) return@LaunchedEffect
        val indexed = entries.filterIsInstance<TimelineEntry.Message>().associateBy { it.key }
        snapshotFlow {
            scroll.layoutInfo.visibleItemsInfo.mapNotNull { info ->
                indexed[info.key]?.message?.takeIf { it.id > 0 && it.pendingKey.isBlank() && it.id != scope.threadId }?.id
            }.maxOrNull()
        }.collectLatest { visible ->
            if (visible != null) {
                delay(450)
                action(ChatAction.MarkRead(scope, visible))
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        ChatToolbar(
            onBack = { onAction(ChatAction.Back) },
            title = {
                val clickable = conversation != null
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp))
                        .clickable(clickable, onClickLabel = "Conversation details") {
                            onAction(ChatAction.OpenPanel(ChatPanel.ChannelDetails, scope.conversationId))
                        },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (conversation != null && !thread) ChatConversationIcon(conversation, 33.dp)
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (thread) "Thread" else conversation?.name ?: "Conversation",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (conversation != null) {
                            val subtitle = when {
                                thread && conversation.kind != ChatKind.Direct -> "#${conversation.name}"
                                thread -> conversation.name
                                conversation.archived -> "Archived"
                                conversation.kind == ChatKind.Direct && conversation.group -> "Group message"
                                conversation.kind == ChatKind.Direct -> conversation.alternateName.ifBlank { "Direct message" }
                                else -> conversation.topic.ifBlank { "Channel conversation" }
                            }
                            Text(
                                subtitle,
                                style = MaterialTheme.typography.labelMedium,
                                color = LocalContentColor.current.copy(alpha = 0.82f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            },
            actions = {
                if (conversation != null && !thread && state.callsEnabled &&
                    (conversation.canPost || conversation.joined && conversation.callRoom.isNotBlank())
                ) {
                    val active = conversation.callRoom.isNotBlank()
                    Box {
                        ChatIconButton(
                            if (if (active) conversation.callVideo else state.wantVideoCall) Icons.Outlined.Videocam else Icons.Outlined.MicNone,
                            if (active) "Join call" else "Call options",
                            {
                                if (active) {
                                    onAction(ChatAction.JoinCall(conversation.id, conversation.callRoom, conversation.callVideo))
                                } else callMenu = true
                            },
                            enabled = state.online,
                        )
                        DropdownMenu(callMenu, { callMenu = false }) {
                            DropdownMenuItem(
                                text = { Text("Start voice call") },
                                leadingIcon = { Icon(Icons.Outlined.MicNone, null) },
                                onClick = {
                                    callMenu = false
                                    onAction(ChatAction.StartCall(conversation.id, video = false))
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Start video call") },
                                leadingIcon = { Icon(Icons.Outlined.Videocam, null) },
                                onClick = {
                                    callMenu = false
                                    onAction(ChatAction.StartCall(conversation.id, video = true))
                                },
                            )
                        }
                    }
                }
                Box {
                    ChatIconButton(Icons.Outlined.MoreHoriz, "Conversation options", { toolsMenu = true })
                    DropdownMenu(toolsMenu, { toolsMenu = false }) {
                        DropdownMenuItem(
                            text = { Text("Conversation details") },
                            leadingIcon = { Icon(Icons.Outlined.Info, null) },
                            onClick = {
                                toolsMenu = false
                                onAction(ChatAction.OpenPanel(ChatPanel.ChannelDetails, scope.conversationId))
                            },
                        )
                        if (!thread) {
                            DropdownMenuItem(
                                text = { Text("Jump to date") },
                                leadingIcon = { Icon(Icons.Outlined.CalendarToday, null) },
                                onClick = {
                                    toolsMenu = false
                                    jumpDate = LocalDate.now(zone)
                                },
                            )
                            val workspace = state.workspace
                            if (supportsShortcuts && workspace != null && state.messageLinkBase.isNotBlank() &&
                                conversation != null && conversation.joined && !conversation.archived
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Add to home screen") },
                                    leadingIcon = { Icon(Icons.AutoMirrored.Outlined.AddToHomeScreen, null) },
                                    onClick = {
                                        toolsMenu = false
                                        pinConversationShortcut(context, state.messageLinkBase, workspace, conversation)
                                    },
                                )
                            }
                        }
                        DropdownMenuItem(
                            text = { Text("Refresh messages") },
                            leadingIcon = { Icon(Icons.Outlined.Refresh, null) },
                            onClick = {
                                toolsMenu = false
                                reload()
                            },
                        )
                    }
                }
            },
        )
        HorizontalDivider()

        if (conversation == null) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                if (timeline.loading) CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.5.dp)
                else ChatEmpty(Icons.Outlined.ErrorOutline, "Conversation unavailable", timeline.error, "Try again", reload)
                minimizedCall?.invoke()
            }
            return@Column
        }
        if (conversation.joined && !conversation.archived && conversation.callRoom.isNotBlank() && state.callsEnabled && !thread) {
            Row(
                Modifier.fillMaxWidth().background(colors.primaryContainer).padding(start = 14.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(if (conversation.callVideo) Icons.Outlined.Videocam else Icons.Outlined.MicNone, null, Modifier.size(19.dp), colors.onPrimaryContainer)
                Text("Call in progress", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = colors.onPrimaryContainer)
                TextButton(
                    enabled = state.online,
                    onClick = { onAction(ChatAction.JoinCall(conversation.id, conversation.callRoom, conversation.callVideo)) },
                ) { Text("Join call") }
            }
        }
        if (!conversation.joined && !conversation.archived) {
            Row(
                Modifier.fillMaxWidth().background(colors.surfaceContainer).padding(start = 14.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Previewing #${conversation.name}", Modifier.weight(1f).padding(vertical = 9.dp), style = MaterialTheme.typography.labelLarge)
                if (conversation.canJoin) {
                    TextButton(enabled = state.online, onClick = { onAction(ChatAction.JoinChannel(conversation.id)) }) { Text("Join channel") }
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (entries.isNotEmpty()) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    state = scroll,
                    reverseLayout = true,
                    verticalArrangement = if (thread) Arrangement.Top else Arrangement.Bottom,
                ) {
                    items(entries, key = { it.key }) { entry ->
                        when (entry) {
                            is TimelineEntry.Message -> {
                                Column(Modifier.fillMaxWidth()) {
                                    ChatMessageRow(
                                        entry.message, conversation, scope, state, highlighted == entry.message.id,
                                        entry.parent, nowMillis, onAction, audio,
                                        onEdit = { if (!draft.sending) draft.edit(it) },
                                        onQuote = { if (!draft.sending) draft.quote(it) },
                                    )
                                    if (entry.parent) {
                                        HorizontalDivider(Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 5.dp))
                                        Text(
                                            when (entry.message.replies) {
                                                0 -> "No replies yet"
                                                1 -> "1 reply"
                                                else -> "${entry.message.replies} replies"
                                            },
                                            Modifier.padding(start = 16.dp, top = 5.dp, bottom = 6.dp),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = colors.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                            is TimelineEntry.Date -> {
                                val jump: (() -> Unit)? = if (thread) null else ({
                                    jumpDate = Instant.ofEpochSecond(entry.seconds).atZone(zone).toLocalDate()
                                })
                                DateDivider(entry.seconds, jump)
                            }
                            is TimelineEntry.Page -> Box(
                                Modifier.fillMaxWidth().padding(6.dp), contentAlignment = Alignment.Center,
                            ) {
                                OutlinedButton(
                                    enabled = !timeline.loading && state.online,
                                    onClick = { onAction(ChatAction.Page(scope, entry.direction, entry.cursor)) },
                                ) {
                                    Text(if (entry.direction == ChatPageDirection.Earlier) "Load older messages" else "Load newer messages")
                                }
                            }
                            TimelineEntry.Unread -> Row(
                                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                HorizontalDivider(Modifier.weight(1f), color = colors.primary)
                                Text("New messages", color = colors.primary, style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
                if (timeline.loading) LinearProgressIndicator(Modifier.fillMaxWidth().align(Alignment.TopCenter))
                if (timeline.after > 0 || scroll.firstVisibleItemIndex > 2) {
                    Surface(
                        modifier = Modifier.align(Alignment.BottomEnd).padding(10.dp),
                        shape = RoundedCornerShape(30.dp),
                        color = colors.surfaceContainerHigh,
                        shadowElevation = 3.dp,
                    ) {
                        TextButton(
                            onClick = {
                                if (timeline.after > 0) {
                                    positioned = focus
                                    onAction(ChatAction.Page(scope, ChatPageDirection.Newest))
                                }
                                coroutine.launch { scroll.animateScrollToItem(0) }
                            },
                        ) {
                            Icon(Icons.Outlined.ArrowDownward, null, Modifier.size(16.dp))
                            Text("Jump to newest", Modifier.padding(start = 4.dp))
                        }
                    }
                }
            } else if (timeline.loading) {
                CircularProgressIndicator(Modifier.align(Alignment.Center).size(28.dp), strokeWidth = 2.5.dp)
            } else if (timeline.error.isNotBlank()) {
                ChatEmpty(Icons.Outlined.ErrorOutline, "Messages couldn’t load", timeline.error, "Try again", reload, Modifier.align(Alignment.Center))
            } else {
                ChatEmpty(
                    icon = Icons.Outlined.ChatBubbleOutline,
                    title = if (thread) "No replies yet" else "No messages yet",
                    description = if (conversation.canPost) "Start the conversation with a message." else "",
                    modifier = Modifier.align(Alignment.Center),
                )
            }
            minimizedCall?.invoke()
        }
        val scheduled = state.scheduled.filter { it.threadId == scope.threadId }
        if (scheduled.isNotEmpty()) ScheduledStrip(scheduled, draft, scope, state.online, onAction)
        if (timeline.error.isNotBlank() && entries.isNotEmpty()) {
            TextButton(modifier = Modifier.fillMaxWidth(), onClick = reload) { Text("Couldn’t load messages. Retry") }
        }
        if (state.commandReply.isNotBlank() && !thread) {
            Row(
                Modifier.fillMaxWidth().background(colors.primaryContainer).padding(start = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    Modifier.weight(1f).padding(vertical = 9.dp).semantics { liveRegion = LiveRegionMode.Polite },
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text("Only visible to you", style = MaterialTheme.typography.labelLarge)
                    ChatMessageBody(ChatMessage(0, ChatPerson(0, ""), state.commandReply), state.presentation.messageSize) {}
                }
                ChatIconButton(Icons.Outlined.Close, "Dismiss command reply", { onAction(ChatAction.DismissCommandReply) })
            }
        }
        if (timeline.typing.isNotBlank()) {
            Text(
                timeline.typing,
                Modifier.padding(start = 15.dp, top = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
                color = colors.onSurfaceVariant,
                style = MaterialTheme.typography.labelMedium,
            )
        }
        when {
            conversation.archived -> ConversationNotice("This conversation is archived.")
            thread && timeline.parent?.locked == true -> ConversationNotice("This thread is locked.")
            conversation.joined && !conversation.canPost -> ConversationNotice("Posting is restricted in this conversation.")
            conversation.canPost && conversation.joined -> ChatComposer(scope, draft, conversation, state, onAction)
        }
    }
    jumpDate?.let { initial ->
        JumpDatePicker(initial, LocalDate.now(zone), dismiss = { jumpDate = null }) { selected ->
            jumpDate = null
            positioned = 0
            action(ChatAction.JumpToDate(scope, selected.atStartOfDay(zone).toEpochSecond()))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun JumpDatePicker(initial: LocalDate, today: LocalDate, dismiss: () -> Unit, jump: (LocalDate) -> Unit) {
    val firstYear = DatePickerDefaults.YearRange.first
    val earliest = LocalDate.of(firstYear, 1, 1)
    val selectableDates = remember(today) {
        // Material's date picker represents calendar days at midnight UTC.
        val lastDay = today.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis <= lastDay
        }
    }
    val picker = rememberDatePickerState(
        initialSelectedDate = initial.coerceIn(earliest, today),
        yearRange = firstYear..today.year,
        selectableDates = selectableDates,
    )
    val selected = picker.getSelectedDate()
    DatePickerDialog(
        onDismissRequest = dismiss,
        confirmButton = {
            TextButton(enabled = selected != null, onClick = { selected?.let(jump) }) { Text("Jump") }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } },
    ) {
        DatePicker(
            state = picker,
            title = { Text("Jump to date", Modifier.padding(start = 24.dp, end = 12.dp, top = 16.dp)) },
        )
    }
}

@Composable
private fun DateDivider(seconds: Long, onClick: (() -> Unit)?) {
    val colors = MaterialTheme.colorScheme
    val label = chatDate(seconds)
    Row(
        Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HorizontalDivider(Modifier.weight(1f))
        if (onClick != null) {
            TextButton(onClick) { Text(label, style = MaterialTheme.typography.labelLarge) }
        } else {
            Text(label, color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(6.dp))
        }
        HorizontalDivider(Modifier.weight(1f))
    }
}

@Composable
private fun ConversationNotice(text: String) {
    val colors = MaterialTheme.colorScheme
    Text(
        text, Modifier.fillMaxWidth().background(colors.surfaceContainer).padding(14.dp),
        color = colors.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium,
    )
}

@Composable
private fun ScheduledStrip(
    rows: List<ChatScheduledMessage>,
    draft: ChatDraft,
    scope: ChatScope,
    online: Boolean,
    onAction: (ChatAction) -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    var cancel by remember { mutableStateOf<ChatScheduledMessage?>(null) }
    Box(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLow)) {
        TextButton(onClick = { menu = true }, modifier = Modifier.padding(horizontal = 4.dp)) {
            Icon(Icons.Outlined.AccessTime, null, Modifier.size(19.dp))
            Text("${rows.size} scheduled ${if (rows.size == 1) "message" else "messages"}", Modifier.padding(start = 7.dp))
            Icon(Icons.Outlined.ExpandMore, null, Modifier.padding(start = 5.dp).size(17.dp))
        }
        DropdownMenu(menu, { menu = false }) {
            rows.forEach { row ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(row.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(chatDateTime(row.due), style = MaterialTheme.typography.labelSmall)
                        }
                    },
                    enabled = online && !draft.sending,
                    onClick = {
                        menu = false
                        draft.editScheduled(row)
                    },
                    trailingIcon = {
                        ChatIconButton(Icons.Outlined.Close, "Cancel scheduled message", {
                            menu = false
                            cancel = row
                        }, enabled = online)
                    },
                )
            }
            HorizontalDivider()
            DropdownMenuItem(text = { Text("All scheduled messages") }, onClick = {
                menu = false
                onAction(ChatAction.OpenPanel(ChatPanel.Scheduled))
            })
        }
    }
    cancel?.let { pending ->
        AlertDialog(
            onDismissRequest = { cancel = null },
            title = { Text("Cancel scheduled message?") },
            text = { Text("This message will be removed from your schedule.") },
            confirmButton = {
                TextButton(onClick = {
                    cancel = null
                    onAction(ChatAction.CancelScheduled(scope, pending.id))
                    if (draft.scheduledId == pending.id) draft.cancelEdit()
                }) { Text("Cancel message", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { cancel = null }) { Text("Keep scheduled") } },
        )
    }
}

private sealed interface TimelineEntry {
    val key: String

    data class Message(val message: ChatMessage, val parent: Boolean = false) : TimelineEntry {
        override val key = message.key()
    }
    data class Date(val seconds: Long, val day: LocalDate) : TimelineEntry {
        override val key = "day:$day"
    }
    data class Page(val cursor: Long, val direction: ChatPageDirection) : TimelineEntry {
        override val key = "page:$direction"
    }
    data object Unread : TimelineEntry {
        override val key = "first-unread"
    }
}

private fun ChatMessage.key() = if (pendingKey.isNotBlank()) "pending:$pendingKey" else "message:$id"

private fun timelineEntries(timeline: ChatTimeline, zone: ZoneId, thread: Boolean): List<TimelineEntry> =
    buildList {
        if (thread) timeline.parent?.let { add(TimelineEntry.Message(it, parent = true)) }
        if (timeline.before > 0) add(TimelineEntry.Page(timeline.before, ChatPageDirection.Earlier))
        var previousDay: LocalDate? = null
        timeline.messages.forEach { message ->
            if (message.id > 0 && message.id == timeline.parent?.id) return@forEach
            if (message.created > 0) {
                val day = Instant.ofEpochSecond(message.created).atZone(zone).toLocalDate()
                if (previousDay != day) add(TimelineEntry.Date(message.created, day))
                previousDay = day
            }
            if (message.id > 0 && message.id == timeline.firstUnread) add(TimelineEntry.Unread)
            add(TimelineEntry.Message(message))
        }
        if (timeline.after > 0) add(TimelineEntry.Page(timeline.after, ChatPageDirection.Later))
    }.asReversed()
