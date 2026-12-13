package chat.supersimple.app

import android.app.Application
import android.content.Context
import chat.supersimple.app.data.ChatApi
import chat.supersimple.app.data.ChatStorage
import chat.supersimple.app.data.serverUrl
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.CachePolicy
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl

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
        clearAccountImages()
        if (signedInApi == null || binding == null) return SingletonImageLoader.get(this)

        val loader = ImageLoader.Builder(this)
            .diskCache(null)
            .memoryCache { MemoryCache.Builder().maxSizePercent(this, 0.08).build() }
            // Attachments are fetched on demand. Only versioned profile and workspace photos opt in.
            .memoryCachePolicy(CachePolicy.DISABLED)
            .components {
                add(OkHttpNetworkFetcherFactory(callFactory = {
                    ChatApi.Http.newBuilder().cookieJar(object : CookieJar {
                        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) = Unit
                        override fun loadForRequest(url: HttpUrl): List<Cookie> {
                            val cookies = signedInApi.client.cookieJar.loadForRequest(url)
                            return if (signedInApi.sessionBinding == binding) cookies else emptyList()
                        }
                    }).build()
                }))
            }
            .build()
        accountImages = AccountImages(signedInApi, binding, loader)
        return loader
    }

    @Synchronized
    internal fun clearAccountImages() {
        accountImages?.loader?.shutdown()
        accountImages = null
    }

    override fun newImageLoader(context: Context): ImageLoader =
        ImageLoader.Builder(context)
            .diskCache(null)
            .memoryCache(null)
            .components { add(OkHttpNetworkFetcherFactory(callFactory = { ChatApi.Http })) }
            .build()

    private class AccountImages(val api: ChatApi, val binding: String, val loader: ImageLoader)
}
