package dev.echo.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import dev.echo.data.local.motionEnabled
import dev.echo.domain.usecase.Shelf
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Lists shorter than this scroll fast enough by hand. */
private const val FAST_SCROLL_ROWS = 40

/** What the bubble shows for a row: the part of the sort order it belongs to. */
fun Shelf.landmark(sort: String, zone: ZoneId = ZoneId.systemDefault()): String =
    when (sort) {
        "Alphabetical" ->
            title.trim().firstOrNull()?.let { if (it.isLetter()) it.uppercase() else "#" } ?: "#"
        "Most Played" -> "$plays plays"
        "Duration" -> clock(duration)
        "Year" -> cover?.year?.takeIf { it > 0 }?.toString() ?: "No year"
        else ->
            if (added > 0)
                DateTimeFormatter.ofPattern("MMM yyyy", Locale.getDefault())
                    .format(Instant.ofEpochMilli(added).atZone(zone))
            else ""
    }

/** The row a thumb at [part] of the track stands for. */
fun fastRow(part: Float, count: Int) =
    if (count <= 0) 0 else (part.coerceIn(0f, 1f) * (count - 1)).toInt()

/** A thumb at the right edge that appears while a long list moves and can be dragged. */
@Composable
fun BoxScope.FastScroll(
    count: Int,
    first: () -> Int,
    visible: () -> Int,
    moving: () -> Boolean,
    label: (Int) -> String,
    jump: suspend (Int) -> Unit,
) {
    if (count < FAST_SCROLL_ROWS) return
    val scope = rememberCoroutineScope()
    val motion = Pref.current.motionEnabled()
    var part by remember { mutableFloatStateOf(-1f) }
    val dragging by remember { derivedStateOf { part >= 0f } }
    var awake by remember { mutableStateOf(false) }
    val active by remember { derivedStateOf { moving() || part >= 0f } }
    LaunchedEffect(active) {
        if (active) awake = true
        else {
            delay(1200)
            awake = false
        }
    }
    val shown by
        animateFloatAsState(
            if (awake) 1f else 0f,
            if (motion) tween(180) else snap(),
            label = "Fast scroll",
        )
    // Gone means gone: an invisible strip must not take taps from the row menus under it.
    if (!awake && shown == 0f) return
    val scrollLabel = "Scroll quickly"
    BoxWithConstraints(
        Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(180.dp).padding(vertical = 10.dp)
    ) {
        val height = constraints.maxHeight.toFloat()
        val thumb = 52.dp
        val room = with(LocalDensity.current) { height - thumb.toPx() }.coerceAtLeast(1f)
        fun place() =
            if (part >= 0f) part
            else (first().toFloat() / (count - visible()).coerceAtLeast(1)).coerceIn(0f, 1f)
        Row(
            Modifier.align(Alignment.TopEnd).graphicsLayer {
                translationY = place() * room
                alpha = shown
                translationX = (1f - shown) * 18.dp.toPx()
            },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (dragging)
                Text(
                    label(fastRow(part, count)),
                    Modifier.padding(end = 10.dp)
                        .shadow(8.dp, CircleShape)
                        .background(Accent)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    color = OnAccent,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            Box(
                Modifier.size(24.dp, thumb)
                    .systemGestureExclusion()
                    .semantics { contentDescription = scrollLabel }
                    .pointerInput(count, room) {
                        detectVerticalDragGestures(
                            onDragStart = { part = place() },
                            onDragEnd = { part = -1f },
                            onDragCancel = { part = -1f },
                        ) { change, dy ->
                            change.consume()
                            part = (part + dy / room).coerceIn(0f, 1f)
                            val row = fastRow(part, count)
                            scope.launch { jump(row) }
                        }
                    },
                contentAlignment = Alignment.CenterEnd,
            ) {
                Box(
                    Modifier.padding(end = 5.dp)
                        .size(if (dragging) 8.dp else 5.dp, thumb)
                        .clip(CircleShape)
                        .background(Accent.copy(if (dragging) 1f else .75f))
                )
            }
        }
    }
}
