package dev.echo.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import dev.echo.data.local.*
import dev.echo.ui.icons.DragHandle
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/** Height of a row that can be dragged. Every row has it, so an offset maps to a position. */
val ReorderHeight = 68.dp

/** How many rows the row at [i] makes way while the one at [from] hovers over [to]. */
fun displaced(i: Int, from: Int, to: Int): Int =
    when {
        from < 0 || i == from -> 0
        i in (from + 1)..to -> -1
        i in to until from -> 1
        else -> 0
    }

fun <T> List<T>.moved(from: Int, to: Int): List<T> =
    if (from !in indices || to !in indices) this
    else toMutableList().apply { add(to, removeAt(from)) }

/** One drag in a list whose first draggable row is lazy item number [lead]. */
@Stable
class Reorder(val list: LazyListState, private val row: Float, private val lead: Int) {
    var dragged by mutableIntStateOf(-1)
    var offset by mutableFloatStateOf(0f)

    fun target(count: Int) =
        if (dragged < 0) -1
        else (dragged + (offset / row).roundToInt()).coerceIn(0, (count - 1).coerceAtLeast(0))

    /** True while the dragged row pushes outward at an edge of the visible part of the list. */
    fun pushesEdge(count: Int, dy: Float): Boolean {
        val shown = list.layoutInfo.visibleItemsInfo
        val at = target(count) + lead
        return shown.isNotEmpty() &&
            (dy > 0 && at >= shown.last().index || dy < 0 && at <= shown.first().index)
    }

    fun shift(i: Int, count: Int) = displaced(i, dragged, target(count)) * row
}

@Composable
fun rememberReorder(list: LazyListState, lead: Int = 0): Reorder {
    val row = with(LocalDensity.current) { ReorderHeight.toPx() }
    return remember(list, row, lead) { Reorder(list, row, lead) }
}

/** Lifts the dragged row and slides the others out of its way. */
@Composable
fun Modifier.reorderRow(state: Reorder, i: Int, count: Int): Modifier {
    val motion = Pref.current.motionEnabled()
    val goal by remember(state, i, count) { derivedStateOf { state.shift(i, count) } }
    val lifted by remember(state, i) { derivedStateOf { state.dragged == i } }
    val slide =
        animateFloatAsState(
            goal,
            if (motion) spring(.82f, 520f) else snap(),
            label = "Make way",
        )
    val lift =
        animateFloatAsState(
            if (lifted && motion) 1f else 0f,
            spring(.7f, 600f),
            label = "Lift",
        )
    return zIndex(if (lifted) 1f else 0f).graphicsLayer {
        translationY =
            when {
                state.dragged == i -> state.offset
                // The list is already in its new order here, so rows must not slide back.
                state.dragged < 0 -> 0f
                else -> slide.value
            }
        scaleX = 1f + .025f * lift.value
        scaleY = scaleX
        shadowElevation = 14.dp.toPx() * lift.value
    }
}

@Composable
fun ReorderHandle(state: Reorder, i: Int, count: Int, drop: (Int, Int) -> Unit) {
    val scope = rememberCoroutineScope()
    val feedback = LocalHapticFeedback.current
    val haptic = Pref.current[Keys.haptic] != false
    val move by rememberUpdatedState(drop)
    Icon(
        Icons.Rounded.DragHandle,
        "Drag to reorder",
        Modifier.size(46.dp)
            .semantics {
                customActions = buildList {
                    if (i > 0)
                        add(
                            CustomAccessibilityAction("Move up") {
                                move(i, i - 1)
                                true
                            }
                        )
                    if (i < count - 1)
                        add(
                            CustomAccessibilityAction("Move down") {
                                move(i, i + 1)
                                true
                            }
                        )
                }
            }
            .pointerInput(state, i, count, haptic) {
                detectVerticalDragGestures(
                    onDragStart = {
                        state.offset = 0f
                        state.dragged = i
                        if (haptic) feedback.performHapticFeedback(HapticFeedbackType.LongPress)
                    },
                    onDragCancel = { state.dragged = -1 },
                    onDragEnd = {
                        val to = state.target(count)
                        state.dragged = -1
                        if (to != i) move(i, to)
                    },
                ) { change, dy ->
                    change.consume()
                    val before = state.target(count)
                    state.offset += dy
                    if (haptic && state.target(count) != before)
                        feedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    // Scrolling moves the row with the list, so add it back to stay under the
                    // finger.
                    if (state.pushesEdge(count, dy))
                        scope.launch { state.offset += state.list.scrollBy(dy) }
                }
            }
            .padding(9.dp),
        tint = Dim,
    )
}
