package chat.supersimple.app.data

import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import okhttp3.Cookie
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatStorageTest {
    @Test
    fun replacesPrivateStateWhenAnotherAccountSignsInAfterExpiry() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val storage = ChatStorage(context)
        val server = "https://android-accounts.example.test/".toHttpUrl()
        val other = "https://android-other-server.example.test/".toHttpUrl()
        storage.clear(server)
        storage.clear(other)
        try {
            val first = ChatApi(server, storage)
            saveCookie(first, server, "fixture-account-a", future())
            val firstBinding = requireNotNull(first.sessionBinding)
            storage.bindSession(server, firstBinding)
            storage.cache(server, firstBinding, "root", "first account root")
            storage.cache(server, firstBinding, "timeline:1:2:0", "first account timeline")
            assertTrue(storage.saveAccountValue(server, firstBinding, "pending", "first account queued message"))
            storage.saveDraft(server, firstBinding, "1:1:2:0", "first account draft")
            storage.saveWorkspace(server, 1)
            storage.put(other, "root", "other server state")
            val cachedAttachment = File(context.cacheDir, "attachments/account-fixture.txt").apply {
                parentFile?.mkdirs()
                writeText("first account attachment")
            }

            val reconnect = ChatApi(server, storage)
            assertEquals(firstBinding, reconnect.sessionBinding)
            storage.bindSession(server, requireNotNull(reconnect.sessionBinding))
            assertEquals("first account queued message", storage.get(server, "pending"))
            assertEquals("first account draft", storage.draft(server, firstBinding, "1:1:2:0"))
            assertTrue(cachedAttachment.isFile)

            saveCookie(reconnect, server, "fixture-account-a", 1)
            assertNull(reconnect.sessionBinding)
            val second = ChatApi(server, storage)
            saveCookie(second, server, "fixture-account-b", future())
            val secondBinding = requireNotNull(second.sessionBinding)
            assertNotEquals(firstBinding, secondBinding)
            storage.bindSession(server, secondBinding)

            assertNull(storage.get(server, "root"))
            assertNull(storage.get(server, "timeline:1:2:0"))
            assertNull(storage.get(server, "pending"))
            assertEquals("", storage.draft(server, secondBinding, "1:1:2:0"))
            assertEquals(0L, storage.workspace(server))
            assertFalse(cachedAttachment.exists())
            assertEquals("other server state", storage.get(other, "root"))
            assertEquals(secondBinding, ChatApi(server, storage).sessionBinding)
            assertFalse(storage.saveAccountValue(server, firstBinding, "pending", "late queued message"))
            storage.saveDraft(server, firstBinding, "1:1:2:0", "late draft")
            storage.cache(server, firstBinding, "root", "late root")
            assertEquals("", storage.draft(server, secondBinding, "1:1:2:0"))
            assertNull(storage.get(server, "root"))
        } finally {
            storage.clear(server)
            storage.clear(other)
        }
    }

    private fun saveCookie(api: ChatApi, server: HttpUrl, token: String, expiry: Long) {
        val cookie = Cookie.Builder().name("chat").value(token).hostOnlyDomain(server.host)
            .secure().path("/").expiresAt(expiry).build()
        api.client.cookieJar.saveFromResponse(server, listOf(cookie))
    }

    private fun future() = System.currentTimeMillis() + 60_000L
}
