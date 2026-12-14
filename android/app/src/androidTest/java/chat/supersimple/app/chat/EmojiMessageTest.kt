package chat.supersimple.app.chat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EmojiMessageTest {
    @Test
    fun recognizesEmojiOnlyMessages() {
        listOf("🥰", "🥰🥰🥰", "👩🏽‍💻 👍", "🇨🇭\n1️⃣").forEach { text ->
            assertTrue(text, isEmojiOnly(text))
        }
        listOf("", "Nice 👍", "👍 1", "👍!", "☀︎", "🥰\u0301").forEach { text ->
            assertFalse(text, isEmojiOnly(text))
        }
    }
}
