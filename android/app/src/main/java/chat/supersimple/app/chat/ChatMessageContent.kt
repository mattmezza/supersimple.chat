package chat.supersimple.app.chat

import android.graphics.Typeface
import android.icu.text.BreakIterator
import android.icu.text.UnicodeSet
import android.net.Uri
import android.text.Spanned
import android.text.style.BulletSpan
import android.text.style.QuoteSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.text.style.URLSpan
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.text.HtmlCompat
import coil3.compose.AsyncImage
import java.util.Locale

@Composable
internal fun ChatMessageBody(message: ChatMessage, size: String, openProfile: (Long) -> Unit) {
    val color = MaterialTheme.colorScheme.primary
    val background = MaterialTheme.colorScheme.surfaceContainerHigh
    val standard = MaterialTheme.typography.bodyLarge
    val emoji = remember(message.body, message.attachments.isEmpty()) {
        message.body.trim().takeIf { message.attachments.isEmpty() && isEmojiOnly(it) }
    }
    if (emoji != null) {
        Text(emoji, style = standard.copy(fontSize = 42.sp, lineHeight = 52.sp))
        return
    }
    val style = when (size) {
        "small" -> standard.copy(fontSize = 14.sp, lineHeight = 20.sp)
        "large" -> standard.copy(fontSize = 18.sp, lineHeight = 26.sp)
        "extra-large" -> standard.copy(fontSize = 20.sp, lineHeight = 28.sp)
        else -> standard
    }
    val uriHandler = LocalUriHandler.current
    val profile = rememberUpdatedState(openProfile)
    if (message.bodyHtml.isBlank()) {
        if (message.body.isNotBlank()) {
            Text(
                MentionPayload.replace(message.body) { "@${it.groupValues[1]}" },
                style = style,
            )
        }
        return
    }
    val content = remember(message.bodyHtml, color, background, uriHandler) {
        val mentions = HtmlMention.replace(message.bodyHtml) { "<a href=\"chat-user:${it.groupValues[1]}\">${it.groupValues[2]}</a>" }
        val html = numberListItems(mentions)
        val readableHtml = HtmlCodeBlock.replace(html) { match ->
            val preservesWhitespace = match.groupValues[1].replace(" ", "&nbsp;")
                .replace("\t", "&nbsp;&nbsp;&nbsp;&nbsp;").replace("\n", "<br>")
            "<br><tt>$preservesWhitespace</tt><br>"
        }.replace("<code>", "<tt>").replace("</code>", "</tt>")
        val htmlText = HtmlCompat.fromHtml(readableHtml, HtmlCompat.FROM_HTML_MODE_COMPACT)
        val trimmed = htmlText.toString().trimEnd()
        val bullets = htmlText.getSpans(0, htmlText.length, BulletSpan::class.java)
            .mapTo(mutableSetOf()) { htmlText.getSpanStart(it) }
        val quoteStarts = htmlText.getSpans(0, htmlText.length, QuoteSpan::class.java)
            .mapTo(mutableSetOf()) { htmlText.getSpanStart(it) }

        buildAnnotatedString {
            val indices = IntArray(trimmed.length + 1)
            trimmed.forEachIndexed { index, char ->
                if (index in quoteStarts) append("│ ")
                if (index in bullets) append("• ")
                indices[index] = length
                append(char)
            }
            indices[trimmed.length] = length
            htmlText.getSpans(0, trimmed.length, Any::class.java).forEach { span ->
                val start = indices[htmlText.getSpanStart(span).coerceIn(0, trimmed.length)]
                val end = indices[htmlText.getSpanEnd(span).coerceIn(0, trimmed.length)]
                if (start >= end) return@forEach
                when (span) {
                    is StyleSpan -> addStyle(
                        SpanStyle(
                            fontWeight = if (span.style and Typeface.BOLD != 0) FontWeight.Bold else null,
                            fontStyle = if (span.style and Typeface.ITALIC != 0) FontStyle.Italic else null,
                        ),
                        start,
                        end,
                    )
                    is StrikethroughSpan -> addStyle(SpanStyle(textDecoration = TextDecoration.LineThrough), start, end)
                    is TypefaceSpan -> addStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = background), start, end)
                    is URLSpan -> {
                        val url = span.url
                        val userId = url.takeIf { it.startsWith("chat-user:") }?.substringAfter(':')?.toLongOrNull()
                        when {
                            userId != null -> addLink(
                                LinkAnnotation.Clickable(
                                    tag = url,
                                    styles = TextLinkStyles(style = SpanStyle(color = color, background = background)),
                                    linkInteractionListener = { profile.value(userId) },
                                ),
                                start,
                                end,
                            )
                            webLink(url) -> addLink(
                                LinkAnnotation.Url(
                                    url = url,
                                    styles = TextLinkStyles(style = SpanStyle(color = color, textDecoration = TextDecoration.Underline)),
                                    linkInteractionListener = { runCatching { uriHandler.openUri(url) } },
                                ),
                                start,
                                end,
                            )
                        }
                    }
                    is QuoteSpan -> addStyle(SpanStyle(fontStyle = FontStyle.Italic), start, end)
                }
            }
        }
    }
    if (content.isNotEmpty()) Text(content, style = style)
}

internal fun webLink(value: String): Boolean {
    val uri = Uri.parse(value)
    return (uri.scheme.equals("https", ignoreCase = true) || uri.scheme.equals("http", ignoreCase = true)) &&
        !uri.host.isNullOrBlank()
}

internal val MentionPayload = Regex("""@\[(.*?)]\((?:user|group):\d+\)""")
private val EmojiCharacters by lazy { UnicodeSet("[:Emoji:]").freeze() }
private val EmojiComponents by lazy { UnicodeSet("[[:Emoji:]\\u200D\\uFE0F\\u20E3\\U000E0020-\\U000E007F]").freeze() }

internal fun isEmojiOnly(text: String): Boolean {
    if (text.isBlank()) return false
    val boundaries = BreakIterator.getCharacterInstance(Locale.ROOT).apply { setText(text) }
    var start = boundaries.first()
    var end = boundaries.next()
    while (end != BreakIterator.DONE) {
        val cluster = text.substring(start, end)
        if (!cluster.isBlank() && !isEmojiCluster(cluster)) return false
        start = end
        end = boundaries.next()
    }
    return true
}

private fun isEmojiCluster(cluster: String): Boolean {
    if (cluster[0] in "#*0123456789" && !cluster.endsWith('\u20E3')) return false
    return EmojiCharacters.contains(cluster.codePointAt(0)) && EmojiComponents.containsAll(cluster)
}

private val HtmlMention = Regex("""<button[^>]*\bdata-user="(\d+)"[^>]*>(.*?)</button>""", RegexOption.DOT_MATCHES_ALL)
private val HtmlCodeBlock = Regex("""<pre>\s*<code(?:\s[^>]*)?>(.*?)</code>\s*</pre>""", RegexOption.DOT_MATCHES_ALL)
private val HtmlListTag = Regex("""<(/?)(ol|ul|li)(?: start="(\d+)")?>""")

private fun numberListItems(html: String): String {
    val lists = mutableListOf<Int?>()
    val items = mutableListOf<Boolean>()
    return HtmlListTag.replace(html) { tag ->
        val closing = tag.groupValues[1] == "/"
        when (tag.groupValues[2]) {
            "ol", "ul" -> {
                val ordered = tag.groupValues[2] == "ol"
                if (closing) lists.removeLastOrNull()
                else lists.add(if (ordered) tag.groupValues[3].toIntOrNull() ?: 1 else null)
                if (ordered) "" else tag.value
            }
            else -> {
                if (closing) {
                    if (items.removeLastOrNull() == true) "</p>" else tag.value
                } else {
                    val number = lists.lastOrNull()
                    items.add(number != null)
                    if (number == null) tag.value else {
                        lists[lists.lastIndex] = if (number == Int.MAX_VALUE) number else number + 1
                        "<p>$number. "
                    }
                }
            }
        }
    }
}

@Composable
internal fun ChatLinkCard(link: ChatLinkPreview) {
    if (!webLink(link.url)) return
    val colors = MaterialTheme.colorScheme
    val uriHandler = LocalUriHandler.current
    Row(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
            .background(colors.surfaceContainerLow)
            .clickable { runCatching { uriHandler.openUri(link.url) } }
            .padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        if (link.iconUrl.isNotBlank()) {
            AsyncImage(link.iconUrl, null, imageLoader = chatImageLoader(), modifier = Modifier.size(22.dp))
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (link.host.isNotBlank()) {
                Text(link.host, color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
            }
            Text(
                link.title.ifBlank { link.url },
                color = colors.primary,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (link.description.isNotBlank()) {
                Text(link.description, style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
internal fun ChatAttachmentCard(
    attachment: ChatAttachment,
    showImagePreview: Boolean,
    gifAutoplay: Boolean,
    onPreview: () -> Unit,
    onDownload: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(10.dp)
    val image = attachment.mimeType.startsWith("image/")
    val video = attachment.mimeType.startsWith("video/")
    Column(
        modifier = Modifier.fillMaxWidth().clip(shape).background(colors.surfaceContainerLow),
    ) {
        if (image && showImagePreview) {
            AsyncImage(
                model = cacheableChatImage(attachment.thumbnailUrl.ifBlank { attachment.url },
                    firstFrame = !gifAutoplay && attachment.mimeType == "image/gif"),
                contentDescription = "Preview ${attachment.name}",
                imageLoader = chatImageLoader(),
                modifier = Modifier.fillMaxWidth().heightIn(min = 84.dp, max = 230.dp)
                    .background(colors.surfaceContainer).clickable(onClick = onPreview),
                contentScale = ContentScale.Fit,
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Row(
                Modifier.weight(1f).clickable(onClick = onPreview).padding(11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                val icon = if (video) Icons.Outlined.Movie else Icons.Outlined.InsertDriveFile
                Icon(icon, null, Modifier.size(22.dp), colors.primary)
                Column {
                    Text(attachment.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (attachment.sizeBytes > 0) {
                        Text(
                            android.text.format.Formatter.formatShortFileSize(androidx.compose.ui.platform.LocalContext.current, attachment.sizeBytes),
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
            }
            ChatIconButton(Icons.Outlined.Download, "Download ${attachment.name}", onDownload)
        }
    }
}

@Composable
internal fun ChatImagePreview(attachment: ChatAttachment, gifAutoplay: Boolean, dismiss: () -> Unit, download: () -> Unit) {
    var scale by remember(attachment.url) { mutableFloatStateOf(1f) }
    var offset by remember(attachment.url) { mutableStateOf(Offset.Zero) }
    var playing by remember(attachment.url, gifAutoplay) { mutableStateOf(gifAutoplay || attachment.mimeType != "image/gif") }
    val transform = rememberTransformableState { zoom, pan, _ ->
        scale = (scale * zoom).coerceIn(1f, 5f)
        offset = if (scale > 1f) (offset + pan).let {
            Offset(it.x.coerceIn(-1200f, 1200f), it.y.coerceIn(-1200f, 1200f))
        } else Offset.Zero
    }
    Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = ChatNavy, contentColor = Color.White) {
            Column {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    ChatIconButton(Icons.Outlined.Close, "Close preview", dismiss)
                    Text(
                        attachment.name,
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    ChatIconButton(Icons.Outlined.Download, "Download ${attachment.name}", download)
                }
                Box(Modifier.fillMaxWidth().weight(1f).transformable(transform)) {
                    AsyncImage(
                        model = cacheableChatImage(attachment.url, firstFrame = !playing),
                        contentDescription = attachment.name,
                        imageLoader = chatImageLoader(),
                        modifier = Modifier.fillMaxSize().graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                            translationX = offset.x
                            translationY = offset.y
                        },
                        contentScale = ContentScale.Fit,
                    )
                    if (!playing) IconButton({ playing = true }, Modifier.align(Alignment.Center)) {
                        GifPlayIcon("Play GIF")
                    }
                }
            }
        }
    }
}
