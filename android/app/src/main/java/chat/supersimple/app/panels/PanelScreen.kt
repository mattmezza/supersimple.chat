package chat.supersimple.app.panels

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import chat.supersimple.app.chat.ChatEmpty
import chat.supersimple.app.chat.ChatConversation
import chat.supersimple.app.chat.ChatKind
import chat.supersimple.app.chat.ChatPanel
import chat.supersimple.app.chat.ChatPerson
import chat.supersimple.app.chat.ChatToolbar
import chat.supersimple.app.chat.ChatWorkspace
import chat.supersimple.app.data.ChatApi
import chat.supersimple.app.data.PushStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject

@Composable
internal fun PanelScreen(
    panel: String,
    workspace: Long,
    workspaceName: String,
    api: ChatApi,
    onBack: () -> Unit,
    onOpenConversation: (Long) -> Unit,
    onOpenMessage: (Long, Long) -> Unit,
    onSignOut: () -> Unit,
    onChangeServer: () -> Unit,
    id: Long = 0,
    onOpenThread: (Long, Long, Long) -> Unit,
    notificationsEnabled: Boolean = false,
    onNotificationsChange: (Boolean) -> Unit = {},
    recentConversationIds: List<Long> = emptyList(),
    onOpenWorkspaceMessage: ((Long, Long, Long, Long) -> Unit)? = null,
    pushStatus: PushStatus = PushStatus.OFF,
    onChooseDistributor: () -> Unit = {},
    workspaces: List<ChatWorkspace> = emptyList(),
    releaseNotes: JSONObject? = null,
    self: ChatPerson? = null,
    conversations: List<ChatConversation> = emptyList(),
    gifAutoplay: Boolean = true,
) {
    var nestedScreens by rememberSaveable(panel, workspace) { mutableStateOf(arrayListOf<String>()) }
    var nestedIds by rememberSaveable(panel, workspace) { mutableStateOf(longArrayOf()) }
    val nested = nestedScreens.lastOrNull().orEmpty()
    val nestedId = nestedIds.lastOrNull() ?: 0
    val destination = nested.ifBlank { panel }
    val localBack = {
        if (nestedScreens.isEmpty()) {
            onBack()
        } else {
            nestedScreens = ArrayList(nestedScreens.dropLast(1))
            nestedIds = nestedIds.copyOf(nestedIds.size - 1)
        }
    }
    val select: (String, Long) -> Unit = { screen, target ->
        nestedScreens = ArrayList(nestedScreens + screen)
        nestedIds += target
    }
    val open: (Long, Long, Long, Long) -> Unit = { work, channel, thread, message ->
        when {
            work != workspace && work > 0 -> onOpenWorkspaceMessage?.invoke(work, channel, thread, message)
            thread > 0 -> onOpenThread(channel, thread, message)
            message > 0 -> onOpenMessage(channel, message)
            else -> onOpenConversation(channel)
        }
    }
    val title = when (destination) {
        "Groups" -> "User groups"
        "GroupMembers" -> "Group members"
        else -> ChatPanel.entries.firstOrNull { it.name == destination }?.label ?: destination
    }
    BackHandler(enabled = nested.isNotBlank(), onBack = localBack)
    val saved = rememberSaveableStateHolder()
    saved.SaveableStateProvider("$destination:${if (nested.isNotBlank()) nestedId else id}") {
        when (destination) {
            ChatPanel.WhatsNew.name -> releaseNotes?.let { WhatsNewScreen(title, it, localBack) }
            "NewMessage", "NewChannel", "People", "Channels", "Groups", "GroupMembers",
            "Recent", "Activity", "Threads", "Saved", "Archived", "Files", "Scheduled" -> {
                Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                    ChatToolbar(onBack = localBack, dark = true, title = {
                        Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    })
                    when (destination) {
                        "NewMessage" -> RecipientPanel(workspace, api, self, onOpenConversation)
                        "NewChannel" -> NewChannelPanel(workspace, api, onOpenConversation)
                        "People" -> DirectoryPanel(workspace, api, false, { select("Profile", it) }) { select("Groups", 0) }
                        "Channels" -> DirectoryPanel(workspace, api, true, onOpenConversation) { select("NewChannel", 0) }
                        "Groups", "GroupMembers" -> GroupDirectoryPanel(
                            workspace, api, if (destination == "GroupMembers") nestedId else 0,
                            onGroup = { select("GroupMembers", it) },
                            onPerson = { select("Profile", it) },
                        )
                        "Recent" -> RecentPanel(workspace, api, recentConversationIds, open)
                        "Activity" -> ActivityPanel(workspace, api, workspaces.takeIf { onOpenWorkspaceMessage != null }.orEmpty(), open)
                        "Threads" -> ThreadsPanel(workspace, api, joinedChannelOptions(conversations), open)
                        "Saved" -> SavedPanel(workspace, api, open)
                        "Archived" -> ArchivedPanel(workspace, api, onOpenConversation)
                        "Files" -> FilesPanel(workspace, api, joinedChannelOptions(conversations), gifAutoplay, open)
                        "Scheduled" -> ScheduledPanel(workspace, api, open)
                    }
                }
            }
            else -> ManagementPanel(
                panel = destination,
                workspace = workspace,
                workspaceName = workspaceName,
                workspaceKey = workspaces.firstOrNull { it.id == workspace }?.urlKey.orEmpty(),
                api = api,
                onBack = localBack,
                onOpenConversation = onOpenConversation,
                onOpenMessage = onOpenMessage,
                onSignOut = onSignOut,
                onChangeServer = onChangeServer,
                id = if (nested.isNotBlank()) nestedId else id,
                onOpenThread = onOpenThread,
                notificationsEnabled = notificationsEnabled,
                onNotificationsChange = onNotificationsChange,
                pushStatus = pushStatus,
                onChooseDistributor = onChooseDistributor,
                onPreference = { select("Preferences/$it", 0) },
                onOpenProfile = { select("Profile", it) },
                onEditProfile = { select("EditProfile", 0) },
            )
        }
    }
}

@Composable
private fun joinedChannelOptions(conversations: List<ChatConversation>): List<Pair<String, String>> = remember(conversations) {
    listOf("" to "All conversations") + conversations.filter { it.joined && !it.archived && it.kind != ChatKind.Direct }
        .sortedBy { it.name.lowercase() }
        .map { it.id.toString() to it.name }
}

@Composable
internal fun PanelChannelFilter(options: List<Pair<String, String>>, selected: String, choose: (String) -> Unit) {
    if (options.size > 1) Box(Modifier.padding(horizontal = 14.dp)) {
        ManageChoice("Channel", selected, options, choose)
    }
}

internal data class PanelPage(val rows: List<JSONObject>, val next: Long = 0, val data: JSONObject = JSONObject())

internal class PanelFeed {
    var rows by mutableStateOf(emptyList<JSONObject>())
    var data by mutableStateOf(JSONObject())
    var loading by mutableStateOf(true)
    var error by mutableStateOf("")
    var next by mutableStateOf(0L)
    var generation by mutableIntStateOf(0)
    var requested by mutableStateOf(0L)

    fun reload() {
        requested = 0
        generation++
    }

    fun more() {
        if (next <= 0 || loading) return
        requested = next
        generation++
    }
}

@Composable
internal fun rememberPanelFeed(vararg keys: Any, debounce: Long = 0, fetch: suspend (Long) -> PanelPage): PanelFeed {
    val feed = remember(*keys) { PanelFeed() }
    val load by rememberUpdatedState(fetch)
    LaunchedEffect(feed, feed.generation) {
        feed.loading = true
        feed.error = ""
        val cursor = feed.requested
        try {
            if (debounce > 0 && cursor == 0L) delay(debounce)
            val page = load(cursor)
            feed.rows = if (cursor == 0L) page.rows else feed.rows + page.rows
            if (cursor == 0L) feed.data = page.data
            feed.next = page.next
        } catch (problem: CancellationException) {
            throw problem
        } catch (problem: Exception) {
            feed.error = problem.localizedMessage ?: "Couldn’t load this page."
        } finally {
            feed.loading = false
        }
    }
    return feed
}

@Composable
internal fun PanelFeedList(
    feed: PanelFeed,
    icon: ImageVector,
    emptyTitle: String,
    emptyDescription: String = "",
    modifier: Modifier = Modifier.fillMaxSize(),
    rows: List<JSONObject> = feed.rows,
    render: @Composable (JSONObject) -> Unit,
) {
    Column(modifier) {
        if (rows.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                when {
                    feed.loading -> CircularProgressIndicator(Modifier.size(29.dp), strokeWidth = 2.5.dp)
                    feed.error.isNotBlank() -> ChatEmpty(Icons.Outlined.ErrorOutline, "Couldn’t load this page", feed.error, "Try again", feed::reload)
                    else -> ChatEmpty(icon, emptyTitle, emptyDescription)
                }
            }
        } else {
            if (feed.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 7.dp)) {
                items(rows) { row ->
                    render(row)
                    HorizontalDivider(Modifier.padding(start = 14.dp, end = 14.dp), color = MaterialTheme.colorScheme.outlineVariant)
                }
                if (feed.error.isNotBlank()) item {
                    Text(feed.error, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                }
                if (feed.next > 0) item {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        TextButton(onClick = feed::more, enabled = !feed.loading) { Text("Load more") }
                    }
                }
            }
        }
    }
}

@Composable
internal fun PanelSearch(value: String, edit: (String) -> Unit, label: String) {
    OutlinedTextField(
        value, edit, modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
        singleLine = true, label = { Text(label) },
        leadingIcon = { androidx.compose.material3.Icon(Icons.Outlined.Search, null) },
    )
}

@Composable
internal fun PanelFilters(options: List<Pair<String, String>>, selected: String, choose: (String) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        options.forEach { (value, label) ->
            FilterChip(selected = value == selected, onClick = { choose(value) }, label = { Text(label) })
        }
    }
}

@Composable
internal fun PanelRow(
    title: String,
    subtitle: String = "",
    body: String = "",
    onClick: (() -> Unit)? = null,
    leading: @Composable () -> Unit,
    trailing: @Composable () -> Unit = {},
    emphasized: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .heightIn(min = 58.dp).padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading()
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = if (emphasized) FontWeight.Bold else FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotBlank()) Text(
                subtitle, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            if (body.isNotBlank()) Text(body, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
        trailing()
    }
}

internal fun panelPath(base: String, vararg query: Pair<String, Any>): String {
    val uri = Uri.parse(base).buildUpon().appendQueryParameter("data", "1")
    query.forEach { (name, value) -> uri.appendQueryParameter(name, value.toString()) }
    return uri.build().toString()
}

internal fun JSONArray?.objects(): List<JSONObject> = this?.let { array ->
    List(array.length()) { array.optJSONObject(it) }.filterNotNull()
}.orEmpty()

internal fun JSONObject.panelText(key: String, fallback: String = ""): String =
    if (isNull(key)) fallback else optString(key).ifBlank { fallback }

internal fun JSONObject.panelFlag(key: String): Boolean = optBoolean(key, false) || optInt(key) != 0

internal fun panelObject(vararg fields: Pair<String, Any>): JSONObject = JSONObject().apply {
    fields.forEach { (key, value) -> put(key, value) }
}

internal fun JSONObject.panelPage(rows: String): PanelPage = PanelPage(optJSONArray(rows).objects(), optLong("next"), this)
