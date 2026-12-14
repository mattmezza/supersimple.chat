package chat.supersimple.app

import android.app.Application
import android.content.Context
import chat.supersimple.app.data.ChatApi
import chat.supersimple.app.data.ChatStorage
import chat.supersimple.app.data.sameOrigin
import chat.supersimple.app.data.serverUrl
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.CachePolicy
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.Cache
import okhttp3.Call
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import java.io.File
import java.util.UUID

class ChatApplication : Application(), SingletonImageLoader.Factory {
    internal val storage by lazy { ChatStorage(this) }
    internal val api by lazy { MutableStateFlow(ChatApi(serverUrl(storage.server), storage)) }
    @Volatile internal var foreground = false

    private var accountImages: AccountImages? = null

    @Synchronized
    internal fun imageLoader(signedInApi: ChatApi?): ImageLoader {
        val binding = signedInApi?.sessionBinding
        val current = accountImages
        if (current != null && current.api === signedInApi && current.binding == binding) {
            return current.loader
        }
        releaseAccountImages()
        if (signedInApi == null || binding == null) return SingletonImageLoader.get(this)

        val serverDirectory = storage.imageCacheDirectory(signedInApi.server)
        val cacheKey = UUID.nameUUIDFromBytes(binding.toByteArray()).toString()
        val directory = File(serverDirectory, cacheKey)
        storage.imageCacheRoot.listFiles()?.filter { it != serverDirectory }?.forEach { it.deleteRecursively() }
        serverDirectory.listFiles()?.filter { it != directory }?.forEach { it.deleteRecursively() }
        val httpCache = Cache(directory, 32L * 1024 * 1024)
        val network = ChatApi.Http.newBuilder().cookieJar(object : CookieJar {
            override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) = Unit
            override fun loadForRequest(url: HttpUrl): List<Cookie> {
                val cookies = signedInApi.client.cookieJar.loadForRequest(url)
                return if (signedInApi.sessionBinding == binding) cookies else emptyList()
            }
        }).build()
        val cacheableNetwork = network.newBuilder()
            .cache(httpCache)
            .addNetworkInterceptor { chain ->
                val response = chain.proceed(chain.request())
                val ownFile = signedInApi.server.sameOrigin(response.request.url) && response.request.url.isFile()
                val revalidates = response.header("ETag") != null &&
                    response.cacheControl.isPrivate && response.cacheControl.noCache
                val image = response.header("Content-Type")?.startsWith("image/") == true
                if (ownFile && (response.code == 304 || response.code == 200 && image && revalidates)) {
                    // The cache directory already varies by session. Keep authentication headers out of its metadata.
                    val vary = response.headers.values("Vary").flatMap { it.split(',') }.map(String::trim)
                        .filter { it.isNotEmpty() && !it.equals("Cookie", true) && !it.equals("Authorization", true) }
                    val sanitized = response.newBuilder().removeHeader("Vary").removeHeader("Set-Cookie")
                    if (vary.isNotEmpty()) sanitized.header("Vary", vary.joinToString(", "))
                    sanitized.build()
                } else {
                    response.newBuilder().header("Cache-Control", "no-store").build()
                }
            }
            .build()
        val imageCalls = Call.Factory { request ->
            val client = if (signedInApi.server.sameOrigin(request.url) && request.url.isFile() &&
                signedInApi.sessionBinding == binding) cacheableNetwork else network
            client.newCall(request)
        }
        val loader = ImageLoader.Builder(this)
            .diskCache(null)
            .memoryCache { MemoryCache.Builder().maxSizePercent(this, 0.08).build() }
            // Use account-scoped memory for versioned photos and immutable attachments.
            .memoryCachePolicy(CachePolicy.DISABLED)
            .components { add(OkHttpNetworkFetcherFactory(callFactory = { imageCalls })) }
            .build()
        accountImages = AccountImages(signedInApi, binding, loader, httpCache)
        return loader
    }

    @Synchronized
    internal fun clearAccountImages() {
        releaseAccountImages()
        storage.imageCacheRoot.deleteRecursively()
    }

    private fun releaseAccountImages() {
        accountImages?.let {
            it.loader.shutdown()
            runCatching { it.httpCache.delete() }
        }
        accountImages = null
    }

    override fun newImageLoader(context: Context): ImageLoader =
        ImageLoader.Builder(context)
            .diskCache(null)
            .memoryCache(null)
            .components { add(OkHttpNetworkFetcherFactory(callFactory = { ChatApi.Http })) }
            .build()

    private fun HttpUrl.isFile(): Boolean = pathSegments.size == 2 &&
        pathSegments.first() == "files" && pathSegments.last().isNotEmpty()

    private class AccountImages(val api: ChatApi, val binding: String, val loader: ImageLoader, val httpCache: Cache)
}
