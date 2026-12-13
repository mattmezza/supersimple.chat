package chat.supersimple.app.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class ChatUploadRetriesTest {
    @Test fun editingTheBatchKeepsNonceForAnUnconfirmedUpload() {
        val queued = ChatUploadRetries()
        val first = queued.nonce("first", "quote:caption")
        val second = queued.nonce("second", "quote:")
        queued.discard("first")
        queued.nonce("third", "quote:")

        val restored = ChatUploadRetries(queued.snapshot())
        assertEquals(second, restored.nonce("second", "quote:"))
        assertNotEquals(first, restored.nonce("first", "quote:caption"))
        assertNotEquals(second, restored.nonce("second", "quote:new caption"))
    }
}
