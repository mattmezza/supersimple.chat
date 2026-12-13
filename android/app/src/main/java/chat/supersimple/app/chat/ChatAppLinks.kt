package chat.supersimple.app.chat

private val AppWorkspaceKey = Regex("[a-f0-9]{10}")

internal fun appsPath(workspaceKey: String, channel: Long = 0): String? {
    if (!AppWorkspaceKey.matches(workspaceKey)) return null
    val path = "/app/$workspaceKey/apps"
    return if (channel > 0) "$path?channel=$channel" else path
}
