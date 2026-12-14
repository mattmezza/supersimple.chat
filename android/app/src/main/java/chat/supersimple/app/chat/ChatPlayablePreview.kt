package chat.supersimple.app.chat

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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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

private data class PlaybackFile(val uri: Uri? = null, val error: String = "")

@Composable
internal fun ChatPlayablePreview(attachment: ChatAttachment, dismiss: () -> Unit, download: () -> Unit) {
    if (attachment.mimeType.startsWith("audio/")) {
        val playback = rememberChatAudioPlayback(attachment.url)
        AlertDialog(
            onDismissRequest = dismiss,
            title = { Text("Audio message") },
            text = { ChatAudioMessage(attachment, playback, download) },
            confirmButton = { TextButton(onClick = dismiss) { Text("Close") } },
        )
        return
    }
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
                else -> PreviewVideo(uri)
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
