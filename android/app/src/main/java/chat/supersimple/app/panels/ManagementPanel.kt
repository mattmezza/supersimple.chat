package chat.supersimple.app.panels

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import chat.supersimple.app.chat.ChatToolbar
import chat.supersimple.app.data.ChatApi
import chat.supersimple.app.data.PushStatus
import chat.supersimple.app.data.objects as wireObjects
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.json.JSONObject

@Composable
internal fun ManagementPanel(
    panel: String,
    workspace: Long,
    workspaceName: String,
    workspaceKey: String,
    api: ChatApi,
    onBack: () -> Unit,
    onOpenConversation: (Long) -> Unit,
    onOpenMessage: (Long, Long) -> Unit,
    onSignOut: () -> Unit,
    onChangeServer: () -> Unit,
    id: Long = 0,
    onOpenThread: (Long, Long, Long) -> Unit = { _, _, _ -> },
    notificationsEnabled: Boolean = false,
    onNotificationsChange: (Boolean) -> Unit = {},
    pushStatus: PushStatus = PushStatus.OFF,
    onChooseDistributor: () -> Unit = {},
    onPreference: (String) -> Unit,
    onOpenProfile: (Long) -> Unit,
    onEditProfile: () -> Unit,
) {
    if (panel == "SignOut") {
        ManageConfirmation("Sign out?", "Sign out of ${api.origin} on this device.", "Sign out", onBack, onSignOut)
        return
    }
    val scope = rememberCoroutineScope()
    var revision by remember(api, workspace, panel, id) { mutableIntStateOf(0) }
    val actions = remember(api, workspace, panel, id) { ManageActions(scope) { revision++ } }
    val context = LocalContext.current
    val base = if (workspace > 0) "/w/$workspace" else ""
    var data by remember(api, workspace, panel, id) { mutableStateOf<JSONObject?>(null) }
    var loadError by remember(api, workspace, panel, id) { mutableStateOf<String?>(null) }
    val preference = preferenceSections.firstOrNull { panel == "Preferences/${it.key}" }
    val path = when (panel) {
        "Profile" -> if (id > 0) "$base/profiles/$id?data=1" else "$base/preferences/profile?data=1"
        "EditProfile" -> "$base/preferences/profile?data=1"
        "Status" -> "$base/preferences/status?data=1"
        "WorkspaceSettings" -> "$base/insights/settings?data=1&tab=general"
        "ChannelDetails" -> "$base/c/$id/details/details?data=1"
        else -> preference?.let { "$base/preferences/${it.key}?data=1" }
    }
    LaunchedEffect(api, path, revision) {
        if (path == null) return@LaunchedEffect
        loadError = null
        try {
            data = api.get(path)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            loadError = error.message ?: "This page could not be loaded."
        }
    }
    val title = when (panel) {
        "WorkspaceSettings" -> "Workspace settings"
        "ChannelDetails" -> "Conversation details"
        "Profile" -> if (id > 0) "Profile" else "Your profile"
        "EditProfile" -> "Edit profile"
        else -> preference?.title ?: panel
    }
    Column(Modifier.fillMaxSize().safeDrawingPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        ChatToolbar(onBack = onBack, title = {
            Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        })
        Column(Modifier.weight(1f).widthIn(max = 640.dp).fillMaxWidth()
            .verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            actions.notice?.let { Text(it, color = if (actions.failed) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.primary) }
            loadError?.let {
                Text(it, color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { revision++ }) { Text("Retry") }
            }
            val content = data
            if (path != null && content == null) {
                if (loadError == null) CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
                return@Column
            }
            key(panel, id) {
                when (panel) {
                    "Profile" -> ProfileOverview(requireNotNull(content), id > 0, workspace, base, api, actions,
                        onEditProfile, onOpenConversation)
                    "EditProfile" -> ProfileEditor(requireNotNull(content).optJSONObject("account") ?: JSONObject(),
                        workspace, base, api, actions, onBack)
                    "Status" -> StatusManagement(requireNotNull(content).optJSONObject("account") ?: JSONObject(), base, api, actions)
                    "Preferences" -> PreferencesOverview(api.origin, onPreference, onChangeServer)
                    "WorkspaceSettings" -> WorkspaceManagement(requireNotNull(content), workspaceName, base, api, actions)
                    "ChannelDetails" -> ChannelManagement(requireNotNull(content), workspace, workspaceKey, id, base, api, actions, onOpenConversation,
                        onOpenMessage, onOpenThread, onOpenProfile, onBack)
                    "Help" -> {
                        ManageCard("Super Simple Chat") {
                            ManageLink("Open web app") { actions.browse(context, api.url("/")) }
                        }
                    }
                    else -> preference?.let {
                        PreferenceSettings(it, requireNotNull(content), base, api, actions, notificationsEnabled,
                            onNotificationsChange, pushStatus, onChooseDistributor)
                    }
                }
            }
        }
    }
}

@Composable
internal fun AndroidNotificationSettings(
    enabled: Boolean,
    onChange: (Boolean) -> Unit,
    status: PushStatus,
    onChooseDistributor: () -> Unit,
) {
    val context = LocalContext.current
    ManageSwitch("Android notifications", enabled, onChange)
    ManageLink("Android notification settings") {
        context.startActivity(
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        )
    }
    if (!enabled) return
    val description = when (status) {
        PushStatus.OFF -> null
        PushStatus.UNAVAILABLE -> "This server hasn’t enabled Android background push."
        PushStatus.NO_DISTRIBUTOR -> "Install a UnifiedPush distributor to get incoming call alerts in the background."
        PushStatus.CHOOSE_DISTRIBUTOR -> "Choose a distributor to get incoming call alerts in the background."
        PushStatus.REGISTERING -> "Connecting to your push distributor…"
        PushStatus.ACTIVE -> "Background push is active."
        PushStatus.FAILED -> "Background push couldn’t connect."
    }
    if (description != null) Text(description, style = MaterialTheme.typography.bodySmall)
    if (status in listOf(PushStatus.CHOOSE_DISTRIBUTOR, PushStatus.ACTIVE, PushStatus.FAILED)) {
        TextButton(onClick = onChooseDistributor) { Text("Choose push distributor") }
    }
}

internal class ManageActions(private val scope: CoroutineScope, private val reload: () -> Unit) {
    var busy by mutableStateOf(false)
        private set
    var notice by mutableStateOf<String?>(null)
        private set
    var failed by mutableStateOf(false)
        private set

    fun run(message: String? = "Saved", refresh: Boolean = true, operation: suspend () -> Unit) {
        if (busy) return
        busy = true
        notice = null
        failed = false
        scope.launch {
            try {
                operation()
                notice = message
                if (refresh) reload()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                failed = true
                notice = error.message ?: "Could not complete this action."
            } finally {
                busy = false
            }
        }
    }

    fun browse(context: Context, url: String) {
        runCatching { CustomTabsIntent.Builder().build().launchUrl(context, Uri.parse(url)) }
            .onFailure { failed = true; notice = "Install a browser to open this page." }
    }
}

@Composable
internal fun ManageCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    OutlinedCard(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.outlinedCardColors(containerColor = colors.surfaceContainerLow, contentColor = colors.onSurface),
        border = BorderStroke(1.dp, colors.outlineVariant),
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (title.isNotBlank()) Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
internal fun ManageField(label: String, value: String, update: (String) -> Unit, max: Int = 120,
    multiline: Boolean = false, keyboard: KeyboardType = KeyboardType.Text) {
    OutlinedTextField(value, { update(it.take(max)) }, modifier = Modifier.fillMaxWidth(),
        label = { Text(label) }, singleLine = !multiline, minLines = if (multiline) 3 else 1,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard))
}

@Composable
internal fun ManageSwitch(label: String, value: Boolean, update: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value, role = Role.Switch, onValueChange = update),
        horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f).padding(end = 12.dp))
        Switch(value, onCheckedChange = null)
    }
}

@Composable
internal fun ManageChoice(label: String, value: String, options: List<Pair<String, String>>, select: (String) -> Unit) {
    var opened by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth()) {
        ManageRow(label, options.firstOrNull { it.first == value }?.second ?: value,
            expanded = true, onClick = { opened = true })
        DropdownMenu(expanded = opened, onDismissRequest = { opened = false }) {
            options.forEach { (key, text) ->
                DropdownMenuItem(text = { Text(text) }, onClick = { opened = false; select(key) })
            }
        }
    }
}

@Composable
internal fun ManageLink(label: String, detail: String = "", onClick: () -> Unit) =
    ManageRow(label, detail, expanded = false, onClick = onClick)

@Composable
private fun ManageRow(label: String, detail: String, expanded: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(if (expanded) Icons.Outlined.ExpandMore else Icons.AutoMirrored.Outlined.KeyboardArrowRight,
            null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun ManageConfirmation(title: String, detail: String, button: String, dismiss: () -> Unit, confirm: () -> Unit) {
    AlertDialog(onDismissRequest = dismiss, title = { Text(title) }, text = { Text(detail) },
        dismissButton = { TextButton(dismiss) { Text("Cancel") } },
        confirmButton = { Button(confirm) { Text(button) } })
}

internal fun JSONObject.values(key: String): List<JSONObject> = optJSONArray(key).wireObjects()
internal val palettes = listOf("harbor", "violet", "ocean", "rose", "forest", "plum", "teal", "amber", "slate")
    .map { it to it.replaceFirstChar(Char::uppercase) }
