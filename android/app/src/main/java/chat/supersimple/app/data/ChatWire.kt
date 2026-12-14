package chat.supersimple.app.data

import chat.supersimple.app.chat.ChatAttachment
import chat.supersimple.app.chat.ChatConversation
import chat.supersimple.app.chat.ChatGif
import chat.supersimple.app.chat.ChatGifChoice
import chat.supersimple.app.chat.ChatKind
import chat.supersimple.app.chat.ChatLinkPreview
import chat.supersimple.app.chat.ChatMessage
import chat.supersimple.app.chat.ChatPerson
import chat.supersimple.app.chat.ChatPresentation
import chat.supersimple.app.chat.ChatQuote
import chat.supersimple.app.chat.ChatReaction
import chat.supersimple.app.chat.ChatScheduledMessage
import chat.supersimple.app.chat.ChatSearchResult
import chat.supersimple.app.chat.ChatSection
import chat.supersimple.app.chat.ChatTimeline
import chat.supersimple.app.chat.ChatWorkspace
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject

internal fun obj(vararg fields: Pair<String, Any>): JSONObject = JSONObject().apply {
    fields.forEach { (key, value) -> put(key, value) }
}

internal fun JSONArray?.objects(): List<JSONObject> =
    if (this == null) emptyList() else (0 until length()).mapNotNull(::optJSONObject)

internal fun JSONArray?.strings(): List<String> =
    if (this == null) emptyList() else (0 until length()).mapNotNull { opt(it) as? String }

internal fun JSONObject.text(key: String, fallback: String = ""): String =
    if (isNull(key)) fallback else optString(key, fallback)

internal fun JSONObject.flag(key: String, fallback: Boolean = false): Boolean = when (val value = opt(key)) {
    is Number -> value.toLong() != 0L
    is Boolean -> value
    is String -> value == "true" || (value.toLongOrNull() ?: 0) != 0L
    else -> fallback
}

internal fun JSONObject.chatPresentation(): ChatPresentation = ChatPresentation(
    showAvatars = flag("show_message_avatars", true),
    hideAvatarsOnMobile = flag("hide_message_avatars_on_mobile"),
    compact = flag("compact"),
    compactMobileOnly = flag("compact_mobile_only"),
    imagePreviews = flag("previews", true),
    gifAutoplay = flag("gif_autoplay", true),
    linkPreviews = flag("link_previews", true),
    unreadOnly = flag("unread_only"),
    messageSize = text("message_size", "standard"),
    relativeTimestamps = text("message_time") == "relative",
    clock = text("clock", "locale"),
)

internal fun JSONObject.resolvedPresence(): String {
    val setting = text("presence")
    if (setting.isNotBlank() && setting != "automatic") return setting
    text("effective_presence").takeIf(String::isNotBlank)?.let { return it }
    if (setting.isBlank() && !has("seen") && !has("online")) return ""
    // DM rows name the same workspace last-seen timestamp "online".
    val elapsed = System.currentTimeMillis() / 1_000 - optLong("seen", optLong("online"))
    return when {
        elapsed < 180 -> "online"
        elapsed < 900 -> "away"
        else -> "offline"
    }
}

internal fun ChatApi.person(row: JSONObject, workspace: Long, id: Long = row.optLong("id")): ChatPerson {
    val avatar = row.optLong("avatar_user", id)
    val version = row.optLong("avatar_version")
    val avatarPath = if (workspace > 0) "/w/$workspace/avatars/$avatar" else "/avatars/$avatar"
    val callStatus = row.text("live_call_status")
    return ChatPerson(
        id, row.text("name", "Former teammate"),
        avatarUrl = if (avatar > 0 && version > 0) url("$avatarPath?v=$version") else "",
        color = row.text("color"),
        presence = row.resolvedPresence(),
        statusEmoji = if (callStatus.isNotBlank()) row.text("live_call_emoji") else row.text("status_emoji"),
        statusText = callStatus.ifBlank { row.text("status_text") },
        statusUntil = if (callStatus.isNotBlank()) 0 else row.optLong("status_until"),
        initials = row.text("initials"),
    )
}

internal fun ChatApi.workspace(row: JSONObject, unread: Int): ChatWorkspace {
    val id = row.optLong("id")
    val version = row.optLong("icon_version")
    return ChatWorkspace(id, row.text("name"), if (version > 0L) url("/w/$id/icon?v=$version") else "",
        unread, row.text("url_key"), row.text("color"))
}

internal fun ChatApi.conversation(row: JSONObject, workspace: Long, sections: Map<Long, Long>, admin: Boolean): ChatConversation {
    val id = row.optLong("id")
    val kind = when (row.text("kind")) {
        "dm" -> ChatKind.Direct
        "private" -> ChatKind.Private
        else -> ChatKind.Channel
    }
    val joined = row.flag("joined")
    val archived = row.flag("archived")
    val group = row.flag("group_dm")
    return ChatConversation(
        id = id,
        name = row.text("name"),
        kind = kind,
        topic = row.text("topic"),
        unread = row.optInt("unread"),
        sectionId = sections[id] ?: 0,
        joined = joined,
        archived = archived,
        canPost = row.flag("can_post", joined && !archived),
        canJoin = !joined && !archived && kind != ChatKind.Direct,
        canManageMessages = admin || row.flag("manager"),
        canLockThreads = admin && !archived,
        directPerson = row.optLong("avatar_user").takeIf { kind == ChatKind.Direct && !group && it > 0 }
            ?.let { person(row, workspace, it) },
        group = group,
        callRoom = row.text("room"),
        callVideo = row.text("room_mode") != "voice",
        alternateName = row.text("alternate_name"),
    )
}

internal fun ChatApi.message(row: JSONObject, workspace: Long): ChatMessage = ChatMessage(
    id = row.optLong("id"),
    author = person(row, workspace, row.optLong("user_id")),
    body = row.text("body"),
    bodyHtml = row.text("body_html"),
    created = row.optLong("created"),
    threadId = row.optLong("thread_id"),
    replies = row.optInt("replies"),
    reactions = row.optJSONArray("reactions").objects().map {
        ChatReaction(it.text("emoji"), it.optInt("total"), it.flag("mine"))
    },
    attachments = row.optJSONArray("files").objects().mapNotNull {
        val id = it.text("public_id").takeIf { value -> value.matches(FileId) } ?: return@mapNotNull null
        val mime = it.text("mime", "application/octet-stream")
        val source = url("/files/$id")
        ChatAttachment(
            id.hashCode().toLong(), it.text("name", "Attachment"), mime, source,
            if (it.optInt("image_width") > 0) "$source?preview=1" else "", it.optLong("size")
        )
    },
    quote = row.text("quote_name").takeIf(String::isNotBlank)?.let { ChatQuote(it, row.text("quote_body")) },
    editDeadline = row.optLong("edit_deadline"),
    edited = row.optLong("edited") > 0L,
    saved = row.flag("saved"),
    pinned = row.flag("pinned"),
    pinnable = row.flag("pinnable"),
    followed = row.flag("followed"),
    locked = row.flag("thread_locked"),
    deleted = row.optLong("deleted_at") > 0L,
    deleter = row.text("deleter"),
    bot = row.flag("bot"),
    officialApp = row.text("official_app"),
    imported = row.flag("imported"),
    systemEvent = row.text("system_event"),
    callRoom = row.text("call_room"),
    callVideo = row.text("call_mode") != "voice",
    callEnded = row.optLong("call_ended"),
    callCreated = row.optLong("call_created"),
    callPeople = row.optInt("call_people"),
    callReady = row.flag("call_ready"),
    gif = row.optJSONObject("gif")?.gif(),
    links = row.optJSONArray("links").objects().mapNotNull {
        val link = it.text("url").toHttpUrlOrNull() ?: return@mapNotNull null
        if (link.username.isNotEmpty() || link.password.isNotEmpty()) return@mapNotNull null
        ChatLinkPreview(link.toString(), it.text("host"), it.text("title"), it.text("description"),
            if (it.flag("icon")) url("/link-icons/${it.optLong("id")}") else "")
    },
)

internal fun ChatApi.timeline(data: JSONObject, workspace: Long, thread: Long): ChatTimeline {
    val messages = data.optJSONArray("messages").objects().map { message(it, workspace) }
    return ChatTimeline(
        messages = messages.filterNot { thread > 0 && it.id == thread },
        parent = messages.firstOrNull { thread > 0 && it.id == thread },
        before = data.optJSONObject("before")?.optLong("id") ?: 0,
        after = data.optJSONObject("after")?.optLong("id") ?: 0,
        firstUnread = data.optLong("unread"),
        focus = data.optLong("focus"),
        gifs = data.flag("gifs"),
    )
}

private val KlipyHosts = setOf("static.klipy.com", "static1.klipy.com", "static2.klipy.com")

private fun gifUrl(value: String): String? = value.toHttpUrlOrNull()?.takeIf { url ->
    url.isHttps && url.host in KlipyHosts && url.port == 443 && url.username.isEmpty() && url.password.isEmpty()
}?.let { value }

private fun JSONObject.gif(): ChatGif? {
    val url = gifUrl(text("url")) ?: return null
    return ChatGif(text("slug"), url, text("title"), text("credit"), optInt("width"), optInt("height"),
        gifUrl(text("poster")).orEmpty())
}

internal fun JSONObject.gifChoices(): List<ChatGifChoice> = optJSONArray("items").objects().map { row ->
    val gif = row.optJSONObject("gif")?.gif() ?: error("GIF results are unavailable.")
    ChatGifChoice(gif, gifUrl(row.text("preview")) ?: gif.url,
        row.optLong("expires"), row.text("signature"))
}

internal fun ChatGif.json(): JSONObject = obj(
    "slug" to slug, "url" to url, "title" to title, "credit" to credit, "width" to width, "height" to height,
).apply { if (poster.isNotEmpty()) put("poster", poster) }

internal fun ChatApi.searchResult(row: JSONObject): ChatSearchResult = ChatSearchResult(
    row.optLong("id"), row.optLong("channel_id"), row.optLong("thread_id"),
    row.text("author"), row.text("channel"), row.text("body"), row.optLong("created")
)

internal fun JSONObject.sections(): List<ChatSection> = optJSONArray("sections").objects().map {
    ChatSection(it.optLong("id"), it.text("name"))
}

internal fun JSONObject.scheduled(): List<ChatScheduledMessage> = optJSONArray("scheduled").objects().map {
    ChatScheduledMessage(it.optLong("id"), it.text("body"), it.optLong("due"), it.optLong("thread_id"))
}

private val FileId = Regex("[A-Za-z0-9_-]{1,128}")
