package chat.supersimple.app.chat

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.net.Uri
import android.widget.Toast
import chat.supersimple.app.MainActivity
import chat.supersimple.app.R
import java.util.UUID

private val AppWorkspaceKey = Regex("[a-f0-9]{10}")

internal fun appsPath(workspaceKey: String, channel: Long = 0): String? {
    if (!AppWorkspaceKey.matches(workspaceKey)) return null
    val path = "/app/$workspaceKey/apps"
    return if (channel > 0) "$path?channel=$channel" else path
}

internal fun conversationLink(origin: String, workspace: ChatWorkspace, conversation: ChatConversation): String {
    val screen = if (conversation.kind == ChatKind.Direct) "dm" else "channel"
    return if (AppWorkspaceKey.matches(workspace.urlKey)) {
        "$origin/app/${workspace.urlKey}/$screen/${conversation.id}"
    } else {
        "$origin/?w=${workspace.id}&c=${conversation.id}"
    }
}

internal fun pinConversationShortcut(context: Context, origin: String, workspace: ChatWorkspace, conversation: ChatConversation) {
    val target = conversationLink(origin, workspace, conversation)
    val manager = context.getSystemService(ShortcutManager::class.java)
    val pinned = runCatching {
        val id = UUID.nameUUIDFromBytes(target.toByteArray()).toString()
        val label = conversation.name.ifBlank { "Conversation" }
        val shortcut = ShortcutInfo.Builder(context, "channel-$id")
            .setShortLabel(label)
            .setLongLabel("$label · ${workspace.name}")
            .setIcon(Icon.createWithResource(context, R.mipmap.ic_launcher))
            .setIntent(Intent(Intent.ACTION_VIEW, Uri.parse(target), context, MainActivity::class.java))
            .build()
        manager?.requestPinShortcut(shortcut, null) == true
    }.getOrDefault(false)
    if (!pinned) Toast.makeText(context, "Your launcher couldn’t add this shortcut.", Toast.LENGTH_SHORT).show()
}
