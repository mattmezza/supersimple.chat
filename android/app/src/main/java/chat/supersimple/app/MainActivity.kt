package chat.supersimple.app

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.material3.MaterialTheme
import androidx.core.view.WindowCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import chat.supersimple.app.call.CallOverlay
import chat.supersimple.app.call.CallRequest
import chat.supersimple.app.call.IncomingCallOverlay
import chat.supersimple.app.call.RETURN_TO_CALL
import chat.supersimple.app.chat.ChatAction
import chat.supersimple.app.chat.ChatAttachment
import chat.supersimple.app.chat.ChatNavy
import chat.supersimple.app.chat.ChatPanel
import chat.supersimple.app.chat.ChatScreen
import chat.supersimple.app.chat.LocalChatImageLoader
import chat.supersimple.app.data.ActivityNotifications
import chat.supersimple.app.data.ChatApi
import chat.supersimple.app.data.UnifiedPushNotifications
import chat.supersimple.app.data.localHost
import chat.supersimple.app.data.serverUrl
import chat.supersimple.app.panels.PanelScreen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

class MainActivity : ComponentActivity() {
    private val model: ChatViewModel by viewModels()
    private val save = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val requested = model.pendingDownload
        model.pendingDownload = null
        val uri = result.data?.data
        if (requested != null && result.resultCode == RESULT_OK && uri != null) {
            val (api, file) = requested
            attachmentTask(api) {
                api.copyFile(file.url, contentResolver, uri)
                model.notice("File saved.")
            }
        }
    }
    private val notifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        model.notifications(granted)
    }
    private var pendingServer: String? = null
    private val localNetwork = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val server = pendingServer
        pendingServer = null
        if (granted && server != null) model.changeServer(server)
        else model.authError("Allow local network access to connect to this server.")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingServer = savedInstanceState?.getString("pending-server")
        enableEdgeToEdge()
        if (savedInstanceState == null || intent?.data?.scheme == "chat.supersimple.app") handleIntent(intent)
        setContent {
            val state by model.state.collectAsStateWithLifecycle()
            val api by model.api.collectAsStateWithLifecycle()
            val releaseNotes by produceState<JSONObject?>(null) {
                value = withContext(Dispatchers.IO) {
                    runCatching { assets.open("release-notes.json").bufferedReader().use { JSONObject(it.readText()) } }
                        .getOrNull()?.takeIf { it.length() > 0 }
                }
            }
            val pushStatus by UnifiedPushNotifications.status.collectAsStateWithLifecycle()
            val imageLoader = (application as ChatApplication).imageLoader(api.takeIf { state.signedIn })
            ChatTheme(state.theme, state.accent) {
                val light = MaterialTheme.colorScheme.background.luminance() > 0.5
                SideEffect {
                    WindowCompat.getInsetsController(window, window.decorView).apply {
                        isAppearanceLightStatusBars = light && !state.signedIn
                        isAppearanceLightNavigationBars = light
                    }
                }
                Surface(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize()) {
                        when {
                            state.signedIn -> {
                                val panel = state.panel
                                val workspace = state.chat.workspace
                                CallOverlay(model.calls, onOpenThread = { work, channel, thread ->
                                    model.navigateTo(work, channel, thread)
                                }) { minimizedCall ->
                                    Box(Modifier.fillMaxSize().background(ChatNavy)
                                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))) {
                                        Surface(Modifier.fillMaxSize()) {
                                            CompositionLocalProvider(LocalChatImageLoader provides imageLoader) {
                                                if (panel == null || workspace == null || panel.panel == ChatPanel.SignOut) {
                                                    ChatScreen(state.chat, minimizedCall, hasReleaseNotes = releaseNotes != null) { action ->
                                                        dispatch(api, state, action)
                                                    }
                                                }
                                                if (panel != null && workspace != null) {
                                                    BackHandler { model.back() }
                                                    PanelScreen(
                                                        panel = panel.panel.name,
                                                        workspace = workspace.id,
                                                        workspaceName = workspace.name,
                                                        workspaces = state.chat.workspaces,
                                                        self = state.chat.me,
                                                        conversations = state.chat.conversations,
                                                        gifAutoplay = state.chat.presentation.gifAutoplay,
                                                        releaseNotes = releaseNotes,
                                                        api = api,
                                                        id = panel.id,
                                                        onBack = model::back,
                                                        onOpenConversation = { model.navigateTo(workspace.id, it) },
                                                        onOpenMessage = { channel, message ->
                                                            model.navigateTo(workspace.id, channel, message = message)
                                                        },
                                                        onOpenThread = { channel, thread, message ->
                                                            model.navigateTo(workspace.id, channel, thread, message)
                                                        },
                                                        onOpenWorkspaceMessage = model::navigateTo,
                                                        recentConversationIds = state.recentConversations,
                                                        onSignOut = model::signOut,
                                                        onChangeServer = { model.chooseServer(true) },
                                                        notificationsEnabled = state.notifications &&
                                                            ActivityNotifications.allowed(this@MainActivity),
                                                        onNotificationsChange = ::setNotifications,
                                                        pushStatus = pushStatus,
                                                        onChooseDistributor = {
                                                            UnifiedPushNotifications.pick(this@MainActivity, api,
                                                                state.chat.me?.id ?: 0)
                                                        },
                                                    )
                                                    if (panel.panel != ChatPanel.SignOut && minimizedCall != null) {
                                                        Box(Modifier.fillMaxSize().imePadding().safeDrawingPadding()) { minimizedCall() }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                                if (workspace != null) {
                                    IncomingCallOverlay(model.calls, api, workspace.id, state.incomingCalls,
                                        channelTitle = { id -> state.chat.conversations.firstOrNull { it.id == id }?.name ?: "Call" },
                                        sound = state.callSound)
                                }
                            }
                            state.ready -> {
                                BackHandler(enabled = state.authPath != "/login") { model.openAuth() }
                                SignInScreen(state, model) { path ->
                                    model.beginSso(api, path) { openSignInBrowser(it) }
                                }
                                if (state.webSignInUrl != null) {
                                    AlertDialog(
                                        onDismissRequest = model::dismissWebSignIn,
                                        title = { Text("Sign in on the web") },
                                        text = { Text("This server needs an update for single sign-on in the Android app. You can sign in to the web app in your browser.") },
                                        confirmButton = {
                                            TextButton(onClick = { model.openWebSignIn { openSignInBrowser(it, separateSession = true) } }) {
                                                Text("Continue in browser")
                                            }
                                        },
                                        dismissButton = { TextButton(onClick = model::dismissWebSignIn) { Text("Cancel") } },
                                    )
                                }
                            }
                            else -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                        }
                        if (state.choosingServer) ServerDialog(state, model, ::connect)
                        val share = state.share
                        if (share != null && state.signedIn && state.chat.workspace != null && !state.choosingServer) {
                            ShareDialog(share, state.chat.conversations, state.sharing, state.chat.notice,
                                model::cancelShare, model::sendShare)
                        }
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        model.setForeground(true)
        model.calls.foreground(true)
    }

    override fun onStop() {
        model.calls.foreground(false)
        model.setForeground(false)
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("pending-server", pendingServer)
        super.onSaveInstanceState(outState)
    }

    private fun connect(address: String) {
        val server = runCatching { serverUrl(address) }.getOrNull()
        if (server != null && localHost(server.host) && Build.VERSION.SDK_INT >= 37 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_LOCAL_NETWORK) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingServer = address
            localNetwork.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
        } else {
            model.changeServer(address)
        }
    }

    private fun handleIntent(intent: Intent?) {
        when (intent?.action) {
            RETURN_TO_CALL -> model.calls.returnToCall()
            UnifiedPushNotifications.AnswerCallAction ->
                UnifiedPushNotifications.takeAnswer(application as ChatApplication, intent)?.let(model::answerPushCall)
            ActivityNotifications.OpenAction ->
                ActivityNotifications.takeOpen(application as ChatApplication, intent)?.let { link ->
                    model.calls.minimize(true)
                    model.acceptLink(link)
                }
            Intent.ACTION_VIEW -> {
                val uri = intent.data
                if (uri?.scheme == "chat.supersimple.app") {
                    setIntent(Intent(intent).setData(null))
                    model.completeSso(uri)
                } else {
                    model.calls.minimize(true)
                    model.acceptLink(uri)
                }
            }
            Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> receiveShare(intent)
        }
    }

    private fun receiveShare(intent: Intent) {
        val files = if (intent.action == Intent.ACTION_SEND_MULTIPLE)
            IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
        else listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
        val clip = intent.clipData
        val uris = (files + (0 until (clip?.itemCount ?: 0)).mapNotNull { clip?.getItemAt(it)?.uri })
            .filter { it.scheme == "content" }.distinct()
        val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        val link = Uri.parse(text)
        val chatLink = link.scheme in listOf("http", "https") &&
            (link.path?.startsWith("/app/") == true || link.path == "/login" &&
                listOf("invite", "join", "verify", "reset").any { link.getQueryParameter(it) != null })
        model.calls.minimize(true)
        if (uris.isEmpty() && chatLink) model.acceptLink(link) else model.receiveShare(text, uris)
    }

    private fun dispatch(api: ChatApi, state: AppState, action: ChatAction) {
        val workspace = state.chat.workspace?.id ?: 0L
        when (action) {
            is ChatAction.Download -> if (action.open) openFile(api, action.attachment) else saveFile(api, action.attachment)
            is ChatAction.StartCall -> model.calls.open(CallRequest(api, workspace, action.conversationId,
                state.chat.conversation?.name ?: "Call", action.video))
            is ChatAction.JoinCall -> model.calls.open(CallRequest(api, workspace, action.conversationId,
                state.chat.conversation?.name ?: "Call", action.video, action.room))
            else -> model.action(action)
        }
    }

    private fun saveFile(api: ChatApi, file: ChatAttachment) {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = file.mimeType
            putExtra(Intent.EXTRA_TITLE, file.name)
        }
        model.pendingDownload = api to file
        try {
            save.launch(intent)
        } catch (_: ActivityNotFoundException) {
            model.pendingDownload = null
            model.notice("This device does not have a file picker.")
        }
    }

    private fun openFile(api: ChatApi, file: ChatAttachment) = attachmentTask(api) {
        val uri = api.cacheFile(this, file.url, file.name)
        if (model.api.value !== api || !api.hasSession) return@attachmentTask
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, file.mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            val share = Intent(Intent.ACTION_SEND).apply {
                type = file.mimeType
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(share, "Open or share file"))
        }
    }

    private fun attachmentTask(api: ChatApi, block: suspend () -> Unit) {
        lifecycleScope.launch {
            try {
                if (model.api.value === api && api.hasSession) block()
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                model.notice(error.readable())
            }
        }
    }

    private fun setNotifications(enabled: Boolean) {
        if (!enabled || ActivityNotifications.allowed(this)) model.notifications(enabled)
        else if (Build.VERSION.SDK_INT >= 33) {
            if (shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) {
                notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else if (getPreferences(MODE_PRIVATE).getBoolean("asked-notifications", false)) {
                startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
                model.notifications(true)
            } else {
                getPreferences(MODE_PRIVATE).edit().putBoolean("asked-notifications", true).apply()
                notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}
