package chat.supersimple.app.chat

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddReaction
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MailOutline
import androidx.compose.material.icons.outlined.MicNone
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Reply
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChatMessageRow(
    message: ChatMessage,
    conversation: ChatConversation,
    scope: ChatScope,
    state: ChatUiState,
    highlighted: Boolean,
    threadParent: Boolean,
    nowMillis: Long,
    onAction: (ChatAction) -> Unit,
    audio: ChatAudioPlayback,
    onEdit: (ChatMessage) -> Unit,
    onQuote: (ChatMessage) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val presentation = state.presentation
    val mobile = LocalConfiguration.current.screenWidthDp < 620
    val showAvatar = presentation.showAvatars && (!mobile || !presentation.hideAvatarsOnMobile)
    val compact = presentation.compact && (mobile || !presentation.compactMobileOnly)
    val avatarSize = if (compact) 30.dp else 36.dp
    val verticalPadding = if (compact) 4.dp else 9.dp
    var menu by remember(message.id) { mutableStateOf(false) }
    var emojiPicker by remember(message.id) { mutableStateOf(false) }
    var deleteConfirm by remember(message.id) { mutableStateOf(false) }
    var imagePreview by remember(message.id) { mutableStateOf<ChatAttachment?>(null) }
    var mediaPreview by remember(message.id) { mutableStateOf<ChatAttachment?>(null) }
    var reactionPeople by remember(message.id) { mutableStateOf<String?>(null) }
    val pending = message.pendingKey.isNotBlank()
    val isCall = message.systemEvent == "call_started"
    val activeCall = isCall && message.callRoom.isNotBlank() && message.callReady && message.callEnded <= 0
    val system = message.systemEvent.isNotBlank()
    val canReact = conversation.joined && state.online && !message.deleted && !pending
    val canReply = message.threadId == 0L && !pending && !threadParent && (!message.deleted || message.replies > 0)
    val canEdit = !message.deleted && !system && !pending && conversation.canPost &&
        message.author.id == state.me?.id && message.editDeadline > System.currentTimeMillis() / 1000
    val canDelete = !message.deleted && !isCall && !pending && conversation.joined &&
        (message.author.id == state.me?.id || conversation.canManageMessages)
    val hasActions = !pending && (!message.deleted || message.replies > 0 || message.locked)
    val canOpenProfile = message.author.id > 0 && !message.deleted && !system && !pending
    val name = when {
        message.deleted -> "Message deleted"
        isCall -> "${if (message.callVideo) "Video" else "Voice"} call ${if (activeCall) "started" else "ended"}"
        message.systemEvent == "dm_converted" -> "Converted to a private channel"
        message.systemEvent == "call_recording" -> "Call recording"
        else -> message.author.name
    }
    val react: (String) -> Unit = { emoji ->
        val add = message.reactions.none { it.emoji == emoji && it.mine }
        onAction(ChatAction.React(scope, message.id, emoji, add))
    }
    val change: (ChatMessageOperation) -> Unit = { operation ->
        onAction(ChatAction.ChangeMessage(scope, message.id, operation))
    }
    val reply = { onAction(ChatAction.OpenThread(scope.conversationId, message.id)) }
    val profile = { onAction(ChatAction.OpenProfile(message.author.id)) }
    val messageLink = messageLink(state, conversation, message)

    Row(
        modifier = Modifier.fillMaxWidth()
            .background(if (highlighted) colors.primaryContainer.copy(alpha = 0.66f) else colors.surface)
            .combinedClickable(
                enabled = hasActions,
                onClickLabel = "Message actions",
                onClick = { menu = true },
                onLongClickLabel = "Message actions",
                onLongClick = { menu = true },
            )
            .padding(start = 14.dp, end = 6.dp, top = verticalPadding, bottom = verticalPadding),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (system || message.deleted) {
            val icon = when {
                message.deleted -> Icons.Outlined.DeleteOutline
                isCall && message.callVideo -> Icons.Outlined.Videocam
                isCall -> Icons.Outlined.MicNone
                message.systemEvent == "dm_converted" -> Icons.Outlined.Lock
                else -> Icons.Outlined.Info
            }
            Box(
                Modifier.size(avatarSize).background(colors.surfaceContainerHigh, RoundedCornerShape(9.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, null, Modifier.size(if (compact) 17.dp else 20.dp), colors.onSurfaceVariant)
            }
        } else if (showAvatar) {
            Box(
                Modifier.size(avatarSize)
                    .clickable(
                        enabled = canOpenProfile,
                        role = Role.Button,
                        onClickLabel = "View profile for $name",
                        onClick = profile,
                    ),
            ) {
                val appIcon = if (message.officialApp == "reminders") Icons.Outlined.Schedule else null
                ChatAvatar(message.author, avatarSize, icon = appIcon)
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(if (compact) 3.dp else 6.dp)) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalArrangement = Arrangement.spacedBy(1.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.CenterVertically).then(
                        if (!showAvatar && canOpenProfile) Modifier.clickable(
                            role = Role.Button, onClickLabel = "View profile for $name", onClick = profile,
                        ) else Modifier,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (pending && message.failure.isBlank()) {
                    MessageMeta(
                        if (state.online) "Sending…" else "Waiting for connection",
                        Modifier.align(Alignment.CenterVertically),
                    )
                } else if (message.created > 0) {
                    val timestamp = remember(message.created, nowMillis, presentation.clock) {
                        val createdMillis = message.created * 1000
                        when {
                            nowMillis == 0L -> chatTime(message.created, presentation.clock)
                            kotlin.math.abs(nowMillis - createdMillis) < DateUtils.MINUTE_IN_MILLIS -> "Now"
                            else -> DateUtils.getRelativeTimeSpanString(createdMillis, nowMillis,
                                DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE).toString()
                        }
                    }
                    MessageMeta(timestamp, Modifier.align(Alignment.CenterVertically))
                }
                if (message.bot) MessageMeta("Bot", Modifier.align(Alignment.CenterVertically))
                if (message.imported) MessageMeta("Imported", Modifier.align(Alignment.CenterVertically))
                if (message.edited) MessageMeta("(edited)", Modifier.align(Alignment.CenterVertically))
                if (message.pinned) Icon(Icons.Outlined.PushPin, "Pinned", Modifier.align(Alignment.CenterVertically).size(15.dp), colors.primary)
                if (message.locked) Icon(Icons.Outlined.Lock, "Thread locked", Modifier.align(Alignment.CenterVertically).size(15.dp), colors.onSurfaceVariant)
            }
            when {
                message.deleted -> Text(
                    message.deleter.takeIf { it.isNotBlank() }?.let { "$it deleted this message." }
                        ?: "This message was deleted.",
                    color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
                isCall -> {
                    val description = if (activeCall) "Started by ${message.author.name}" else {
                        val duration = (message.callEnded - message.callCreated).coerceAtLeast(0) / 60
                        val elapsed = when {
                            duration == 0L -> "Less than a minute"
                            duration < 60 -> "$duration min"
                            else -> "${duration / 60} hr ${duration % 60} min"
                        }
                        "$elapsed · ${message.callPeople} ${if (message.callPeople == 1) "participant" else "participants"}"
                    }
                    Text(description, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                }
                message.systemEvent == "dm_converted" -> Text(
                    "New members can see the conversation’s history.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                message.systemEvent == "call_recording" -> Text(
                    "Saved by ${message.author.name}", style = MaterialTheme.typography.bodyMedium,
                )
                else -> {
                    message.quote?.let { quote ->
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                                .background(colors.surfaceContainerHigh).padding(horizontal = 12.dp, vertical = 8.dp),
                        ) {
                            Text(quote.name, style = MaterialTheme.typography.labelLarge)
                            Text(quote.body, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                        }
                    }
                    if (message.gif != null) ChatGifCard(message.gif, presentation.imagePreviews, presentation.gifAutoplay)
                    else ChatMessageBody(message, presentation.messageSize) { onAction(ChatAction.OpenProfile(it)) }
                }
            }
            if (!message.deleted) {
                if (presentation.linkPreviews) message.links.forEach { ChatLinkCard(it) }
                message.attachments.forEach { attachment ->
                    val download = { onAction(ChatAction.Download(attachment, open = false)) }
                    if (attachment.mimeType.startsWith("audio/")) {
                        ChatAudioMessage(attachment, audio, download)
                    } else {
                        ChatAttachmentCard(
                            attachment,
                            showImagePreview = presentation.imagePreviews,
                            gifAutoplay = presentation.gifAutoplay,
                            onPreview = {
                                when {
                                    attachment.mimeType.startsWith("image/") -> imagePreview = attachment
                                    attachment.mimeType.startsWith("video/") -> mediaPreview = attachment
                                    else -> onAction(ChatAction.Download(attachment))
                                }
                            },
                            onDownload = download,
                        )
                    }
                }
            }
            if (!message.deleted && message.reactions.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    message.reactions.forEach { reaction ->
                        ChatReactionChip(reaction, canReact, state.online && state.workspace != null,
                            onReact = { react(reaction.emoji) }, onPeople = { reactionPeople = reaction.emoji })
                    }
                }
            }
            if (canReply && (message.replies > 0 || activeCall) || activeCall && conversation.joined && state.callsEnabled) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (canReply && (message.replies > 0 || activeCall)) {
                        MessageActionLabel(
                            icon = Icons.Outlined.ChatBubbleOutline,
                            label = when (message.replies) {
                                0 -> "Call chat"
                                1 -> "1 reply"
                                else -> "${message.replies} replies"
                            },
                            onClick = reply,
                        )
                    }
                    if (activeCall && conversation.joined && state.callsEnabled) {
                        MessageActionLabel(
                            if (message.callVideo) Icons.Outlined.Videocam else Icons.Outlined.MicNone,
                            "Join call",
                            {
                                onAction(ChatAction.JoinCall(conversation.id, message.callRoom, message.callVideo))
                            },
                            enabled = state.online,
                        )
                    }
                }
            }
            if (pending && message.failure.isNotBlank()) {
                Text(message.failure, style = MaterialTheme.typography.labelMedium, color = colors.error)
                Row {
                    TextButton(onClick = { onAction(ChatAction.RetrySend(scope, message.pendingKey)) }) { Text("Retry") }
                    TextButton(onClick = { onAction(ChatAction.DiscardSend(scope, message.pendingKey)) }) { Text("Discard") }
                }
            }
        }
        if (pending) Spacer(Modifier.size(48.dp))
        if (hasActions) {
            Box {
                ChatIconButton(Icons.Outlined.MoreHoriz, "Message actions", { menu = true })
                DropdownMenu(menu, { menu = false }) {
                    val item: @Composable (String, ImageVector, Boolean, () -> Unit) -> Unit = { label, icon, enabled, click ->
                        DropdownMenuItem(
                            text = { Text(label) },
                            leadingIcon = { Icon(icon, null) },
                            enabled = enabled,
                            onClick = {
                                menu = false
                                click()
                            },
                        )
                    }
                    if (canReact) {
                        Row(Modifier.padding(horizontal = 10.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                            state.quickReactions.forEach { emoji ->
                                TextButton(onClick = {
                                    menu = false
                                    react(emoji)
                                }) { Text(emoji) }
                            }
                            ChatIconButton(Icons.Outlined.AddReaction, "Add reaction", {
                                menu = false
                                emojiPicker = true
                            })
                        }
                        HorizontalDivider()
                    }
                    if (canReply) item(
                        if (!conversation.canPost || message.locked) "View thread" else "Reply in thread",
                        Icons.Outlined.ChatBubbleOutline,
                        true,
                        reply,
                    )
                    if (!message.deleted) {
                        if (conversation.joined && conversation.canPost && !threadParent) {
                            item("Quote message", Icons.Outlined.Reply, true) { onQuote(message) }
                        }
                        if (canEdit) item("Edit message", Icons.Outlined.Edit, state.online) { onEdit(message) }
                        item(
                            if (message.saved) "Remove from saved" else "Save message",
                            Icons.Outlined.BookmarkBorder,
                            state.online,
                        ) {
                            change(if (message.saved) ChatMessageOperation.RemoveSaved else ChatMessageOperation.Save)
                        }
                        if (conversation.joined && message.pinnable) {
                            val target = if (conversation.kind == ChatKind.Direct) "conversation" else "channel"
                            item(
                                if (message.pinned) "Unpin from $target" else "Pin to $target",
                                Icons.Outlined.PushPin,
                                state.online,
                            ) { change(if (message.pinned) ChatMessageOperation.Unpin else ChatMessageOperation.Pin) }
                        }
                        if (message.body.isNotBlank()) {
                            item("Copy text", Icons.Outlined.ContentCopy, true) {
                                copyToClipboard(context, "Message text", MentionPayload.replace(message.body) { "@${it.groupValues[1]}" })
                            }
                        }
                        if (messageLink.isNotBlank()) {
                            item("Copy link", Icons.Outlined.Link, true) { copyToClipboard(context, "Message link", messageLink) }
                        }
                        if (state.canMarkUnread && conversation.joined) {
                            item("Mark unread", Icons.Outlined.MailOutline, state.online) { change(ChatMessageOperation.MarkUnread) }
                        }
                    }
                    if (conversation.joined && message.threadId == 0L) item(
                        if (message.followed) "Unfollow thread" else "Follow thread",
                        Icons.Outlined.NotificationsNone,
                        state.online,
                    ) {
                        change(if (message.followed) ChatMessageOperation.Unfollow else ChatMessageOperation.Follow)
                    }
                    if (conversation.canLockThreads && message.threadId == 0L && message.pinnable) {
                        item(if (message.locked) "Unlock thread" else "Lock thread", Icons.Outlined.Lock, state.online) {
                            change(if (message.locked) ChatMessageOperation.Unlock else ChatMessageOperation.Lock)
                        }
                    }
                    if (canDelete) item("Delete message", Icons.Outlined.DeleteOutline, state.online) { deleteConfirm = true }
                }
            }
        }
    }
    if (emojiPicker) {
        ChatEmojiPicker("Add reaction", { emojiPicker = false }) {
            emojiPicker = false
            react(it)
        }
    }
    if (deleteConfirm) {
        AlertDialog(
            onDismissRequest = { deleteConfirm = false },
            title = { Text("Delete message?") },
            text = { Text("This removes the message and attachments. The conversation will show who deleted it.") },
            confirmButton = {
                TextButton(onClick = {
                    deleteConfirm = false
                    change(ChatMessageOperation.Delete)
                }) { Text("Delete", color = colors.error) }
            },
            dismissButton = { TextButton(onClick = { deleteConfirm = false }) { Text("Cancel") } },
        )
    }
    imagePreview?.let { attachment ->
        ChatImagePreview(attachment, presentation.gifAutoplay, { imagePreview = null }) {
            onAction(ChatAction.Download(attachment, open = false))
        }
    }
    mediaPreview?.let { attachment ->
        ChatPlayablePreview(attachment, { mediaPreview = null }) { onAction(ChatAction.Download(attachment, open = false)) }
    }
    reactionPeople?.let { emoji ->
        ChatReactionPeople(state.workspace?.id ?: 0, scope.conversationId, state.messageLinkBase, message.id, emoji) {
            reactionPeople = null
        }
    }
}

@Composable
private fun MessageMeta(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
}

@Composable
private fun MessageActionLabel(icon: ImageVector, label: String, onClick: () -> Unit, enabled: Boolean = true) {
    val tint = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier.heightIn(min = 40.dp).clip(RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(icon, null, Modifier.size(18.dp), tint)
        Text(label, color = tint, style = MaterialTheme.typography.labelLarge)
    }
}

private fun messageLink(state: ChatUiState, conversation: ChatConversation, message: ChatMessage): String {
    val workspace = state.workspace ?: return ""
    val origin = state.messageLinkBase.trimEnd('/')
    if (!webLink(origin)) return ""
    val thread = message.threadId.takeIf { it > 0 }?.let { "&t=$it" }.orEmpty()
    val link = conversationLink(origin, workspace, conversation)
    val separator = if ('?' in link) '&' else '?'
    return "$link${separator}m=${message.id}$thread"
}

private fun copyToClipboard(context: Context, label: String, value: String) {
    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(label, value))
}
