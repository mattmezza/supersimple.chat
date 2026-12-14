package chat.supersimple.app.data

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.BufferedSink
import okio.source
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException

class ChatApiException(val status: Int, message: String) : IOException(message)

class ChatApi internal constructor(
    val server: HttpUrl,
    private val storage: ChatStorage,
) {
    private val cookieJar = SessionCookieJar(server, storage)
    val client: OkHttpClient = Http.newBuilder().cookieJar(cookieJar).build()
    val origin: String = server.toString().removeSuffix("/")
    val hasSession: Boolean get() = cookieJar.loadForRequest(server).isNotEmpty()
    internal val sessionBinding: String? get() = cookieJar.binding()
    @Volatile private var csrf: String? = null

    fun url(path: String): String = resolve(path).toString()

    suspend fun get(path: String): JSONObject = json(path) as? JSONObject
        ?: throw IOException("The server returned an unexpected response.")

    suspend fun array(path: String): JSONArray = json(path) as? JSONArray
        ?: throw IOException("The server returned an unexpected response.")

    suspend fun post(path: String, data: JSONObject = JSONObject()): JSONObject =
        json(path, data.toString().toRequestBody(JsonType), signed = true) as? JSONObject
            ?: throw IOException("The server returned an unexpected response.")

    suspend fun authenticate(intent: String, data: JSONObject = JSONObject()): String? =
        authenticateAt("/authenticate/$intent", data)

    internal suspend fun startNativeSso(data: JSONObject): JSONObject =
        json("/auth/android/start", data.toString().toRequestBody(JsonType)) as? JSONObject
            ?: throw IOException("The server returned an unexpected sign-in response.")

    internal suspend fun exchangeNativeSso(data: JSONObject): String? = authenticateAt("/auth/android/exchange", data)

    private suspend fun authenticateAt(path: String, data: JSONObject): String? =
        withContext(Dispatchers.IO) {
            request(path, data.toString().toRequestBody(JsonType), signed = false).await().use { response ->
                check(response)
                csrf = null
                response.header("X-Chat-Joined")
            }
        }

    suspend fun signOut() {
        try {
            if (hasSession) withTimeoutOrNull(3_000L) { post("/auth/signout") }
        } finally {
            withContext(NonCancellable + Dispatchers.IO) {
                csrf = null
                cookieJar.clear()
                storage.clear(server)
            }
        }
    }

    suspend fun html(path: String): String = withContext(Dispatchers.IO) {
        request(path, accept = "text/html").await().use { response ->
            check(response)
            response.body.string()
        }
    }

    fun live(workspace: Long, listener: WebSocketListener): WebSocket =
        client.newWebSocket(
            Request.Builder().url(resolve("/w/$workspace/live")).header("Origin", origin).build(),
            listener
        )

    suspend fun upload(
        path: String,
        resolver: ContentResolver,
        uri: Uri,
        limit: Long = Long.MAX_VALUE,
        caption: String = "",
        multipart: Boolean = true,
    ): JSONObject {
        val file = withContext(Dispatchers.IO) {
            var name = uri.lastPathSegment ?: "Attachment"
            var size = -1L
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
                if (it.moveToFirst()) {
                    if (!it.isNull(0)) name = it.getString(0)
                    if (!it.isNull(1)) size = it.getLong(1)
                }
            }
            Triple(name, size, resolver.getType(uri) ?: "application/octet-stream")
        }
        require(file.second <= limit) { "This file exceeds the server’s upload limit." }
        val body = object : RequestBody() {
            override fun contentType() = file.third.toMediaTypeOrNull()
            override fun contentLength() = file.second
            override fun writeTo(sink: BufferedSink) {
                val stream = resolver.openInputStream(uri) ?: throw IOException("This file could not be opened.")
                stream.source().use { sink.writeAll(it) }
            }
        }
        val upload = if (multipart) {
            MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("file", file.first, body)
                .apply { if (caption.isNotBlank()) addFormDataPart("caption", caption) }
                .build()
        } else body
        return json(path, upload, signed = true) as? JSONObject
            ?: throw IOException("The upload returned an unexpected response.")
    }

    suspend fun copyFile(path: String, resolver: ContentResolver, destination: Uri) = withContext(Dispatchers.IO) {
        val binding = sessionBinding
        if (!storage.boundTo(server, binding)) throw ChatApiException(401, "Sign in to continue.")
        request(path).await().use { response ->
            check(response)
            if (!storage.boundTo(server, binding)) throw ChatApiException(401, "Sign in to continue.")
            val output = resolver.openOutputStream(destination, "wt") ?: throw IOException("This file could not be saved.")
            output.use { response.body.byteStream().use { input -> input.copyTo(it) } }
        }
    }

    suspend fun cacheFile(context: Context, path: String, displayName: String): Uri = withContext(Dispatchers.IO) {
        attachmentUri(context, cacheAttachment(context, path, displayName))
    }

    private suspend fun cacheAttachment(context: Context, path: String, displayName: String): File {
        val binding = sessionBinding
        if (!storage.boundTo(server, binding)) throw ChatApiException(401, "Sign in to continue.")
        val directory = File(context.cacheDir, "attachments").apply { mkdirs() }
        val targetDirectory = kotlin.io.path.createTempDirectory(directory.toPath()).toFile()
        val name = displayName.substringAfterLast('/').substringAfterLast('\\').take(120)
            .takeUnless { it.isBlank() || it == "." || it == ".." } ?: "Attachment"
        val file = File(targetDirectory, name)
        try {
            request(path).await().use { response ->
                check(response)
                file.outputStream().use { response.body.byteStream().use { input -> input.copyTo(it) } }
            }
            if (!storage.boundTo(server, binding)) throw ChatApiException(401, "Sign in to continue.")
        } catch (error: Exception) {
            file.delete()
            targetDirectory.delete()
            throw error
        }
        return file
    }

    private fun attachmentUri(context: Context, file: File): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.files", file)

    internal suspend fun withCachedAttachment(context: Context, path: String, name: String, use: suspend (File) -> Unit) {
        var cached: File? = null
        try {
            withContext(Dispatchers.IO) { cached = cacheAttachment(context, path, name) }
            use(checkNotNull(cached))
        } finally {
            cached?.let { file ->
                withContext(NonCancellable + Dispatchers.IO) {
                    file.parentFile?.deleteRecursively()
                }
            }
        }
    }

    private suspend fun json(path: String, body: RequestBody? = null, signed: Boolean = false): Any =
        withContext(Dispatchers.IO) {
        request(path, body, signed).await().use { response ->
            check(response)
            if (response.code == 204) return@use JSONObject()
            val data = response.body.string()
            if (data.isBlank()) JSONObject() else try {
                JSONTokener(data).nextValue()
            } catch (_: org.json.JSONException) {
                throw IOException("The server did not return a chat response.")
            }
        }
    }

    private suspend fun request(
        path: String,
        body: RequestBody? = null,
        signed: Boolean = false,
        accept: String = "application/json",
    ): Call {
        val request = Request.Builder().url(resolve(path)).header("Accept", accept)
        if (body != null) {
            request.post(body).header("Origin", origin)
            if (signed) request.header("X-CSRF-Token", csrfToken())
        }
        return client.newCall(request.build())
    }

    private suspend fun csrfToken(): String {
        csrf?.let { return it }
        val html = html("/")
        return CsrfPattern.find(html)?.groupValues?.get(1)?.also { csrf = it }
            ?: throw ChatApiException(if (hasSession) 409 else 401, "Sign in again to continue.")
    }

    private fun resolve(path: String): HttpUrl {
        val url = requireNotNull(server.resolve(path)) { "This address is invalid." }
        require(server.sameOrigin(url) && url.username.isEmpty() && url.password.isEmpty()) {
            "This link belongs to a different server."
        }
        return url
    }

    private fun check(response: Response) {
        if (response.isSuccessful) return
        val message = try {
            JSONObject(response.body.string()).optString("error")
        } catch (_: org.json.JSONException) {
            ""
        }
        val status = if (response.code == 303 && response.header("Location")?.startsWith("/login") == true)
            401 else response.code
        if (status == 401) csrf = null
        throw ChatApiException(status, message.ifBlank {
            if (status == 401) "Sign in to continue." else "The request could not be completed ($status)."
        })
    }

    internal companion object {
        val JsonType = "application/json".toMediaType()
        val CsrfPattern = Regex("""<meta\s+name="csrf-token"\s+content="([a-f0-9]{64})"""")
        val Http = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .connectTimeout(12, TimeUnit.SECONDS).readTimeout(35, TimeUnit.SECONDS)
            .writeTimeout(45, TimeUnit.SECONDS).build()
    }
}

private class SessionCookieJar(
    private val server: HttpUrl,
    private val storage: ChatStorage,
) : CookieJar {
    private var cookie: Cookie? = storage.get(server, "session")?.let { Cookie.parse(server, it) }
    private var closed = false

    @Synchronized
    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (closed || !server.sameOrigin(url)) return
        val received = cookies.lastOrNull { it.name == "chat" && it.domain == server.host && it.path == "/" } ?: return
        cookie = received.takeIf { it.expiresAt > System.currentTimeMillis() }
        storage.put(server, "session", cookie?.toString())
    }

    @Synchronized
    override fun loadForRequest(url: HttpUrl): List<Cookie> =
        listOfNotNull(cookie?.takeIf { server.sameOrigin(url) && it.matches(url) && it.expiresAt > System.currentTimeMillis() })

    @Synchronized
    fun binding(): String? = loadForRequest(server).firstOrNull()?.value?.let { token ->
        val digest = MessageDigest.getInstance("SHA-256").digest(token.encodeToByteArray())
        android.util.Base64.encodeToString(digest, android.util.Base64.NO_WRAP)
    }

    @Synchronized
    fun clear() {
        closed = true
        cookie = null
        storage.put(server, "session", null)
    }
}

private suspend fun Call.await(): Response = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            continuation.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            continuation.resume(response) { _, value, _ -> value.close() }
        }
    })
}
