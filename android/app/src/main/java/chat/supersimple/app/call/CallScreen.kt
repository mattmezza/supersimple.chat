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
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BluetoothAudio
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
import androidx.compose.material3.Card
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import chat.supersimple.app.data.ChatApi
import com.github.mattmezza.videocalls.android.CallStatus
import com.github.mattmezza.videocalls.android.CameraTile
import com.github.mattmezza.videocalls.android.TrackKind
import com.github.mattmezza.videocalls.android.VideocallsRoom
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoTrack

@Composable
fun CallOverlay(
    controller: CallController,
    onOpenThread: ((workspace: Long, channel: Long, thread: Long) -> Unit)? = null,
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
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        if (request != null && view.minimized) {
            Card(Modifier.fillMaxWidth().safeDrawingPadding().padding(12.dp)) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    val preview = view.media.remoteVideo.firstOrNull { it.kind == TrackKind.SCREEN }?.track
                        ?: view.media.remoteVideo.firstOrNull()?.track
                        ?: view.media.localCamera
                    val engine = view.engine
                    if (preview != null && engine != null) CallVideo(engine, preview, Modifier.size(56.dp))
                    Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                        Text(request.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(status(view), style = MaterialTheme.typography.labelMedium)
                    }
                    TextButton(onClick = { controller.minimize(false) }) { Text("Return") }
                    CallButton(Icons.Outlined.CallEnd, "Leave call", controller::leave, tint = MaterialTheme.colorScheme.error)
                }
            }
        }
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
    onOpenThread: ((Long, Long, Long) -> Unit)?,
) {
    val context = LocalContext.current
    var showMore by remember { mutableStateOf(false) }
    var showDevices by remember { mutableStateOf(false) }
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
    val participantIds = view.media.participants.map { it.id }.filterNot { it == view.self }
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
        if (view.media.status == CallStatus.FAILED) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Button(onClick = controller::retry) { Text("Try again") }
            }
        } else if (engine == null || (!connected && participantIds.isEmpty())) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        } else {
            Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (screen != null && screenId != null) {
                    ScreenTile(engine, screen, screenId, view.strokes[screenId].orEmpty(), annotate,
                        onStroke = { controller.annotate(screenId, it) }, modifier = Modifier.weight(1f))
                }
                LazyColumn(if (screen == null) Modifier.weight(1f).fillMaxWidth()
                    else Modifier.height(142.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items((listOfNotNull(view.self) + participantIds).chunked(2)) { pair ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            pair.forEach { id ->
                                val local = id == view.self
                                val person = view.people[id]
                                val track = if (local) view.media.localCamera else
                                    view.media.remoteVideo.firstOrNull { it.participantId == id && it.kind == TrackKind.CAMERA }?.track
                                val member = view.media.participants.firstOrNull { it.id == id }
                                ParticipantTile(engine, track, if (local) "You" else person?.name ?: "Participant",
                                    if (local) view.media.microphone else member?.audio == true,
                                    view.media.speaker == id, local && view.media.frontCamera,
                                    Modifier.weight(1f),
                                    if (view.canEnd && !local && person != null) ({ confirmRemove = person }) else null)
                            }
                        }
                    }
                }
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
            if (onOpenThread != null && thread != null) CallButton(Icons.Outlined.ChatBubbleOutline, "Open call chat", {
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
                val features = when {
                    view.video && view.recordingsAvailable -> "Use camera blur or start a call recording in the browser."
                    view.recordingsAvailable -> "Start a call recording in the browser."
                    else -> "Use camera blur in the browser."
                }
                Text("$features Opening the conversation will leave this Android call.")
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
private fun ParticipantTile(
    engine: VideocallsRoom,
    track: VideoTrack?,
    name: String,
    microphone: Boolean,
    speaking: Boolean,
    mirror: Boolean,
    modifier: Modifier,
    onRemove: (() -> Unit)?,
) {
    Box(modifier.height(138.dp).clip(RoundedCornerShape(14.dp)).background(
        when {
            track != null -> Color.Black
            speaking -> MaterialTheme.colorScheme.tertiaryContainer
            else -> MaterialTheme.colorScheme.surfaceVariant
        }),
        contentAlignment = Alignment.Center) {
        if (track == null) Text(name.split(' ').take(2).mapNotNull { it.firstOrNull() }.joinToString(""),
            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.headlineMedium)
        else {
            var aspect by remember(track) { mutableStateOf(16f / 9f) }
            BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                val height = minOf(maxHeight, maxWidth / aspect)
                CallVideo(engine, track, Modifier.width(height * aspect).height(height), mirror, onAspect = { aspect = it })
            }
        }
        Row(Modifier.align(Alignment.BottomStart).padding(6.dp).clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surface).padding(horizontal = 6.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (!microphone) Icon(Icons.Outlined.MicOff, "Muted", Modifier.size(16.dp))
            Text(name, Modifier.padding(start = 4.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelMedium)
        }
        if (onRemove != null) {
            Box(Modifier.align(Alignment.TopEnd).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surface)) {
                CallButton(Icons.Outlined.MoreVert, "Remove $name", onRemove)
            }
        }
    }
}

@Composable
private fun ScreenTile(
    engine: VideocallsRoom,
    track: VideoTrack,
    screenId: String,
    strokes: List<Stroke>,
    annotating: Boolean,
    onStroke: (Stroke) -> Unit,
    modifier: Modifier,
) {
    var aspect by remember(track) { mutableStateOf(16f / 9f) }
    BoxWithConstraints(modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color.Black),
        contentAlignment = Alignment.Center) {
        val height = minOf(maxHeight, maxWidth / aspect)
        Box(Modifier.width(height * aspect).height(height)) {
            CallVideo(engine, track, Modifier.fillMaxSize(), onAspect = { aspect = it })
            Canvas(Modifier.fillMaxSize().then(if (annotating) Modifier.pointerInput(screenId) {
                var previous = Offset.Zero
                var end = Offset.Zero
                var sent = 0L
                fun draw(to: Offset) {
                    if (previous == to) return
                    onStroke(Stroke((previous.x / size.width).coerceIn(0f, 1f), (previous.y / size.height).coerceIn(0f, 1f),
                        (to.x / size.width).coerceIn(0f, 1f), (to.y / size.height).coerceIn(0f, 1f)))
                    previous = to
                }
                detectDragGestures(onDragStart = { start -> previous = start; end = start }, onDragEnd = { draw(end) }) { change, _ ->
                    end = change.position
                    val now = SystemClock.uptimeMillis()
                    if (now - sent >= 34) { draw(end); sent = now }
                    change.consume()
                }
            } else Modifier)) {
                for (stroke in strokes) drawLine(Color(0xFFE7468E),
                    start = Offset(stroke.fromX * size.width, stroke.fromY * size.height),
                    end = Offset(stroke.toX * size.width, stroke.toY * size.height),
                    strokeWidth = 3.dp.toPx(), cap = StrokeCap.Round)
            }
        }
    }
}

@Composable
private fun CallVideo(
    engine: VideocallsRoom,
    track: VideoTrack,
    modifier: Modifier = Modifier,
    mirror: Boolean = false,
    onAspect: ((Float) -> Unit)? = null,
) {
    val context = LocalContext.current
    val currentAspect by rememberUpdatedState(onAspect)
    val renderer = remember(engine, track) {
        SurfaceViewRenderer(context).apply {
            init(engine.eglContext, object : RendererCommon.RendererEvents {
                override fun onFirstFrameRendered() = Unit
                override fun onFrameResolutionChanged(width: Int, height: Int, rotation: Int) {
                    if (width > 0 && height > 0) {
                        val aspect = if (rotation % 180 == 0) width.toFloat() / height else height.toFloat() / width
                        post { currentAspect?.invoke(aspect) }
                    }
                }
            })
            setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT)
        }
    }
    DisposableEffect(renderer, track) {
        runCatching { track.addSink(renderer) }
        onDispose {
            runCatching { track.removeSink(renderer) }
            renderer.release()
        }
    }
    androidx.compose.runtime.key(renderer) {
        AndroidView(factory = { renderer }, modifier = modifier, update = { it.setMirror(mirror) })
    }
}

@Composable
private fun CallButton(icon: ImageVector, label: String, onClick: () -> Unit, enabled: Boolean = true,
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

private fun status(view: CallView): String = when (view.media.status) {
    CallStatus.CONNECTING -> "Connecting…"
    CallStatus.CONNECTED -> if (view.video) "Video call" else "Voice call"
    CallStatus.RECONNECTING -> "Reconnecting…"
    CallStatus.FAILED -> "Could not connect"
    CallStatus.LEFT -> "Call ended"
}

private fun Context.permitted(permission: String): Boolean =
    ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED
