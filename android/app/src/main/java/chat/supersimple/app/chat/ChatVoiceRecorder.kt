package chat.supersimple.app.chat

import android.content.Context
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MicNone
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.io.File
import java.util.Locale
import kotlin.math.sqrt
import kotlinx.coroutines.delay

private const val RecordingLimitMillis = 5 * 60 * 1000L
private const val WaveformBars = 32

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatVoiceRecorder(limit: Long, dismiss: () -> Unit, attach: (File) -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val session = remember(context) { VoiceCapture(context) }
    val uploadLimit by rememberUpdatedState(limit)
    val colors = MaterialTheme.colorScheme
    var startedAt by remember { mutableLongStateOf(0) }
    var elapsed by remember { mutableLongStateOf(0) }
    var levels by remember { mutableStateOf(List(WaveformBars) { 0f }) }
    var ready by remember { mutableStateOf(false) }
    var duration by remember { mutableIntStateOf(0) }
    var position by remember { mutableIntStateOf(0) }
    var playing by remember { mutableStateOf(false) }
    var scrubbing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }

    fun start() {
        ready = false
        elapsed = 0
        duration = 0
        position = 0
        playing = false
        scrubbing = false
        levels = List(WaveformBars) { 0f }
        error = ""
        if (session.start()) startedAt = SystemClock.elapsedRealtime()
        else error = "Couldn’t start the microphone."
    }

    fun stop() {
        if (startedAt == 0L) return
        elapsed = SystemClock.elapsedRealtime() - startedAt
        startedAt = 0
        if (!session.stop()) {
            error = "No audio was captured. Try recording again."
            return
        }
        if (uploadLimit > 0 && session.fileLength() > uploadLimit) {
            session.dispose()
            error = "This recording is too large. Try a shorter one."
            return
        }
        ready = true
        duration = session.preparePreview(
            completed = {
                playing = false
                position = 0
            },
            failed = {
                playing = false
                error = "Couldn’t play the recording."
            },
        )
    }

    fun pause() {
        if (playing) {
            session.pause()
            if (!scrubbing) position = session.position()
            playing = false
        }
    }

    DisposableEffect(session, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                stop()
                pause()
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            session.dispose()
        }
    }
    LaunchedEffect(session) { start() }
    LaunchedEffect(startedAt) {
        while (startedAt != 0L) {
            elapsed = SystemClock.elapsedRealtime() - startedAt
            if (elapsed >= RecordingLimitMillis || (uploadLimit > 0 && session.fileLength() >= uploadLimit * 9 / 10)) {
                stop()
                break
            }
            levels = levels.drop(1) + session.level()
            delay(80)
        }
    }
    LaunchedEffect(playing, scrubbing) {
        if (playing && !scrubbing) {
            while (true) {
                position = session.position()
                delay(100)
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = dismiss,
        sheetGesturesEnabled = false,
        dragHandle = null,
        properties = ModalBottomSheetProperties(shouldDismissOnClickOutside = false),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 22.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text("Voice message", style = MaterialTheme.typography.titleLarge)
            if (ready) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    FilledTonalIconButton(
                        onClick = {
                            if (playing) pause()
                            else {
                                playing = session.play()
                                if (!playing) error = "Couldn’t play the recording."
                            }
                        },
                        enabled = duration > 0,
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            if (playing) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                            if (playing) "Pause preview" else "Play preview",
                        )
                    }
                    Column(Modifier.weight(1f)) {
                        Slider(
                            value = position.coerceIn(0, duration).toFloat(),
                            onValueChange = {
                                scrubbing = true
                                position = it.toInt()
                            },
                            onValueChangeFinished = {
                                session.seek(position)
                                scrubbing = false
                            },
                            valueRange = 0f..duration.coerceAtLeast(1).toFloat(),
                            enabled = duration > 0,
                            modifier = Modifier.semantics { contentDescription = "Recording position" },
                        )
                        Text(
                            if (duration > 0) "${voiceTime(position.toLong())} / ${voiceTime(duration.toLong())}"
                            else voiceTime(elapsed),
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
                TextButton(onClick = ::start) { Text("Record again") }
            } else {
                val recording = startedAt != 0L
                if (recording) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(9.dp),
                    ) {
                        Icon(Icons.Outlined.MicNone, null, Modifier.size(20.dp), tint = colors.error)
                        Text("Recording", color = colors.error, style = MaterialTheme.typography.labelLarge)
                    }
                    Text(voiceTime(elapsed), style = MaterialTheme.typography.displaySmall)
                    VoiceWaveform(levels)
                }
            }
            if (error.isNotBlank()) Text(error, color = colors.error, style = MaterialTheme.typography.bodyMedium)
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = dismiss) { Text("Cancel") }
                Button(
                    onClick = {
                        when {
                            ready -> session.take()?.let(attach)
                            startedAt != 0L -> stop()
                            else -> start()
                        }
                    },
                ) {
                    if (startedAt != 0L) {
                        Icon(Icons.Outlined.Stop, null, modifier = Modifier.padding(end = 6.dp))
                    }
                    Text(if (ready) "Attach recording" else if (startedAt != 0L) "Stop recording" else "Try again")
                }
            }
        }
    }
}

@Composable
private fun VoiceWaveform(levels: List<Float>) {
    val colors = MaterialTheme.colorScheme
    Canvas(Modifier.fillMaxWidth().height(44.dp)) {
        val spacing = size.width / levels.size
        levels.forEachIndexed { index, level ->
            val x = (index + 0.5f) * spacing
            val halfHeight = (size.height * (0.06f + level * 0.40f))
            drawLine(
                color = if (level > 0f) colors.primary else colors.outlineVariant,
                start = Offset(x, center.y - halfHeight),
                end = Offset(x, center.y + halfHeight),
                strokeWidth = minOf(3.dp.toPx(), spacing * 0.45f),
                cap = StrokeCap.Round,
            )
        }
    }
}

internal fun voiceTime(millis: Long): String {
    val seconds = millis / 1000
    return String.format(Locale.getDefault(), "%d:%02d", seconds / 60, seconds % 60)
}

private class VoiceCapture(private val context: Context) {
    private var recorder: MediaRecorder? = null
    private var player: MediaPlayer? = null
    private var file: File? = null

    @Suppress("DEPRECATION")
    fun start(): Boolean = runCatching {
        dispose()
        val output = recordingFile(context, "Voice", "m4a")
        file = output
        val capture = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(context) else MediaRecorder()
        recorder = capture
        capture.setAudioSource(MediaRecorder.AudioSource.MIC)
        capture.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        capture.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
        capture.setAudioEncodingBitRate(64000)
        capture.setOutputFile(output.absolutePath)
        capture.prepare()
        capture.start()
        true
    }.getOrElse {
        dispose()
        false
    }

    fun stop(): Boolean {
        val capture = recorder ?: return false
        recorder = null
        val stopped = runCatching { capture.stop() }.isSuccess
        capture.release()
        val valid = stopped && fileLength() > 0
        if (!valid) dispose()
        return valid
    }

    fun fileLength(): Long = file?.length() ?: 0

    fun level(): Float = runCatching {
        sqrt((recorder?.maxAmplitude ?: 0).toFloat() / 32767f).coerceIn(0f, 1f)
    }.getOrDefault(0f)

    fun preparePreview(completed: () -> Unit, failed: () -> Unit): Int = runCatching {
        val preview = MediaPlayer()
        player = preview
        preview.setDataSource(checkNotNull(file).absolutePath)
        preview.setOnCompletionListener {
            seek(0)
            completed()
        }
        preview.setOnErrorListener { _, _, _ ->
            failed()
            true
        }
        preview.prepare()
        preview.duration.coerceAtLeast(0)
    }.getOrElse {
        player?.release()
        player = null
        failed()
        0
    }

    fun play(): Boolean = runCatching { player?.let { it.start(); true } ?: false }.getOrDefault(false)

    fun pause() {
        runCatching { player?.pause() }
    }

    fun seek(position: Int) {
        runCatching { player?.seekTo(position.toLong(), MediaPlayer.SEEK_CLOSEST) }
    }

    fun position(): Int = runCatching { player?.currentPosition ?: 0 }.getOrDefault(0)

    fun take(): File? = file.also { file = null }

    fun dispose() {
        recorder?.release()
        recorder = null
        player?.release()
        player = null
        file?.delete()
        file = null
    }
}
