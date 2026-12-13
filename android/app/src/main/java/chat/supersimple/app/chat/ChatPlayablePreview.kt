package chat.supersimple.app.chat

import android.media.MediaPlayer
import android.net.Uri
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import chat.supersimple.app.ChatApplication
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

private data class PlaybackFile(val uri: Uri? = null, val error: String = "")

@Composable
internal fun ChatPlayablePreview(attachment: ChatAttachment, dismiss: () -> Unit, download: () -> Unit) {
    val context = LocalContext.current
    val api = (context.applicationContext as ChatApplication).api.value
    var attempt by remember(attachment.url) { mutableIntStateOf(0) }
    val file by produceState(PlaybackFile(), attachment.url, api, attempt) {
        value = PlaybackFile()
        try {
            value = PlaybackFile(api.cacheFile(context, attachment.url, attachment.name))
        } catch (problem: CancellationException) {
            throw problem
        } catch (problem: Exception) {
            value = PlaybackFile(error = problem.localizedMessage ?: "Couldn’t load this recording.")
        }
    }
    val uri = file.uri
    if (uri != null) {
        DisposableEffect(uri) {
            onDispose { runCatching { context.contentResolver.delete(uri, null, null) } }
        }
    }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(attachment.name, maxLines = 2) },
        text = {
            when {
                file.error.isNotBlank() -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(file.error, color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = { attempt++ }) { Text("Try again") }
                }
                uri == null -> Box(
                    Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center,
                ) { CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.5.dp) }
                attachment.mimeType.startsWith("video/") -> PreviewVideo(uri)
                else -> PreviewAudio(uri)
            }
        },
        confirmButton = { TextButton(onClick = dismiss) { Text("Close") } },
        dismissButton = { TextButton(onClick = download) { Text("Download") } },
    )
}

@Composable
private fun PreviewVideo(uri: Uri) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var view by remember(uri) { mutableStateOf<VideoView?>(null) }
    var error by remember(uri) { mutableStateOf(false) }
    if (error) {
        Text("This video can’t be played on this device.", color = MaterialTheme.colorScheme.error)
    } else {
        AndroidView(
            factory = { context ->
                VideoView(context).apply {
                    setMediaController(MediaController(context).also { it.setAnchorView(this) })
                    setOnErrorListener { _, _, _ ->
                        error = true
                        true
                    }
                    setVideoURI(uri)
                    start()
                    view = this
                }
            },
            modifier = Modifier.fillMaxWidth().height(222.dp),
        )
    }
    DisposableEffect(uri, lifecycle, view) {
        val player = view
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) player?.pause()
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            player?.stopPlayback()
        }
    }
}

@Composable
private fun PreviewAudio(uri: Uri) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var player by remember(uri) { mutableStateOf<MediaPlayer?>(null) }
    var duration by remember(uri) { mutableIntStateOf(0) }
    var progress by remember(uri) { mutableIntStateOf(0) }
    var playing by remember(uri) { mutableStateOf(false) }
    var error by remember(uri) { mutableStateOf(false) }
    DisposableEffect(uri, lifecycle) {
        val playback = MediaPlayer()
        runCatching {
            playback.setDataSource(context, uri)
            playback.setOnPreparedListener {
                duration = it.duration.coerceAtLeast(1)
                player = it
            }
            playback.setOnCompletionListener {
                playing = false
                progress = 0
                it.seekTo(0)
            }
            playback.setOnErrorListener { _, _, _ ->
                error = true
                playing = false
                true
            }
            playback.prepareAsync()
        }.onFailure { error = true }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && playing) {
                runCatching { player?.pause() }
                playing = false
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            playback.release()
        }
    }
    LaunchedEffect(playing, player) {
        if (playing) {
            while (true) {
                progress = runCatching { player?.currentPosition }.getOrNull() ?: progress
                delay(250)
            }
        }
    }
    if (error) {
        Text("This recording can’t be played on this device.", color = MaterialTheme.colorScheme.error)
    } else {
        Column {
            Slider(
                value = progress.toFloat().coerceIn(0f, duration.coerceAtLeast(1).toFloat()),
                onValueChange = {
                    progress = it.toInt()
                    runCatching { player?.seekTo(progress) }
                },
                enabled = player != null,
                valueRange = 0f..duration.coerceAtLeast(1).toFloat(),
            )
            TextButton(
                enabled = player != null,
                onClick = {
                    runCatching {
                        if (playing) player?.pause() else player?.start()
                        playing = !playing
                    }.onFailure { error = true }
                },
            ) { Text(if (playing) "Pause" else "Play recording") }
        }
    }
}
