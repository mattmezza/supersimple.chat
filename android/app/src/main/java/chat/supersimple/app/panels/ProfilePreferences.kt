package chat.supersimple.app.panels

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.text.HtmlCompat
import chat.supersimple.app.data.ChatApi
import chat.supersimple.app.data.PushStatus
import chat.supersimple.app.data.flag
import chat.supersimple.app.data.obj as fields
import chat.supersimple.app.data.text
import chat.supersimple.app.chat.ChatPhoto
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ProfileManagement(
    data: JSONObject,
    id: Long,
    base: String,
    api: ChatApi,
    actions: ManageActions,
    onOpenConversation: (Long) -> Unit,
) {
    val account = if (id > 0) data else data.optJSONObject("account") ?: JSONObject()
    val context = LocalContext.current
    val user = account.optLong("id")
    val photoVersion = account.optLong("avatar_version")
    val photo = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) actions.run("Profile photo updated") {
            api.upload("$base/profile/avatar", context.contentResolver, uri, 4L * 1024 * 1024, multipart = false)
        }
    }
    val name = account.text("display_name").ifBlank { account.text("name", "Profile") }
    ManageCard(if (id > 0) name else "Your profile") {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(62.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center) {
                Text(account.text("initials", "?").ifBlank { "?" }, style = MaterialTheme.typography.headlineSmall)
                if (photoVersion > 0) ChatPhoto(api.url("$base/avatars/$user?v=$photoVersion"), Modifier.matchParentSize())
            }
            Column {
                if (id <= 0 || name != account.text("name")) Text(account.text("name").ifBlank { name })
                account.text("job_title").takeIf { it.isNotBlank() }?.let { Text(it) }
                account.text("pronouns").takeIf { it.isNotBlank() }?.let { Text(it) }
                val availability = account.text("effective_presence", account.text("presence"))
                if (availability.isNotBlank()) Text(availability.replaceFirstChar(Char::uppercase), color = MaterialTheme.colorScheme.primary)
            }
        }
        val status = listOf(account.text("status_emoji"), account.text("status_text")).filter { it.isNotBlank() }.joinToString(" ")
        val until = account.optLong("status_until")
        if (status.isNotBlank() && (until == 0L || until > Instant.now().epochSecond)) Text(status)
        if (id > 0) {
            account.text("location").takeIf { it.isNotBlank() }?.let { Text(it) }
            account.text("timezone").takeIf { it.isNotBlank() }?.let { Text(it) }
            HtmlCompat.fromHtml(account.text("bio_html"), HtmlCompat.FROM_HTML_MODE_COMPACT).toString().trim()
                .takeIf { it.isNotBlank() }?.let { Text(it) }
            if (account.flag("can_message") && !account.flag("self")) Button(enabled = !actions.busy, onClick = {
                actions.run(message = null, refresh = false) {
                    val target = api.post("$base/settings/dm", fields("user" to id)).getLong("id")
                    onOpenConversation(target)
                }
            }) { Text("Message") }
        } else {
            account.text("email").takeIf { it.isNotBlank() }?.let { Text(it) }
            FlowRow {
                TextButton(enabled = !actions.busy, onClick = { photo.launch("image/*") }) { Text("Change photo") }
                if (photoVersion > 0) TextButton(enabled = !actions.busy, onClick = {
                    actions.run("Profile photo removed") { api.post("$base/account/avatar-remove") }
                }) { Text("Remove photo") }
            }
        }
    }
    if (id > 0) return
    val keys = listOf("first_name" to "First name", "last_name" to "Last name", "display_name" to "Display name",
        "job_title" to "Job title", "pronouns" to "Pronouns", "location" to "Location", "bio" to "About me")
    val draft = remember(account) { mutableStateMapOf(*keys.map { (key, _) -> key to account.text(key) }.toTypedArray()) }
    ManageCard("Edit profile") {
        keys.forEach { (key, label) ->
            val limit = when (key) {
                "job_title", "location" -> 100
                "pronouns" -> 48
                "bio" -> 600
                else -> 80
            }
            ManageField(label, draft[key].orEmpty(), { draft[key] = it }, limit, multiline = key == "bio")
        }
        Button(enabled = !actions.busy && draft["first_name"].orEmpty().isNotBlank(), onClick = {
            actions.run("Profile updated") { api.post("$base/account/profile", JSONObject(draft.toMap())) }
        }) { Text("Save profile") }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StatusManagement(account: JSONObject, base: String, api: ChatApi, actions: ManageActions) {
    val oldExpiry = account.optLong("status_until").takeIf { it > Instant.now().epochSecond }
    val active = oldExpiry != null || account.optLong("status_until") == 0L
    var status by remember(account) { mutableStateOf(if (active) account.text("status_text") else "") }
    var emoji by remember(account) { mutableStateOf(if (active) account.text("status_emoji") else "") }
    var duration by remember(account) { mutableStateOf(if (oldExpiry == null) "0" else "current") }
    var snooze by remember(account) { mutableStateOf(oldExpiry != null && account.flag("status_snooze")) }
    var presence by remember(account) { mutableStateOf(account.text("presence", "automatic")) }
    val durations = buildList {
        oldExpiry?.let {
            val label = DateTimeFormatter.ofPattern("MMM d, HH:mm").withZone(ZoneId.systemDefault()).format(Instant.ofEpochSecond(it))
            add("current" to label)
        }
        addAll(listOf("0" to "Never", "1800" to "30 minutes", "3600" to "1 hour", "14400" to "4 hours",
            "86400" to "Tomorrow", "604800" to "1 week"))
    }
    ManageCard("Status") {
        ManageField("Status", status, { status = it })
        ManageField("Emoji", emoji, { emoji = it }, 32)
        FlowRow {
            listOf("💬" to "Available", "📅" to "In a meeting", "☕" to "On a break", "🎧" to "Focusing",
                "🌴" to "On vacation", "🏠" to "Working remotely", "🤒" to "Out sick").forEach { (symbol, label) ->
                TextButton(onClick = { emoji = symbol; status = label }) { Text(symbol) }
            }
        }
        ManageChoice("Clear after", duration, durations) { duration = it }
        if (duration != "0") ManageSwitch("Snooze notifications until status clears", snooze) { snooze = it }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = !actions.busy && (status.isNotBlank() || emoji.isNotBlank()), onClick = {
                val expires = when (duration) {
                    "current" -> oldExpiry ?: 0
                    "0" -> 0
                    else -> Instant.now().epochSecond + duration.toLong()
                }
                actions.run("Status updated") { api.post("$base/account/status", fields("emoji" to emoji,
                    "status" to status, "until" to expires, "snooze" to (snooze && expires > 0))) }
            }) { Text("Save status") }
            TextButton(enabled = !actions.busy && (status.isNotBlank() || emoji.isNotBlank()), onClick = {
                actions.run("Status cleared") { api.post("$base/account/status",
                    fields("emoji" to "", "status" to "", "until" to 0, "snooze" to false)) }
            }) { Text("Clear status") }
        }
    }
    ManageCard("Availability") {
        ManageChoice("Availability", presence, listOf("automatic" to "Automatic", "online" to "Online", "away" to "Away",
            "busy" to "Busy", "offline" to "Appear offline")) { presence = it }
        Button(enabled = !actions.busy, onClick = {
            actions.run("Availability updated") { api.post("$base/account/presence", fields("presence" to presence)) }
        }) { Text("Update availability") }
    }
}

internal data class PreferenceSection(val key: String, val title: String, val detail: String)

internal val preferenceSections = listOf(
    PreferenceSection("appearance", "Appearance", "Color scheme and accent"),
    PreferenceSection("notifications", "Notifications", "Alerts, previews, and email digest"),
    PreferenceSection("calls", "Audio and video", "Ringing and call defaults"),
    PreferenceSection("messages", "Messages", "Avatars, previews, and text size"),
    PreferenceSection("reading", "Mark as read", "When conversations are marked read"),
    PreferenceSection("home", "Home", "Which conversations appear on Home"),
    PreferenceSection("region", "Language and region", "Time zone and clock format"),
)

@Composable
internal fun PreferencesOverview(origin: String, select: (String) -> Unit, changeServer: () -> Unit) {
    ManageCard("") {
        preferenceSections.forEach { section ->
            ManageLink(section.title, section.detail) { select(section.key) }
        }
    }
    ManageCard("Connection") {
        ManageLink("Change server", origin, changeServer)
    }
}

@Composable
internal fun PreferenceSettings(
    section: PreferenceSection,
    data: JSONObject,
    base: String,
    api: ChatApi,
    actions: ManageActions,
    notificationsEnabled: Boolean,
    onNotificationsChange: (Boolean) -> Unit,
    pushStatus: PushStatus,
    onChooseDistributor: () -> Unit,
) {
    val account = data.optJSONObject("account") ?: JSONObject()
    val screen = section.key
    val draft = remember(account, screen) { mutableStateMapOf<String, Any>() }
    fun string(key: String, fallback: String) = (draft[key] as? String) ?: account.text(key, fallback)
    fun boolean(key: String, fallback: Boolean) = (draft[key] as? Boolean) ?: account.flag(key, fallback)
    @Composable fun choice(key: String, title: String, default: String, options: List<Pair<String, String>>) {
        ManageChoice(title, string(key, default), options) { draft[key] = it }
    }
    @Composable fun toggle(key: String, title: String, default: Boolean) {
        ManageSwitch(title, boolean(key, default)) { draft[key] = it }
    }
    @Composable fun field(key: String, title: String, default: String, limit: Int = 120) {
        ManageField(title, string(key, default), { draft[key] = it }, limit)
    }
    fun networkFields(): JSONObject = JSONObject().apply {
        fun text(key: String, fallback: String) { put(key, string(key, fallback)) }
        fun flag(key: String, fallback: Boolean) { put(key, boolean(key, fallback)) }
        when (screen) {
            "appearance" -> {
                text("theme", "system"); text("font", "default"); text("accent", "workspace")
                text("corner_radius", "medium"); flag("gradient", false)
            }
            "notifications" -> {
                text("notify", "mentions"); text("digest_time", "09:00")
                put("timezone", string("digest_timezone", ZoneId.systemDefault().id))
                put("paused_until", account.optLong("paused_until"))
                flag("push", true); flag("email_digest", true); flag("show_preview", false)
            }
            "calls" -> {
                text("call_mode", "video"); text("call_status", "In a call"); text("call_emoji", "📞")
                text("call_sound", "orbit"); flag("incoming_calls", true)
            }
            "messages" -> {
                flag("show_display", false); flag("compact", false); flag("previews", true)
                flag("show_message_avatars", true); flag("link_previews", true)
                flag("hide_message_avatars_on_mobile", false); flag("compact_mobile_only", false)
                text("message_size", "standard"); text("message_time", "clock")
            }
            "reading" -> flag("mark_read", true)
            "home" -> flag("unread_only", false)
            "region" -> {
                text("timezone", ZoneId.systemDefault().id); text("clock", "locale")
                flag("auto_timezone", !account.flag("timezone_manual"))
            }
        }
    }
    if (screen == "notifications") {
        ManageCard("On this device") {
            AndroidNotificationSettings(notificationsEnabled, onNotificationsChange, pushStatus, onChooseDistributor)
        }
        ManageCard("In this workspace") {
            choice("notify", "Notify me about", "mentions", listOf("mentions" to "DMs, mentions, and followed threads",
                "all" to "All messages", "nothing" to "Nothing"))
            toggle("push", "Allow notification delivery", true)
            toggle("show_preview", "Include message previews", false)
            if (account.optLong("paused_until") > Instant.now().epochSecond) TextButton(enabled = !actions.busy, onClick = {
                actions.run("Notifications resumed") { api.post("$base/account/snooze", fields("until" to 0)) }
            }) { Text("Resume notifications") }
        }
        ManageCard("Email digest") {
            toggle("email_digest", "Send a daily email digest", true)
            if (boolean("email_digest", true)) {
                field("digest_time", "Delivery time (HH:mm)", "09:00", 5)
                field("digest_timezone", "Time zone", ZoneId.systemDefault().id, 64)
            }
        }
    } else ManageCard("") {
        when (screen) {
            "appearance" -> {
                choice("theme", "Color scheme", "system", listOf("device" to "Default", "system" to "System", "light" to "Light", "dark" to "Dark"))
                choice("accent", "Accent color", "workspace", listOf("workspace" to "Workspace default") + palettes)
            }
            "calls" -> {
                toggle("incoming_calls", "Allow incoming calls", true)
                val ringing = string("call_sound", "orbit")
                ManageSwitch("Ring for incoming calls", ringing != "off") { draft["call_sound"] = if (it) "orbit" else "off" }
                choice("call_mode", "Default call type", "video", listOf("video" to "Video", "voice" to "Voice"))
                field("call_status", "Status during calls", "In a call")
                field("call_emoji", "Emoji during calls", "📞", 32)
            }
            "messages" -> {
                toggle("show_display", "Prefer display names", false)
                toggle("show_message_avatars", "Show message avatars", true)
                if (boolean("show_message_avatars", true)) toggle("hide_message_avatars_on_mobile", "Hide avatars on phones", false)
                toggle("previews", "Show image previews", true)
                toggle("link_previews", "Show link previews", true)
                toggle("compact", "Use compact message spacing", false)
                if (boolean("compact", false)) toggle("compact_mobile_only", "Use compact spacing only on phones", false)
                choice("message_size", "Message text size", "standard", listOf("small" to "Small", "standard" to "Standard",
                    "large" to "Large", "extra-large" to "Extra large"))
                choice("message_time", "Timestamps", "clock", listOf("clock" to "Clock time", "relative" to "Relative time"))
            }
            "reading" -> toggle("mark_read", "Mark conversations read when opened", true)
            "home" -> toggle("unread_only", "Show only unread conversations", false)
            "region" -> {
                toggle("auto_timezone", "Detect time zone automatically", !account.flag("timezone_manual"))
                field("timezone", "Time zone", ZoneId.systemDefault().id, 64)
                choice("clock", "Time format", "locale", listOf("locale" to "System default", "12" to "12-hour", "24" to "24-hour"))
            }
        }
    }
    Button(enabled = !actions.busy && draft.isNotEmpty(), onClick = {
        actions.run("Preferences saved") { api.post("$base/account/$screen", networkFields()) }
    }) { Text("Save preferences") }
}
