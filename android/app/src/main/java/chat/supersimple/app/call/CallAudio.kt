package chat.supersimple.app.call

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.RequiresApi

internal enum class AudioRouteKind { PHONE, SPEAKER, HEADSET, BLUETOOTH }

internal data class AudioRoute(val id: Int, val label: String, val kind: AudioRouteKind)

internal data class CallAudioOutput(val routes: List<AudioRoute> = emptyList(), val selected: AudioRoute? = null)

@Suppress("DEPRECATION")
internal class CallAudio(
    context: Context,
    video: Boolean,
    private val onOutput: (CallAudioOutput) -> Unit,
) : AutoCloseable {
    private val manager = checkNotNull(context.getSystemService(AudioManager::class.java))
    private val handler = Handler(Looper.getMainLooper())
    private val previousMode = manager.mode
    private val previousSpeaker = manager.isSpeakerphoneOn
    private var closed = false
    private var focusRequested = false
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build())
        .setOnAudioFocusChangeListener({ change ->
            if (change == AudioManager.AUDIOFOCUS_LOSS) focusRequested = false
        }, handler)
        .build()
    private val communication = if (Build.VERSION.SDK_INT >= 31) {
        CommunicationRoutes(manager, handler, ::refresh)
    } else null
    private val devices = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = refresh()
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) = refresh()
    }

    init {
        manager.mode = AudioManager.MODE_IN_COMMUNICATION
        requestFocus()
        manager.registerAudioDeviceCallback(devices, handler)
        val outputs = currentOutput()
        if (outputs.routes.none { it.kind in setOf(AudioRouteKind.HEADSET, AudioRouteKind.BLUETOOTH) }) {
            val defaultKind = if (video) AudioRouteKind.SPEAKER else AudioRouteKind.PHONE
            outputs.routes.firstOrNull { it.kind == defaultKind }?.let { select(it.id) }
        }
        refresh()
    }

    fun requestFocus() {
        if (!closed && !focusRequested) {
            focusRequested = manager.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }
    }

    fun select(id: Int): Boolean {
        val selected = communication?.select(id) ?: run {
            if (id != Speaker.id && id != Phone.id) return false
            manager.isSpeakerphoneOn = id == Speaker.id
            true
        }
        refresh()
        return selected
    }

    private fun currentOutput(): CallAudioOutput = communication?.get() ?: CallAudioOutput(
        listOf(Phone, Speaker), if (manager.isSpeakerphoneOn) Speaker else Phone,
    )

    private fun refresh() {
        if (!closed) onOutput(currentOutput())
    }

    override fun close() {
        closed = true
        manager.unregisterAudioDeviceCallback(devices)
        communication?.close()
        if (communication == null) manager.isSpeakerphoneOn = previousSpeaker
        if (manager.mode == AudioManager.MODE_IN_COMMUNICATION) manager.mode = previousMode
        manager.abandonAudioFocusRequest(focus)
    }

    @RequiresApi(31)
    private class CommunicationRoutes(
        private val manager: AudioManager,
        handler: Handler,
        change: () -> Unit,
    ) : AutoCloseable {
        private val listener = AudioManager.OnCommunicationDeviceChangedListener { change() }

        init {
            manager.addOnCommunicationDeviceChangedListener({ handler.post(it) }, listener)
        }

        fun get(): CallAudioOutput {
            val routes = manager.availableCommunicationDevices.map(::route).sortedBy { it.kind.ordinal }
            return CallAudioOutput(routes, manager.communicationDevice?.let(::route))
        }

        fun select(id: Int): Boolean = manager.availableCommunicationDevices.firstOrNull { it.id == id }?.let {
            runCatching { manager.setCommunicationDevice(it) }.getOrDefault(false)
        } ?: false

        override fun close() {
            manager.removeOnCommunicationDeviceChangedListener(listener)
            manager.clearCommunicationDevice()
        }

        private fun route(device: AudioDeviceInfo): AudioRoute = when (device.type) {
            AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> Phone.copy(id = device.id)
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE -> Speaker.copy(id = device.id)
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_HEARING_AID ->
                AudioRoute(device.id, device.productName.toString().ifBlank { "Bluetooth" }, AudioRouteKind.BLUETOOTH)
            else -> AudioRoute(device.id, device.productName.toString().ifBlank { "Headset" }, AudioRouteKind.HEADSET)
        }
    }

    private companion object {
        val Phone = AudioRoute(-1, "Phone", AudioRouteKind.PHONE)
        val Speaker = AudioRoute(-2, "Speaker", AudioRouteKind.SPEAKER)
    }
}
