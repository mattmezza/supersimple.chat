package chat.supersimple.app.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.decode.BitmapFactoryDecoder
import coil3.request.CachePolicy
import coil3.request.ImageRequest

internal val LocalChatImageLoader = staticCompositionLocalOf<ImageLoader?> { null }

@Composable
internal fun chatImageLoader(): ImageLoader =
    LocalChatImageLoader.current ?: SingletonImageLoader.get(LocalContext.current)

@Composable
internal fun cacheableChatImage(url: String, avatar: Boolean = false, firstFrame: Boolean = false): ImageRequest {
    val context = LocalContext.current
    return remember(context, url, avatar, firstFrame) {
        val request = ImageRequest.Builder(context)
            .data(url)
            .memoryCachePolicy(CachePolicy.ENABLED)
        // Use the same decoded size wherever a profile or workspace photo is displayed.
        if (avatar) request.size(224, 224)
        if (firstFrame) request.decoderFactory(BitmapFactoryDecoder.Factory()).memoryCacheKeyExtra("first_frame", "true")
        request.build()
    }
}

@Composable
internal fun ChatPhoto(url: String, modifier: Modifier = Modifier, onError: () -> Unit = {}) {
    AsyncImage(cacheableChatImage(url, avatar = true), null, chatImageLoader(), modifier, contentScale = ContentScale.Crop,
        onError = { onError() })
}
