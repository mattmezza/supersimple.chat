package chat.supersimple.app.chat

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager

internal class ChatAudioOutput(context: Context, private val audio: AudioManager) : AutoCloseable {
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val proximity = sensors?.getDefaultSensor(Sensor.TYPE_PROXIMITY)
    private val handler = Handler(Looper.getMainLooper())
    private val screen = context.getSystemService(PowerManager::class.java)
        ?.takeIf { it.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK) }
        ?.newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "SuperSimpleChat:audio-earpiece")
    private var player: MediaPlayer? = null
    private var near = false
    private var preferredEarpiece: Int? = null
    private var legacy: LegacyHandsetRoute? = null
    private var legacyHandset = false
    private val sensorListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            event.values.firstOrNull()?.let(::onProximity)
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }
    private val devices = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = updateRoute()
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) = updateRoute()
    }

    fun attributes(): AudioAttributes {
        legacyHandset = Build.VERSION.SDK_INT < 28 && proximity != null &&
            audio.mode == AudioManager.MODE_NORMAL && handsetOutput() != null
        return AudioAttributes.Builder()
            .setUsage(if (legacyHandset) AudioAttributes.USAGE_VOICE_COMMUNICATION else AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
    }

    fun start(media: MediaPlayer) {
        if (proximity == null || player != null) return
        player = media
        sensors?.registerListener(sensorListener, proximity, SensorManager.SENSOR_DELAY_NORMAL, handler)
        audio.registerAudioDeviceCallback(devices, handler)
        updateRoute()
    }

    internal fun onProximity(distance: Float) {
        val range = proximity?.maximumRange ?: return
        val detected = distance >= 0 && distance < minOf(5f, range)
        if (player != null && near != detected) {
            near = detected
            updateRoute()
        }
    }

    private fun handsetOutput(): AudioDeviceInfo? {
        val outputs = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        if (outputs.any { it.type in externalOutputs }) return null
        return outputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }
    }

    @SuppressLint("WakelockTimeout")
    private fun updateRoute() {
        val media = player ?: return
        val handset = handsetOutput()
        val atEar = if (Build.VERSION.SDK_INT >= 28) {
            val target = handset.takeIf { near && audio.mode == AudioManager.MODE_NORMAL }
            if (preferredEarpiece != target?.id && preferDevice(media, target)) preferredEarpiece = target?.id
            target != null && preferredEarpiece == target.id
        } else {
            if (legacyHandset && handset != null) {
                if (legacy == null && audio.mode == AudioManager.MODE_NORMAL) legacy = LegacyHandsetRoute(audio)
                legacy?.route(near)
            } else {
                legacy?.close()
                legacy = null
            }
            near && legacy != null
        }
        // The lock is scoped to earpiece playback and released on every stop.
        if (atEar && screen?.isHeld == false) screen.acquire()
        if (!atEar && screen?.isHeld == true) screen.release()
    }

    override fun close() {
        val media = player ?: return
        player = null
        sensors?.unregisterListener(sensorListener)
        audio.unregisterAudioDeviceCallback(devices)
        if (Build.VERSION.SDK_INT >= 28 && preferredEarpiece != null) preferDevice(media, null)
        preferredEarpiece = null
        legacy?.close()
        legacy = null
        near = false
        if (screen?.isHeld == true) screen.release()
    }

    @androidx.annotation.RequiresApi(28)
    private fun preferDevice(media: MediaPlayer, device: AudioDeviceInfo?): Boolean =
        runCatching { media.setPreferredDevice(device) }.getOrDefault(false)

    @Suppress("DEPRECATION")
    private class LegacyHandsetRoute(private val audio: AudioManager) : AutoCloseable {
        private val wasSpeaker = audio.isSpeakerphoneOn

        init {
            audio.mode = AudioManager.MODE_IN_COMMUNICATION
        }

        fun route(near: Boolean) {
            if (audio.mode == AudioManager.MODE_IN_COMMUNICATION) audio.isSpeakerphoneOn = !near
        }

        override fun close() {
            if (audio.mode != AudioManager.MODE_IN_COMMUNICATION) return
            audio.isSpeakerphoneOn = wasSpeaker
            audio.mode = AudioManager.MODE_NORMAL
        }
    }
}

private val externalOutputs = setOf(
    AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
    AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_ACCESSORY, AudioDeviceInfo.TYPE_USB_HEADSET,
    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
    AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER, AudioDeviceInfo.TYPE_BLE_BROADCAST,
    AudioDeviceInfo.TYPE_HEARING_AID, AudioDeviceInfo.TYPE_HDMI, AudioDeviceInfo.TYPE_HDMI_ARC,
    AudioDeviceInfo.TYPE_HDMI_EARC, AudioDeviceInfo.TYPE_LINE_ANALOG, AudioDeviceInfo.TYPE_LINE_DIGITAL,
    AudioDeviceInfo.TYPE_AUX_LINE, AudioDeviceInfo.TYPE_DOCK,
)
