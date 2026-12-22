package dev.echo.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.gestures.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import dev.echo.data.local.*
import dev.echo.domain.usecase.Listen
import kotlin.math.abs
import kotlinx.coroutines.*

/** Length of every player enter, exit and shared-bounds spec; the sheet seeks through it. */
const val SHEET_MS = 400

/**
 * Fades run over the part of the drag nearest the mini player: [Early] finishes in the first 40 %
 * of a transition and [Late] starts in its last 40 %, so opening and closing mirror.
 */
val Early = Easing { (it / .4f).coerceAtMost(1f) }
val Late = Easing { ((it - .6f) / .4f).coerceAtLeast(0f) }

/** Pure rules for the mini player to Now Playing gesture, kept apart so they can be tested. */
object SheetPhysics {
    /** A released sheet within this share of its travel from where it started goes back. */
    const val THRESHOLD = .15f

    /** Progress after a vertical drag of [dy] pixels. Dragging up (negative dy) opens. */
    fun drag(progress: Float, dy: Float, travel: Float): Float =
        if (travel <= 0f) progress else (progress - dy / travel).coerceIn(0f, 1f)

    /**
     * Whether a released sheet comes to rest open. A fling faster than [fling] px/s wins (negative
     * [velocity] is upward); otherwise the sheet must have moved past [THRESHOLD] from where the
     * drag started ([fromOpen]).
     */
    fun settle(fromOpen: Boolean, progress: Float, velocity: Float, fling: Float): Boolean =
        when {
            velocity <= -fling -> true
            velocity >= fling -> false
            fromOpen -> progress > 1f - THRESHOLD
            else -> progress > THRESHOLD
        }

    /** How far the player transition has run from its current state toward the other one. */
    fun fraction(progress: Float, fromOpen: Boolean): Float =
        (if (fromOpen) 1f - progress else progress).coerceIn(0f, 1f)

    /** Spring start velocity in progress per second for a finger velocity in px/s. */
    fun velocity(velocity: Float, travel: Float): Float =
        if (travel <= 0f) 0f else -velocity / travel
}

/**
 * The Now Playing expansion: one progress value, 0 for the mini player and 1 for the full player,
 * driven by the finger and settled by a spring. The player transition seeks to it, so the cover,
 * title and controls morph by the same amount. [goal] mirrors [Routes.player].
 */
@Stable
class PlayerSheet(private val scope: CoroutineScope) {
    private val fraction = mutableFloatStateOf(0f)
    val progress: State<Float>
        get() = fraction

    /** False while dragging or settling; the transition commits to [goal] once this is true. */
    var resting by mutableStateOf(true)
        private set

    var goal = false
        private set

    var dragging = false
        private set

    /** Pixels between the top of the mini player and the top of the screen. */
    var travel = 0f

    /** Reduce motion off: the sheet follows the finger and springs. On: it snaps on release. */
    var animated = true

    /** Called when a gesture decides where the sheet goes, to update [Routes.player]. */
    var onGoal: (Boolean) -> Unit = {}

    private var fromOpen = false
    private var position = 0f
    private var job: Job? = null

    fun startDrag() {
        job?.cancel()
        dragging = true
        // With reduce motion nothing moves until release, so the transition is not started.
        if (animated) resting = false
        fromOpen = goal
        position = if (animated) progress.value else if (goal) 1f else 0f
    }

    fun dragBy(dy: Float) {
        if (!dragging) return
        position = SheetPhysics.drag(position, dy, travel.takeIf { it > 0f } ?: 1600f)
        // Pointer moves can arrive faster than vsync. Share one snapshot value per frame.
        if (animated) fraction.floatValue = position
    }

    /** Ends a drag with the finger's vertical [velocity] in px/s and [fling] as the threshold. */
    fun release(velocity: Float, fling: Float) {
        if (!dragging) return
        dragging = false
        val open = SheetPhysics.settle(fromOpen, position, velocity, fling)
        settle(open, SheetPhysics.velocity(velocity, travel))
        onGoal(open)
    }

    /** Opens or closes, starting the spring at [velocity] progress per second. */
    fun settle(open: Boolean, velocity: Float = 0f) {
        goal = open
        job?.cancel()
        val target = if (open) 1f else 0f
        if (!animated) {
            fraction.floatValue = target
            resting = true
            return
        }
        resting = false
        job =
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                animate(fraction.floatValue, target, velocity, spring(.86f, 360f)) { value, _ ->
                    fraction.floatValue = value.coerceIn(0f, 1f)
                }
                fraction.floatValue = target
                resting = true
            }
    }
}

/** Remembers where the mini player sits, so a drag moves the sheet one pixel per pixel. */
fun Modifier.sheetAnchor(sheet: PlayerSheet): Modifier = onGloballyPositioned {
    val top = it.positionInRoot().y
    if (top > 0f) sheet.travel = top
}

/**
 * The mini player's drag: after the touch slop it locks to one axis. Vertical moves the sheet,
 * horizontal skips tracks (unless swipe-to-skip is off). Taps fall through to the clickable placed
 * before this modifier.
 */
@Composable
fun Modifier.miniGestures(audio: Listen, sheet: PlayerSheet): Modifier {
    val prefs = Pref.current
    val skip = prefs[Keys.skipSwipe] != false
    val haptic = prefs[Keys.haptic] != false
    val animated = prefs.motionEnabled()
    val feedback = LocalHapticFeedback.current
    val shift = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    return graphicsLayer { translationX = shift.value }
        .pointerInput(audio, sheet, skip, haptic, animated) {
            val distance = 64.dp.toPx()
            val fling = 500.dp.toPx()
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                var dx = 0f
                var dy = 0f
                var axis: DriveAxis? = null
                var lifted = false
                val tracker = VelocityTracker()
                tracker.addPosition(down.uptimeMillis, Offset.Zero)
                // If the mini player leaves mid-drag, the sheet must not stay held.
                try {
                    while (true) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                        if (change == null) break
                        if (!change.pressed) {
                            if (axis != null) change.consume()
                            lifted = true
                            break
                        }
                        if (axis == null && change.isConsumed) break
                        val delta = change.positionChange()
                        dx += delta.x
                        dy += delta.y
                        if (axis == null) {
                            axis = DriveGestures.axis(dx, dy, viewConfiguration.touchSlop)
                            if (axis == DriveAxis.Horizontal && !skip) break
                            if (axis == DriveAxis.Vertical) {
                                sheet.startDrag()
                                sheet.dragBy(dy)
                            }
                        } else if (axis == DriveAxis.Vertical) sheet.dragBy(delta.y)
                        if (axis == DriveAxis.Vertical) {
                            change.consume()
                            tracker.addPosition(change.uptimeMillis, Offset(0f, dy))
                        }
                        if (axis == DriveAxis.Horizontal) {
                            change.consume()
                            if (animated) {
                                val target = dx.coerceIn(-180.dp.toPx(), 180.dp.toPx()) * .30f
                                scope.launch { shift.snapTo(target) }
                            }
                        }
                    }
                    when (axis) {
                        DriveAxis.Vertical ->
                            sheet.release(if (lifted) tracker.calculateVelocity().y else 0f, fling)
                        DriveAxis.Horizontal -> {
                            scope.launch { shift.animateTo(0f, spring(.72f, 340f)) }
                            if (lifted && abs(dx) > distance) {
                                if (haptic)
                                    feedback.performHapticFeedback(HapticFeedbackType.LongPress)
                                if (dx > 0) audio.previous() else audio.next()
                            }
                        }
                        null -> {}
                    }
                } finally {
                    if (axis == DriveAxis.Vertical) sheet.release(0f, fling)
                }
            }
        }
}

/**
 * Drag down on the full player's header or cover to close it, following the finger. Only starts
 * while [atTop] says the page is scrolled to the top; upward drags then scroll as before.
 */
fun Modifier.sheetDrag(sheet: PlayerSheet, atTop: () -> Boolean): Modifier =
    pointerInput(sheet) {
        val fling = 500.dp.toPx()
        var moving = false
        var total = 0f
        val tracker = VelocityTracker()
        try {
            detectVerticalDragGestures(
                onDragStart = {
                    moving = false
                    total = 0f
                    tracker.resetTracking()
                },
                onDragEnd = { if (moving) sheet.release(tracker.calculateVelocity().y, fling) },
                onDragCancel = { if (moving) sheet.release(0f, fling) },
            ) { change, dy ->
                if (moving || (atTop() && dy > 0)) {
                    change.consume()
                    if (!moving) {
                        moving = true
                        sheet.startDrag()
                    }
                    total += dy
                    tracker.addPosition(change.uptimeMillis, Offset(0f, total))
                    sheet.dragBy(dy)
                }
            }
        } finally {
            // Leaving composition mid-drag (the track went away) must not leave the sheet held.
            if (moving) sheet.release(0f, fling)
        }
    }
