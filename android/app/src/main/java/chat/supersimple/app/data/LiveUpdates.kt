package chat.supersimple.app.data

import android.os.SystemClock
import chat.supersimple.app.chat.ChatScope
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject

internal class LiveUpdates(private val api: ChatApi, private val workspace: Long, private val scope: ChatScope) {
    @Volatile private var socket: WebSocket? = null
    @Volatile private var lastFrame = 0L

    fun isReceiving(): Boolean = lastFrame > 0 && SystemClock.elapsedRealtime() - lastFrame < 70_000L

    fun frames() = callbackFlow {
        val connection = api.live(workspace, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                socket = webSocket
                webSocket.send(scope.conversationId.toString())
                if (scope.threadId > 0) webSocket.send("v${scope.threadId}")
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                lastFrame = SystemClock.elapsedRealtime()
                if (text == "pong") return
                val frame = runCatching { JSONObject(text) }.getOrNull() ?: return
                if (frame.flag("heartbeat")) webSocket.send("ping") else trySend(frame)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(code, null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { close() }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { close(t) }
        })
        awaitClose {
            socket = null
            lastFrame = 0
            connection.cancel()
        }
    }

    fun typing(active: Boolean) {
        socket?.send("t${if (active) scope.threadId + 1 else 0}")
    }
}
