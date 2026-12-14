package chat.supersimple.app.panels

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccessTime
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.text.HtmlCompat
import chat.supersimple.app.chat.ChatAvatar
import chat.supersimple.app.chat.ChatPerson
import chat.supersimple.app.chat.isStatusActive
import chat.supersimple.app.data.ChatApi
import chat.supersimple.app.data.flag
import chat.supersimple.app.data.obj as fields
import chat.supersimple.app.data.person
import chat.supersimple.app.data.text
import org.json.JSONObject

@Composable
internal fun ProfileOverview(
    data: JSONObject,
    contact: Boolean,
    workspace: Long,
    base: String,
    api: ChatApi,
    actions: ManageActions,
    edit: () -> Unit,
    onOpenConversation: (Long) -> Unit,
) {
    val account = if (contact) data else data.optJSONObject("account") ?: JSONObject()
    val person = api.person(account, workspace)
    val own = !contact || account.flag("self")
    val alias = account.text("display_name")
    val name = if (account.flag("show_display")) alias.ifBlank { person.name } else person.name
    val alternate = when {
        alias.isBlank() || alias == person.name -> ""
        name == alias -> person.name
        else -> alias
    }
    val bio = remember(account, contact) {
        if (contact) HtmlCompat.fromHtml(account.text("bio_html"), HtmlCompat.FROM_HTML_MODE_COMPACT).toString().trim()
        else account.text("bio").trim()
    }
    val message: (() -> Unit)? = if (person.id > 0 && (own || account.flag("can_message"))) ({
        actions.run(message = null, refresh = false) {
            val target = api.post("$base/settings/dm", fields("user" to person.id)).getLong("id")
            onOpenConversation(target)
        }
    }) else null
    ProfileHero(
        person, name, alternate, account.text("job_title"), actions.busy,
        edit = edit.takeIf { own },
        message = message,
    )
    if (bio.isNotBlank()) ManageCard("About") {
        SelectionContainer {
            Text(bio, style = MaterialTheme.typography.bodyLarge)
        }
    }
    val details = listOf(
        ProfileDetail(Icons.Outlined.PersonOutline, "Pronouns", account.text("pronouns")),
        ProfileDetail(Icons.Outlined.LocationOn, "Location", account.text("location")),
        ProfileDetail(Icons.Outlined.AccessTime, "Time zone", account.text("timezone").replace('_', ' ')),
        ProfileDetail(Icons.Outlined.Group, "Workspace role", account.text("role").replaceFirstChar(Char::uppercase)),
        ProfileDetail(Icons.Outlined.Email, "Email", if (own) account.text("email") else ""),
    ).filter { it.value.isNotBlank() }
    if (details.isNotEmpty()) ManageCard("Details") {
        details.forEachIndexed { index, detail ->
            if (index > 0) HorizontalDivider()
            Row(
                Modifier.fillMaxWidth().padding(vertical = 5.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Icon(detail.icon, null, Modifier.padding(10.dp).size(20.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(detail.label, style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    SelectionContainer {
                        Text(detail.value, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        }
    }
}

private data class ProfileDetail(val icon: ImageVector, val label: String, val value: String)

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun ProfileHero(
    person: ChatPerson,
    name: String,
    alternate: String,
    job: String,
    busy: Boolean,
    edit: (() -> Unit)?,
    message: (() -> Unit)?,
) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        color = colors.surfaceContainerLow,
        border = BorderStroke(1.dp, colors.outlineVariant),
    ) {
        Box {
            Box(
                Modifier.fillMaxWidth().height(112.dp).background(
                    Brush.linearGradient(listOf(colors.primary, lerp(colors.primary, colors.primaryContainer, 0.7f))),
                ),
            )
            Column(
                Modifier.fillMaxWidth().padding(start = 20.dp, top = 54.dp, end = 20.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Surface(shape = RoundedCornerShape(28.dp), color = colors.surfaceContainerLow) {
                    Box(Modifier.padding(5.dp)) {
                        ChatAvatar(person.copy(statusEmoji = ""), 90.dp, shape = RoundedCornerShape(23.dp))
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(name, Modifier.semantics { heading() }, style = type.headlineMedium, fontWeight = FontWeight.Bold)
                    if (alternate.isNotBlank()) Text(alternate, style = type.bodyLarge, color = colors.onSurfaceVariant)
                    if (job.isNotBlank()) Text(job, style = type.titleSmall, color = colors.onSurfaceVariant)
                }
                if (person.presence.isNotBlank()) {
                    val dot = when (person.presence) {
                        "online" -> colors.tertiary
                        "away" -> colors.primary
                        "busy" -> colors.error
                        else -> colors.outline
                    }
                    Surface(shape = CircleShape, color = colors.secondaryContainer) {
                        Row(Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(8.dp).background(dot, CircleShape))
                            Text(person.presence.replaceFirstChar(Char::uppercase), style = type.labelMedium)
                        }
                    }
                }
                if ((person.statusEmoji.isNotBlank() || person.statusText.isNotBlank()) && isStatusActive(person.statusUntil)) {
                    Surface(Modifier.fillMaxWidth(), color = colors.surfaceContainerHigh, shape = RoundedCornerShape(16.dp)) {
                        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            if (person.statusEmoji.isNotBlank()) Text(person.statusEmoji, style = type.titleMedium)
                            if (person.statusText.isNotBlank()) Text(person.statusText, style = type.bodyMedium)
                        }
                    }
                }
                if (edit != null || message != null) FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (edit != null) Button(enabled = !busy, onClick = edit) {
                        ProfileAction(Icons.Outlined.Edit, "Edit profile")
                    }
                    if (message != null) {
                        if (edit == null) Button(enabled = !busy, onClick = message) {
                            ProfileAction(Icons.Outlined.ChatBubbleOutline, "Message")
                        } else OutlinedButton(enabled = !busy, onClick = message) {
                            ProfileAction(Icons.Outlined.ChatBubbleOutline, "Message yourself")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfileAction(icon: ImageVector, label: String) {
    Icon(icon, null, Modifier.size(18.dp))
    Text(label, Modifier.padding(start = 8.dp))
}

private data class ProfileField(val key: String, val label: String, val limit: Int = 80)

private val profileNameFields = listOf(
    ProfileField("first_name", "First name"),
    ProfileField("last_name", "Last name"),
    ProfileField("display_name", "Display name"),
)
private val profileAboutFields = listOf(
    ProfileField("job_title", "Job title", 100),
    ProfileField("pronouns", "Pronouns", 48),
    ProfileField("location", "Location", 100),
    ProfileField("bio", "About me", 600),
)

@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun ProfileEditor(
    account: JSONObject,
    workspace: Long,
    base: String,
    api: ChatApi,
    actions: ManageActions,
    done: () -> Unit,
) {
    val context = LocalContext.current
    val person = api.person(account, workspace)
    val draft = remember(person.id) {
        mutableStateMapOf(*(profileNameFields + profileAboutFields).map { it.key to account.text(it.key) }.toTypedArray())
    }
    val photo = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) actions.run("Profile photo updated") {
            api.upload("$base/profile/avatar", context.contentResolver, uri, 4L * 1024 * 1024, multipart = false)
        }
    }
    ManageCard("Profile photo") {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            ChatAvatar(person.copy(statusEmoji = ""), 60.dp, shape = RoundedCornerShape(16.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(enabled = !actions.busy, onClick = { photo.launch("image/*") }) { Text("Change photo") }
                if (person.avatarUrl.isNotBlank()) TextButton(enabled = !actions.busy, onClick = {
                    actions.run("Profile photo removed") { api.post("$base/account/avatar-remove") }
                }) { Text("Remove photo") }
            }
        }
    }
    listOf("Name" to profileNameFields, "About" to profileAboutFields).forEach { (title, entries) ->
        ManageCard(title) {
            entries.forEach { field ->
                ManageField(field.label, draft[field.key].orEmpty(), { draft[field.key] = it }, field.limit,
                    multiline = field.key == "bio")
            }
        }
    }
    Button(
        modifier = Modifier.fillMaxWidth(),
        enabled = !actions.busy && draft["first_name"].orEmpty().isNotBlank(),
        onClick = {
            val payload = JSONObject(draft.toMap())
            actions.run(message = null, refresh = false) {
                api.post("$base/account/profile", payload)
                done()
            }
        },
    ) { Text("Save profile") }
}
