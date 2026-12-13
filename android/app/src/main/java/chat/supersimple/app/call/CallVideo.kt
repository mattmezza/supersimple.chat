package chat.supersimple.app.call

import android.content.Context
import android.graphics.SurfaceTexture
import android.os.SystemClock
import android.view.TextureView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.github.mattmezza.videocalls.android.VideocallsRoom
import org.webrtc.EglBase
import org.webrtc.GlRectDrawer
import org.webrtc.RendererCommon
import org.webrtc.SurfaceEglRenderer
import org.webrtc.ThreadUtils
import org.webrtc.VideoTrack
import java.util.concurrent.CountDownLatch

@Composable
internal fun VideoViewport(
    engine: VideocallsRoom,
    track: VideoTrack,
    modifier: Modifier,
    mirror: Boolean = false,
    zoomEnabled: Boolean = true,
    overlay: @Composable () -> Unit = {},
) {
    var aspect by remember(track) { mutableFloatStateOf(16f / 9f) }
    BoxWithConstraints(modifier.clipToBounds(), contentAlignment = Alignment.Center) {
        val height = minOf(maxHeight, maxWidth / aspect)
        val width = height * aspect
        if (height <= 0.dp) return@BoxWithConstraints
        val density = LocalDensity.current
        val frame = with(density) { Size(width.toPx(), height.toPx()) }
        val viewport = with(density) { Size(maxWidth.toPx(), maxHeight.toPx()) }
        var scale by remember(track, frame, viewport) { mutableFloatStateOf(1f) }
        var pan by remember(track, frame, viewport) { mutableStateOf(Offset.Zero) }
        val transform = rememberTransformableState { centroid, zoom, movement, _ ->
            val nextScale = (scale * zoom).coerceIn(1f, 5f)
            val center = Offset(viewport.width / 2f, viewport.height / 2f)
            val focus = if (centroid == Offset.Unspecified) Offset.Zero else centroid - center
            val translated = (pan - focus) * (nextScale / scale) + focus + movement
            val limitX = ((frame.width * nextScale - viewport.width) / 2f).coerceAtLeast(0f)
            val limitY = ((frame.height * nextScale - viewport.height) / 2f).coerceAtLeast(0f)
            pan = Offset(translated.x.coerceIn(-limitX, limitX), translated.y.coerceIn(-limitY, limitY))
            scale = nextScale
        }
        Box(Modifier.fillMaxSize().transformable(transform, canPan = { scale > 1f },
            lockRotationOnZoomPan = true, enabled = zoomEnabled), contentAlignment = Alignment.Center) {
            Box(Modifier.size(width, height).graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = pan.x
                translationY = pan.y
            }) {
                CallVideo(engine, track, Modifier.fillMaxSize(), mirror) { aspect = it }
                overlay()
            }
        }
    }
}

@Composable
internal fun ScreenTile(
    engine: VideocallsRoom,
    track: VideoTrack,
    screenId: String,
    strokes: List<Stroke>,
    annotating: Boolean,
    onStroke: (Stroke) -> Unit,
    modifier: Modifier,
) {
    val currentStroke by rememberUpdatedState(onStroke)
    VideoViewport(engine, track, modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color.Black),
        zoomEnabled = !annotating) {
        Canvas(Modifier.fillMaxSize().then(if (annotating) Modifier.pointerInput(screenId) {
            var previous = Offset.Zero
            var end = Offset.Zero
            var sent = 0L
            fun draw(to: Offset) {
                if (previous == to) return
                currentStroke(Stroke((previous.x / size.width).coerceIn(0f, 1f), (previous.y / size.height).coerceIn(0f, 1f),
                    (to.x / size.width).coerceIn(0f, 1f), (to.y / size.height).coerceIn(0f, 1f)))
                previous = to
            }
            detectDragGestures(onDragStart = { start -> previous = start; end = start }, onDragEnd = { draw(end) }) { change, _ ->
                end = change.position
                val now = SystemClock.uptimeMillis()
                if (now - sent >= 34) { draw(end); sent = now }
                change.consume()
            }
        } else Modifier)) {
            for (stroke in strokes) drawLine(Color(0xFFE7468E),
                start = Offset(stroke.fromX * size.width, stroke.fromY * size.height),
                end = Offset(stroke.toX * size.width, stroke.toY * size.height),
                strokeWidth = 3.dp.toPx(), cap = StrokeCap.Round)
        }
    }
}

@Composable
private fun CallVideo(
    engine: VideocallsRoom,
    track: VideoTrack,
    modifier: Modifier,
    mirror: Boolean,
    onAspect: (Float) -> Unit,
) {
    val currentAspect by rememberUpdatedState(onAspect)
    key(engine, track) {
        AndroidView(
            factory = { CallVideoTexture(it, engine.eglContext, track) { aspect -> currentAspect(aspect) } },
            modifier = modifier,
            update = { it.setMirror(mirror) },
            onRelease = { it.release() },
        )
    }
}

// TextureView keeps WebRTC frames in the same clipped, transformed layer as the call UI.
private class CallVideoTexture(
    context: Context,
    eglContext: EglBase.Context,
    private val track: VideoTrack,
    onAspect: (Float) -> Unit,
) : TextureView(context), TextureView.SurfaceTextureListener {
    private val renderer = SurfaceEglRenderer("CallVideo")

    init {
        renderer.init(eglContext, object : RendererCommon.RendererEvents {
            override fun onFirstFrameRendered() = Unit

            override fun onFrameResolutionChanged(width: Int, height: Int, rotation: Int) {
                if (width > 0 && height > 0) {
                    val aspect = if (rotation % 180 == 0) width.toFloat() / height else height.toFloat() / width
                    post { onAspect(aspect) }
                }
            }
        }, EglBase.CONFIG_PLAIN, GlRectDrawer())
        surfaceTextureListener = this
        runCatching { track.addSink(renderer) }
    }

    fun setMirror(mirror: Boolean) = renderer.setMirror(mirror)

    fun release() {
        runCatching { track.removeSink(renderer) }
        renderer.release()
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
        onSurfaceTextureSizeChanged(surface, width, height)
        renderer.createEglSurface(surface)
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
        if (width > 0 && height > 0) renderer.setLayoutAspectRatio(width.toFloat() / height)
    }

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        val released = CountDownLatch(1)
        renderer.releaseEglSurface(released::countDown)
        ThreadUtils.awaitUninterruptibly(released)
        return true
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
}
