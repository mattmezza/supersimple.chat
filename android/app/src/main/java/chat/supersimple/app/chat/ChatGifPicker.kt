package chat.supersimple.app.chat

import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import chat.supersimple.app.ChatApplication
import chat.supersimple.app.data.gifChoices
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.util.UUID

@Composable
internal fun ChatGifPicker(
    workspace: Long,
    scope: ChatScope,
    initialQuery: String,
    onDismiss: () -> Unit,
    onAction: (ChatAction) -> Unit,
) {
    val app = LocalContext.current.applicationContext as ChatApplication
    val api = app.api.value
    val path = "/w/$workspace/c/${scope.conversationId}/gifs"
    val focus = remember { FocusRequester() }
    var query by remember { mutableStateOf(initialQuery) }
    var loadedQuery by remember { mutableStateOf("") }
    var page by remember { mutableIntStateOf(1) }
    var next by remember { mutableIntStateOf(0) }
    var retry by remember { mutableIntStateOf(0) }
    var choices by remember { mutableStateOf(emptyList<ChatGifChoice>()) }
    var selection by remember { mutableStateOf<ChatGifChoice?>(null) }
    var nonce by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(true) }
    var sending by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }

    LaunchedEffect(api, path, query, page, retry) {
        busy = true
        error = ""
        if (page == 1) {
            choices = emptyList()
            next = 0
            if (query.isNotEmpty()) delay(350)
        }
        try {
            val term = query.trim()
            val result = api.get("$path?q=${Uri.encode(term)}&page=$page")
            choices = choices + result.gifChoices()
            next = result.optInt("next")
            loadedQuery = term
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            error = failure.message ?: "Couldn’t load GIFs."
        } finally {
            busy = false
        }
    }

    Dialog(onDismissRequest = { if (!sending) onDismiss() }) {
        Surface(shape = RoundedCornerShape(20.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("GIFs", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    TextButton(onDismiss, enabled = !sending) { Text("Close") }
                }
                OutlinedTextField(
                    query, { value ->
                        if (value.length <= 160) {
                            query = value
                            page = 1
                            selection = null
                        }
                    },
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    label = { Text("Search KLIPY") }, singleLine = true, enabled = !sending,
                )
                LaunchedEffect(Unit) { focus.requestFocus() }
                val selected = selection
                if (selected != null) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                        KlipyImage(selected.gif.url, selected.gif.title.ifBlank { "GIF from KLIPY" },
                            Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 240.dp), ContentScale.Fit)
                        if (selected.gif.credit.isNotBlank()) Text(selected.gif.credit, style = MaterialTheme.typography.labelSmall)
                    }
                } else if (choices.isNotEmpty()) {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(3), modifier = Modifier.heightIn(max = 300.dp),
                        horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        items(choices) { choice ->
                            Column {
                                KlipyImage(choice.preview, choice.gif.title.ifBlank { "Select GIF" },
                                    Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(7.dp))
                                        .clickable(enabled = !busy) {
                                            selection = choice
                                            nonce = UUID.randomUUID().toString()
                                            error = ""
                                        }, ContentScale.Crop)
                                if (choice.gif.credit.isNotBlank()) Text(choice.gif.credit,
                                    style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
                when {
                    busy -> Text("Loading GIFs…")
                    error.isNotBlank() -> {
                        Text(error, color = MaterialTheme.colorScheme.error)
                        if (selected == null) TextButton({ retry++ }) { Text("Try again") }
                    }
                    selected == null && choices.isEmpty() -> Text("No GIFs found.")
                    selected == null && next > 0 -> TextButton({ page = next }) { Text("Load more GIFs") }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Powered by KLIPY", Modifier.weight(1f), style = MaterialTheme.typography.labelSmall)
                    if (selected != null) {
                        TextButton({ selection = null }, enabled = !sending) { Text("Back") }
                        Button(enabled = !sending, onClick = {
                            sending = true
                            error = ""
                            onAction(ChatAction.SendGif(scope, selected, loadedQuery, nonce) { sent ->
                                sending = false
                                if (sent) onDismiss() else error = "Couldn’t send this GIF. Try again."
                            })
                        }) { Text(if (sending) "Sending…" else "Send GIF") }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ChatGifCard(gif: ChatGif, preview: Boolean) {
    val browser = LocalUriHandler.current
    val open = { runCatching { browser.openUri(gif.url) }; Unit }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (preview) {
            val aspect = (gif.width.toFloat() / gif.height.coerceAtLeast(1)).coerceIn(.65f, 2.5f)
            KlipyImage(gif.url, gif.title.ifBlank { "Open GIF" },
                Modifier.widthIn(max = 256.dp).fillMaxWidth().aspectRatio(aspect).clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = open), ContentScale.Fit)
        } else TextButton(open) { Text(gif.title.ifBlank { "Open GIF" }) }
        val attribution = if (gif.credit.isBlank()) "Powered by KLIPY" else "${gif.credit} · Powered by KLIPY"
        Text(attribution, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun KlipyImage(url: String, label: String, modifier: Modifier, scale: ContentScale) {
    AsyncImage(url, label, SingletonImageLoader.get(LocalContext.current), modifier = modifier, contentScale = scale)
}
