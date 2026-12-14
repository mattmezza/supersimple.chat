package chat.supersimple.app.call

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.CallEnd
import androidx.compose.material.icons.outlined.MicOff
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.OpenInFull
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.github.mattmezza.videocalls.android.TrackKind
import com.github.mattmezza.videocalls.android.VideocallsRoom
import org.webrtc.VideoTrack
import kotlin.math.roundToInt

@Composable
internal fun ParticipantGrid(
    ids: List<String>,
    video: Boolean,
    tile: @Composable (String, Modifier) -> Unit,
) {
    if (ids.isEmpty()) return
    val gap = 8.dp
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val wide = maxWidth > maxHeight && maxWidth >= 480.dp
        val columns = when {
            ids.size == 1 -> 1
            video && ids.size == 2 && !wide -> 1
            video && wide && maxWidth >= 600.dp && ids.size >= 3 -> 3
            !video && maxWidth >= 350.dp && ids.size >= 5 -> 3
            else -> 2
        }
        val featured = video && columns == 2 && ids.size == 3 && !wide
        val rows = if (featured) 2 else (ids.size + columns - 1) / columns
        val visibleRows = minOf(rows, when {
            wide && maxHeight < 320.dp -> 1
            ids.size <= 4 -> 2
            else -> 3
        })
        val tileHeight = if (video) {
            ((maxHeight - gap * (visibleRows - 1)) / visibleRows).coerceIn(minOf(maxHeight, 110.dp), maxHeight)
        } else minOf(maxHeight, if (ids.size <= 2) 140.dp else 104.dp)
        val gridWidth = when {
            video -> maxWidth
            ids.size == 1 -> 220.dp
            ids.size == 2 -> 400.dp
            else -> 630.dp
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            modifier = Modifier.widthIn(max = gridWidth).fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(gap),
            verticalArrangement = Arrangement.spacedBy(gap, Alignment.CenterVertically),
        ) {
            itemsIndexed(ids, key = { _, id -> id }, span = { index, _ ->
                GridItemSpan(if (featured && index == 0) columns else 1)
            }) { _, id -> tile(id, Modifier.height(tileHeight).fillMaxWidth()) }
        }
    }
}

@Composable
internal fun ParticipantStrip(ids: List<String>, height: Dp, tile: @Composable (String, Modifier) -> Unit) {
    LazyRow(Modifier.fillMaxWidth().height(height), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(ids, key = { it }) { id -> tile(id, Modifier.height(height).width(height * 1.5f)) }
    }
}

@Composable
internal fun ParticipantTile(
    engine: VideocallsRoom,
    track: VideoTrack?,
    name: String,
    microphone: Boolean,
    speaking: Boolean,
    mirror: Boolean,
    modifier: Modifier,
    onRemove: (() -> Unit)?,
) {
    val shape = RoundedCornerShape(14.dp)
    BoxWithConstraints(modifier.clip(shape).background(
        when {
            track != null -> Color.Black
            speaking -> MaterialTheme.colorScheme.tertiaryContainer
            else -> MaterialTheme.colorScheme.surfaceVariant
        }), contentAlignment = Alignment.Center) {
        if (track == null) {
            val initials = name.split(' ').take(2).mapNotNull { it.firstOrNull() }.joinToString("")
            if (maxHeight >= 68.dp) {
                Text(initials, Modifier.padding(bottom = 18.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = if (maxHeight >= 100.dp) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleMedium)
            }
        } else VideoViewport(engine, track, Modifier.fillMaxSize(), mirror)
        Row(Modifier.align(Alignment.BottomStart).padding(6.dp).clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surface).padding(horizontal = 6.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (!microphone) Icon(Icons.Outlined.MicOff, "Muted", Modifier.size(16.dp))
            Text(name, Modifier.padding(start = 4.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelMedium)
        }
        if (onRemove != null) {
            Box(Modifier.align(Alignment.TopEnd).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surface)) {
                CallButton(Icons.Outlined.MoreVert, "Remove $name", onRemove)
            }
        }
    }
}

@Composable
internal fun MinimizedCall(
    controller: CallController,
    view: CallView,
    title: String,
    position: Offset,
    onPosition: (Offset) -> Unit,
) {
    val currentPosition by rememberUpdatedState(position)
    val updatePosition by rememberUpdatedState(onPosition)
    BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 6.dp)) {
        val cardWidth = minOf(maxWidth, 252.dp)
        val cardHeight = minOf(maxHeight, 60.dp)
        if (cardWidth < 96.dp || cardHeight < 48.dp) return@BoxWithConstraints
        val density = LocalDensity.current
        val travelX = with(density) { (maxWidth - cardWidth).toPx() }
        val travelY = with(density) { (maxHeight - cardHeight).toPx() }
        Surface(
            modifier = Modifier.absoluteOffset {
                IntOffset((position.x * travelX).roundToInt(), (position.y * travelY).roundToInt())
            }.width(cardWidth).height(cardHeight).pointerInput(travelX, travelY) {
                var dragPosition = Offset.Zero
                detectDragGestures(onDragStart = { dragPosition = currentPosition }) { change, delta ->
                    change.consume()
                    dragPosition = Offset(
                        if (travelX > 0f) (dragPosition.x + delta.x / travelX).coerceIn(0f, 1f) else dragPosition.x,
                        if (travelY > 0f) (dragPosition.y + delta.y / travelY).coerceIn(0f, 1f) else dragPosition.y,
                    )
                    updatePosition(dragPosition)
                }
            },
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shadowElevation = 6.dp,
        ) {
            Row(Modifier.fillMaxSize().padding(start = if (cardWidth >= 200.dp) 8.dp else 0.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (cardWidth >= 200.dp) {
                    val preview = view.media.localScreen
                        ?: view.media.remoteVideo.firstOrNull { it.kind == TrackKind.SCREEN }?.track
                        ?: view.media.remoteVideo.firstOrNull()?.track
                        ?: view.media.localCamera
                    Box(Modifier.size(44.dp).clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
                        val engine = view.engine
                        if (preview != null && engine != null) {
                            VideoViewport(engine, preview, Modifier.fillMaxSize(),
                                mirror = preview == view.media.localCamera && view.media.frontCamera && view.mirrorLocalVideo,
                                zoomEnabled = false)
                        } else Icon(Icons.Outlined.Call, null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
                    }
                }
                Column(Modifier.weight(1f).padding(start = 8.dp)) {
                    Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
                    Text(status(view), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                }
                CallButton(Icons.Outlined.OpenInFull, "Return to call", { controller.minimize(false) })
                CallButton(Icons.Outlined.CallEnd, "Leave call", controller::leave, tint = MaterialTheme.colorScheme.error)
            }
        }
    }
}
