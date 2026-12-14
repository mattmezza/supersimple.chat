package chat.supersimple.app.data

import android.graphics.Bitmap
import androidx.test.platform.app.InstrumentationRegistry
import chat.supersimple.app.ChatApplication
import coil3.decode.DataSource
import coil3.request.CachePolicy
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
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
    fun revalidatesImageResponsesWithinTheSession() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as ChatApplication
        val image = ByteArrayOutputStream().also {
            Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
        }.toByteArray()
        val connections = LinkedBlockingQueue<List<String>>()
        ServerSocket(0, 0, InetAddress.getByName("127.0.0.1")).use { listener ->
            val server = "http://127.0.0.1:${listener.localPort}/".toHttpUrl()
            val tag = "\"fixture-image\""
            val cacheHeaders = "Cache-Control: private, no-cache\r\nETag: $tag\r\nConnection: close\r\n" +
                "Vary: Cookie, Authorization, Accept-Language\r\nSet-Cookie: chat=discarded-response-cookie\r\n"
            thread(isDaemon = true) {
                runCatching {
                    repeat(3) {
                        listener.accept().use { client ->
                            client.soTimeout = 5000
                            val input = client.getInputStream().bufferedReader()
                            val headers = generateSequence(input::readLine).takeWhile(String::isNotEmpty).toList()
                            connections.add(headers)
                            val cached = headers.any { it.equals("If-None-Match: $tag", ignoreCase = true) }
                            val output = client.getOutputStream()
                            if (cached) {
                                output.write("HTTP/1.1 304 Not Modified\r\n$cacheHeaders\r\n".toByteArray())
                            } else {
                                output.write(("HTTP/1.1 200 OK\r\n${cacheHeaders}Content-Type: image/png\r\n" +
                                    "Content-Length: ${image.size}\r\n\r\n").toByteArray())
                                output.write(image)
                            }
                        }
                    }
                }
            }
            try {
                val api = ChatApi(server, app.storage)
                val token = "fixture-cache-account-a"
                saveCookie(api, server, token, future())
                val request = ImageRequest.Builder(app).data(api.url("/files/image")).build()
                repeat(2) { index ->
                    val result = app.imageLoader(api).execute(request)
                    if (result is ErrorResult) throw AssertionError("Image request ${index + 1} failed", result.throwable)
                    assertTrue(result is SuccessResult)
                }
                val cacheFiles = app.storage.imageCacheDirectory(server).walkTopDown().filter(File::isFile)
                    .map(File::readText).toList()
                assertTrue(cacheFiles.any { "Vary: Accept-Language" in it })
                assertFalse(cacheFiles.any { token in it || "discarded-response-cookie" in it })
                saveCookie(api, server, "fixture-cache-account-b", future())
                assertTrue(app.imageLoader(api).execute(request) is SuccessResult)
                val headers = List(3) { requireNotNull(connections.poll(5, TimeUnit.SECONDS)) }
                val conditionalRequests = headers.map { request ->
                    request.any { it.equals("If-None-Match: $tag", ignoreCase = true) }
                }
                assertEquals(listOf(false, true, false), conditionalRequests)
            } finally {
                app.clearAccountImages()
                app.storage.clear(server)
            }
        }
    }

    @Test
    fun restoresPendingBrowserSignInAfterSignedOutStartup() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val server = "https://android-sign-in.example.test/".toHttpUrl()
        val other = "https://android-sign-in-other.example.test/".toHttpUrl()
        val storage = ChatStorage(context)
        val request = "a".repeat(64)
        val verifier = "b".repeat(43)
        val api = ChatApi(server, storage)
        try {
            NativeSignInAttempt(api, request, verifier, future()).save(storage)
            storage.clear(server)

            val restarted = ChatStorage(context)
            assertEquals(request, NativeSignInAttempt.restore(ChatApi(server, restarted), restarted)?.requestId)
            assertNull(NativeSignInAttempt.restore(ChatApi(other, restarted), restarted))

            NativeSignInAttempt(api, request, verifier, 1).save(storage)
            assertNull(NativeSignInAttempt.restore(api, restarted))
            assertNull(restarted.pendingSignIn(server))
        } finally {
            storage.savePendingSignIn(server, null)
        }
    }

    @Test
    fun reusesOnlyVersionedPhotosWithinTheSameSession() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as ChatApplication
        val server = "https://android-photos.example.test/".toHttpUrl()
        val image = File.createTempFile("avatar-fixture", ".png", app.cacheDir)
        image.outputStream().use {
            Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        fun request(version: Int, cache: Boolean = true) = ImageRequest.Builder(app)
            .data(image)
            .memoryCacheKey("${server}w/1/avatars/2?v=$version")
            .apply { if (cache) memoryCachePolicy(CachePolicy.ENABLED) }
            .build()
        try {
            val api = ChatApi(server, app.storage)
            saveCookie(api, server, "fixture-photo-account-a", future())
            val first = app.imageLoader(api)
            assertNotEquals(DataSource.MEMORY_CACHE, (first.execute(request(1)) as SuccessResult).dataSource)
            assertEquals(DataSource.MEMORY_CACHE, (app.imageLoader(api).execute(request(1)) as SuccessResult).dataSource)
            assertNotEquals(DataSource.MEMORY_CACHE, (first.execute(request(2)) as SuccessResult).dataSource)
            repeat(2) {
                assertNotEquals(DataSource.MEMORY_CACHE, (first.execute(request(3, false)) as SuccessResult).dataSource)
            }

            saveCookie(api, server, "fixture-photo-account-b", future())
            val second = app.imageLoader(api)
            assertTrue(first !== second)
            assertNotEquals(DataSource.MEMORY_CACHE, (second.execute(request(1)) as SuccessResult).dataSource)
            app.clearAccountImages()
            assertTrue(second !== app.imageLoader(api))
        } finally {
            app.clearAccountImages()
            app.storage.clear(server)
            image.delete()
        }
    }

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
            val cachedImage = storage.imageCacheDirectory(server).resolve("account-fixture").apply {
                parentFile?.mkdirs()
                writeText("first account image response")
            }

            val reconnect = ChatApi(server, storage)
            assertEquals(firstBinding, reconnect.sessionBinding)
            storage.bindSession(server, requireNotNull(reconnect.sessionBinding))
            assertEquals("first account queued message", storage.get(server, "pending"))
            assertEquals("first account draft", storage.draft(server, firstBinding, "1:1:2:0"))
            assertTrue(cachedAttachment.isFile)
            assertTrue(cachedImage.isFile)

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
            assertFalse(cachedImage.exists())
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
            .apply { if (server.isHttps) secure() }
            .path("/").expiresAt(expiry).build()
        api.client.cookieJar.saveFromResponse(server, listOf(cookie))
    }

    private fun future() = System.currentTimeMillis() + 60_000L
}
