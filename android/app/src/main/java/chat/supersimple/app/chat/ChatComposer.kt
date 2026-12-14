package chat.supersimple.app.chat

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.AccessTime
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.FormatBold
import androidx.compose.material.icons.outlined.FormatItalic
import androidx.compose.material.icons.outlined.FormatListBulleted
import androidx.compose.material.icons.outlined.FormatListNumbered
import androidx.compose.material.icons.outlined.FormatQuote
import androidx.compose.material.icons.outlined.FormatStrikethrough
import androidx.compose.material.icons.outlined.GifBox
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.InsertEmoticon
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.MicNone
import androidx.compose.material.icons.outlined.VideoCall
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import chat.supersimple.app.ChatApplication
import java.io.File
import java.time.ZonedDateTime
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext

internal class ChatDraft {
    var field by mutableStateOf(TextFieldValue())
    var editId by mutableLongStateOf(0L)
    var scheduledId by mutableLongStateOf(0L)
    var scheduledDue by mutableLongStateOf(0L)
    var quoteId by mutableLongStateOf(0L)
    var quoteName by mutableStateOf("")
    var quoteText by mutableStateOf("")
    var files by mutableStateOf(emptyList<String>())
    var focusCount by mutableIntStateOf(0)
    var typingCount by mutableIntStateOf(0)
    var sending by mutableStateOf(false)
    var error by mutableStateOf("")
    var uploadRetries = ChatUploadRetries()
    var scheduleSignature = ""
    var scheduleNonce = ""
    private var backup by mutableStateOf("")
    var storeText: (String) -> Unit = {}

    val persistentText: String get() = if (editId > 0 || scheduledId > 0) backup else this.field.text

    fun quote(message: ChatMessage) {
        cancelEdit()
        quoteId = message.id
        quoteName = message.author.name
        quoteText = MentionPayload.replace(message.body) { "@${it.groupValues[1]}" }
            .replace(Regex("""\s+"""), " ").trim().take(200)
            .ifBlank { message.attachments.firstOrNull()?.name ?: "Attachment" }
        focusCount++
    }

    fun edit(message: ChatMessage) {
        beginEdit(message.body)
        editId = message.id
    }

    fun editScheduled(message: ChatScheduledMessage) {
        beginEdit(message.body)
        scheduledId = message.id
        scheduledDue = message.due
    }

    private fun beginEdit(body: String) {
        if (editId == 0L && scheduledId == 0L) backup = field.text
        editId = 0
        scheduledId = 0
        scheduledDue = 0
        clearQuote()
        field = TextFieldValue(body, TextRange(body.length))
        focusCount++
    }

    fun clearQuote() {
        quoteId = 0
        quoteName = ""
        quoteText = ""
    }

    fun cancelEdit() {
        if (editId == 0L && scheduledId == 0L) return
        field = TextFieldValue(backup, TextRange(backup.length))
        editId = 0
        scheduledId = 0
        scheduledDue = 0
        backup = ""
        error = ""
    }

    fun clear() {
        field = TextFieldValue()
        clearQuote()
        files = emptyList()
        error = ""
        storeText("")
    }

    companion object {
        val Saver = listSaver<ChatDraft, Any>(
            save = {
                listOf(
                    it.field.text, it.field.selection.start, it.field.selection.end, it.editId,
                    it.scheduledId, it.scheduledDue, it.quoteId, it.quoteName, it.quoteText,
                    ArrayList(it.files), it.backup, it.uploadRetries.snapshot(), it.scheduleSignature, it.scheduleNonce,
                )
            },
            restore = { saved ->
                ChatDraft().apply {
                    field = TextFieldValue(saved[0] as String, TextRange(saved[1] as Int, saved[2] as Int))
                    editId = saved[3] as Long
                    scheduledId = saved[4] as Long
                    scheduledDue = saved[5] as Long
                    quoteId = saved[6] as Long
                    quoteName = saved[7] as String
                    quoteText = saved[8] as String
                    files = (saved[9] as? ArrayList<*>)?.filterIsInstance<String>().orEmpty()
                    backup = saved[10] as String
                    val attempts = saved.getOrNull(11) as? ArrayList<*>
                    uploadRetries = ChatUploadRetries(attempts?.filterIsInstance<String>().orEmpty())
                    val schedule = if (attempts == null) 13 else 12
                    scheduleSignature = saved.getOrNull(schedule) as? String ?: ""
                    scheduleNonce = saved.getOrNull(schedule + 1) as? String ?: ""
                }
            },
        )
    }
}

@Composable
internal fun rememberChatDraft(state: ChatUiState, scope: ChatScope): ChatDraft {
    val app = LocalContext.current.applicationContext as ChatApplication
    val api = app.api.value
    val binding = api.sessionBinding
    val draftKey = "${state.workspace?.id}:${state.me?.id}:${scope.conversationId}:${scope.threadId}"
    return key(api.origin, binding, draftKey) {
        val draft = rememberSaveable(saver = ChatDraft.Saver) {
            ChatDraft().apply {
                val restored = app.storage.draft(api.server, binding, draftKey)
                field = TextFieldValue(restored, TextRange(restored.length))
            }
        }
        val write = remember(app, api, binding, draftKey) {
            { text: String -> app.storage.saveDraft(api.server, binding, draftKey, text) }
        }
        DisposableEffect(draft, write) {
            draft.storeText = write
            onDispose { write(draft.persistentText) }
        }
        LaunchedEffect(draft, write) {
            snapshotFlow { draft.persistentText }.collectLatest {
                delay(240)
                write(it)
            }
        }
        draft
    }
}

@Composable
internal fun ChatComposer(
    scope: ChatScope,
    draft: ChatDraft,
    conversation: ChatConversation,
    state: ChatUiState,
    onAction: (ChatAction) -> Unit,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val action by rememberUpdatedState(onAction)
    var formatting by rememberSaveable { mutableStateOf(false) }
    var more by remember { mutableStateOf(false) }
    var emoji by remember { mutableStateOf(false) }
    val workspaceId = state.workspace?.id ?: 0
    var gifPicker by remember(workspaceId, scope) { mutableStateOf(false) }
    var gifPreview by remember(workspaceId, scope) { mutableStateOf<Pair<Int, String>?>(null) }
    var link by remember { mutableStateOf(false) }
    var schedules by remember { mutableStateOf(false) }
    var pickTime by remember { mutableStateOf(false) }
    var recordAudio by remember { mutableStateOf(false) }
    var composerFocused by remember { mutableStateOf(false) }
    var captureFile by rememberSaveable { mutableStateOf("") }
    val editing = draft.editId > 0 || draft.scheduledId > 0
    val textReady = draft.field.text.isNotBlank()
    val attachedFiles = if (editing) emptyList() else draft.files
    val command = !editing && scope.threadId == 0L && SlashCommand.containsMatchIn(draft.field.text.trim())
    val canSend = !draft.sending && (textReady || attachedFiles.isNotEmpty()) &&
        (state.online || !editing && attachedFiles.isEmpty() && !command)
    val formatContext: (TextFieldValue) -> Unit = {
        draft.field = it
        focus.requestFocus()
    }
    LaunchedEffect(workspaceId, scope, state.gifQuery) {
        val query = state.gifQuery
        if (scope.threadId == 0L && query != null) {
            keyboard?.hide()
            gifPicker = false
            gifPreview = ((gifPreview?.first ?: 0) + 1) to query
            onAction(ChatAction.DismissGifCommand)
        }
    }

    fun addFile(uri: Uri) {
        draft.files = (draft.files + uri.toString()).distinct()
        draft.error = ""
    }

    val chooseFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { files ->
        files.forEach { file ->
            runCatching { context.contentResolver.takePersistableUriPermission(file, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            addFile(file)
        }
    }
    val captureVideo = rememberLauncherForActivityResult(ActivityResultContracts.CaptureVideo()) { success ->
        val file = captureFile.takeIf { it.isNotBlank() }?.let(::File)
        captureFile = ""
        if (file != null && success && file.length() > 0) {
            addFile(recordingUri(context, file))
        } else file?.delete()
    }
    val beginVideo = {
        val file = runCatching { recordingFile(context, "Video", "mp4") }.getOrNull()
        if (file == null) {
            draft.error = "Couldn’t prepare a video attachment."
        } else {
            captureFile = file.absolutePath
            runCatching { captureVideo.launch(recordingUri(context, file)) }.onFailure {
                captureFile = ""
                file.delete()
                draft.error = "There’s no camera app available to record video."
            }
        }
    }
    val audioPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) recordAudio = true else draft.error = "Allow microphone access to record a voice message."
    }
    val videoPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) beginVideo() else draft.error = "Allow camera access to record a video message."
    }

    fun beginAudio() {
        keyboard?.hide()
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            recordAudio = true
        } else {
            audioPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    fun complete(after: () -> Unit): (Boolean) -> Unit = { success ->
        draft.sending = false
        if (success) after()
    }

    fun send() {
        if (!canSend) return
        val body = draft.field.text.trim()
        draft.error = ""
        val bodyLimit = if (attachedFiles.isNotEmpty()) 3500 else DraftLimit
        if (body.toByteArray(Charsets.UTF_8).size > bodyLimit) {
            draft.error = if (attachedFiles.isNotEmpty()) "Shorten the caption, then try again." else "Shorten the message, then try again."
            return
        }
        action(ChatAction.Typing(scope, false))
        if (command) gifPreview = null
        when {
            draft.editId > 0 -> {
                draft.sending = true
                action(ChatAction.Edit(scope, draft.editId, body, complete(draft::cancelEdit)))
            }
            draft.scheduledId > 0 -> {
                draft.sending = true
                action(ChatAction.EditScheduled(scope, draft.scheduledId, body, draft.scheduledDue, complete(draft::cancelEdit)))
            }
            attachedFiles.isNotEmpty() -> {
                draft.sending = true
                val files = attachedFiles.map(Uri::parse)
                val nonces = attachedFiles.mapIndexed { index, file ->
                    val caption = if (index == 0) body else ""
                    draft.uploadRetries.nonce(file, submissionSignature("${draft.quoteId}\n$caption"))
                }
                action(ChatAction.Attach(
                    scope, files, body, draft.quoteId,
                    onComplete = complete(draft::clear),
                    nonces = nonces,
                    onUploaded = { index ->
                        val uploaded = attachedFiles[index]
                        draft.files = draft.files.filterNot { it == uploaded }
                        draft.uploadRetries.discard(uploaded)
                        releaseAttachment(context, files[index])
                        if (index == 0) {
                            draft.field = TextFieldValue()
                            draft.storeText("")
                        }
                        if (draft.files.isEmpty()) draft.clearQuote()
                    },
                ))
            }
            else -> {
                draft.sending = true
                action(ChatAction.Send(scope, body, draft.quoteId, complete(draft::clear)))
            }
        }
    }

    fun schedule(due: Long) {
        if (!state.online || !textReady || draft.sending) return
        if (draft.scheduledId > 0) {
            draft.scheduledDue = due
            return
        }
        draft.sending = true
        val body = draft.field.text.trim()
        if (body.toByteArray(Charsets.UTF_8).size > DraftLimit) {
            draft.sending = false
            draft.error = "Shorten the message, then try again."
            return
        }
        val signature = submissionSignature("${draft.quoteId}\n$due\n$body")
        if (signature != draft.scheduleSignature) {
            draft.scheduleSignature = signature
            draft.scheduleNonce = UUID.randomUUID().toString()
        }
        action(ChatAction.Schedule(scope, body, due, draft.quoteId, complete {
            draft.clear()
            draft.scheduleSignature = ""
            draft.scheduleNonce = ""
        }, draft.scheduleNonce))
    }

    LaunchedEffect(draft.focusCount) {
        if (draft.focusCount > 0) {
            focus.requestFocus()
            keyboard?.show()
        }
    }
    LaunchedEffect(scope, draft.typingCount, state.online, editing) {
        if (draft.typingCount == 0 || !state.online || editing) return@LaunchedEffect
        if (draft.field.text.isNotBlank()) {
            delay(220)
            action(ChatAction.Typing(scope, true))
            delay(2400)
        }
        action(ChatAction.Typing(scope, false))
    }
    DisposableEffect(scope) { onDispose { action(ChatAction.Typing(scope, false)) } }

    gifPreview?.let { command ->
        key(command) {
            if (!editing) ChatGifPreview(workspaceId, scope, command.second, {
                if (gifPreview == command) gifPreview = null
            }, onAction)
        }
    }
    val mention = if (composerFocused && !draft.sending) mentionAt(draft.field) else null
    val mentions = if (mention == null) emptyList() else chatMentions(scope, state, mention.value.drop(1))
    if (mentions.isNotEmpty() && mention != null && !draft.sending) {
        Surface(color = colors.surfaceContainerHigh, shape = RoundedCornerShape(12.dp), modifier = Modifier.padding(horizontal = 12.dp)) {
            Column(Modifier.fillMaxWidth().heightIn(max = 168.dp).verticalScroll(rememberScrollState()).padding(vertical = 4.dp)) {
                mentions.forEach { suggestion ->
                    Row(
                        Modifier.fillMaxWidth().clickable {
                            val next = replaceSelection(
                                draft.field.copy(selection = TextRange(mention.range.first, mention.range.last + 1)),
                                "${suggestion.token} ",
                            )
                            if (next.text.length <= DraftLimit) draft.field = next
                            focus.requestFocus()
                        }.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (suggestion.person != null) ChatAvatar(suggestion.person, 29.dp)
                        else Icon(Icons.Outlined.Group, null, Modifier.size(29.dp), colors.onSurfaceVariant)
                        Column {
                            Text(suggestion.label, style = MaterialTheme.typography.bodyMedium)
                            if (suggestion.detail.isNotBlank()) Text(suggestion.detail, style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
    val label = when {
        draft.editId > 0 -> "Edit message"
        draft.scheduledId > 0 -> "Edit scheduled message"
        scope.threadId > 0 -> "Reply in thread"
        conversation.kind == ChatKind.Direct -> "Message ${conversation.name}"
        else -> "Message #${conversation.name}"
    }
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
        color = colors.surfaceContainerLow,
        shape = RoundedCornerShape(14.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, colors.outlineVariant),
    ) {
        Column(Modifier.fillMaxWidth()) {
            if (editing || draft.quoteId > 0) {
                Row(
                    Modifier.fillMaxWidth().background(colors.primaryContainer.copy(alpha = 0.45f))
                        .padding(start = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(if (editing) Icons.Outlined.Edit else Icons.Outlined.FormatQuote, null, Modifier.size(18.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (editing) label else "Quoting ${draft.quoteName}",
                            style = MaterialTheme.typography.labelLarge,
                        )
                        val preview = when {
                            draft.scheduledId > 0 -> chatDateTime(draft.scheduledDue)
                            draft.quoteId > 0 -> draft.quoteText
                            else -> ""
                        }
                        if (preview.isNotBlank()) Text(
                            preview, style = MaterialTheme.typography.bodySmall,
                            maxLines = 2, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (draft.scheduledId > 0) {
                        ChatIconButton(Icons.Outlined.AccessTime, "Change send time", { pickTime = true }, enabled = !draft.sending)
                    }
                    ChatIconButton(Icons.Outlined.Close, if (editing) "Cancel editing" else "Remove quote", {
                        if (editing) draft.cancelEdit() else draft.clearQuote()
                    }, enabled = !draft.sending)
                }
            }
            if (formatting) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 2.dp)) {
                    ChatIconButton(Icons.Outlined.FormatBold, "Bold", { formatContext(wrapSelection(draft.field, "**", "**", "bold")) })
                    ChatIconButton(Icons.Outlined.FormatItalic, "Italic", { formatContext(wrapSelection(draft.field, "*", "*", "italic")) })
                    ChatIconButton(Icons.Outlined.FormatStrikethrough, "Strikethrough", { formatContext(wrapSelection(draft.field, "~~", "~~", "strikethrough")) })
                    ChatIconButton(Icons.Outlined.Link, "Add a link", { link = true })
                    ChatIconButton(Icons.Outlined.FormatListBulleted, "Bulleted list", { formatContext(prefixLines(draft.field) { "- " }) })
                    ChatIconButton(Icons.Outlined.FormatListNumbered, "Numbered list", { formatContext(prefixLines(draft.field) { "${it + 1}. " }) })
                    ChatIconButton(Icons.Outlined.FormatQuote, "Block quote", { formatContext(prefixLines(draft.field) { "> " }) })
                    ChatIconButton(Icons.Outlined.Code, "Inline code", { formatContext(wrapSelection(draft.field, "\u0060", "\u0060", "code")) })
                    TextButton(onClick = { formatContext(wrapSelection(draft.field, "\n\u0060\u0060\u0060\n", "\n\u0060\u0060\u0060\n", "code")) }) {
                        Text("Code block")
                    }
                }
            }
            if (attachedFiles.isNotEmpty()) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    attachedFiles.forEach { value ->
                        val uri = remember(value) { Uri.parse(value) }
                        val name by produceState("Attachment", value) {
                            this.value = withContext(Dispatchers.IO) { attachmentName(context, uri) }
                        }
                        Surface(shape = RoundedCornerShape(8.dp), color = colors.secondaryContainer) {
                            Row(Modifier.padding(start = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Outlined.AttachFile, null, Modifier.size(16.dp))
                                Text(
                                    name, Modifier.padding(start = 5.dp).heightIn(min = 20.dp),
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                ChatIconButton(Icons.Outlined.Close, "Remove $name", {
                                    draft.files = draft.files.filterNot { it == value }
                                    draft.uploadRetries.discard(value)
                                    releaseAttachment(context, uri)
                                }, enabled = !draft.sending)
                            }
                        }
                    }
                }
            }
            if (composerFocused && !editing && !draft.sending && state.online && scope.threadId == 0L) {
                ChatCommandSuggestions(state.workspace?.id ?: 0, scope, state.messageLinkBase, draft.field.text) { command ->
                    val text = "$command "
                    draft.field = TextFieldValue(text, TextRange(text.length))
                    focus.requestFocus()
                }
            }
            OutlinedTextField(
                value = draft.field,
                onValueChange = { next ->
                    if (next.text.length <= DraftLimit) {
                        if (draft.field.text != next.text) draft.typingCount++
                        draft.field = preserveMentions(draft.field, next)
                    }
                },
                modifier = Modifier.fillMaxWidth().focusRequester(focus).onFocusChanged { composerFocused = it.hasFocus },
                enabled = !draft.sending,
                placeholder = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                minLines = 1,
                maxLines = 5,
                textStyle = MaterialTheme.typography.bodyLarge,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                visualTransformation = MentionTransformation(colors.primary),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Color.Transparent,
                    unfocusedBorderColor = Color.Transparent,
                    disabledBorderColor = Color.Transparent,
                ),
            )
            Row(
                Modifier.fillMaxWidth().padding(start = 3.dp, end = 4.dp, bottom = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box {
                    ChatIconButton(Icons.Outlined.Add, "Add attachment", { more = true }, enabled = !editing && !draft.sending)
                    DropdownMenu(more, { more = false }) {
                        DropdownMenuItem(
                            text = { Text("Attach files") },
                            leadingIcon = { Icon(Icons.Outlined.AttachFile, null) },
                            onClick = {
                                more = false
                                runCatching { chooseFiles.launch(arrayOf("*/*")) }
                                    .onFailure { draft.error = "File picker is unavailable." }
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Record voice message") },
                            leadingIcon = { Icon(Icons.Outlined.MicNone, null) },
                            onClick = {
                                more = false
                                beginAudio()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Record video message") },
                            leadingIcon = { Icon(Icons.Outlined.VideoCall, null) },
                            onClick = {
                                more = false
                                if (context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                                    beginVideo()
                                } else videoPermission.launch(Manifest.permission.CAMERA)
                            },
                        )
                    }
                }
                ChatIconButton(Icons.Outlined.FormatBold, "Formatting", { formatting = !formatting }, enabled = !draft.sending)
                ChatIconButton(Icons.Outlined.InsertEmoticon, "Add emoji", { emoji = true }, enabled = !draft.sending)
                if (state.timeline.gifs && !editing) {
                    ChatIconButton(Icons.Outlined.GifBox, "Add a GIF", {
                        keyboard?.hide()
                        gifPreview = null
                        gifPicker = true
                    }, enabled = state.online && !draft.sending)
                }
                Box(Modifier.weight(1f))
                if (!editing && textReady && attachedFiles.isEmpty()) {
                    Box {
                        ChatIconButton(Icons.Outlined.ExpandMore, "Schedule send", { schedules = true }, enabled = state.online && !draft.sending)
                        DropdownMenu(schedules, { schedules = false }) {
                            val preset = nextWorkday()
                            val day = if (preset.toLocalDate() == ZonedDateTime.now().toLocalDate().plusDays(1)) "Tomorrow" else "Monday"
                            DropdownMenuItem(
                                text = { Text("$day at ${chatTime(preset.toEpochSecond())}") },
                                leadingIcon = { Icon(Icons.Outlined.AccessTime, null) },
                                onClick = {
                                    schedules = false
                                    schedule(preset.toEpochSecond())
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Custom time…") },
                                leadingIcon = { Icon(Icons.Outlined.CalendarToday, null) },
                                onClick = {
                                    schedules = false
                                    pickTime = true
                                },
                            )
                        }
                    }
                }
                val voiceAction = !editing && !textReady && attachedFiles.isEmpty()
                val sendIcon = when {
                    editing -> Icons.Outlined.Check
                    voiceAction -> Icons.Outlined.MicNone
                    else -> Icons.AutoMirrored.Outlined.Send
                }
                IconButton(
                    enabled = if (voiceAction) !draft.sending else canSend,
                    onClick = if (voiceAction) ::beginAudio else ::send,
                ) {
                    Box(
                        Modifier.size(38.dp).background(if (canSend) colors.primary else colors.surfaceContainerHigh, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            sendIcon,
                            when {
                                editing -> "Save changes"
                                voiceAction -> "Record voice message"
                                else -> "Send message"
                            },
                            modifier = Modifier.size(19.dp),
                            tint = if (canSend) colors.onPrimary else colors.onSurfaceVariant,
                        )
                    }
                }
            }
            if (draft.sending) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (draft.error.isNotBlank()) Text(
                draft.error, Modifier.padding(start = 12.dp, end = 12.dp, bottom = 8.dp),
                color = colors.error, style = MaterialTheme.typography.bodySmall,
            )
            if (!state.online && attachedFiles.isNotEmpty()) Text(
                "Reconnect to send attachments.",
                Modifier.padding(start = 12.dp, end = 12.dp, bottom = 8.dp),
                color = colors.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
            if (!state.online && command) Text(
                "Reconnect to run this command.",
                Modifier.padding(start = 12.dp, end = 12.dp, bottom = 8.dp),
                color = colors.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
    if (gifPicker) {
        ChatGifPicker(workspaceId, scope, "", { gifPicker = false }, onAction)
    }
    if (emoji) {
        ChatEmojiPicker("Choose emoji", { emoji = false }) {
            emoji = false
            formatContext(replaceSelection(draft.field, it))
        }
    }
    if (link) ChatLinkDialog(draft.field, { link = false }) { value ->
        link = false
        formatContext(value)
    }
    if (pickTime) {
        ChatSchedulePicker(
            initial = draft.scheduledDue.takeIf { it > 0 } ?: nextWorkday().toEpochSecond(),
            editing = draft.scheduledId > 0,
            dismiss = { pickTime = false },
            picked = {
                pickTime = false
                schedule(it)
            },
        )
    }
    if (recordAudio) {
        ChatVoiceRecorder(state.uploadLimit, dismiss = { recordAudio = false }) { file ->
            recordAudio = false
            runCatching { addFile(recordingUri(context, file)) }.onFailure {
                file.delete()
                draft.error = "Couldn’t attach the recording."
            }
        }
    }
}

@Composable
private fun ChatLinkDialog(value: TextFieldValue, dismiss: () -> Unit, save: (TextFieldValue) -> Unit) {
    var url by remember { mutableStateOf("") }
    var label by remember { mutableStateOf(value.text.substring(value.selection.min, value.selection.max)) }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("Add a link") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(label, { label = it }, singleLine = true, label = { Text("Text to display") })
                OutlinedTextField(url, { url = it }, singleLine = true, label = { Text("Web address") })
            }
        },
        confirmButton = {
            TextButton(
                enabled = webLink(url.trim()),
                onClick = {
                    val display = label.trim().ifEmpty { url.trim() }.replace("]", "\\]")
                    val address = url.trim().replace(" ", "%20").replace(")", "%29")
                    save(replaceSelection(value, "[$display]($address)"))
                },
            ) { Text("Add link") }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } },
    )
}

private fun attachmentName(context: Context, uri: Uri): String = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0) else null
    }
}.getOrNull()?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment.orEmpty().substringAfterLast('/').ifBlank { "Attachment" }

internal fun recordingFile(context: Context, prefix: String, extension: String): File =
    File(context.cacheDir, "chat-recordings").apply { mkdirs() }
        .resolve("$prefix-${UUID.randomUUID().toString().take(8)}.$extension")

internal fun recordingUri(context: Context, file: File): Uri =
    FileProvider.getUriForFile(context, "${context.packageName}.files", file)

private fun releaseAttachment(context: Context, uri: Uri) {
    if (uri.authority == "${context.packageName}.files") {
        val name = uri.lastPathSegment.orEmpty()
        if (name.isNotEmpty() && '/' !in name) File(context.cacheDir, "chat-recordings").resolve(name).delete()
    } else {
        runCatching { context.contentResolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }
}

private const val DraftLimit = 32000
private val SlashCommand = Regex("""^/[a-z0-9][a-z0-9_-]{0,79}(?:\s|$)""")

private fun submissionSignature(value: String): String = java.security.MessageDigest.getInstance("SHA-256")
    .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
