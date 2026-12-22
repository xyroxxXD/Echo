package dev.echo.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.*
import dev.echo.data.local.*
import kotlin.math.*

@Composable
fun Backdrop(t: Track?, preview: Boolean = false, content: @Composable () -> Unit) {
    val p = Pref.current
    val mode = if (p.playerStyle() == "Liquid Glass") "Blur" else p.backgroundStyle()
    val blurred = mode == "Blur"
    val ambient = mode == "Flow"
    val base = MaterialTheme.colorScheme.background
    val tint = if (mode == "Solid") base else Tint.current
    val gradient = Brush.verticalGradient(0f to tint, .58f to lerp(tint, base, .52f), 1f to base)
    Box(Modifier.fillMaxSize().clipToBounds().background(gradient)) {
        if (t != null && (blurred || ambient)) {
            SoftCover(
                t,
                Modifier.matchParentSize(),
                if (!blurred) .12f else if (base.luminance() > .5f) .16f else .22f,
            )
            Box(
                Modifier.matchParentSize()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, base.copy(.72f))))
            )
        }
        if (tint.mutedCover() && p.dynamicArtwork() && mode != "Solid")
            AmbientMesh(Modifier.matchParentSize())
        if (ambient)
            ColorFlow(
                Modifier.matchParentSize(),
                (preview || LocalPlaying.current) && p.motionEnabled(),
            )
        content()
    }
}

@Composable
fun Transport(icon: ImageVector, label: String, primary: Boolean = false, onClick: () -> Unit) {
    val style = Pref.current.playerStyle()
    val expressive = style == "Expressive"
    val glass = style == "Liquid Glass"
    val source = remember { MutableInteractionSource() }
    val compact = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 380
    val w =
        when {
            primary && expressive && !compact -> 94
            primary -> if (compact) 62 else 72
            expressive && !compact -> 60
            else -> 48
        }
    // The main button is a squircle while paused and relaxes into a circle (or pill) while playing.
    val playing = primary && label == "Pause"
    val radius by
        animateDpAsState(
            if (!primary) 48.dp else if (playing) 34.dp else 21.dp,
            spring(dampingRatio = .65f, stiffness = 400f),
            label = "Play shape",
        )
    val shape = RoundedCornerShape(radius)
    val color =
        when {
            glass && !primary -> Ink.copy(.12f)
            primary -> Accent
            expressive -> Accent.copy(.16f)
            else -> Color.Transparent
        }
    Box(
        Modifier.size(w.dp, if (primary) 68.dp else 52.dp)
            .pressMotion(source)
            .clip(shape)
            .background(color)
            .then(if (glass) Modifier.border(1.dp, Ink.copy(.20f), shape) else Modifier)
            .clickable(
                interactionSource = source,
                indication = LocalIndication.current,
                role = androidx.compose.ui.semantics.Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            label,
            Modifier.size(if (primary) 44.dp else 32.dp),
            tint = if (primary) OnAccent else Ink,
        )
    }
}

/** A point drawn on the timeline: a hot cue, or a chapter start when [chapter] is set. */
data class Marker(val position: Long, val color: Color, val chapter: Boolean = false)

/**
 * The seek bar for every player style. Markers sit on top of it, and a long press reports the
 * pressed position (the caller cancels the seek the slider would otherwise make on release).
 */
@Composable
fun TimelineSlider(
    track: Track,
    playing: Boolean,
    position: Long,
    duration: Long,
    drag: (Float) -> Unit,
    finish: () -> Unit,
    markers: List<Marker> = emptyList(),
    hold: ((Long) -> Unit)? = null,
    moved: (Boolean) -> Unit = {},
) {
    val limit = duration.coerceAtLeast(1)
    val currentHold by rememberUpdatedState(hold)
    val currentMoved by rememberUpdatedState(moved)
    Box(
        Modifier.fillMaxWidth().pointerInput(limit) {
            awaitEachGesture {
                val down =
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                // Runs before the slider sees the event, so the caller knows tap from drag on
                // release.
                currentMoved(false)
                val released =
                    withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            if (
                                (change.position - down.position).getDistance() >
                                    viewConfiguration.touchSlop
                            ) {
                                currentMoved(true)
                                break
                            }
                        }
                    }
                val onHold = currentHold
                if (released == null && onHold != null) {
                    val inset = 2.5.dp.toPx()
                    val fraction =
                        ((down.position.x - inset) / (size.width - 2 * inset)).coerceIn(0f, 1f)
                    onHold((fraction * limit).toLong())
                }
            }
        }
    ) {
        TimelineBody(track, playing, position, duration, drag, finish)
        if (markers.isNotEmpty())
            Canvas(Modifier.matchParentSize()) {
                val inset = 2.5.dp.toPx()
                val width = size.width - 2 * inset
                markers.forEach { m ->
                    val x = inset + width * (m.position.toFloat() / limit).coerceIn(0f, 1f)
                    if (m.chapter) {
                        drawLine(
                            m.color,
                            Offset(x, center.y - 9.dp.toPx()),
                            Offset(x, center.y + 9.dp.toPx()),
                            2.dp.toPx(),
                            StrokeCap.Round,
                        )
                    } else {
                        drawCircle(m.color, 4.5.dp.toPx(), Offset(x, 5.dp.toPx()))
                        drawLine(
                            m.color,
                            Offset(x, 5.dp.toPx()),
                            Offset(x, size.height - 5.dp.toPx()),
                            1.5.dp.toPx(),
                        )
                    }
                }
            }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimelineBody(
    track: Track,
    playing: Boolean,
    position: Long,
    duration: Long,
    drag: (Float) -> Unit,
    finish: () -> Unit,
) {
    val style = Pref.current.playerStyle()
    val context = LocalContext.current
    val vm = VM.current
    val waveform = style == "SoundCloud"
    val wave = style == "Expressive"
    val animate = Pref.current.motionEnabled()
    var peaks by remember(track.uri, track.stamp, waveform) { mutableStateOf<FloatArray?>(null) }
    LaunchedEffect(track.uri, track.stamp, waveform) { if (waveform) peaks = vm.peaks(track) }
    val limit = duration.coerceAtLeast(1).toFloat()
    val progress = (position / limit).coerceIn(0f, 1f)
    if (!wave && (!waveform || peaks == null)) {
        Slider(position.toFloat(), drag, valueRange = 0f..limit, onValueChangeFinished = finish)
        return
    }
    val amplitude =
        animateFloatAsState(
            if (playing && wave) 1f else 0f,
            spring(.85f, 180f),
            label = "Wave height",
        )
    val phase =
        if (playing && wave && animate)
            rememberInfiniteTransition(label = "Playback")
                .animateFloat(
                    0f,
                    2f * PI.toFloat(),
                    infiniteRepeatable(tween(1100, easing = LinearEasing)),
                    label = "Wave phase",
                )
        else null
    val active = Accent
    val quiet = Ink.copy(.28f)
    // Reused across frames: the wave redraws at the display rate while playing.
    val path = remember { Path() }
    Slider(
        position.toFloat(),
        drag,
        Modifier.height(if (waveform) 82.dp else 48.dp),
        valueRange = 0f..limit,
        onValueChangeFinished = finish,
        thumb = {
            Box(Modifier.size(5.dp, if (waveform) 74.dp else 25.dp).background(active, CircleShape))
        },
        track = {
            Canvas(Modifier.fillMaxWidth().height(if (waveform) 72.dp else 26.dp)) {
                val x = size.width * progress
                val y = center.y
                val data = peaks
                if (waveform && data != null) {
                    val n = (size.width / 3.5.dp.toPx()).toInt().coerceIn(1, data.size)
                    for (i in 0 until n) {
                        val px = (i + .5f) * size.width / n
                        var peak = 0f
                        for (j in (i * data.size / n) until ((i + 1) * data.size / n)) peak =
                            max(peak, data[j])
                        val h = max(1.dp.toPx(), peak * y * .94f)
                        drawLine(
                            if (px <= x) active else quiet,
                            Offset(px, y - h),
                            Offset(px, y + h),
                            2.dp.toPx(),
                            StrokeCap.Round,
                        )
                    }
                } else {
                    val gap = 6.dp.toPx()
                    path.rewind()
                    val a = amplitude.value * 5.dp.toPx()
                    val angle = phase?.value ?: 0f
                    val k = (2 * PI / 36.dp.toPx()).toFloat()
                    for (i in 0..size.width.toInt() step 2) {
                        val dy = y + a * sin(k * i - angle)
                        if (i == 0) path.moveTo(0f, dy) else path.lineTo(i.toFloat(), dy)
                    }
                    val widthPx = size.width
                    val stroke = Stroke(3.dp.toPx(), cap = StrokeCap.Round)
                    if (x + gap < widthPx)
                        clipRect(left = x + gap) {
                            drawPath(path, active.copy(.38f), style = stroke)
                        }
                    if (x > gap)
                        clipRect(right = x - gap) {
                            drawPath(
                                path,
                                active,
                                style = Stroke(4.dp.toPx(), cap = StrokeCap.Round),
                            )
                        }
                }
            }
        },
    )
}
