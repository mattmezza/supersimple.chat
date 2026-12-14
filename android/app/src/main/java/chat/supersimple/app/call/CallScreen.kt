package chat.supersimple.app.call

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.RingtoneManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BluetoothAudio
import androidx.compose.material.icons.outlined.BlurOn
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.CallEnd
import androidx.compose.material.icons.outlined.Cameraswitch
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.CloseFullscreen
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material.icons.outlined.Headset
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.MicOff
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.ScreenShare
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material.icons.outlined.StopScreenShare
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material.icons.outlined.VideocamOff
import androidx.compose.material.icons.outlined.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import chat.supersimple.app.data.ChatApi
import com.github.mattmezza.videocalls.android.CallStatus
import com.github.mattmezza.videocalls.android.CameraBlur
import com.github.mattmezza.videocalls.android.CameraBlurStatus
import com.github.mattmezza.videocalls.android.CameraTile
import com.github.mattmezza.videocalls.android.TrackKind
import kotlinx.coroutines.delay
import org.json.JSONArray

@Composable
internal fun CallOverlay(
    controller: CallController,
    onOpenThread: (workspace: Long, channel: Long, thread: Long) -> Unit,
    content: @Composable (minimizedCall: (@Composable () -> Unit)?) -> Unit,
) {
    val view by controller.state.collectAsStateWithLifecycle()
    val request = view.request
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val initialPermissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        controller.permissionsResult(context.permitted(Manifest.permission.RECORD_AUDIO),
            context.permitted(Manifest.permission.CAMERA))
    }
    LaunchedEffect(request, view.awaitingPermission) {
        if (request == null || !view.awaitingPermission) return@LaunchedEffect
        val useMic = controller.preferredMicrophone()
        val useCamera = request.video && controller.preferredCamera()
        val missing = buildList {
            if (useMic && !context.permitted(Manifest.permission.RECORD_AUDIO)) add(Manifest.permission.RECORD_AUDIO)
            if (useCamera && !context.permitted(Manifest.permission.CAMERA)) add(Manifest.permission.CAMERA)
        }
        if (missing.isEmpty()) controller.connect(request, useMic, useCamera)
        else if (controller.requestPermissions(request)) initialPermissions.launch(missing.toTypedArray())
    }
    LaunchedEffect(view.media.participants, view.minimized, view.foreground) {
        controller.setTiles(view.media.participants.filter { it.camera && it.id != view.self }.map {
            CameraTile(it.id, if (view.minimized) 144 else 320)
        })
    }
    LaunchedEffect(view.message, view.minimized, request) {
        if (request == null || view.minimized) view.message?.let {
            snackbar.showSnackbar(it)
            controller.clearMessage()
        }
    }
    var minimizedPosition by remember(request) { mutableStateOf(Offset(1f, 1f)) }
    val minimizedCall: (@Composable () -> Unit)? = if (request != null && view.minimized) {
        {
            MinimizedCall(controller, view, request.title, minimizedPosition) { minimizedPosition = it }
        }
    } else null
    content(minimizedCall)
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        SnackbarHost(snackbar, Modifier.safeDrawingPadding())
    }
    if (request != null && !view.minimized) {
        Dialog(onDismissRequest = { controller.minimize(true) },
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
            val surface = MaterialTheme.colorScheme.surface
            val dialogView = LocalView.current
            val window = (dialogView.parent as? DialogWindowProvider)?.window
            SideEffect {
                if (window != null) {
                    val light = surface.luminance() > 0.5
                    WindowCompat.getInsetsController(window, dialogView).apply {
                        isAppearanceLightStatusBars = light
                        isAppearanceLightNavigationBars = light
                    }
                }
            }
            Surface(Modifier.fillMaxSize(), color = surface) {
                CallScreen(controller, view, request, onOpenThread)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CallScreen(
    controller: CallController,
    view: CallView,
    request: CallRequest,
    onOpenThread: (Long, Long, Long) -> Unit,
) {
    val context = LocalContext.current
    var showMore by remember { mutableStateOf(false) }
    var showDevices by remember { mutableStateOf(false) }
    var showBackground by remember { mutableStateOf(false) }
    var confirmEnd by remember { mutableStateOf(false) }
    var openInBrowser by remember { mutableStateOf(false) }
    var browserUnavailable by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf<CallPerson?>(null) }
    var annotate by remember { mutableStateOf(false) }
    var missingPermission by remember { mutableStateOf<String?>(null) }
    val microphone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) controller.microphone(true)
        else missingPermission = "Microphone"
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) controller.camera(true)
        else missingPermission = "Camera"
    }
    val projection = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) result.data?.let { controller.shareScreen(it) }
    }
    val engine = view.engine
    val connected = view.media.status == CallStatus.CONNECTED
    val sharing = view.media.sharingScreen
    val remoteScreen = view.media.remoteVideo.firstOrNull { it.kind == TrackKind.SCREEN }
    val screen = view.media.localScreen ?: remoteScreen?.track
    val screenId = if (view.media.localScreen != null) view.self else remoteScreen?.participantId
    val remoteParticipants = view.media.participants.filterNot { it.id == view.self }
    val participantIds = remoteParticipants.map { it.id } + listOfNotNull(view.self)
    val videoLayout = view.video || view.media.localCamera != null || remoteParticipants.any { it.camera }
    val recordings = view.people.values.filter { it.recording }.joinToString { it.name }
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(request.title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(status(view), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            CallButton(Icons.Outlined.CloseFullscreen, "Minimize call", { controller.minimize(true) })
            Box {
                CallButton(Icons.Outlined.MoreVert, "More call options", { showMore = true })
                DropdownMenu(expanded = showMore, onDismissRequest = { showMore = false }) {
                    DropdownMenuItem(text = { Text("Switch camera") }, enabled = view.media.localCamera != null,
                        onClick = { showMore = false; controller.switchCamera() })
                    DropdownMenuItem(
                        text = { Text("Camera background") },
                        leadingIcon = { Icon(Icons.Outlined.BlurOn, contentDescription = null) },
                        enabled = engine != null,
                        onClick = { showMore = false; showBackground = true },
                    )
                    if (screenId != null) DropdownMenuItem(text = { Text("Clear annotations") },
                        onClick = { showMore = false; controller.annotate(screenId, null) })
                    if (view.canEnd) DropdownMenuItem(text = { Text("End call for everyone") }, enabled = connected,
                        onClick = { showMore = false; confirmEnd = true })
                    if (view.video || view.recordingsAvailable) {
                        DropdownMenuItem(text = { Text("Open conversation in browser") }, onClick = {
                            showMore = false
                            browserUnavailable = false
                            openInBrowser = true
                        })
                    }
                }
            }
        }
        if (recordings.isNotBlank()) Text("Recording · $recordings", color = MaterialTheme.colorScheme.error)
        (view.message ?: view.media.error ?: view.media.microphoneError ?: view.media.audioOutputError)
            ?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (view.media.localCamera != null) {
            when (view.media.cameraBlurStatus) {
                CameraBlurStatus.PENDING -> Text("Applying background blur…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                CameraBlurStatus.UNAVAILABLE -> view.media.cameraBlurError?.let {
                    Text(it, color = MaterialTheme.colorScheme.error)
                }
                else -> Unit
            }
        }
        if (view.media.status == CallStatus.FAILED) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Button(onClick = controller::retry) { Text("Try again") }
            }
        } else if (engine == null || (!connected && remoteParticipants.isEmpty())) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        } else {
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val tile: @Composable (String, Modifier) -> Unit = { id, modifier ->
                    val local = id == view.self
                    val person = view.people[id]
                    val track = if (local) view.media.localCamera else view.media.remoteVideo.firstOrNull {
                        it.participantId == id && it.kind == TrackKind.CAMERA
                    }?.track
                    val member = remoteParticipants.firstOrNull { it.id == id }
                    ParticipantTile(engine, track, if (local) "You" else person?.name ?: "Participant",
                        if (local) view.media.microphone else member?.audio == true,
                        view.media.speaker == id, local && view.media.frontCamera && view.mirrorLocalVideo, modifier,
                        if (view.canEnd && !local && person != null) ({ confirmRemove = person }) else null)
                }
                if (screen != null && screenId != null) {
                    val stripHeight = minOf(124.dp, maxHeight / 3)
                    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ScreenTile(engine, screen, screenId, view.strokes[screenId].orEmpty(), annotate,
                            onStroke = { controller.annotate(screenId, it) }, modifier = Modifier.weight(1f))
                        if (participantIds.isNotEmpty() && stripHeight >= 48.dp) {
                            ParticipantStrip(participantIds, stripHeight, tile)
                        }
                    }
                } else ParticipantGrid(participantIds, videoLayout, tile)
            }
        }
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            CallButton(if (view.media.microphone) Icons.Outlined.Mic else Icons.Outlined.MicOff,
                if (view.media.microphone) "Mute" else "Unmute", onClick = {
                    if (view.media.microphone) controller.microphone(false)
                    else if (context.permitted(Manifest.permission.RECORD_AUDIO)) controller.microphone(true)
                    else microphone.launch(Manifest.permission.RECORD_AUDIO)
                }, enabled = engine != null)
            CallButton(if (view.media.localCamera != null) Icons.Outlined.Videocam else Icons.Outlined.VideocamOff,
                if (view.media.localCamera != null) "Turn camera off" else "Turn camera on", onClick = {
                    if (view.media.localCamera != null) controller.camera(false)
                    else if (context.permitted(Manifest.permission.CAMERA)) controller.camera(true)
                    else camera.launch(Manifest.permission.CAMERA)
                }, enabled = engine != null)
            if (view.media.localCamera != null) CallButton(Icons.Outlined.Cameraswitch, "Switch camera", { controller.switchCamera() })
            CallButton(if (sharing) Icons.Outlined.StopScreenShare else Icons.Outlined.ScreenShare,
                if (sharing) "Stop sharing" else "Share screen", enabled = connected, onClick = {
                    if (sharing) engine?.stopScreenShare()
                    else context.getSystemService(MediaProjectionManager::class.java)?.let { projection.launch(it.createScreenCaptureIntent()) }
                })
            if (screen != null) CallButton(Icons.Outlined.Draw, if (annotate) "Stop drawing" else "Draw on screen",
                { annotate = !annotate }, tint = if (annotate) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
            val thread = view.thread
            if (thread != null) CallButton(Icons.Outlined.ChatBubbleOutline, "Open call chat", {
                controller.minimize(true)
                onOpenThread(request.workspace, request.channel, thread)
            })
            val output = view.audioOutput.selected
            CallButton(output?.kind?.icon ?: Icons.Outlined.VolumeUp,
                output?.let { "Audio output: ${it.label}" } ?: "Audio output",
                { showDevices = true }, enabled = engine != null)
            CallButton(Icons.Outlined.CallEnd, "Leave call", controller::leave, tint = MaterialTheme.colorScheme.error)
        }
    }
    if (showDevices) AudioOutputSheet(view.audioOutput, { showDevices = false }) { id ->
        if (controller.selectRoute(id)) showDevices = false
    }
    if (showBackground) CameraBackgroundSheet(view.media.cameraBlur, { showBackground = false }) { mode ->
        controller.cameraBlur(mode)
        showBackground = false
    }
    missingPermission?.let { permission ->
        AlertDialog(
            onDismissRequest = { missingPermission = null },
            title = { Text("$permission access") },
            text = { Text("Allow ${permission.lowercase()} access in Android settings to use it in a call.") },
            confirmButton = {
                TextButton(onClick = {
                    context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", context.packageName, null)))
                    missingPermission = null
                }) { Text("Open settings") }
            },
            dismissButton = { TextButton(onClick = { missingPermission = null }) { Text("Cancel") } },
        )
    }
    if (openInBrowser) AlertDialog(
        onDismissRequest = { openInBrowser = false },
        title = { Text("Open conversation in browser?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (view.recordingsAvailable) Text("Start a call recording in the browser.")
                Text("Opening the conversation will leave this Android call.")
                if (browserUnavailable) Text("This device doesn’t have a browser that can open the conversation.",
                    color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val url = request.api.url("/?w=${request.workspace}&c=${request.channel}")
                try {
                    CustomTabsIntent.Builder().build().launchUrl(context, Uri.parse(url))
                    controller.leave()
                } catch (_: ActivityNotFoundException) {
                    browserUnavailable = true
                }
            }) { Text("Leave and open") }
        },
        dismissButton = { TextButton({ openInBrowser = false }) { Text("Cancel") } },
    )
    if (confirmEnd) Confirmation("End call for everyone?", "End call", { confirmEnd = false }) { controller.end() }
    confirmRemove?.let { person ->
        Confirmation("Remove ${person.name} from the call?", "Remove", { confirmRemove = null }) { controller.remove(person.id) }
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun CameraBackgroundSheet(selected: CameraBlur, onDismiss: () -> Unit, select: (CameraBlur) -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Text("Camera background", style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(start = 24.dp, top = 4.dp, bottom = 12.dp))
        Column(Modifier.fillMaxWidth().selectableGroup().padding(bottom = 16.dp)) {
            listOf(CameraBlur.OFF, CameraBlur.PORTRAIT, CameraBlur.STANDARD).forEach { mode ->
                val label = when (mode) {
                    CameraBlur.OFF -> "Off"
                    CameraBlur.PORTRAIT -> "Portrait blur"
                    CameraBlur.STANDARD -> "Standard blur"
                }
                Row(Modifier.fillMaxWidth().selectable(mode == selected, role = Role.RadioButton, onClick = { select(mode) })
                    .padding(horizontal = 24.dp, vertical = 16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    RadioButton(mode == selected, onClick = null)
                }
            }
        }
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun AudioOutputSheet(output: CallAudioOutput, onDismiss: () -> Unit, select: (Int) -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Text("Audio output", style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(start = 24.dp, top = 4.dp, bottom = 12.dp))
        if (output.routes.isEmpty()) {
            Text("No audio outputs are available.", Modifier.padding(horizontal = 24.dp, vertical = 12.dp))
        }
        Column(Modifier.fillMaxWidth().selectableGroup().padding(bottom = 16.dp)) {
            output.routes.forEach { route ->
                val selected = route.id == output.selected?.id
                Row(Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = { select(route.id) })
                    .padding(horizontal = 24.dp, vertical = 16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(route.kind.icon, contentDescription = null)
                    Text(route.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    RadioButton(selected, onClick = null)
                }
            }
        }
    }
}

private val AudioRouteKind.icon: ImageVector
    get() = when (this) {
        AudioRouteKind.PHONE -> Icons.Outlined.Smartphone
        AudioRouteKind.SPEAKER -> Icons.Outlined.VolumeUp
        AudioRouteKind.HEADSET -> Icons.Outlined.Headset
        AudioRouteKind.BLUETOOTH -> Icons.Outlined.BluetoothAudio
    }

@Composable
internal fun CallButton(icon: ImageVector, label: String, onClick: () -> Unit, enabled: Boolean = true,
    tint: Color = MaterialTheme.colorScheme.onSurface) {
    IconButton(onClick = onClick, enabled = enabled) { Icon(icon, label, tint = if (enabled) tint else tint.copy(alpha = .38f)) }
}

@Composable
private fun Confirmation(title: String, button: String, dismiss: () -> Unit, confirm: () -> Unit) {
    AlertDialog(onDismissRequest = dismiss, title = { Text(title) }, dismissButton = {
        TextButton(onClick = dismiss) { Text("Cancel") }
    }, confirmButton = { TextButton(onClick = { dismiss(); confirm() }) { Text(button) } })
}

@Composable
fun IncomingCallOverlay(
    controller: CallController,
    api: ChatApi,
    workspace: Long,
    entries: JSONArray?,
    channelTitle: (Long) -> String = { "Call" },
    sound: String = "orbit",
) {
    val view by controller.state.collectAsStateWithLifecycle()
    val dismissed by controller.ignoredIncoming.collectAsStateWithLifecycle()
    var now by remember { mutableStateOf(System.currentTimeMillis() / 1000) }
    var declining by remember { mutableStateOf(false) }
    fun key(room: String) = "${api.origin}/$workspace/$room"
    val incoming = entries.objects().firstOrNull {
        it.optLong("expires") > now && !dismissed.containsKey(key(it.optString("room")))
    }
    LaunchedEffect(entries, incoming) {
        if (incoming != null) {
            delay((incoming.optLong("expires") * 1000 - System.currentTimeMillis()).coerceAtLeast(1))
            now = System.currentTimeMillis() / 1000
        }
    }
    if (incoming == null || view.request != null || !view.foreground) return
    val room = incoming.getString("room")
    val caller = incoming.optString("name", "Someone")
    val channel = incoming.optLong("channel")
    val video = incoming.optString("mode") == "video"
    val request = CallRequest(api, workspace, channel, channelTitle(channel), video, room)
    val context = LocalContext.current
    DisposableEffect(room, sound, declining) {
        val ringtone = if (sound == "off" || declining) null else runCatching {
            RingtoneManager.getRingtone(context, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)).also {
                if (Build.VERSION.SDK_INT >= 28) it?.isLooping = true
                it?.play()
            }
        }.getOrNull()
        onDispose { ringtone?.stop() }
    }
    fun dismiss() = controller.ignoreIncoming(key(room), incoming.getLong("expires"))
    AlertDialog(onDismissRequest = { if (!declining) dismiss() },
        icon = { Icon(if (video) Icons.Outlined.Videocam else Icons.Outlined.Call, null) },
        title = { Text(if (video) "Incoming video call" else "Incoming voice call") }, text = { Text(caller) },
        confirmButton = {
            Button(enabled = !declining, onClick = { dismiss(); controller.open(request) }) { Text("Answer") }
        }, dismissButton = {
            TextButton(enabled = !declining, onClick = {
                declining = true
                controller.decline(request) { accepted ->
                    if (accepted) dismiss()
                    declining = false
                }
            }) { Text("Decline") }
        })
}

internal fun status(view: CallView): String = when (view.media.status) {
    CallStatus.CONNECTING -> "Connecting…"
    CallStatus.CONNECTED -> if (view.video) "Video call" else "Voice call"
    CallStatus.RECONNECTING -> "Reconnecting…"
    CallStatus.FAILED -> "Could not connect"
    CallStatus.LEFT -> "Call ended"
}

private fun Context.permitted(permission: String): Boolean =
    ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED
