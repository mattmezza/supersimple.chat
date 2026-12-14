package chat.supersimple.app.panels

import android.app.Activity
import android.content.Intent
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccessTime
import androidx.compose.material.icons.outlined.Attachment
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import chat.supersimple.app.chat.ChatAttachment
import chat.supersimple.app.chat.ChatIconButton
import chat.supersimple.app.chat.ChatImagePreview
import chat.supersimple.app.chat.ChatPlayablePreview
import chat.supersimple.app.chat.ChatSchedulePicker
import chat.supersimple.app.chat.MentionPayload
import chat.supersimple.app.chat.MentionTransformation
import chat.supersimple.app.data.ChatApi
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject

private data class PanelFile(val attachment: ChatAttachment, val path: String)

@Composable
internal fun FilesPanel(workspace: Long, api: ChatApi, channels: List<Pair<String, String>>, gifAutoplay: Boolean, open: PanelOpen) {
    val context = LocalContext.current
    val coroutine = rememberCoroutineScope()
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf("") }
    var chosenChannel by rememberSaveable { mutableStateOf("") }
    val channel = chosenChannel.takeIf { chosen -> channels.any { it.first == chosen } }.orEmpty()
    var preview by remember { mutableStateOf<PanelFile?>(null) }
    var destination by remember { mutableStateOf<PanelFile?>(null) }
    var notice by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val feed = rememberPanelFeed(workspace, query, filter, channel, debounce = 180) { cursor ->
        val rows = api.array(panelPath("/w/$workspace/files", "q" to query.trim(), "filter" to filter,
            "channel" to channel, "before" to cursor)).objects()
        PanelPage(rows.take(40), if (rows.size > 40) rows[39].optLong("id") else 0)
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val file = destination
        destination = null
        val uri = result.data?.data
        if (result.resultCode == Activity.RESULT_OK && file != null && uri != null) {
            busy = true
            coroutine.launch {
                try {
                    api.copyFile(file.path, context.contentResolver, uri)
                    notice = "Saved ${file.attachment.name}."
                } catch (problem: CancellationException) {
                    throw problem
                } catch (problem: Exception) {
                    notice = problem.localizedMessage ?: "Couldn’t save the file."
                } finally {
                    busy = false
                }
            }
        }
    }
    fun download(file: PanelFile) {
        if (busy) return
        destination = file
        notice = ""
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType(file.attachment.mimeType).putExtra(Intent.EXTRA_TITLE, file.attachment.name)
        runCatching { save.launch(intent) }.onFailure {
            destination = null
            notice = "Couldn’t open the file picker."
        }
    }
    fun show(file: PanelFile) {
        if (file.attachment.mimeType.substringBefore('/') in listOf("image", "audio", "video")) {
            preview = file
            return
        }
        if (busy) return
        busy = true
        notice = ""
        coroutine.launch {
            try {
                val uri = api.cacheFile(context, file.path, file.attachment.name)
                val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, file.attachment.mimeType)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                try {
                    context.startActivity(intent)
                } catch (_: android.content.ActivityNotFoundException) {
                    val send = Intent(Intent.ACTION_SEND).setType(file.attachment.mimeType)
                        .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    context.startActivity(Intent.createChooser(send, "Open file"))
                }
            } catch (problem: CancellationException) {
                throw problem
            } catch (problem: Exception) {
                notice = problem.localizedMessage ?: "Couldn’t open the file."
            } finally {
                busy = false
            }
        }
    }
    Column(Modifier.fillMaxSize()) {
        PanelSearch(query, { query = it.take(80) }, "Search file names")
        PanelFilters(listOf("" to "Shared with me", "mine" to "Shared by me", "all" to "All files"), filter) { filter = it }
        PanelChannelFilter(channels, channel) { chosenChannel = it }
        if (notice.isNotBlank()) Text(
            notice,
            Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
            style = MaterialTheme.typography.bodyMedium,
        )
        PanelFeedList(feed, Icons.Outlined.Attachment, "No matching files") { row ->
            val fileId = row.panelText("public_id")
            val path = "/files/${android.net.Uri.encode(fileId)}"
            val attachment = ChatAttachment(
                id = row.optLong("id"), name = row.panelText("name", "Attachment"),
                mimeType = row.panelText("mime", "application/octet-stream"),
                url = api.url(path), sizeBytes = row.optLong("size"),
            )
            val file = PanelFile(attachment, path)
            val room = if (row.panelText("kind") == "dm") "Direct message" else "#${row.panelText("slug")}"
            val description = listOf(
                row.panelText("author"), room, panelDate(row.optLong("created")),
                Formatter.formatShortFileSize(context, attachment.sizeBytes),
            ).filter { it.isNotBlank() }.joinToString(" · ")
            PanelRow(
                attachment.name, description, onClick = { show(file) },
                leading = { PanelGlyph(Icons.Outlined.Attachment) },
                trailing = {
                    ChatIconButton(Icons.Outlined.ChatBubbleOutline, "View message", {
                        open(workspace, row.optLong("channel"), row.optLong("thread_id"), row.optLong("message"))
                    })
                    ChatIconButton(Icons.Outlined.Download, "Download ${attachment.name}", { download(file) }, enabled = !busy)
                },
            )
        }
    }
    preview?.let { file ->
        if (file.attachment.mimeType.startsWith("image/")) {
            ChatImagePreview(file.attachment, gifAutoplay, { preview = null }) { download(file) }
        } else {
            ChatPlayablePreview(file.attachment, { preview = null }) { download(file) }
        }
    }
}

@Composable
internal fun ScheduledPanel(workspace: Long, api: ChatApi, open: PanelOpen) {
    val feed = rememberPanelFeed(workspace) { _ ->
        PanelPage(api.array(panelPath("/w/$workspace/scheduled")).objects())
    }
    val coroutine = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var edit by remember { mutableStateOf<JSONObject?>(null) }
    var cancel by remember { mutableStateOf<JSONObject?>(null) }
    var error by remember { mutableStateOf("") }
    fun submit(result: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = ""
        coroutine.launch {
            try {
                result()
            } catch (problem: CancellationException) {
                throw problem
            } catch (problem: Exception) {
                error = problem.localizedMessage ?: "Couldn’t update the scheduled message."
            } finally {
                busy = false
            }
        }
    }
    Column(Modifier.fillMaxSize()) {
        if (error.isNotBlank()) PanelError(error)
        PanelFeedList(feed, Icons.Outlined.AccessTime, "No scheduled messages", "Schedule a message from the compose bar to send it later.") { row ->
            var menu by remember(row.optLong("id")) { mutableStateOf(false) }
            val channel = row.optLong("channel_id")
            val thread = row.optLong("thread_id")
            val id = row.optLong("id")
            val failed = row.panelText("state") == "failed"
            val detail = listOf(
                if (thread > 0) "Thread reply" else "",
                if (failed) "Failed to send" else panelDate(row.optLong("due")),
            ).filter { it.isNotBlank() }.joinToString(" · ")
            val preview = MentionPayload.replace(row.panelText(if (row.panelFlag("preview_cut")) "snippet" else "body")) {
                "@${it.groupValues[1]}"
            }
            PanelRow(
                row.panelText("channel", "Scheduled message"), detail, preview,
                onClick = { open(workspace, channel, thread, 0) },
                leading = { PanelGlyph(Icons.Outlined.AccessTime) },
                trailing = {
                    androidx.compose.foundation.layout.Box {
                        ChatIconButton(Icons.Outlined.MoreHoriz, "Scheduled message options", { menu = true }, enabled = !busy)
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem(text = { Text("Edit scheduled message") }, onClick = {
                                menu = false
                                submit { edit = api.get(panelPath("/w/$workspace/scheduled/$id")) }
                            })
                            DropdownMenuItem(text = { Text("Cancel scheduled message") }, onClick = {
                                menu = false
                                cancel = row
                            })
                        }
                    }
                },
            )
        }
    }
    edit?.let { row ->
        ScheduledEditDialog(row, busy, error, { edit = null }) { body, due ->
            submit {
                api.post(
                    "/w/$workspace/c/${row.optLong("channel_id")}/scheduled",
                    panelObject(
                        "id" to row.optLong("id"), "body" to body, "due" to due,
                        "thread" to row.optLong("thread_id"), "generation" to row.optLong("generation"),
                    ),
                )
                edit = null
                feed.reload()
            }
        }
    }
    cancel?.let { row ->
        AlertDialog(
            onDismissRequest = { if (!busy) cancel = null },
            title = { Text("Cancel scheduled message?") },
            text = { Text(error.ifBlank { "This message will be removed from your schedule." }) },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    submit {
                        api.post(
                            "/w/$workspace/scheduled",
                            panelObject("id" to row.optLong("id"), "generation" to row.optLong("generation")),
                        )
                        cancel = null
                        feed.reload()
                    }
                }) { Text("Cancel message", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = { cancel = null }) { Text("Keep scheduled") } },
        )
    }
}

@Composable
private fun ScheduledEditDialog(
    row: JSONObject,
    busy: Boolean,
    error: String,
    dismiss: () -> Unit,
    save: (String, Long) -> Unit,
) {
    var body by rememberSaveable(row.optLong("id")) { mutableStateOf(row.panelText("body")) }
    var due by rememberSaveable(row.optLong("id")) { mutableStateOf(row.optLong("due")) }
    var date by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { if (!busy) dismiss() },
        title = { Text("Edit scheduled message") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    body, { body = it.take(32000) }, Modifier.fillMaxWidth(),
                    enabled = !busy, label = { Text("Message") }, minLines = 3, maxLines = 6,
                    visualTransformation = MentionTransformation(MaterialTheme.colorScheme.primary),
                )
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(panelDate(due), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = { date = true }, enabled = !busy) { Text("Change time") }
                }
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy && body.isNotBlank() && due > Instant.now().epochSecond,
                onClick = { save(body.trim(), due) },
            ) { Text("Save changes") }
        },
        dismissButton = { TextButton(onClick = dismiss, enabled = !busy) { Text("Cancel") } },
    )
    if (date) {
        ChatSchedulePicker(
            initial = maxOf(due, Instant.now().epochSecond + 1800),
            editing = true,
            dismiss = { date = false },
            picked = {
                due = it
                date = false
            },
        )
    }
}
