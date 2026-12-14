package chat.supersimple.app.chat

import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import chat.supersimple.app.ChatApplication
import chat.supersimple.app.data.gifChoices
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.decode.BitmapFactoryDecoder
import coil3.request.ImageRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.util.UUID

private const val GifColumns = 3
private const val GifRows = 3
private const val GifBatchSize = GifColumns * GifRows
private const val GifTileRatio = 4f / 3

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChatGifPreview(
    workspace: Long,
    scope: ChatScope,
    initialQuery: String,
    onDismiss: () -> Unit,
    onAction: (ChatAction) -> Unit,
) {
    val app = LocalContext.current.applicationContext as ChatApplication
    val api = app.api.value
    val term = initialQuery.trim()
    var choices by remember { mutableStateOf(emptyList<ChatGifChoice>()) }
    var selection by remember { mutableStateOf<ChatGifChoice?>(null) }
    var selectedQuery by remember { mutableStateOf(term) }
    var request by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(true) }
    var picker by remember { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val nonces = remember { mutableMapOf<ChatGifChoice, String>() }

    fun randomize() {
        val pool = choices.filter { it.gif.slug != selection?.gif?.slug }.ifEmpty { choices }
        selection = pool.randomOrNull()
        selectedQuery = term
        error = ""
    }

    LaunchedEffect(api, workspace, scope, request) {
        busy = true
        error = ""
        try {
            choices = api.get("/w/$workspace/c/${scope.conversationId}/gifs?q=${Uri.encode(term)}&page=1&poster=1").gifChoices()
            randomize()
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            error = failure.message ?: "Couldn’t load GIFs."
        } finally {
            busy = false
        }
    }

    val colors = MaterialTheme.colorScheme
    val quiet = ButtonDefaults.textButtonColors(contentColor = colors.onSurfaceVariant)
    Surface(
        color = colors.surface, shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, colors.outlineVariant),
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp).widthIn(max = 272.dp).fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Outlined.Lock, null, Modifier.size(13.dp), colors.onSurfaceVariant)
                Text("Only visible to you", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                ChatIconButton(Icons.Outlined.Close, "Dismiss GIF preview", onDismiss, enabled = !sending)
            }
            val selected = selection
            if (selected != null) {
                KlipyImage(selected.gif.url, selected.gif.title.ifBlank { "GIF from KLIPY" },
                    Modifier.fillMaxWidth().height(136.dp).clip(RoundedCornerShape(8.dp)).background(colors.surfaceContainer), ContentScale.Fit)
                KlipyAttribution(selected.gif.credit)
            }
            val status = when {
                busy -> "Loading GIFs…"
                error.isNotBlank() -> error
                selected == null -> "No GIFs found."
                else -> ""
            }
            if (status.isNotEmpty()) Text(status, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                color = if (error.isNotEmpty()) colors.error else colors.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall)
            if (!busy || selected != null) {
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Row {
                        TextButton(
                            enabled = !busy && !sending, colors = quiet, contentPadding = PaddingValues(horizontal = 8.dp),
                            onClick = {
                                if (choices.isEmpty() || choices.first().expires <= System.currentTimeMillis() / 1000) {
                                    busy = true
                                    request++
                                } else randomize()
                            },
                        ) {
                            Icon(Icons.Outlined.Refresh, null, Modifier.padding(end = 4.dp).size(16.dp))
                            Text(if (selected == null) "Try again" else "Shuffle")
                        }
                        TextButton({ picker = true }, enabled = !busy && !sending, colors = quiet,
                            contentPadding = PaddingValues(horizontal = 8.dp)) { Text("Browse") }
                    }
                    if (selected != null) {
                        Button(enabled = !busy && !sending, contentPadding = PaddingValues(horizontal = 14.dp), onClick = {
                                sending = true
                                error = ""
                                val nonce = nonces.getOrPut(selected) { UUID.randomUUID().toString() }
                                onAction(ChatAction.SendGif(scope, selected, selectedQuery, nonce) { sent ->
                                    sending = false
                                    if (sent) onDismiss() else error = "Couldn’t send this GIF. Try again."
                                })
                            }) { Text(if (sending) "Sending…" else "Send") }
                    }
                }
            }
        }
    }
    if (picker) ChatGifPicker(workspace, scope, selectedQuery, { picker = false }, onAction) { choice, query ->
        selection = choice
        selectedQuery = query
        error = ""
    }
}

@Composable
internal fun ChatGifPicker(
    workspace: Long,
    scope: ChatScope,
    initialQuery: String,
    onDismiss: () -> Unit,
    onAction: (ChatAction) -> Unit,
    onChoose: ((ChatGifChoice, String) -> Unit)? = null,
) {
    val app = LocalContext.current.applicationContext as ChatApplication
    val api = app.api.value
    val path = "/w/$workspace/c/${scope.conversationId}/gifs"
    val focus = remember { FocusRequester() }
    val grid = rememberLazyGridState()
    val colors = MaterialTheme.colorScheme
    var query by remember { mutableStateOf(initialQuery) }
    var loadedQuery by remember { mutableStateOf("") }
    var page by remember { mutableIntStateOf(1) }
    var next by remember { mutableIntStateOf(0) }
    var retry by remember { mutableIntStateOf(0) }
    var choices by remember { mutableStateOf(emptyList<ChatGifChoice>()) }
    var shown by remember { mutableIntStateOf(GifBatchSize) }
    var busy by remember { mutableStateOf(true) }
    var sending by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val nonces = remember { mutableMapOf<ChatGifChoice, String>() }

    fun select(choice: ChatGifChoice) {
        if (busy || sending) return
        if (onChoose != null) {
            onChoose(choice, loadedQuery)
            onDismiss()
            return
        }
        sending = true
        error = ""
        val nonce = nonces.getOrPut(choice) { UUID.randomUUID().toString() }
        onAction(ChatAction.SendGif(scope, choice, loadedQuery, nonce) { sent ->
            sending = false
            if (sent) onDismiss() else error = "Couldn’t send this GIF. Choose it again to retry."
        })
    }

    LaunchedEffect(api, path, query, page, retry) {
        busy = true
        error = ""
        if (page == 1) {
            choices = emptyList()
            shown = GifBatchSize
            next = 0
            grid.requestScrollToItem(0)
            if (query.isNotEmpty()) delay(350)
        }
        try {
            val term = query.trim()
            val result = api.get("$path?q=${Uri.encode(term)}&page=$page&poster=1")
            val newChoices = result.gifChoices()
            val firstNew = choices.size
            choices = choices + newChoices
            if (page > 1 && newChoices.isNotEmpty()) {
                shown = firstNew + GifBatchSize
                grid.requestScrollToItem(firstNew)
            }
            next = result.optInt("next")
            loadedQuery = term
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            error = failure.message ?: "Couldn’t load GIFs."
        } finally {
            busy = false
        }
    }

    Dialog(onDismissRequest = { if (!sending) onDismiss() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(modifier = Modifier.widthIn(max = 544.dp).fillMaxWidth(.94f), shape = RoundedCornerShape(20.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("GIFs", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    TextButton(onDismiss, enabled = !sending) { Text("Close") }
                }
                OutlinedTextField(
                    query, { value ->
                        if (value != query && value.length <= 160) {
                            busy = true
                            query = value
                            page = 1
                        }
                    },
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    label = { Text("Search KLIPY") }, singleLine = true, enabled = !sending,
                )
                LaunchedEffect(Unit) { focus.requestFocus() }
                if (onChoose == null) Text("Choose a GIF to send it.",
                    color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                if (choices.isNotEmpty()) {
                    BoxWithConstraints(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                        val gap = 6.dp
                        val tileWidth = (maxWidth - gap * (GifColumns - 1)) / GifColumns
                        val displayHeight = tileWidth / GifTileRatio * GifRows + gap * (GifRows - 1)
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(GifColumns), state = grid,
                            modifier = Modifier.heightIn(max = displayHeight),
                            horizontalArrangement = Arrangement.spacedBy(gap), verticalArrangement = Arrangement.spacedBy(gap),
                        ) {
                            items(choices.take(shown)) { choice ->
                                val label = if (onChoose == null) "Send ${choice.gif.title.ifBlank { "GIF" }}"
                                    else choice.gif.title.ifBlank { "Select GIF" }
                                KlipyImage(choice.preview, label,
                                    Modifier.fillMaxWidth().aspectRatio(GifTileRatio).clip(RoundedCornerShape(8.dp))
                                        .background(colors.surfaceContainer).clickable(enabled = !busy && !sending) { select(choice) },
                                    ContentScale.Fit,
                                )
                            }
                        }
                    }
                }
                when {
                    busy -> Text("Loading GIFs…")
                    sending -> Text("Sending GIF…")
                    error.isNotBlank() -> {
                        Text(error, color = MaterialTheme.colorScheme.error)
                        if (choices.isEmpty() || page == next) TextButton({ retry++ }) { Text("Try again") }
                    }
                    choices.isEmpty() -> Text("No GIFs found.")
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    KlipyAttribution(modifier = Modifier.weight(1f))
                    if (shown < choices.size || (next > 0 && page != next)) {
                        TextButton(enabled = !busy && !sending, onClick = {
                            if (shown < choices.size) {
                                val firstNew = shown
                                shown += GifBatchSize
                                grid.requestScrollToItem(firstNew)
                            } else {
                                busy = true
                                page = next
                            }
                        }) { Text("Load more GIFs") }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ChatGifCard(gif: ChatGif, preview: Boolean, autoplay: Boolean) {
    val title = gif.title.ifBlank { "GIF from KLIPY" }
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (preview) {
            val aspect = gif.width.coerceAtLeast(1).toFloat() / gif.height.coerceAtLeast(1)
            var playing by remember(gif.url, autoplay) { mutableStateOf(autoplay) }
            BoxWithConstraints {
                val width = minOf(maxWidth, 256.dp, 320.dp * aspect)
                Column(Modifier.width(width).clip(RoundedCornerShape(8.dp))) {
                    val play = if (playing) Modifier else Modifier.clickable(onClickLabel = "Play GIF", role = Role.Button) {
                        playing = true
                    }
                    Box(Modifier.fillMaxWidth().aspectRatio(aspect).then(play), contentAlignment = Alignment.Center) {
                        KlipyImage(if (playing) gif.url else gif.poster.ifBlank { gif.url }, title,
                            Modifier.matchParentSize(), ContentScale.Fit, animate = playing)
                        if (!playing) GifPlayIcon()
                    }
                    Text("Powered by KLIPY", Modifier.fillMaxWidth().background(colors.surfaceContainer)
                        .padding(horizontal = 6.dp, vertical = 3.dp), color = colors.onSurfaceVariant,
                        fontSize = 9.sp, lineHeight = 11.sp)
                }
            }
            if (gif.credit.isNotBlank()) Text(gif.credit, color = colors.onSurfaceVariant,
                style = MaterialTheme.typography.labelSmall)
        } else {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            KlipyAttribution(gif.credit)
        }
    }
}

@Composable
internal fun GifPlayIcon(description: String? = null) {
    Icon(Icons.Outlined.PlayArrow, description,
        Modifier.size(36.dp).clip(CircleShape).background(Color.Black.copy(alpha = .64f)).padding(7.dp),
        tint = Color.White)
}

@Composable
private fun KlipyAttribution(credit: String = "", modifier: Modifier = Modifier) {
    Text(buildAnnotatedString {
        if (credit.isNotBlank()) append("$credit · ")
        withStyle(SpanStyle(fontSize = 10.sp)) { append("Powered by KLIPY") }
    }, modifier, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun KlipyImage(url: String, label: String, modifier: Modifier, scale: ContentScale, animate: Boolean = true) {
    val context = LocalContext.current
    val model = remember(context, url, animate) {
        if (animate) url else ImageRequest.Builder(context).data(url).decoderFactory(BitmapFactoryDecoder.Factory()).build()
    }
    AsyncImage(model, label, SingletonImageLoader.get(context), modifier = modifier, contentScale = scale)
}
