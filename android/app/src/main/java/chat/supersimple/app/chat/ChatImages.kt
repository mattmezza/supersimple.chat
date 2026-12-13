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
import coil3.request.CachePolicy
import coil3.request.ImageRequest

internal val LocalChatImageLoader = staticCompositionLocalOf<ImageLoader?> { null }

@Composable
internal fun chatImageLoader(): ImageLoader =
    LocalChatImageLoader.current ?: SingletonImageLoader.get(LocalContext.current)

@Composable
internal fun ChatPhoto(url: String, modifier: Modifier = Modifier, onError: () -> Unit = {}) {
    val context = LocalContext.current
    val request = remember(context, url) {
        ImageRequest.Builder(context)
            .data(url)
            // Use the same decoded size in headers, dropdowns, member lists and profiles.
            .size(224, 224)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .build()
    }
    AsyncImage(request, null, chatImageLoader(), modifier, contentScale = ContentScale.Crop,
        onError = { onError() })
}
