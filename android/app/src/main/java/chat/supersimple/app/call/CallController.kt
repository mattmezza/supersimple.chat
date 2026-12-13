package chat.supersimple.app.call

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import androidx.core.content.ContextCompat
import chat.supersimple.app.data.ChatApi
import chat.supersimple.app.data.ChatApiException
import com.github.mattmezza.videocalls.android.CallStatus
import com.github.mattmezza.videocalls.android.CameraTile
import com.github.mattmezza.videocalls.android.JoinCredentials
import com.github.mattmezza.videocalls.android.RoomState
import com.github.mattmezza.videocalls.android.SignalFailure
import com.github.mattmezza.videocalls.android.VideocallsRoom
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

class CallRequest(
    val api: ChatApi,
    val workspace: Long,
    val channel: Long,
    val title: String,
    val video: Boolean,
    val room: String? = null,
) {
    internal val path = "/w/$workspace/c/$channel/meeting/"
}

internal data class CallPerson(val id: Long, val peer: String, val name: String, val recording: Boolean)
internal data class Stroke(val fromX: Float, val fromY: Float, val toX: Float, val toY: Float)
internal data class AudioRoute(val id: Int, val label: String)
internal data class CallView(
    val request: CallRequest? = null,
    val awaitingPermission: Boolean = false,
    val engine: VideocallsRoom? = null,
    val media: RoomState = RoomState(),
    val room: String? = null,
    val thread: Long? = null,
    val canEnd: Boolean = false,
    val recordingsAvailable: Boolean = false,
    val video: Boolean = false,
    val minimized: Boolean = false,
    val foreground: Boolean = true,
    val self: String? = null,
    val people: Map<String, CallPerson> = emptyMap(),
    val strokes: Map<String, List<Stroke>> = emptyMap(),
    val message: String? = null,
)

class CallController(context: Context, private val scope: CoroutineScope) {
    private val app = context.applicationContext
    private val preferences = app.getSharedPreferences("call-devices", Context.MODE_PRIVATE)
    private val mutable = MutableStateFlow(CallView())
    internal val state = mutable.asStateFlow()
    private var job: Job? = null
    private var roomEvents: Job? = null
    private var route: CallAudio? = null
    private var admitted = false
    private var cursor = 0L
    private var departure: Job? = null
    private val annotations = Mutex()
    private var callInstance: String? = null
    private var permissionRequest: CallRequest? = null
    private var resumeCamera = false
    private var backgroundAudio = false
    private val ignored = MutableStateFlow<Map<String, Long>>(emptyMap())
    internal val ignoredIncoming = ignored.asStateFlow()

    fun open(request: CallRequest) {
        val current = state.value
        if (current.request != null) {
            if (current.request.api === request.api && current.request.workspace == request.workspace &&
                current.request.channel == request.channel && (request.room == null || request.room == current.room)) {
                minimize(false)
            } else {
                update { copy(message = "Leave your current call before joining another.") }
            }
            return
        }
        update { CallView(request = request, awaitingPermission = true, video = request.video, foreground = foreground) }
    }

    internal fun preferredMicrophone(): Boolean = preferences.getBoolean("microphone", true)
    internal fun preferredCamera(): Boolean = preferences.getBoolean("camera", true)

    internal fun requestPermissions(request: CallRequest): Boolean {
        if (state.value.request !== request || permissionRequest != null) return false
        permissionRequest = request
        return true
    }

    internal fun permissionsResult(microphone: Boolean, camera: Boolean) {
        val request = permissionRequest ?: return
        permissionRequest = null
        val useCamera = request.video && preferredCamera() && camera
        connect(request, preferredMicrophone() && microphone, useCamera)
    }

    internal fun connect(request: CallRequest, microphone: Boolean, camera: Boolean) {
        if (state.value.request !== request || job != null) return
        update { copy(awaitingPermission = false) }
        callInstance = UUID.randomUUID().toString()
        keepAudio(microphone)
        job = scope.launch {
            var room = request.room
            try {
                departure?.join()
                if (room == null) {
                    room = request.api.post(request.path + "start", JSONObject().put("mode", if (request.video) "video" else "voice"))
                        .getString("room")
                    update { copy(room = room) }
                }
                val roomId = checkNotNull(room)
                update { copy(room = roomId) }
                val info = request.api.get(request.path + "info?room=$roomId")
                val video = info.optString("mode") == "video"
                val thread = info.optLong("thread").takeIf { it > 0 }
                update { copy(video = video, thread = thread, canEnd = info.optBoolean("can_end"),
                    recordingsAvailable = info.optBoolean("recordings")) }
                val visible = state.value.foreground
                resumeCamera = !visible && video && camera
                val engine = VideocallsRoom(app, request.api.origin, {
                    val admission = try {
                        request.api.post(request.path + "join", roomBody(roomId))
                    } catch (failure: ChatApiException) {
                        if (failure.status in listOf(401, 403, 404, 409)) {
                            throw SignalFailure("room_ended", failure.message ?: "The call has ended.")
                        }
                        throw failure
                    }
                    admitted = true
                    update { copy(self = admission.optString("participant"), canEnd = admission.optBoolean("can_end")) }
                    JoinCredentials.fromJson(admission)
                }, microphone && (visible || backgroundAudio), visible && video && camera)
                route = CallAudio(app, video)
                update { copy(engine = engine) }
                engine.start()
                engine.state.collect { media ->
                    update { copy(media = media) }
                    when (media.status) {
                        CallStatus.CONNECTED -> {
                            if (roomEvents == null) roomEvents = scope.launch { watchRoom(request, roomId) }
                        }
                        CallStatus.LEFT -> finish(media.error, notifyServer = !media.replaced)
                        CallStatus.FAILED -> CallProgressService.stop(app, callInstance)
                        else -> Unit
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                finish(failure.message ?: "Could not join the call.")
            }
        }
    }

    internal fun microphone(enabled: Boolean) {
        val current = state.value.engine ?: return
        if (enabled) keepAudio(true)
        current.setMicrophone(enabled)
        if (current.state.value.microphone == enabled) {
            preferences.edit().putBoolean("microphone", enabled).apply()
        }
    }

    internal fun camera(enabled: Boolean) {
        val current = state.value.engine ?: return
        current.setCamera(enabled)
        if ((current.state.value.localCamera != null) == enabled) {
            preferences.edit().putBoolean("camera", enabled).apply()
        }
    }

    internal fun shareScreen(permission: Intent) = state.value.engine?.shareScreen(permission)
    internal fun switchCamera() = state.value.engine?.switchCamera()
    internal fun routes(): List<AudioRoute> = route?.routes().orEmpty()
    internal fun selectRoute(id: Int) = route?.select(id)

    private fun keepAudio(microphone: Boolean) {
        val current = state.value
        val instance = callInstance ?: return
        if (!current.foreground) return
        val canRecord = microphone && ContextCompat.checkSelfPermission(app, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        backgroundAudio = CallProgressService.update(app, instance, current.request?.title ?: "Super Simple Chat", canRecord, ::leave)
    }

    internal fun foreground(visible: Boolean) {
        if (state.value.foreground == visible) return
        update { copy(foreground = visible) }
        val current = state.value.engine ?: return
        if (visible) {
            if (resumeCamera && ContextCompat.checkSelfPermission(app, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                current.setCamera(true)
            }
            resumeCamera = false
        } else {
            current.setVisibleTiles(emptyList(), hidden = true)
            resumeCamera = current.state.value.localCamera != null
            if (resumeCamera) current.setCamera(false)
            if (!backgroundAudio) current.setMicrophone(false)
        }
    }

    internal fun setTiles(tiles: List<CameraTile>) {
        val current = state.value
        val shown = if (current.minimized) tiles.take(1) else tiles
        current.engine?.setVisibleTiles(shown, hidden = !current.foreground)
    }

    fun returnToCall() = minimize(false)

    internal fun minimize(minimized: Boolean) = update { copy(minimized = minimized) }
    internal fun clearMessage() = update { copy(message = null) }

    fun leave() = finish()
    fun reset() {
        finish()
        ignored.value = emptyMap()
    }

    internal fun ignoreIncoming(key: String, expires: Long) {
        val now = System.currentTimeMillis() / 1_000L
        ignored.value = ignored.value.filterValues { it > now } + (key to expires)
    }

    internal fun retry() {
        val current = state.value
        val request = current.request ?: return
        finish(notifyServer = false)
        open(CallRequest(request.api, request.workspace, request.channel, request.title, current.video, current.room))
    }

    internal fun end() = roomAction("end") { finish(notifyServer = false) }
    internal fun remove(user: Long) = roomAction("remove", JSONObject().put("user", user))

    internal fun annotate(screen: String, stroke: Stroke?) {
        val points = stroke?.let { JSONArray().put(it.fromX.toDouble()).put(it.fromY.toDouble())
            .put(it.toX.toDouble()).put(it.toY.toDouble()) }
        retainStroke(screen, stroke)
        roomAction("event", JSONObject().put("kind", if (stroke == null) "clear" else "stroke")
            .put("payload", JSONObject().put("screen", screen).apply { if (points != null) put("points", points) }))
    }

    private fun retainStroke(screen: String, stroke: Stroke?) {
        update {
            val strokes = if (stroke == null) strokes - screen else strokes +
                (screen to (strokes[screen].orEmpty() + stroke).takeLast(320))
            copy(strokes = strokes)
        }
    }

    internal fun decline(request: CallRequest, result: (Boolean) -> Unit) {
        val room = request.room ?: return
        scope.launch {
            try {
                request.api.post(request.path + "decline", roomBody(room))
                result(true)
            } catch (failure: ChatApiException) {
                result(failure.status == 409)
                if (failure.status != 409) update { copy(message = failure.message) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                result(false)
                update { copy(message = failure.message ?: "Could not decline the call.") }
            }
        }
    }

    private fun roomAction(action: String, data: JSONObject = JSONObject(), success: () -> Unit = {}) {
        val current = state.value
        val request = current.request ?: return
        val room = current.room ?: return
        scope.launch {
            try {
                if (action == "event") {
                    annotations.withLock {
                        if (state.value.request === request) request.api.post(request.path + action, data.put("room", room))
                    }
                } else {
                    request.api.post(request.path + action, data.put("room", room))
                }
                if (state.value.request === request) success()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (state.value.request === request) update { copy(message = failure.message ?: "Could not update the call.") }
            }
        }
    }

    private suspend fun watchRoom(request: CallRequest, room: String) {
        var backoff = 1_000L
        while (state.value.request === request) {
            val updates = Channel<Boolean>(Channel.CONFLATED)
            val socket = request.api.client.newWebSocket(Request.Builder()
                .url(request.api.url("/w/${request.workspace}/live?meeting=$room"))
                .header("Origin", request.api.origin).build(), object : WebSocketListener() {
                    override fun onMessage(webSocket: WebSocket, text: String) {
                        if (text == "pong") return
                        val ended = runCatching { JSONObject(text).optBoolean("ended") }.getOrDefault(false)
                        updates.trySend(ended)
                    }
                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { updates.close() }
                    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { updates.close() }
                })
            try {
                fetchEvents(request, room)
                while (state.value.request === request) {
                    val event = withTimeoutOrNull(20_000) { updates.receiveCatching() }
                    if (event == null) {
                        if (!socket.send("ping")) break
                        fetchEvents(request, room)
                    } else if (event.isClosed) break
                    else if (event.getOrNull() == true) {
                        finish("The call has ended or your access has changed.", notifyServer = false)
                        return
                    } else {
                        fetchEvents(request, room)
                        backoff = 1_000L
                    }
                }
            } finally {
                socket.cancel()
                updates.cancel()
            }
            delay(backoff)
            backoff = (backoff * 2).coerceAtMost(15_000L)
        }
    }

    private suspend fun fetchEvents(request: CallRequest, room: String) {
        try {
            do {
                val events = request.api.get(request.path + "events?room=$room&after=$cursor")
                if (state.value.request !== request) return
                val people = events.optJSONArray("people").objects().associate { person ->
                    val peer = person.getString("peer")
                    peer to CallPerson(person.getLong("id"), peer, person.getString("name"),
                        person.optInt("recording") != 0 || person.optBoolean("recording"))
                }
                update { copy(people = people) }
                val batch = events.optJSONArray("events").objects()
                for (event in batch) {
                    cursor = event.getLong("id")
                    if (event.optString("sender") == state.value.self) continue
                    val payload = runCatching { JSONObject(event.optString("payload")) }.getOrNull() ?: continue
                    val screen = payload.optString("screen")
                    when (event.optString("kind")) {
                        "stroke" -> payload.optJSONArray("points")?.let { points ->
                            retainStroke(screen, Stroke(points.getDouble(0).toFloat(), points.getDouble(1).toFloat(),
                                points.getDouble(2).toFloat(), points.getDouble(3).toFloat()))
                        }
                        "clear" -> retainStroke(screen, null)
                        "declined" -> update { copy(message = "${payload.optString("name")} declined your call.") }
                    }
                }
            } while (batch.size == 200)
        } catch (failure: ChatApiException) {
            if (failure.status in listOf(401, 403, 404, 409) && state.value.request === request) {
                finish("The call has ended or your access has changed.", notifyServer = false)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // The next live update or reconnect refreshes the call events.
        }
    }

    private fun finish(message: String? = null, notifyServer: Boolean = true) {
        val current = state.value
        val request = current.request
        val room = current.room
        val shouldLeave = admitted && notifyServer && request != null && room != null
        admitted = false
        permissionRequest = null
        resumeCamera = false
        backgroundAudio = false
        CallProgressService.stop(app, callInstance)
        callInstance = null
        cursor = 0
        roomEvents?.cancel()
        roomEvents = null
        job?.cancel()
        job = null
        current.engine?.close()
        route?.close()
        route = null
        mutable.value = CallView(message = message, foreground = current.foreground)
        if (shouldLeave && request != null && room != null && scope.isActive) {
            departure = scope.launch { runCatching { request.api.post(request.path + "leave", roomBody(room)) } }
        }
    }

    private fun update(transform: CallView.() -> CallView) {
        mutable.value = mutable.value.transform()
    }
}

internal fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else
    (0 until length()).mapNotNull(::optJSONObject)

private fun roomBody(room: String) = JSONObject().put("room", room)

private class CallAudio(context: Context, video: Boolean) : AutoCloseable {
    private val manager = checkNotNull(context.getSystemService(AudioManager::class.java))
    private val previousMode = manager.mode
    @Suppress("DEPRECATION")
    private val previousSpeaker = manager.isSpeakerphoneOn
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
        .setOnAudioFocusChangeListener { }
        .build()

    init {
        manager.requestAudioFocus(focus)
        manager.mode = AudioManager.MODE_IN_COMMUNICATION
        val speaker = if (Build.VERSION.SDK_INT >= 31) manager.availableCommunicationDevices
            .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }?.id else Speaker
        if (video && speaker != null && routes().size <= 2) select(speaker)
    }

    fun routes(): List<AudioRoute> = if (Build.VERSION.SDK_INT >= 31) manager.availableCommunicationDevices.map { device ->
        val label = when (device.type) {
            AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "Phone"
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Speaker"
            else -> device.productName.toString()
        }
        AudioRoute(device.id, label)
    } else listOf(AudioRoute(Phone, "Phone"), AudioRoute(Speaker, "Speaker"))

    @Suppress("DEPRECATION")
    fun select(id: Int): Boolean = if (Build.VERSION.SDK_INT >= 31) {
        manager.availableCommunicationDevices.firstOrNull { it.id == id }?.let {
            runCatching { manager.setCommunicationDevice(it) }.getOrDefault(false)
        } ?: false
    } else {
        manager.isSpeakerphoneOn = id == Speaker
        true
    }

    @Suppress("DEPRECATION")
    override fun close() {
        if (Build.VERSION.SDK_INT >= 31) manager.clearCommunicationDevice()
        else manager.isSpeakerphoneOn = previousSpeaker
        if (manager.mode == AudioManager.MODE_IN_COMMUNICATION) manager.mode = previousMode
        manager.abandonAudioFocusRequest(focus)
    }

    private companion object {
        const val Phone = -1
        const val Speaker = -2
    }
}
