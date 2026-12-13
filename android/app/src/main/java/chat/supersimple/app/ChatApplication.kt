package chat.supersimple.app

import android.app.Application
import chat.supersimple.app.data.ChatApi
import chat.supersimple.app.data.ChatStorage
import chat.supersimple.app.data.serverUrl
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import kotlinx.coroutines.flow.MutableStateFlow

class ChatApplication : Application(), SingletonImageLoader.Factory {
    internal val storage by lazy { ChatStorage(this) }
    internal val api by lazy { MutableStateFlow(ChatApi(serverUrl(storage.server), storage)) }
    @Volatile internal var foreground = false

    override fun newImageLoader(context: android.content.Context): ImageLoader =
        ImageLoader.Builder(context)
            .diskCache(null)
            .memoryCache(null)
            .components {
                add(OkHttpNetworkFetcherFactory(callFactory = {
                    ChatApi.Http.newBuilder().cookieJar(object : okhttp3.CookieJar {
                        override fun saveFromResponse(url: okhttp3.HttpUrl, cookies: List<okhttp3.Cookie>) = Unit
                        override fun loadForRequest(url: okhttp3.HttpUrl): List<okhttp3.Cookie> =
                            api.value.client.cookieJar.loadForRequest(url)
                    }).build()
                }))
            }
            .build()
}
