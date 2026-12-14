package chat.supersimple.app.chat

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.text.format.Formatter
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import chat.supersimple.app.ChatApplication
import chat.supersimple.app.data.ChatApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

@Composable
internal fun rememberChatAudioPlayback(key: Any): ChatAudioPlayback {
    val context = LocalContext.current.applicationContext as ChatApplication
    val api by context.api.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    val playback = remember(api, key) { ChatAudioPlayback(context, api, scope) }
    DisposableEffect(lifecycle, playback) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) playback.pauseForBackground()
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            playback.clear()
        }
    }
    LaunchedEffect(playback, playback.phase) {
        if (playback.phase != AudioPhase.Playing) return@LaunchedEffect
        while (true) {
            playback.updatePosition()
            delay(200)
        }
    }
    return playback
}

internal enum class AudioPhase { Idle, Loading, Paused, Playing, Failed }

internal class ChatAudioPlayback(
    private val context: Context,
    private val api: ChatApi,
    private val scope: CoroutineScope,
) {
    var source by mutableStateOf<ChatAttachment?>(null)
        private set
    var phase by mutableStateOf(AudioPhase.Idle)
        private set
    var duration by mutableIntStateOf(0)
        private set
    var position by mutableIntStateOf(0)
        private set

    private var player: MediaPlayer? = null
    private var loading: Job? = null
    private var seeking = false
    private val manager = context.getSystemService(AudioManager::class.java)
    private val output = manager?.let { ChatAudioOutput(context, it) }
    private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(attributes)
        .setOnAudioFocusChangeListener { if (it < 0) pause() }
        .build()

    fun toggle(attachment: ChatAttachment) {
        if (source?.url != attachment.url || phase == AudioPhase.Failed) {
            load(attachment)
        } else when (phase) {
            AudioPhase.Loading -> clear()
            AudioPhase.Playing -> pause()
            AudioPhase.Paused -> start()
            else -> Unit
        }
    }

    private fun load(attachment: ChatAttachment) {
        clear()
        source = attachment
        phase = AudioPhase.Loading
        loading = scope.launch {
            try {
                api.withCachedAttachment(context, attachment.url, attachment.name) { file ->
                    val recording = if (attachment.mimeType == "audio/webm") seekableWebm(file) else file
                    val media = MediaPlayer()
                    player = media
                    try {
                        media.setAudioAttributes(output?.attributes() ?: attributes)
                        media.setDataSource(recording.absolutePath)
                        media.setOnPreparedListener {
                            if (player === media) {
                                duration = media.duration.coerceAtLeast(0)
                                start()
                            }
                        }
                        media.setOnCompletionListener {
                            if (player === media) {
                                output?.close()
                                phase = AudioPhase.Paused
                                manager?.abandonAudioFocusRequest(focus)
                                seek(0)
                            }
                        }
                        media.setOnSeekCompleteListener {
                            if (player === media) seeking = false
                        }
                        media.setOnErrorListener { _, _, _ ->
                            if (player === media) fail()
                            true
                        }
                        media.prepareAsync()
                        awaitCancellation()
                    } finally {
                        if (player === media) player = null
                        media.release()
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                fail()
            }
        }
    }

    private fun start() {
        val media = player ?: return
        if (manager?.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_FAILED) {
            phase = AudioPhase.Paused
            return
        }
        runCatching {
            output?.start(media)
            media.start()
        }.onSuccess { phase = AudioPhase.Playing }.onFailure { fail() }
    }

    private fun pause() {
        if (phase != AudioPhase.Playing) return
        runCatching { player?.pause() }
        output?.close()
        updatePosition()
        phase = AudioPhase.Paused
        manager?.abandonAudioFocusRequest(focus)
    }

    fun pauseForBackground() {
        if (phase == AudioPhase.Loading) clear() else pause()
    }

    fun seek(millis: Int) {
        val media = player ?: return
        position = millis.coerceIn(0, duration)
        seeking = true
        runCatching { media.seekTo(position.toLong(), MediaPlayer.SEEK_CLOSEST) }.onFailure { fail() }
    }

    fun updatePosition() {
        if (!seeking) runCatching { player?.currentPosition }.getOrNull()?.let { position = it }
    }

    private fun fail() {
        phase = AudioPhase.Failed
        output?.close()
        manager?.abandonAudioFocusRequest(focus)
        player = null
        loading?.cancel()
        loading = null
    }

    fun clear() {
        pause()
        player = null
        loading?.cancel()
        loading = null
        source = null
        duration = 0
        position = 0
        seeking = false
        phase = AudioPhase.Idle
    }
}

@Composable
internal fun ChatAudioMessage(attachment: ChatAttachment, playback: ChatAudioPlayback, download: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val active = playback.source?.url == attachment.url
    val phase = if (active) playback.phase else AudioPhase.Idle
    val duration = if (active) playback.duration else 0
    val position = if (active) playback.position else 0
    var scrub by remember(active, attachment.url, phase == AudioPhase.Failed) { mutableStateOf<Int?>(null) }
    val elapsed = (scrub ?: position).coerceIn(0, duration)
    val context = LocalContext.current
    val size = remember(context, attachment.sizeBytes) {
        attachment.sizeBytes.takeIf { it > 0 }?.let { Formatter.formatShortFileSize(context, it) }
    }
    val playLabel = when (phase) {
        AudioPhase.Loading -> "Cancel loading audio message"
        AudioPhase.Playing -> "Pause audio message"
        AudioPhase.Failed -> "Retry audio message"
        else -> "Play audio message"
    }
    Surface(
        modifier = Modifier.widthIn(max = 340.dp).fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = colors.surfaceContainerLow,
        border = BorderStroke(1.dp, colors.outlineVariant),
    ) {
        Row(
            Modifier.padding(horizontal = 5.dp, vertical = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { playback.toggle(attachment) }, modifier = Modifier.semantics {
                contentDescription = playLabel
            }) {
                Surface(shape = CircleShape, color = colors.primary, contentColor = colors.onPrimary) {
                    Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                        when (phase) {
                            AudioPhase.Loading -> CircularProgressIndicator(Modifier.size(16.dp),
                                color = colors.onPrimary, strokeWidth = 2.dp)
                            AudioPhase.Playing -> Icon(Icons.Outlined.Pause, null, Modifier.size(23.dp))
                            AudioPhase.Failed -> Icon(Icons.Outlined.Refresh, null, Modifier.size(20.dp))
                            else -> Icon(Icons.Outlined.PlayArrow, null, Modifier.size(24.dp))
                        }
                    }
                }
            }
            Column(Modifier.weight(1f)) {
                Slider(
                    value = elapsed.toFloat(),
                    onValueChange = { scrub = it.toInt() },
                    onValueChangeFinished = {
                        scrub?.let(playback::seek)
                        scrub = null
                    },
                    enabled = duration > 0 && phase != AudioPhase.Failed,
                    valueRange = 0f..duration.coerceAtLeast(1).toFloat(),
                    modifier = Modifier.fillMaxWidth().height(30.dp).semantics {
                        contentDescription = "Seek audio message"
                        stateDescription = "${voiceTime(elapsed.toLong())} of ${voiceTime(duration.toLong())}"
                    },
                )
                Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, bottom = 5.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val time = duration > 0 && phase != AudioPhase.Failed
                    val label = when {
                        phase == AudioPhase.Failed -> "Couldn’t play audio"
                        phase == AudioPhase.Loading -> "Loading…"
                        time -> "${voiceTime(elapsed.toLong())} / ${voiceTime(duration.toLong())}"
                        else -> "Audio"
                    }
                    Text(label, Modifier.weight(1f).then(if (phase == AudioPhase.Failed) {
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                    } else Modifier), style = MaterialTheme.typography.labelSmall,
                        color = if (phase == AudioPhase.Failed) colors.error else colors.onSurfaceVariant,
                        fontFamily = if (time) FontFamily.Monospace else null)
                    size?.let { Text(it, color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelSmall) }
                }
            }
            IconButton(onClick = download) {
                Icon(Icons.Outlined.Download, "Download audio message", Modifier.size(18.dp), tint = colors.onSurfaceVariant)
            }
        }
    }
}
