package chat.supersimple.app.chat

import org.junit.Assert.assertEquals
import org.junit.Test

class ChatAppLinksTest {
    private val origin = "https://chat.example"
    private val workspace = ChatWorkspace(2, "Studio", urlKey = "123456789a")

    @Test
    fun directMessagesAndGroupChatsUseDirectMessageLinks() {
        val direct = ChatConversation(3, "Teammate", kind = ChatKind.Direct)
        val group = ChatConversation(4, "Design chat", kind = ChatKind.Direct, group = true)
        assertEquals("$origin/app/123456789a/dm/3", conversationLink(origin, workspace, direct))
        assertEquals("$origin/app/123456789a/dm/4", conversationLink(origin, workspace, group))
    }

    @Test
    fun preservesChannelLinksAndSupportsWorkspacesWithoutAUrlKey() {
        val channel = ChatConversation(3, "general")
        val direct = ChatConversation(4, "Teammate", kind = ChatKind.Direct)
        assertEquals("$origin/app/123456789a/channel/3", conversationLink(origin, workspace, channel))
        assertEquals("$origin/?w=2&c=4", conversationLink(origin, workspace.copy(urlKey = ""), direct))
    }
}
