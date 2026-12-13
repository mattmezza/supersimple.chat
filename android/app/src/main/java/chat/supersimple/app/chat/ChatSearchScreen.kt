package chat.supersimple.app.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

@Composable
internal fun ChatSearchScreen(search: ChatSearch, workspace: String, onAction: (ChatAction) -> Unit) {
    var query by rememberSaveable { mutableStateOf(search.query) }
    var lastSubmitted by rememberSaveable { mutableStateOf(search.query) }
    var initialFocus by rememberSaveable { mutableStateOf(query.isEmpty()) }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val action by rememberUpdatedState(onAction)
    val colors = MaterialTheme.colorScheme
    val submit = {
        lastSubmitted = query.trim()
        action(ChatAction.Search(lastSubmitted))
    }

    LaunchedEffect(Unit) {
        if (initialFocus) {
            focus.requestFocus()
            initialFocus = false
        }
    }
    LaunchedEffect(query) {
        if (query.trim() != lastSubmitted) {
            delay(260)
            submit()
        }
    }

    Column(Modifier.fillMaxSize()) {
        ChatToolbar(onBack = { onAction(ChatAction.Back) }, title = {
            Text("Search messages", style = MaterialTheme.typography.titleLarge)
        })
        OutlinedTextField(
            value = query,
            onValueChange = { query = it.take(240) },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).focusRequester(focus),
            singleLine = true,
            label = { Text(if (workspace.isBlank()) "Search workspace" else "Search $workspace") },
            leadingIcon = { Icon(Icons.Outlined.Search, null) },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    ChatIconButton(Icons.Outlined.Close, "Clear search", { query = "" })
                }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = {
                submit()
                keyboard?.hide()
            }),
        )
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf("from:", "in:", "after:", "before:", "has:file", "is:saved", "is:thread").forEach { filter ->
                AssistChip(
                    onClick = {
                        query = listOf(query.trimEnd(), filter).filter { it.isNotEmpty() }.joinToString(" ").take(240)
                        focus.requestFocus()
                        keyboard?.show()
                    },
                    label = { Text(filter) },
                )
            }
        }
        HorizontalDivider()
        val matching = query.trim() == search.query
        val rows = if (matching) search.rows else emptyList()
        when {
            query.isBlank() -> ChatEmpty(
                Icons.Outlined.Search,
                "Search your workspace",
                "Enter a word or phrase, or narrow the search with a filter.",
            )
            (search.loading || !matching) && rows.isEmpty() -> Box(
                Modifier.fillMaxWidth().padding(38.dp),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.5.dp)
            }
            search.error.isNotBlank() && rows.isEmpty() -> ChatEmpty(
                Icons.Outlined.ErrorOutline, "Search couldn’t load", search.error, "Try again", submit,
            )
            rows.isEmpty() -> ChatEmpty(
                Icons.Outlined.Search, "No matching messages", "Try different words or remove a filter.",
            )
            else -> {
                if (search.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(vertical = 8.dp),
                ) {
                    items(rows, key = { it.id }) { row ->
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable {
                                    keyboard?.hide()
                                    if (row.threadId > 0) {
                                        onAction(ChatAction.OpenThread(row.conversationId, row.threadId, row.id))
                                    } else {
                                        onAction(ChatAction.OpenConversation(row.conversationId, row.id))
                                    }
                                }
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(Icons.Outlined.ChatBubbleOutline, null, Modifier.size(20.dp), colors.primary)
                            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(row.author, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    listOf(row.conversation, chatDate(row.created)).filter { it.isNotBlank() }.joinToString(" · "),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    row.body.ifBlank { "Attachment" },
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        }
                        HorizontalDivider(Modifier.padding(start = 48.dp, end = 16.dp), color = colors.outlineVariant)
                    }
                    if (search.more > 0) {
                        item("more") {
                            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                TextButton(
                                    enabled = !search.loading,
                                    onClick = { onAction(ChatAction.Search(query.trim(), search.more)) },
                                ) { Text("More results") }
                            }
                        }
                    }
                    if (search.error.isNotBlank()) {
                        item("error") {
                            Text(
                                search.error,
                                Modifier.padding(16.dp),
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.error,
                            )
                        }
                    }
                }
            }
        }
    }
}
