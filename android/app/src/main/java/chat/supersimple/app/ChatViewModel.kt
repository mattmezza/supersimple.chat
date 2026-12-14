package chat.supersimple.app

import android.app.Application
import android.content.ActivityNotFoundException
import android.net.Uri
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import chat.supersimple.app.call.CallController
import chat.supersimple.app.call.CallRequest
import chat.supersimple.app.chat.*
import chat.supersimple.app.data.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.UUID

internal data class PanelRoute(val panel: ChatPanel, val id: Long = 0)

internal data class AppState(
    val server: String,
    val signedIn: Boolean = false,
    val ready: Boolean = false,
    val busy: Boolean = false,
    val choosingServer: Boolean = false,
    val signIn: SignInPage = SignInPage(),
    val authPath: String = "/login",
    val authMessage: String = "",
    val authError: String = "",
    val webSignInUrl: String? = null,
    val suggestedServer: String = "",
    val chat: ChatUiState = ChatUiState(),
    val panel: PanelRoute? = null,
    val incomingCalls: JSONArray? = null,
    val theme: String = "",
    val accent: String = "",
    val notifications: Boolean = true,
    val callSound: String = "orbit",
    val recentConversations: List<Long> = emptyList(),
    val servers: List<String> = listOf(DefaultServer),
    val share: IncomingShare? = null,
    val sharing: Boolean = false,
)

internal class ChatViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as ChatApplication
    private val storage = app.storage
    val api = app.api.asStateFlow()
    private val currentApi get() = app.api.value
    private val screen = MutableStateFlow(initialState(currentApi.origin))
    val state = screen.asStateFlow()
    val calls = CallController(application, viewModelScope)
    var pendingDownload: Pair<ChatApi, ChatAttachment>? = null
    private val chat get() = screen.value.chat
    private val workspace get() = chat.workspace?.id ?: 0L
    private val scope get() = when (val destination = chat.destination) {
        is ChatDestination.Conversation -> ChatScope(destination.id)
        is ChatDestination.Thread -> ChatScope(destination.id, destination.threadId)
        else -> ChatScope(0)
    }

    private var root = JSONObject()
    private var metadata = JSONObject()
    private var navigation: Job? = null
    private var work: Job? = null
    private var search: Job? = null
    private var live: Job? = null
    private var poll: Job? = null
    private var sending: Job? = null
    private var activeLive: LiveUpdates? = null
    private var foreground = false
    private var lastPresenceRefresh: Pair<Long, Long>? = null
    private var latestRevision = -1L
    private var timelineProfileVersion = -1L
    private var lastCursor = ""
    private var needsCatchup = false
    private var scheduledVersion = ""
    private var link: Uri? = null
    private var pendingCall: Uri? = null
    private var pendingSsoCallback: Uri? = null
    private var exchangingSso = false
    private var previousDestination: ChatDestination = ChatDestination.Home
    private val timelines = mutableMapOf<ChatScope, ChatTimeline>()
    private val revision = mutableMapOf<ChatScope, Long>()
    private val pending = linkedMapOf<String, PendingMessage>()
    private var selectedGeneration = 0L
    private val writes = Mutex()
    private val actions = mutableSetOf<Job>()

    init { restore() }

    fun acceptLink(uri: Uri?) {
        val target = uri?.toString()?.toHttpUrlOrNull() ?: return
        if (target.username.isNotEmpty() || target.password.isNotEmpty()) return
        if (!target.sameOrigin(currentApi.server)) {
            val candidate = target.newBuilder().encodedPath("/").query(null).fragment(null).build()
            screen.update {
                it.copy(choosingServer = true, suggestedServer = candidate.toString().removeSuffix("/"),
                    authError = "This link belongs to another server.")
            }
            link = uri
            return
        }
        link = uri
        if (screen.value.signedIn && screen.value.ready) consumeLink()
        if (!screen.value.signedIn && target.encodedPath == "/login") openAuth(target.encodedPath + "?" + target.encodedQuery.orEmpty())
    }

    fun chooseServer(show: Boolean) {
        screen.update { it.copy(choosingServer = show, authError = "", suggestedServer = "") }
    }

    fun authError(message: String) { screen.update { it.copy(authError = message) } }

    fun changeServer(input: String) {
        val server = try { serverUrl(input) } catch (error: IllegalArgumentException) {
            screen.update { it.copy(authError = error.message.orEmpty()) }
            return
        }
        if (currentApi.server == server) {
            chooseServer(false)
            return
        }
        val share = screen.value.share
        val previous = currentApi
        stop()
        ActivityNotifications.schedule(app, false)
        screen.value = initialState(previous.origin).copy(share = share, busy = true)
        navigation = viewModelScope.launch {
            UnifiedPushNotifications.unregister(app, previous)
            storage.server = server.toString()
            storage.rememberServer(server.toString().removeSuffix("/"))
            app.api.value = ChatApi(server, storage)
            screen.value = initialState(currentApi.origin).copy(share = share)
            restore()
        }
    }

    fun openAuth(path: String = "/login") {
        navigation?.cancel()
        val api = currentApi
        navigation = viewModelScope.launch {
            screen.update { it.copy(authPath = path, authError = "", authMessage = "", webSignInUrl = null, busy = true) }
            try {
                val page = SignInPage.from(api.html(path))
                if (api === currentApi) screen.update { it.copy(signIn = page, ready = true) }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (api === currentApi) screen.update { it.copy(authError = error.readable(), ready = true) }
            } finally {
                if (api === currentApi) {
                    screen.update { it.copy(busy = false) }
                    val callback = pendingSsoCallback
                    pendingSsoCallback = null
                    if (callback != null) completeSso(callback)
                }
            }
        }
    }

    fun useInvite(input: String) {
        val code = input.trim()
        val url = code.toHttpUrlOrNull()
        val path = when {
            code.matches(Regex("[a-f0-9]{64}")) -> "/login?invite=$code"
            url != null && url.sameOrigin(currentApi.server) && url.encodedPath == "/login" &&
                listOf("invite", "join", "verify", "reset").any { url.queryParameter(it) != null } ->
                url.encodedPath + "?" + url.encodedQuery
            else -> null
        }
        if (path == null) screen.update { it.copy(authError = "Enter a signup link or invitation code for this server.") }
        else openAuth(path)
    }

    fun authenticate(intent: String, form: JSONObject) {
        if (screen.value.busy) return
        val api = currentApi
        storage.savePendingSignIn(api.server, null)
        navigation?.cancel()
        navigation = viewModelScope.launch {
            screen.update { it.copy(busy = true, authError = "", authMessage = "") }
            try {
                val joined = api.authenticate(intent, form)
                if (api !== currentApi) return@launch
                when (intent) {
                    "request-reset" -> screen.update { it.copy(authMessage = "If an account with that email can reset its password, a link will arrive shortly.") }
                    "request-join" -> screen.update { it.copy(authMessage = "If that email address can join, a confirmation link will arrive shortly.") }
                    "reset" -> openAuth("/login?updated=1")
                    else -> {
                        if (joined != null && link == null) link = Uri.parse(api.url(joined))
                        enter(api)
                    }
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (api === currentApi) screen.update { it.copy(ready = true, authError = error.readable()) }
            } finally {
                if (api === currentApi) screen.update { it.copy(busy = false) }
            }
        }
    }

    fun beginSso(api: ChatApi, path: String, openBrowser: (String) -> Unit) {
        if (screen.value.busy || api !== currentApi) return
        navigation?.cancel()
        navigation = viewModelScope.launch {
            screen.update { it.copy(busy = true, authError = "", authMessage = "", webSignInUrl = null) }
            try {
                storage.savePendingSignIn(api.server, null)
                val signIn = api.beginNativeSso(path, screen.value.authPath)
                if (api !== currentApi) return@launch
                if (signIn == null) {
                    val loginPage = screen.value.authPath
                    val start = if (api.server.resolve(loginPage)?.queryParameter("verify") != null) loginPage else path
                    screen.update { it.copy(webSignInUrl = api.url(start)) }
                } else {
                    val (attempt, browserUrl) = signIn
                    attempt.save(storage)
                    openBrowser(browserUrl)
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (api === currentApi) {
                    storage.savePendingSignIn(api.server, null)
                    browserSignInError(error)
                }
            } finally {
                if (api === currentApi) screen.update { it.copy(busy = false) }
            }
        }
    }

    fun dismissWebSignIn() { screen.update { it.copy(webSignInUrl = null) } }

    fun openWebSignIn(openBrowser: (String) -> Unit) {
        val url = screen.value.webSignInUrl ?: return
        dismissWebSignIn()
        try {
            openBrowser(url)
        } catch (error: ActivityNotFoundException) {
            browserSignInError(error)
        }
    }

    private fun browserSignInError(error: Exception) {
        authError(if (error is ActivityNotFoundException) "Install a web browser to continue with sign-in." else error.readable())
    }

    fun completeSso(uri: Uri) {
        val api = currentApi
        if (api.hasSession || exchangingSso) return
        if (!screen.value.ready) {
            pendingSsoCallback = uri
            return
        }
        val callback = NativeSignInCallback.fromUri(uri)
        val attempt = NativeSignInAttempt.restore(api, storage)
        if (callback == null || attempt == null || callback.requestId != attempt.requestId) {
            authError("Open Super Simple Chat and start sign-in again.")
            return
        }
        navigation?.cancel()
        exchangingSso = true
        navigation = viewModelScope.launch {
            screen.update { it.copy(busy = true, authError = "", authMessage = "") }
            try {
                val joined = attempt.exchange(callback)
                storage.savePendingSignIn(api.server, null)
                if (api !== currentApi) return@launch
                if (joined != null && link == null) link = Uri.parse(api.url(joined))
                enter(api)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (api === currentApi) authError(error.readable())
            } finally {
                exchangingSso = false
                if (api === currentApi) screen.update { it.copy(busy = false) }
            }
        }
    }

    fun signOut() {
        val api = currentApi
        stop()
        ActivityNotifications.schedule(app, false)
        ActivityNotifications.dismiss(app)
        navigation = viewModelScope.launch {
            screen.value = initialState(api.origin).copy(busy = true)
            try {
                UnifiedPushNotifications.unregister(app, api)
                api.signOut()
            } catch (error: Exception) {
                if (error is CancellationException) throw error
            }
            if (api === currentApi) {
                app.api.value = ChatApi(api.server, storage)
                openAuth()
            }
        }
    }

    fun setForeground(value: Boolean) {
        foreground = value
        app.foreground = value
        if (value && screen.value.signedIn) {
            restartLive()
            flushPending()
        } else if (!value) {
            live?.cancel()
            poll?.cancel()
        }
    }

    fun notifications(value: Boolean) {
        storage.notifications = value
        screen.update { it.copy(notifications = value) }
        ActivityNotifications.schedule(app, value && screen.value.signedIn)
        val api = currentApi
        val user = chat.me?.id ?: root.optJSONObject("me")?.optLong("id") ?: 0
        viewModelScope.launch {
            UnifiedPushNotifications.sync(app, api, user, value && screen.value.signedIn)
            if (value) runCatching { ActivityNotifications.refresh(app, api) }
        }
    }

    fun answerPushCall(uri: Uri) {
        pendingCall = uri
        if (screen.value.signedIn) answerPendingCall(currentApi)
    }

    private fun answerPendingCall(api: ChatApi) {
        val target = pendingCall?.toString()?.toHttpUrlOrNull() ?: return
        pendingCall = null
        if (!api.server.sameOrigin(target)) return
        val workspace = target.queryParameter("w")?.toLongOrNull()?.takeIf { it > 0 } ?: return
        val channel = target.queryParameter("c")?.toLongOrNull()?.takeIf { it > 0 } ?: return
        val room = target.queryParameter("call")?.takeIf { it.matches(CallRoom) } ?: return
        val job = viewModelScope.launch {
            try {
                val data = api.get("/w/$workspace/state")
                if (api !== currentApi || !storage.boundTo(api.server, api.sessionBinding)) return@launch
                val incoming = data.optJSONArray("incoming_calls").objects().firstOrNull {
                    it.text("room") == room && it.optLong("channel") == channel &&
                        it.optLong("expires") > System.currentTimeMillis() / 1_000
                }
                if (incoming == null) {
                    notice("This call has ended.")
                    return@launch
                }
                val title = data.optJSONArray("channels").objects()
                    .firstOrNull { it.optLong("id") == channel }?.text("name").orEmpty().ifBlank { "Call" }
                calls.open(CallRequest(api, workspace, channel, title, incoming.text("mode") == "video", room))
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (api === currentApi) connectionError(error)
            }
        }
        actions += job
        job.invokeOnCompletion { viewModelScope.launch { actions.remove(job) } }
    }

    fun receiveShare(text: String, files: List<Uri>) {
        if (screen.value.sharing || (text.isBlank() && files.isEmpty())) return
        screen.update { it.copy(share = IncomingShare(text.take(32_000), files, files.map { UUID.randomUUID().toString() }),
            chat = it.chat.copy(notice = "")) }
    }

    fun cancelShare() {
        if (!screen.value.sharing) screen.update { it.copy(share = null) }
    }

    fun sendShare(channel: Long) {
        val shared = screen.value.share ?: return
        if (screen.value.sharing || chat.conversations.none { it.id == channel && it.canPost }) return
        screen.update { it.copy(sharing = true) }
        val workspace = workspace
        val scope = ChatScope(channel)
        val complete = { success: Boolean ->
            screen.update { it.copy(sharing = false, share = if (success) null else shared) }
            if (success) navigateTo(workspace, channel)
        }
        if (shared.files.isEmpty()) {
            send(ChatAction.Send(scope, shared.text, onComplete = complete), asCommand = false)
        } else {
            action(ChatAction.Attach(scope, shared.files, shared.text.take(800), onComplete = complete, nonces = shared.nonces))
        }
    }

    fun action(action: ChatAction) {
        when (action) {
            ChatAction.Back -> back()
            ChatAction.Refresh -> refresh()
            ChatAction.DismissNotice -> editChat { it.copy(notice = "") }
            ChatAction.DismissCommandReply -> editChat { it.copy(commandReply = "") }
            ChatAction.DismissGifCommand -> editChat { it.copy(gifQuery = null) }
            is ChatAction.SetDirectMessagesCollapsed -> {
                val api = currentApi
                if (workspace > 0 && storage.saveAccountValue(api.server, api.sessionBinding,
                        "direct-messages-collapsed:$workspace", action.collapsed.toString())) {
                    editChat { it.copy(directMessagesCollapsed = action.collapsed) }
                }
            }
            ChatAction.OpenSearch -> {
                previousDestination = chat.destination
                editChat { it.copy(destination = ChatDestination.Search) }
                restartLive()
            }
            is ChatAction.OpenPanel -> {
                if (action.panel == ChatPanel.SignOut && workspace == 0L) signOut()
                else screen.update { it.copy(panel = PanelRoute(action.panel, action.id)) }
            }
            is ChatAction.SelectWorkspace -> openWorkspace(action.id)
            is ChatAction.OpenConversation -> select(action.id, focus = action.messageId)
            is ChatAction.OpenThread -> select(action.conversationId, action.threadId, action.messageId)
            is ChatAction.OpenProfile -> screen.update { it.copy(panel = PanelRoute(ChatPanel.Profile, action.id)) }
            is ChatAction.Search -> search(action.query, action.before)
            is ChatAction.JoinChannel -> change { api, workspace ->
                api.post(route(workspace, action.id) + "/details/join")
                loadWorkspace(api, workspace, action.id)
                if (scope.conversationId == action.id) loadTimeline(api, workspace, scope)
            }
            is ChatAction.Page -> page(action)
            is ChatAction.JumpToDate -> browseTimeline(action.scope, "day=${action.time}")
            is ChatAction.MarkRead -> markRead(action)
            is ChatAction.Typing -> {
                if (scope == action.scope && metadata.optJSONObject("me")?.flag("typing", true) != false) {
                    activeLive?.typing(action.active)
                }
            }
            is ChatAction.Send -> send(action)
            is ChatAction.SendGif -> change(action.onComplete) { api, workspace ->
                api.post(route(workspace, action.scope.conversationId) + "/gifs", obj(
                    "gif" to action.choice.gif.json(), "q" to action.query, "expires" to action.choice.expires,
                    "signature" to action.choice.signature, "thread" to action.scope.threadId, "nonce" to action.nonce,
                ))
                // Delivery has already committed even if the following timeline refresh fails.
                viewModelScope.launch {
                    try {
                        reload(api, workspace, action.scope)
                    } catch (error: Exception) {
                        if (error is CancellationException) throw error
                        if (api === currentApi) connectionError(error)
                    }
                }
            }
            is ChatAction.Edit -> message(action.scope, "edit", obj("id" to action.messageId, "body" to action.body), action.onComplete)
            is ChatAction.Attach -> change(action.onComplete) { api, workspace ->
                action.files.forEachIndexed { index, file ->
                    val nonce = action.nonces.getOrNull(index) ?: UUID.randomUUID().toString()
                    val args = "nonce=${Uri.encode(nonce)}&thread=${action.scope.threadId}&quote=${action.quoteId}"
                    val limit = metadata.optLong("upload_max", Long.MAX_VALUE)
                    api.upload(route(workspace, action.scope.conversationId) + "/media?$args", app.contentResolver, file,
                        limit, if (index == 0) action.caption else "")
                    action.onUploaded(index)
                }
                reload(api, workspace, action.scope)
            }
            is ChatAction.Schedule -> change(action.onComplete) { api, workspace ->
                api.post(route(workspace, action.scope.conversationId) + "/scheduled", obj(
                    "body" to action.body, "due" to action.due, "quote" to action.quoteId,
                    "thread" to action.scope.threadId, "nonce" to action.nonce.ifBlank { UUID.randomUUID().toString() }
                ))
                loadScheduled(api, workspace, action.scope)
            }
            is ChatAction.EditScheduled -> change(action.onComplete) { api, workspace ->
                val original = api.get("/w/$workspace/scheduled/${action.id}?data=1")
                api.post(route(workspace, action.scope.conversationId) + "/scheduled", obj(
                    "id" to action.id, "body" to action.body, "due" to action.due,
                    "thread" to action.scope.threadId, "generation" to original.optLong("generation")
                ))
                loadScheduled(api, workspace, action.scope)
            }
            is ChatAction.CancelScheduled -> change { api, workspace ->
                val original = api.get("/w/$workspace/scheduled/${action.id}?data=1")
                api.post("/w/$workspace/scheduled", obj("id" to action.id, "generation" to original.optLong("generation")))
                loadScheduled(api, workspace, action.scope)
            }
            is ChatAction.RetrySend -> {
                pending[action.pendingKey]?.let { queued ->
                    pending[action.pendingKey] = queued.copy(error = "")
                    updateTimeline()
                    flushPending()
                }
            }
            is ChatAction.DiscardSend -> {
                pending.remove(action.pendingKey)
                updateTimeline()
                persistPending()
            }
            is ChatAction.React -> message(action.scope, "reaction",
                obj("id" to action.messageId, "emoji" to action.emoji, "reacted" to action.add))
            is ChatAction.ChangeMessage -> changeMessage(action)
            is ChatAction.Download, is ChatAction.StartCall, is ChatAction.JoinCall -> Unit
        }
    }

    fun back() {
        if (screen.value.panel != null) {
            screen.update { it.copy(panel = null) }
            refresh()
            return
        }
        when (val destination = chat.destination) {
            is ChatDestination.Thread -> select(destination.id)
            ChatDestination.Search -> when (val previous = previousDestination) {
                is ChatDestination.Conversation -> select(previous.id)
                is ChatDestination.Thread -> select(previous.id, previous.threadId)
                else -> home()
            }
            is ChatDestination.Conversation -> home()
            ChatDestination.Home -> Unit
        }
    }

    fun navigateTo(workspace: Long, channel: Long, thread: Long = 0, message: Long = 0) {
        screen.update { it.copy(panel = null) }
        if (workspace != 0L && workspace != this.workspace) {
            openWorkspace(workspace, channel, thread, message)
        } else if (channel != 0L) select(channel, thread, message)
    }

    fun notice(message: String) { editChat { it.copy(notice = message) } }

    private fun stop() {
        app.clearAccountImages()
        calls.reset()
        pendingSsoCallback = null
        storage.savePendingSignIn(currentApi.server, null)
        navigation?.cancel()
        work?.cancel()
        search?.cancel()
        live?.cancel()
        poll?.cancel()
        sending?.cancel()
        actions.forEach(Job::cancel)
        actions.clear()
        timelines.clear()
        revision.clear()
        pending.clear()
        pendingDownload = null
        pendingCall = null
        lastReads.clear()
        root = JSONObject()
        metadata = JSONObject()
        lastPresenceRefresh = null
        selectedGeneration++
    }

    override fun onCleared() {
        calls.reset()
        super.onCleared()
    }

    private fun restore() {
        val api = currentApi
        if (!api.hasSession) {
            navigation = viewModelScope.launch {
                ActivityNotifications.dismiss(app)
                UnifiedPushNotifications.unregister(app, api)
                api.signOut()
                if (api === currentApi) {
                    app.api.value = ChatApi(api.server, storage)
                    val next = link?.toString()?.toHttpUrlOrNull()?.takeIf { it.sameOrigin(api.server) && it.encodedPath == "/login" }
                    if (next == null) openAuth() else acceptLink(link)
                }
            }
            return
        }
        navigation = viewModelScope.launch {
            try {
                enter(api)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (api !== currentApi) return@launch
                if (error is ChatApiException && error.status == 401) signOut()
                else if (screen.value.signedIn) {
                    connectionError(error)
                    restartLive()
                }
                else screen.update { it.copy(ready = true, authError = error.readable()) }
            }
        }
    }

    private suspend fun enter(api: ChatApi) {
        val binding = api.sessionBinding ?: throw ChatApiException(401, "Sign in to continue.")
        withContext(Dispatchers.IO) { storage.bindSession(api.server, binding) }
        if (api !== currentApi || api.sessionBinding != binding) return
        val saved = storage.workspace(api.server)
        val cached = storage.get(api.server, "root")?.let { runCatching { JSONObject(it) }.getOrNull() }
        if (cached != null) {
            setRoot(api, cached)
            if (saved > 0) storage.get(api.server, "workspace:$saved")?.let { raw ->
                runCatching { JSONObject(raw) }.getOrNull()?.let { applyWorkspace(api, saved, it) }
            }
        }
        readPending(api)
        root = api.get("/state")
        if (api !== currentApi) return
        setRoot(api, root)
        cache(api, "root", root)
        val id = chat.workspaces.firstOrNull { it.id == saved }?.id ?: chat.workspaces.firstOrNull()?.id ?: 0L
        if (id > 0) setWorkspace(api, id)
        consumeLink()
        answerPendingCall(api)
        ActivityNotifications.schedule(app, screen.value.notifications)
        viewModelScope.launch {
            UnifiedPushNotifications.sync(app, api, root.optJSONObject("me")?.optLong("id") ?: 0, screen.value.notifications)
            runCatching { ActivityNotifications.refresh(app, api) }
        }
        flushPending()
    }

    private fun setRoot(api: ChatApi, data: JSONObject) {
        root = data
        val counts = unreadCounts(data)
        val me = data.optJSONObject("me")
        screen.update {
            it.copy(signedIn = true, ready = true, busy = false, authError = "",
                theme = me?.text("theme").orEmpty(), accent = me?.text("accent").orEmpty(),
                chat = it.chat.copy(
                    workspaces = data.optJSONArray("workspaces").objects().map { row ->
                        api.workspace(row, counts[row.optLong("id")] ?: 0)
                    },
                    me = me?.let { row -> api.person(row, 0) },
                    unreadActivity = data.optInt("activity_unread"),
                    online = true,
                )
            )
        }
    }

    private suspend fun setWorkspace(api: ChatApi, id: Long, channel: Long = 0) {
        val cached = storage.get(api.server, "workspace:$id")?.let { runCatching { JSONObject(it) }.getOrNull() }
        if (cached != null && api === currentApi && workspace != id) applyWorkspace(api, id, cached)
        loadWorkspace(api, id, channel)
        storage.saveWorkspace(api.server, id)
        restartLive()
    }

    private fun openWorkspace(
        id: Long, channel: Long = 0, thread: Long = 0, focus: Long = 0, onReady: () -> Unit = {},
    ) {
        if (id == workspace && channel == 0L) {
            onReady()
            return
        }
        work?.cancel()
        navigation?.cancel()
        live?.cancel()
        poll?.cancel()
        search?.cancel()
        val api = currentApi
        selectedGeneration++
        timelines.clear()
        revision.clear()
        editChat { it.copy(destination = ChatDestination.Home, timeline = ChatTimeline(),
            conversation = null, search = ChatSearch(), loading = true, scheduled = emptyList(), mentions = emptyList()) }
        screen.update { it.copy(panel = null) }
        navigation = viewModelScope.launch {
            try {
                setWorkspace(api, id, channel)
                if (api === currentApi) {
                    if (channel > 0) select(channel, thread, focus)
                    onReady()
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                connectionError(error)
            } finally {
                if (api === currentApi) editChat { it.copy(loading = false) }
            }
        }
    }

    private suspend fun loadWorkspace(api: ChatApi, id: Long, selected: Long = scope.conversationId) {
        val visiting = foreground
        val data = api.get("/w/$id/state" + if (visiting) "" else "?presence=0")
        val channels = data.optJSONArray("channels") ?: JSONArray()
        var after = data.optLong("next_channel")
        while (after > 0) {
            val page = api.get("/w/$id/state?channels=1&after=$after")
            page.optJSONArray("channels").objects().forEach(channels::put)
            after = page.optLong("next_channel").takeIf { it > after } ?: 0
        }
        if (selected > 0 && channels.objects().none { it.optLong("id") == selected }) {
            val extra = try { api.array("/w/$id/state?conversation=$selected").optJSONObject(0) }
                catch (error: ChatApiException) { if (error.status == 404) null else throw error }
            if (extra != null) channels.put(extra)
        }
        data.put("channels", channels)
        if (api !== currentApi) return
        applyWorkspace(api, id, data)
        if (visiting) lastPresenceRefresh = id to SystemClock.elapsedRealtime()
        cache(api, "workspace:$id", data)
    }

    private fun applyWorkspace(api: ChatApi, id: Long, data: JSONObject) {
        metadata = data
        val counts = unreadCounts(data)
        val workspaces = data.optJSONArray("workspaces").objects().map { row -> api.workspace(row, counts[row.optLong("id")] ?: 0) }
        val me = data.optJSONObject("me") ?: JSONObject()
        val role = data.text("role")
        val admin = role == "owner" || role == "admin"
        val sections = data.optJSONArray("placements").objects().associate { it.optLong("channel_id") to it.optLong("section_id") }
        val rows = data.optJSONArray("channels").objects()
        val conversations = rows.map { api.conversation(it, id, sections, admin) }
        val selected = conversations.firstOrNull { it.id == scope.conversationId }
        latestRevision = rows.firstOrNull { it.optLong("id") == scope.conversationId }?.optLong("revision") ?: -1
        val owningWorkspace = workspaces.firstOrNull { it.id == id } ?: chat.workspaces.firstOrNull { it.id == id }
        val recent = if (workspace == id) screen.value.recentConversations else recentConversations(api, id)
        screen.update {
            it.copy(
                theme = me.text("theme"),
                accent = me.text("accent").takeUnless { it == "workspace" || it.isBlank() }
                    ?: owningWorkspace?.accent.orEmpty(),
                callSound = me.text("call_sound", "orbit"),
                recentConversations = recent,
                incomingCalls = data.optJSONArray("incoming_calls")?.takeIf { me.flag("incoming_calls", true) },
                chat = it.chat.copy(
                    workspace = owningWorkspace,
                    workspaces = workspaces.ifEmpty { it.chat.workspaces },
                    me = api.person(me, id), conversations = conversations, conversation = selected,
                    sections = data.sections(), admin = admin, canCreateChannel = role != "guest",
                    directMessagesCollapsed = if (workspace == id) it.chat.directMessagesCollapsed
                        else storage.get(api.server, "direct-messages-collapsed:$id") == "true",
                    callsEnabled = data.flag("calls"), wantVideoCall = me.text("call_mode") != "voice",
                    unreadActivity = data.optInt("activity_unread"), messageLinkBase = api.origin,
                    autoRead = me.flag("mark_read", true), online = true,
                    presentation = me.chatPresentation(),
                    uploadLimit = data.optLong("upload_max"),
                )
            )
        }
    }

    private fun unreadCounts(data: JSONObject): Map<Long, Int> =
        data.optJSONArray("unread_by_workspace").objects().associate { it.optLong("workspace") to it.optInt("unread") }

    private fun consumeLink() {
        val target = link?.toString()?.toHttpUrlOrNull() ?: return
        if (!currentApi.server.sameOrigin(target)) return
        link = null
        val path = target.pathSegments
        val workKey = path.getOrNull(1).takeIf { path.firstOrNull() == "app" }
        val id = if (workKey == null) target.queryParameter("w")?.toLongOrNull() ?: workspace
        else root.optJSONArray("workspaces").objects().firstOrNull { it.text("url_key") == workKey }?.optLong("id")
        if (id == null || chat.workspaces.none { it.id == id }) {
            notice("This workspace is unavailable for this account.")
            return
        }
        val page = path.getOrNull(2)
        val selection = path.getOrNull(3)
        val channel = if (page == "channel" || page == "dm")
            selection?.substringBefore('-')?.toLongOrNull() ?: 0 else target.queryParameter("c")?.toLongOrNull() ?: 0
        val thread = target.queryParameter("t")?.toLongOrNull() ?: 0L
        val message = target.queryParameter("m")?.toLongOrNull() ?: 0L
        if (channel > 0) {
            navigateTo(id, channel, thread, message)
            return
        }
        val panel = when (page) {
            "activity" -> ChatPanel.Activity
            "threads" -> ChatPanel.Threads
            "channels", "directory" -> ChatPanel.Channels
            "people" -> ChatPanel.People
            "files" -> ChatPanel.Files
            "saved" -> ChatPanel.Saved
            "scheduled" -> ChatPanel.Scheduled
            "archived" -> ChatPanel.Archived
            "profile" -> ChatPanel.Profile
            "settings", "analytics" -> ChatPanel.WorkspaceSettings
            "preferences" -> ChatPanel.Preferences
            "dm" -> ChatPanel.NewMessage
            else -> null
        }
        openWorkspace(id, onReady = {
            if (panel != null) action(ChatAction.OpenPanel(panel, selection?.toLongOrNull() ?: 0))
            else if (page == "search") {
                action(ChatAction.OpenSearch)
                search(target.queryParameter("q").orEmpty(), 0)
            }
        })
    }

    private fun home() {
        work?.cancel()
        search?.cancel()
        selectedGeneration++
        editChat { it.copy(destination = ChatDestination.Home, conversation = null,
            timeline = ChatTimeline(), scheduled = emptyList(), mentions = emptyList()) }
        restartLive()
    }

    private fun select(channel: Long, thread: Long = 0, focus: Long = 0) {
        val workspace = workspace
        if (workspace == 0L) return
        val api = currentApi
        val scope = ChatScope(channel, thread)
        val destination = if (thread > 0) ChatDestination.Thread(channel, thread, focus)
            else ChatDestination.Conversation(channel, focus)
        val generation = ++selectedGeneration
        work?.cancel()
        val history = (listOf(channel) + screen.value.recentConversations).distinct().take(12)
        screen.update { it.copy(panel = null, recentConversations = history) }
        val current = chat.conversations.firstOrNull { it.id == channel }
        editChat { it.copy(destination = destination, conversation = current, timeline = ChatTimeline(loading = true),
            scheduled = emptyList(), mentions = emptyList(), commandReply = "", gifQuery = null) }
        updateTimeline(loading = true)
        restartLive()
        work = viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    if (api === currentApi) storage.put(api.server, "recent:$workspace", JSONArray(history).toString())
                }
                if (current == null) loadWorkspace(api, workspace, channel)
                if (!timelines.containsKey(scope) && focus == 0L) {
                    storage.get(api.server, timelineKey(workspace, scope))?.let { raw ->
                        if (generation == selectedGeneration) {
                            timelines[scope] = api.timeline(JSONObject(raw), workspace, scope.threadId)
                            updateTimeline(loading = true)
                        }
                    }
                }
                val params = if (focus > 0) "around=$focus" else if (thread == 0L) "unread=1" else ""
                loadTimeline(api, workspace, scope, params, read = foreground)
                loadExtra(api, workspace, scope)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (generation == selectedGeneration) {
                    connectionError(error)
                    editChat { it.copy(timeline = it.timeline.copy(loading = false, error = error.readable())) }
                }
            }
        }
    }

    private suspend fun loadTimeline(
        api: ChatApi, workspace: Long, scope: ChatScope, query: String = "", read: Boolean = false,
        direction: ChatPageDirection? = null, refreshProfiles: Boolean = false,
    ) {
        val generation = selectedGeneration
        val profileVersion = metadata.optLong("profile_version", -1L)
        val route = route(workspace, scope.conversationId)
        val result = api.get("$route/timeline?data=1&thread=${scope.threadId}&read=${if (read) 1 else 0}&$query")
        var page = api.timeline(result, workspace, scope.threadId)
        if (api !== currentApi || generation != selectedGeneration || workspace != this.workspace) return
        val old = timelines[scope]
        val parent = page.parent ?: old?.parent?.takeUnless { refreshProfiles } ?: if (scope.threadId > 0) {
            val parentResult = api.get("$route/timeline?data=1&around=${scope.threadId}&read=0")
            api.timeline(parentResult, workspace, 0).messages.firstOrNull { it.id == scope.threadId }
        } else null
        if (api !== currentApi || generation != selectedGeneration) return
        if (refreshProfiles && old != null && result.optLong("revision") == revision[scope]) {
            val authors = page.messages.filter { it.author.id > 0 }.associate { it.author.id to it.author }
            page = old.copy(messages = old.messages.map { message ->
                val fresh = authors[message.author.id]
                if (fresh == null) message else message.copy(author = message.author.copy(
                    statusEmoji = fresh.statusEmoji, statusText = fresh.statusText, statusUntil = fresh.statusUntil,
                ))
            })
        } else if (direction == ChatPageDirection.Earlier || direction == ChatPageDirection.Later) {
            val messages = (old?.messages.orEmpty() + page.messages).associateBy { it.id }.values
                .sortedWith(compareBy({ it.created }, { it.id }))
            page = page.copy(messages = messages,
                before = if (direction == ChatPageDirection.Earlier) page.before else old?.before ?: 0,
                after = if (direction == ChatPageDirection.Later) page.after else old?.after ?: 0,
                firstUnread = old?.firstUnread ?: 0,
                focus = old?.focus ?: 0)
        }
        timelines[scope] = page.copy(parent = parent, typing = old?.typing.orEmpty())
        revision[scope] = result.optLong("revision")
        if (scope == this.scope) {
            if (direction == null) timelineProfileVersion = profileVersion
            editChat { state ->
                val conversation = state.conversation
                state.copy(
                    online = true,
                    quickReactions = result.optJSONArray("quick_reactions").strings(),
                    conversation = conversation?.copy(
                        canPost = result.flag("can_post") && !result.flag("thread_locked"),
                        canManageMessages = result.flag("manage"), canLockThreads = result.flag("admin"),
                    )
                )
            }
            updateTimeline()
        }
        if ((query.isBlank() || query == "unread=1") && direction == null) cache(api, timelineKey(workspace, scope), result)
    }

    private suspend fun loadExtra(api: ChatApi, workspace: Long, scope: ChatScope) {
        val names = api.array(route(workspace, scope.conversationId) + "/mentions?data=1").objects().mapNotNull { row ->
            val match = MentionToken.matchEntire(row.text("token")) ?: return@mapNotNull null
            ChatPerson(match.groupValues[1].toLong(), row.text("label"))
        }
        if (api === currentApi && workspace == this.workspace && scope == this.scope) editChat { it.copy(mentions = names) }
        loadScheduled(api, workspace, scope)
    }

    private suspend fun loadScheduled(api: ChatApi, workspace: Long, scope: ChatScope) {
        val rows = api.array(route(workspace, scope.conversationId) + "/scheduled?data=1&thread=${scope.threadId}").objects()
        if (api === currentApi && workspace == this.workspace && scope == this.scope) {
            editChat { it.copy(scheduled = rows.map { row -> ChatScheduledMessage(
                row.optLong("id"), row.text("body"), row.optLong("due"), row.optLong("thread_id")
            ) }) }
        }
    }

    private fun page(action: ChatAction.Page) {
        val params = when (action.direction) {
            ChatPageDirection.Earlier -> "before=${action.cursor}"
            ChatPageDirection.Later -> "after=${action.cursor}"
            ChatPageDirection.Newest, ChatPageDirection.Refresh -> ""
        }
        browseTimeline(action.scope, params, action.direction)
    }

    private fun browseTimeline(scope: ChatScope, params: String, direction: ChatPageDirection? = null) {
        if (scope != this.scope) return
        work?.cancel()
        val api = currentApi
        val workspace = workspace
        work = viewModelScope.launch {
            updateTimeline(loading = true)
            try {
                loadTimeline(api, workspace, scope, params, direction = direction)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                connectionError(error)
                updateTimeline()
            }
        }
    }

    private fun search(query: String, before: Long) {
        search?.cancel()
        val value = query.trim()
        val workspace = workspace
        val api = currentApi
        if (workspace == 0L) return
        editChat { it.copy(search = if (before > 0) it.search.copy(loading = true)
            else ChatSearch(query = query, loading = value.isNotBlank())) }
        if (value.isBlank()) return
        search = viewModelScope.launch {
            try {
                val encoded = Uri.encode(value)
                val result = api.get("/w/$workspace/insights/search?q=$encoded&before=$before")
                    .optJSONArray("messages").objects().map { api.searchResult(it) }
                if (api === currentApi && workspace == this@ChatViewModel.workspace) editChat { state ->
                    state.copy(search = ChatSearch(query, if (before > 0) state.search.rows + result else result,
                        result.lastOrNull()?.id?.takeIf { result.size >= 40 } ?: 0))
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                editChat { it.copy(search = it.search.copy(loading = false, error = error.readable())) }
            }
        }
    }

    private fun refresh() {
        val api = currentApi
        if (!screen.value.signedIn) {
            restore()
            return
        }
        val workspace = workspace
        if (workspace == 0L) {
            restore()
            return
        }
        val scope = scope
        val generation = selectedGeneration
        work?.cancel()
        work = viewModelScope.launch {
            editChat { it.copy(loading = true, notice = "") }
            try {
                loadWorkspace(api, workspace)
                if (scope.conversationId > 0) {
                    loadTimeline(api, workspace, scope)
                    loadExtra(api, workspace, scope)
                }
                restartLive()
                flushPending()
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                connectionError(error)
            } finally {
                if (generation == selectedGeneration) editChat { it.copy(loading = false) }
            }
        }
    }

    private val lastReads = mutableMapOf<ChatScope, Long>()

    private fun markRead(action: ChatAction.MarkRead) {
        if (!chat.autoRead || !foreground || action.scope != scope || action.messageId <=
            (lastReads[action.scope] ?: 0)) return
        if (action.scope.threadId > 0 && action.messageId == action.scope.threadId) return
        if (action.scope.threadId == 0L) return
        lastReads[action.scope] = action.messageId
        change { api, workspace ->
            try {
                api.post(route(workspace, action.scope.conversationId) + "/thread-read",
                    obj("thread" to action.scope.threadId, "through" to action.messageId))
            } catch (error: Exception) {
                if (lastReads[action.scope] == action.messageId) lastReads.remove(action.scope)
                throw error
            }
        }
    }

    private fun restartLive() {
        live?.cancel()
        poll?.cancel()
        val workspace = workspace
        if (!foreground || workspace == 0L) return
        val api = currentApi
        val scope = scope
        val updates = LiveUpdates(api, workspace, scope)
        activeLive = updates
        lastCursor = ""
        needsCatchup = false
        scheduledVersion = ""
        live = viewModelScope.launch {
            var backoff = 1_000L
            while (true) {
                try {
                    updates.frames().collect { frame ->
                        backoff = 1_000L
                        if (currentApi === api && this@ChatViewModel.workspace == workspace && this@ChatViewModel.scope == scope) {
                            liveFrame(api, workspace, scope, frame)
                        }
                    }
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                }
                delay(backoff)
                backoff = (backoff * 2).coerceAtMost(30_000)
            }
        }
        poll = viewModelScope.launch {
            while (true) {
                delay(10_000)
                try {
                    val lastVisit = lastPresenceRefresh
                    if (lastVisit == null || lastVisit.first != workspace ||
                        SystemClock.elapsedRealtime() - lastVisit.second >= 45_000) {
                        loadWorkspace(api, workspace, scope.conversationId)
                    }
                    if (updates.isReceiving() && lastCursor.isNotBlank() && !needsCatchup) continue
                    val frame = api.get("/w/$workspace/changes?channel=${scope.conversationId}&known=${Uri.encode(lastCursor)}")
                    liveFrame(api, workspace, scope, frame)
                    if (!chat.online) editChat { it.copy(online = true) }
                    flushPending()
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    if (error is ChatApiException && error.status == 401) {
                        signOut()
                        return@launch
                    }
                    if (error is IOException) editChat { it.copy(online = false) }
                }
            }
        }
    }

    private suspend fun liveFrame(api: ChatApi, workspace: Long, scope: ChatScope, frame: JSONObject) {
        if (api !== currentApi || workspace != this.workspace || scope != this.scope) return
        if (frame.optInt("access") == 401) {
            signOut()
            return
        }
        if (frame.optInt("access") == 403) {
            val next = api.get("/state")
            if (next.optJSONArray("workspaces").objects().none { it.optLong("id") == workspace }) {
                setRoot(api, next)
                home()
                editChat { it.copy(workspace = null, conversations = emptyList()) }
                chat.workspaces.firstOrNull()?.id?.let { openWorkspace(it) }
            }
            return
        }
        if (frame.flag("typing")) {
            val target = frame.optJSONObject(if (scope.threadId > 0) "replies" else "main") ?: return
            val typing = when (val count = target.optInt("count")) {
                0 -> ""
                1 -> target.text("name").takeIf(String::isNotBlank)?.let { "$it is typing…" } ?: "Someone is typing…"
                else -> "$count people are typing…"
            }
            timelines[scope]?.let {
                timelines[scope] = it.copy(typing = typing)
                updateTimeline()
            }
            return
        }
        val cursor = frame.text("cursor")
        if (cursor.isBlank() || cursor == lastCursor) return
        val latest = frame.optLong("channel_revision", -1L)
        val previousStamp = metadata.text("sync_stamp")
        val rowChanged = scope.conversationId > 0 && latest != latestRevision
        if (frame.text("workspace") != previousStamp || rowChanged ||
            frame.text("activity_counts_version") != metadata.text("activity_counts_version") ||
            frame.text("room") != chat.conversation?.callRoom.orEmpty() ||
            frame.optInt("unread", chat.unreadActivity) != chat.unreadActivity) {
            loadWorkspace(api, workspace, scope.conversationId)
        }
        if (api !== currentApi || workspace != this.workspace || scope != this.scope) return
        val timelineChanged = latest >= 0 && latest != revision[scope]
        val profilesChanged = metadata.optLong("profile_version", -1L) != timelineProfileVersion
        if (scope.conversationId > 0 && (timelineChanged || profilesChanged)) {
            if (work?.isActive == true) {
                needsCatchup = true
                return
            }
            val current = timelines[scope]
            val focus = current?.focus ?: 0
            val query = if ((current?.after ?: 0) > 0 && focus > 0) "around=$focus" else ""
            loadTimeline(api, workspace, scope, query, read = timelineChanged && foreground && query.isBlank(),
                refreshProfiles = !timelineChanged)
        }
        val nextScheduled = frame.text("scheduled")
        if (scope.conversationId > 0 && scheduledVersion != nextScheduled) {
            loadScheduled(api, workspace, scope)
            scheduledVersion = nextScheduled
        }
        lastCursor = cursor
        needsCatchup = false
        editChat { it.copy(online = true) }
        if (frame.optLong("activity") > 0) viewModelScope.launch {
            runCatching { ActivityNotifications.refresh(app, api) }
        }
        flushPending()
    }

    private fun message(scope: ChatScope, operation: String, data: JSONObject, onComplete: (Boolean) -> Unit = {}) =
        change(onComplete) { api, workspace ->
            api.post(route(workspace, scope.conversationId) + "/messages/$operation", data)
            reload(api, workspace, scope)
        }

    private fun changeMessage(action: ChatAction.ChangeMessage) {
        val wire = when (action.operation) {
            ChatMessageOperation.Save, ChatMessageOperation.RemoveSaved -> "save"
            ChatMessageOperation.Pin -> "pin"
            ChatMessageOperation.Unpin -> "unpin"
            ChatMessageOperation.Follow -> "follow"
            ChatMessageOperation.Unfollow -> "unfollow"
            ChatMessageOperation.Lock -> "lock"
            ChatMessageOperation.Unlock -> "unlock"
            ChatMessageOperation.Delete -> "delete"
            ChatMessageOperation.MarkUnread -> return
        }
        change { api, workspace ->
            if (wire == "save") {
                val timeline = timelines[action.scope]
                val message = (timeline?.messages.orEmpty() + listOfNotNull(timeline?.parent))
                    .firstOrNull { it.id == action.messageId }
                if (message?.saved == (action.operation == ChatMessageOperation.Save)) return@change
            }
            api.post(route(workspace, action.scope.conversationId) + "/messages/$wire", obj("id" to action.messageId))
            reload(api, workspace, action.scope)
        }
    }

    private suspend fun reload(api: ChatApi, workspace: Long, original: ChatScope) {
        if (api !== currentApi || workspace != this.workspace || scope != original) return
        val focus = timelines[scope]?.focus ?: 0
        loadTimeline(api, workspace, scope, if (focus > 0 && (timelines[scope]?.after ?: 0) > 0) "around=$focus" else "")
    }

    private fun send(action: ChatAction.Send, asCommand: Boolean = true) {
        val body = action.body.trim()
        val api = currentApi
        if (body.isEmpty() || workspace == 0L) {
            action.onComplete(false)
            return
        }
        if (!storage.boundTo(api.server, api.sessionBinding)) {
            action.onComplete(false)
            signOut()
            return
        }
        if (asCommand && body.matches(Command) && action.scope.threadId == 0L) {
            change(action.onComplete) { api, workspace ->
                val base = route(workspace, action.scope.conversationId)
                val response = api.post("$base/command", obj("text" to body))
                if (!response.flag("handled")) throw IOException("This command is unavailable in this conversation.")
                if (scope == action.scope && api === currentApi) {
                    editChat { it.copy(commandReply = response.text("text"), gifQuery = response.opt("gif_query") as? String) }
                }
                reload(api, workspace, action.scope)
                val receipt = response.text("receipt")
                if (receipt.isNotBlank()) watchCommand(api, workspace, action.scope, receipt)
            }
            return
        }
        val id = UUID.randomUUID().toString()
        pending[id] = PendingMessage(id, workspace, action.scope, body, action.quoteId, System.currentTimeMillis() / 1_000L)
        try {
            if (!persistPending()) throw ChatApiException(401, "Sign in to continue.")
        } catch (error: Exception) {
            pending.remove(id)
            notice(error.readable())
            action.onComplete(false)
            return
        }
        updateTimeline()
        action.onComplete(true)
        flushPending()
    }

    private fun watchCommand(api: ChatApi, workspace: Long, scope: ChatScope, receipt: String) {
        viewModelScope.launch {
            val deadline = SystemClock.elapsedRealtime() + 30 * 60 * 1_000L
            var interval = 750L
            var seen = 0
            while (SystemClock.elapsedRealtime() < deadline) {
                delay(interval)
                interval = (interval * 2).coerceAtMost(15_000)
                if (api !== currentApi || workspace != this@ChatViewModel.workspace || scope != this@ChatViewModel.scope) return@launch
                val response = try {
                    api.get(route(workspace, scope.conversationId) + "/command-replies/" + Uri.encode(receipt))
                } catch (error: ChatApiException) {
                    if (error.status in listOf(401, 403, 404)) return@launch
                    continue
                } catch (_: IOException) {
                    continue
                }
                val replies = response.optJSONArray("replies").strings()
                if (replies.size > seen) {
                    editChat { it.copy(commandReply = (listOf(it.commandReply) + replies.drop(seen))
                        .filter(String::isNotBlank).joinToString("\n\n")) }
                    seen = replies.size
                }
                if (response.flag("done")) return@launch
            }
        }
    }

    private fun flushPending() {
        if (sending?.isActive == true || !screen.value.signedIn) return
        val api = currentApi
        sending = viewModelScope.launch {
            while (api === currentApi) {
                val entry = pending.values.firstOrNull { it.error.isEmpty() } ?: return@launch
                if (!storage.boundTo(api.server, api.sessionBinding)) {
                    signOut()
                    return@launch
                }
                try {
                    api.post(route(entry.workspace, entry.scope.conversationId) + "/messages/send", obj(
                        "body" to entry.body, "thread" to entry.scope.threadId, "quote" to entry.quote, "nonce" to entry.id,
                    ))
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    if (error is ChatApiException && error.status == 401) {
                        signOut()
                        return@launch
                    }
                    if (error is IOException && (error !is ChatApiException || error.status >= 500)) {
                        editChat { it.copy(online = false) }
                        return@launch
                    }
                    pending[entry.id] = entry.copy(error = error.readable())
                    persistPending()
                    updateTimeline()
                    continue
                }
                pending.remove(entry.id)
                persistPending()
                try {
                    reload(api, entry.workspace, entry.scope)
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    connectionError(error)
                }
                updateTimeline()
            }
        }
    }

    private fun updateTimeline(loading: Boolean = false) {
        val scope = scope
        val current = timelines[scope] ?: ChatTimeline()
        val account = metadata.optJSONObject("me")
        val displayName = account?.takeIf { it.flag("show_display") }?.text("display_name").orEmpty()
        val author = chat.me?.let { if (displayName.isEmpty()) it else it.copy(name = displayName) }
        val waiting = if (author == null || scope.conversationId == 0L) emptyList() else pending.values
            .filter { it.workspace == workspace && it.scope == scope }.map {
                ChatMessage(-kotlin.math.abs(it.id.hashCode().toLong()), author, it.body, created = it.created,
                    threadId = it.scope.threadId, pendingKey = it.id, failure = it.error)
            }
        editChat { it.copy(timeline = current.copy(
            messages = current.messages + waiting, loading = loading, error = "",
        )) }
    }

    private fun persistPending(): Boolean {
        val api = currentApi
        val entries = JSONArray()
        pending.values.forEach { entry ->
            entries.put(obj("id" to entry.id, "workspace" to entry.workspace, "channel" to entry.scope.conversationId,
                "thread" to entry.scope.threadId, "body" to entry.body, "quote" to entry.quote,
                "created" to entry.created, "error" to entry.error))
        }
        return storage.saveAccountValue(api.server, api.sessionBinding, "pending", entries.toString())
    }

    private fun readPending(api: ChatApi) {
        val raw = storage.get(api.server, "pending") ?: return
        runCatching { JSONArray(raw) }.getOrNull().objects().forEach { row ->
            val id = row.text("id")
            pending[id] = PendingMessage(id, row.optLong("workspace"), ChatScope(row.optLong("channel"), row.optLong("thread")),
                row.text("body"), row.optLong("quote"), row.optLong("created"), row.text("error"))
        }
    }

    private fun recentConversations(api: ChatApi, workspace: Long): List<Long> {
        val raw = storage.get(api.server, "recent:$workspace") ?: return emptyList()
        val list = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        return (0 until list.length()).map { list.optLong(it) }.filter { it > 0 }
    }

    private suspend fun cache(api: ChatApi, key: String, data: JSONObject) = withContext(Dispatchers.IO) {
        val value = data.toString()
        if (value.length <= 850_000 && api === currentApi) {
            storage.cache(api.server, api.sessionBinding, key, value)
        }
    }

    private fun change(onComplete: (Boolean) -> Unit = {}, block: suspend (ChatApi, Long) -> Unit) {
        val api = currentApi
        val workspace = workspace
        if (workspace == 0L) {
            onComplete(false)
            return
        }
        val job = viewModelScope.launch {
            try {
                writes.withLock {
                    if (api !== currentApi) return@launch
                    if (!storage.boundTo(api.server, api.sessionBinding)) throw ChatApiException(401, "Sign in to continue.")
                    block(api, workspace)
                }
                onComplete(api === currentApi)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (api === currentApi) connectionError(error)
                onComplete(false)
            }
        }
        actions += job
        job.invokeOnCompletion { viewModelScope.launch { actions.remove(job) } }
    }

    private fun connectionError(error: Exception) {
        if (error is ChatApiException && error.status == 401) signOut()
        else editChat { it.copy(notice = error.readable(), online = error !is IOException || error is ChatApiException) }
    }

    private fun editChat(transform: (ChatUiState) -> ChatUiState) {
        screen.update { it.copy(chat = transform(it.chat)) }
    }

    private fun initialState(origin: String) =
        AppState(origin, notifications = storage.notifications, servers = storage.servers(origin))

    private data class PendingMessage(
        val id: String, val workspace: Long, val scope: ChatScope, val body: String,
        val quote: Long, val created: Long, val error: String = "",
    )

    private companion object {
        val MentionToken = Regex("""@\[.*]\(user:(\d+)\)""")
        val Command = Regex("""^/[a-zA-Z][\w-]*(?:\s[\s\S]*)?$""")
        val CallRoom = Regex("[0-9a-f]{32}")
        fun route(workspace: Long, channel: Long) = "/w/$workspace/c/$channel"
        fun timelineKey(workspace: Long, scope: ChatScope) = "timeline:$workspace:${scope.conversationId}:${scope.threadId}"
    }
}

internal fun Exception.readable(): String = when (this) {
    is ChatApiException, is IllegalArgumentException -> message.orEmpty().ifBlank { "Please check your input." }
    is IOException -> "There was a problem connecting to the server. Try again."
    else -> "Something went wrong. Try again."
}
