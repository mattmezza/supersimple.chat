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
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.material3.MaterialTheme
import androidx.core.view.WindowCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import chat.supersimple.app.call.CallOverlay
import chat.supersimple.app.call.CallRequest
import chat.supersimple.app.call.IncomingCallOverlay
import chat.supersimple.app.call.RETURN_TO_CALL
import chat.supersimple.app.chat.ChatAction
import chat.supersimple.app.chat.ChatAttachment
import chat.supersimple.app.chat.ChatScreen
import chat.supersimple.app.data.ActivityNotifications
import chat.supersimple.app.data.ChatApi
import chat.supersimple.app.data.localHost
import chat.supersimple.app.data.serverUrl
import chat.supersimple.app.panels.PanelScreen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val model: ChatViewModel by viewModels()
    private var download: Pair<ChatApi, ChatAttachment>? = null
    private val save = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val requested = download
        download = null
        val uri = result.data?.data
        if (requested != null && result.resultCode == RESULT_OK && uri != null) {
            val (api, file) = requested
            attachmentTask {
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
        if (savedInstanceState == null) handleIntent(intent)
        setContent {
            val state by model.state.collectAsStateWithLifecycle()
            val api by model.api.collectAsStateWithLifecycle()
            ChatTheme(state.theme, state.accent) {
                val light = MaterialTheme.colorScheme.background.luminance() > 0.5
                SideEffect {
                    WindowCompat.getInsetsController(window, window.decorView).apply {
                        isAppearanceLightStatusBars = light
                        isAppearanceLightNavigationBars = light
                    }
                }
                Surface(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize()) {
                        when {
                            state.signedIn -> {
                                val panel = state.panel
                                val workspace = state.chat.workspace
                                if (panel != null && workspace != null) {
                                    BackHandler { model.back() }
                                    PanelScreen(
                                        panel = panel.panel.name,
                                        workspace = workspace.id,
                                        workspaceName = workspace.name,
                                        api = api,
                                        id = panel.id,
                                        onBack = model::back,
                                        onOpenConversation = { model.navigateTo(workspace.id, it) },
                                        onOpenMessage = { channel, message -> model.navigateTo(workspace.id, channel, message = message) },
                                        onOpenThread = { channel, thread, message -> model.navigateTo(workspace.id, channel, thread, message) },
                                        onOpenWorkspaceMessage = model::navigateTo,
                                        recentConversationIds = state.recentConversations,
                                        onSignOut = model::signOut,
                                        onChangeServer = { model.chooseServer(true) },
                                        notificationsEnabled = state.notifications && ActivityNotifications.allowed(this@MainActivity),
                                        onNotificationsChange = ::setNotifications,
                                    )
                                } else {
                                    ChatScreen(state.chat) { action -> dispatch(api, state, action) }
                                }
                                if (workspace != null) {
                                    IncomingCallOverlay(model.calls, api, workspace.id, state.incomingCalls,
                                        channelTitle = { id -> state.chat.conversations.firstOrNull { it.id == id }?.name ?: "Call" },
                                        sound = state.callSound)
                                }
                                CallOverlay(model.calls) { work, channel, thread -> model.navigateTo(work, channel, thread) }
                            }
                            state.ready -> {
                                BackHandler(enabled = state.authPath != "/login") { model.openAuth() }
                                SignInScreen(state, model) { path -> openSso(api, path) }
                            }
                            else -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                        }
                        if (state.choosingServer) ServerDialog(state, model, ::connect)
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
            Intent.ACTION_VIEW -> {
                val uri = intent.data
                if (uri?.scheme == "chat.supersimple.app") model.completeSso(uri)
                else {
                    model.calls.minimize(true)
                    model.acceptLink(uri)
                }
            }
            Intent.ACTION_SEND -> model.acceptLink(intent.getStringExtra(Intent.EXTRA_TEXT)?.trim()?.let(Uri::parse))
        }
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

    private fun openSso(api: ChatApi, path: String) {
        model.beginSso(api, path) { browserUrl ->
            CustomTabsIntent.Builder().build().launchUrl(this, Uri.parse(browserUrl))
        }
    }

    private fun saveFile(api: ChatApi, file: ChatAttachment) {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = file.mimeType
            putExtra(Intent.EXTRA_TITLE, file.name)
        }
        download = api to file
        try {
            save.launch(intent)
        } catch (_: ActivityNotFoundException) {
            download = null
            model.notice("This device does not have a file picker.")
        }
    }

    private fun openFile(api: ChatApi, file: ChatAttachment) = attachmentTask {
        val uri = api.cacheFile(this, file.url, file.name)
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

    private fun attachmentTask(block: suspend () -> Unit) {
        lifecycleScope.launch {
            try {
                block()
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
