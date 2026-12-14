package chat.supersimple.app.chat

import android.net.Uri

sealed interface ChatDestination {
    data object Home : ChatDestination
    data object Search : ChatDestination
    data class Conversation(val id: Long, val messageId: Long = 0) : ChatDestination
    data class Thread(val id: Long, val threadId: Long, val messageId: Long = 0) : ChatDestination
}

enum class ChatPanel(val label: String) {
    NewMessage("New message"),
    NewChannel("Create channel"),
    Recent("Recent chats"),
    Activity("Activity"),
    Threads("Threads"),
    People("People"),
    Channels("Channels"),
    Files("Files"),
    Saved("Saved messages"),
    Scheduled("Scheduled messages"),
    Archived("Archived conversations"),
    Profile("View my profile"),
    Status("Set status"),
    Preferences("Preferences"),
    WorkspaceSettings("Workspace settings"),
    ChannelDetails("Conversation details"),
    WhatsNew("What’s new"),
    Help("Help"),
    SignOut("Sign out"),
}

data class ChatScope(val conversationId: Long, val threadId: Long = 0)

data class ChatWorkspace(
    val id: Long,
    val name: String,
    val icon: String = "",
    val unread: Int = 0,
    val urlKey: String = "",
    val accent: String = "",
)
data class ChatSection(val id: Long, val name: String)

data class ChatPerson(
    val id: Long,
    val name: String,
    val avatarUrl: String = "",
    val color: String = "",
    val presence: String = "",
    val statusEmoji: String = "",
    val statusText: String = "",
    val statusUntil: Long = 0,
    val initials: String = "",
)

enum class ChatKind { Channel, Private, Direct }

data class ChatConversation(
    val id: Long,
    val name: String,
    val kind: ChatKind = ChatKind.Channel,
    val topic: String = "",
    val unread: Int = 0,
    val sectionId: Long = 0,
    val joined: Boolean = true,
    val archived: Boolean = false,
    val canPost: Boolean = true,
    val canJoin: Boolean = false,
    val canManageMessages: Boolean = false,
    val canLockThreads: Boolean = false,
    val directPerson: ChatPerson? = null,
    val group: Boolean = false,
    val callRoom: String = "",
    val callVideo: Boolean = true,
    val alternateName: String = "",
)

data class ChatReaction(val emoji: String, val total: Int, val mine: Boolean)

data class ChatAttachment(
    val id: Long,
    val name: String,
    val mimeType: String,
    val url: String,
    val thumbnailUrl: String = "",
    val sizeBytes: Long = 0,
)

data class ChatQuote(val name: String, val body: String)
data class ChatGif(
    val slug: String,
    val url: String,
    val title: String,
    val credit: String,
    val width: Int,
    val height: Int,
    val poster: String = "",
)

data class ChatGifChoice(val gif: ChatGif, val preview: String, val expires: Long, val signature: String)

data class ChatLinkPreview(
    val url: String,
    val host: String,
    val title: String,
    val description: String = "",
    val iconUrl: String = "",
)

data class ChatMessage(
    val id: Long,
    val author: ChatPerson,
    val body: String,
    val bodyHtml: String = "",
    val created: Long = 0,
    val threadId: Long = 0,
    val replies: Int = 0,
    val reactions: List<ChatReaction> = emptyList(),
    val attachments: List<ChatAttachment> = emptyList(),
    val quote: ChatQuote? = null,
    val editDeadline: Long = 0,
    val edited: Boolean = false,
    val saved: Boolean = false,
    val pinned: Boolean = false,
    val pinnable: Boolean = true,
    val followed: Boolean = false,
    val locked: Boolean = false,
    val deleted: Boolean = false,
    val deleter: String = "",
    val bot: Boolean = false,
    val imported: Boolean = false,
    val systemEvent: String = "",
    val callRoom: String = "",
    val callVideo: Boolean = true,
    val callEnded: Long = 0,
    val callCreated: Long = 0,
    val callPeople: Int = 0,
    val callReady: Boolean = false,
    val pendingKey: String = "",
    val failure: String = "",
    val links: List<ChatLinkPreview> = emptyList(),
    val gif: ChatGif? = null,
    val officialApp: String = "",
)

data class ChatTimeline(
    val messages: List<ChatMessage> = emptyList(),
    val parent: ChatMessage? = null,
    val loading: Boolean = false,
    val error: String = "",
    val before: Long = 0,
    val after: Long = 0,
    val firstUnread: Long = 0,
    val typing: String = "",
    val focus: Long = 0,
    val gifs: Boolean = false,
)

data class ChatSearchResult(
    val id: Long,
    val conversationId: Long,
    val threadId: Long,
    val author: String,
    val conversation: String,
    val body: String,
    val created: Long,
)

data class ChatSearch(
    val query: String = "",
    val rows: List<ChatSearchResult> = emptyList(),
    val more: Long = 0,
    val loading: Boolean = false,
    val error: String = "",
)

data class ChatScheduledMessage(
    val id: Long,
    val body: String,
    val due: Long,
    val threadId: Long = 0,
)

data class ChatPresentation(
    val showAvatars: Boolean = true,
    val hideAvatarsOnMobile: Boolean = false,
    val compact: Boolean = false,
    val compactMobileOnly: Boolean = false,
    val imagePreviews: Boolean = true,
    val gifAutoplay: Boolean = true,
    val linkPreviews: Boolean = true,
    val unreadOnly: Boolean = false,
    val messageSize: String = "standard",
    val relativeTimestamps: Boolean = false,
    val clock: String = "locale",
)

data class ChatUiState(
    val destination: ChatDestination = ChatDestination.Home,
    val workspace: ChatWorkspace? = null,
    val workspaces: List<ChatWorkspace> = emptyList(),
    val me: ChatPerson? = null,
    val conversations: List<ChatConversation> = emptyList(),
    val sections: List<ChatSection> = emptyList(),
    val directMessagesCollapsed: Boolean = false,
    val conversation: ChatConversation? = null,
    val timeline: ChatTimeline = ChatTimeline(),
    val search: ChatSearch = ChatSearch(),
    val scheduled: List<ChatScheduledMessage> = emptyList(),
    val mentions: List<ChatPerson> = emptyList(),
    val quickReactions: List<String> = listOf("👍", "✅", "👀"),
    val unreadActivity: Int = 0,
    val online: Boolean = true,
    val loading: Boolean = false,
    val callsEnabled: Boolean = false,
    val wantVideoCall: Boolean = true,
    val admin: Boolean = false,
    val canCreateChannel: Boolean = true,
    val commandReply: String = "",
    val gifQuery: String? = null,
    val notice: String = "",
    val messageLinkBase: String = "",
    val autoRead: Boolean = true,
    val canMarkUnread: Boolean = false,
    val uploadLimit: Long = 0,
    val presentation: ChatPresentation = ChatPresentation(),
)

enum class ChatMessageOperation { Save, RemoveSaved, Pin, Unpin, Follow, Unfollow, Lock, Unlock, Delete, MarkUnread }
enum class ChatPageDirection { Earlier, Later, Newest, Refresh }

sealed interface ChatAction {
    data object Back : ChatAction
    data object Refresh : ChatAction
    data object DismissNotice : ChatAction
    data object DismissCommandReply : ChatAction
    data object DismissGifCommand : ChatAction
    data object OpenSearch : ChatAction
    data class SetDirectMessagesCollapsed(val collapsed: Boolean) : ChatAction
    data class OpenPanel(val panel: ChatPanel, val id: Long = 0) : ChatAction
    data class SelectWorkspace(val id: Long) : ChatAction
    data class OpenConversation(val id: Long, val messageId: Long = 0) : ChatAction
    data class OpenThread(val conversationId: Long, val threadId: Long, val messageId: Long = 0) : ChatAction
    data class OpenProfile(val id: Long) : ChatAction
    data class Search(val query: String, val before: Long = 0) : ChatAction
    data class JoinChannel(val id: Long) : ChatAction
    data class Page(val scope: ChatScope, val direction: ChatPageDirection, val cursor: Long = 0) : ChatAction
    data class JumpToDate(val scope: ChatScope, val time: Long) : ChatAction
    data class MarkRead(val scope: ChatScope, val messageId: Long) : ChatAction
    data class Typing(val scope: ChatScope, val active: Boolean) : ChatAction
    data class Send(
        val scope: ChatScope,
        val body: String,
        val quoteId: Long = 0,
        val onComplete: (Boolean) -> Unit = {},
    ) : ChatAction
    data class SendGif(
        val scope: ChatScope,
        val choice: ChatGifChoice,
        val query: String,
        val nonce: String,
        val onComplete: (Boolean) -> Unit,
    ) : ChatAction
    data class Edit(
        val scope: ChatScope,
        val messageId: Long,
        val body: String,
        val onComplete: (Boolean) -> Unit = {},
    ) : ChatAction
    data class Attach(
        val scope: ChatScope,
        val files: List<Uri>,
        val caption: String = "",
        val quoteId: Long = 0,
        val onComplete: (Boolean) -> Unit = {},
        val nonces: List<String> = emptyList(),
        val onUploaded: (Int) -> Unit = {},
    ) : ChatAction
    data class Schedule(
        val scope: ChatScope,
        val body: String,
        val due: Long,
        val quoteId: Long = 0,
        val onComplete: (Boolean) -> Unit = {},
        val nonce: String = "",
    ) : ChatAction
    data class EditScheduled(
        val scope: ChatScope,
        val id: Long,
        val body: String,
        val due: Long,
        val onComplete: (Boolean) -> Unit = {},
    ) : ChatAction
    data class CancelScheduled(val scope: ChatScope, val id: Long) : ChatAction
    data class RetrySend(val scope: ChatScope, val pendingKey: String) : ChatAction
    data class DiscardSend(val scope: ChatScope, val pendingKey: String) : ChatAction
    data class React(val scope: ChatScope, val messageId: Long, val emoji: String, val add: Boolean) : ChatAction
    data class ChangeMessage(val scope: ChatScope, val messageId: Long, val operation: ChatMessageOperation) : ChatAction
    data class Download(val attachment: ChatAttachment, val open: Boolean = true) : ChatAction
    data class StartCall(val conversationId: Long, val video: Boolean) : ChatAction
    data class JoinCall(val conversationId: Long, val room: String, val video: Boolean) : ChatAction
}
