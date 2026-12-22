@file:OptIn(
    androidx.compose.animation.ExperimentalSharedTransitionApi::class,
    androidx.compose.foundation.ExperimentalFoundationApi::class,
)

package dev.echo.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import dev.echo.data.local.Keys
import dev.echo.data.local.motionEnabled
import dev.echo.ui.icons.Home
import dev.echo.ui.icons.LibraryMusic
import dev.echo.ui.icons.Search
import kotlinx.coroutines.delay

data class PlayerMotion(
    val art: Modifier,
    val metadata: Modifier,
    val favorite: Modifier,
    val playback: Modifier,
)

@Composable
fun SharedTransitionScope.playerMotion(visibility: AnimatedVisibilityScope): PlayerMotion {
    if (!Pref.current.motionEnabled()) return PlayerMotion(Modifier, Modifier, Modifier, Modifier)
    // The player transition is seeked by PlayerSheet, which owns the spring, so the bounds move
    // linearly with its progress.
    val physics = BoundsTransform { _, _ -> tween(SHEET_MS, easing = LinearEasing) }
    return PlayerMotion(
        Modifier.sharedElement(
            rememberSharedContentState("cover"),
            visibility,
            boundsTransform = physics,
        ),
        Modifier.sharedBounds(
            rememberSharedContentState("metadata"),
            visibility,
            boundsTransform = physics,
        ),
        Modifier.sharedElement(
            rememberSharedContentState("favorite"),
            visibility,
            boundsTransform = physics,
        ),
        Modifier.sharedBounds(
            rememberSharedContentState("play"),
            visibility,
            boundsTransform = physics,
        ),
    )
}

/** Fades content out toward the top and bottom edges, so lines never end in a hard cut. */
fun Modifier.fadingEdges(top: Dp, bottom: Dp): Modifier =
    graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            val h = size.height.coerceAtLeast(1f)
            val start = (top.toPx() / h).coerceIn(0f, .5f)
            val end = (1f - bottom.toPx() / h).coerceIn(.5f, 1f)
            drawRect(
                Brush.verticalGradient(
                    0f to Color.Transparent,
                    start to Color.Black,
                    end to Color.Black,
                    1f to Color.Transparent,
                ),
                blendMode = BlendMode.DstIn,
            )
        }

@Composable
fun Modifier.cardPress(onLongClick: (() -> Unit)? = null, onClick: () -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    return pressMotion(source, .96f)
        .combinedClickable(
            interactionSource = source,
            indication = LocalIndication.current,
            onLongClick = onLongClick,
            onClick = onClick,
        )
}

@Composable
fun Modifier.arrive(index: Int): Modifier {
    if (!Pref.current.motionEnabled() || index >= 9) return this
    val amount = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        delay(28L * index)
        amount.animateTo(1f, spring(.9f, 380f))
    }
    return graphicsLayer {
        alpha = amount.value
        translationY = (1f - amount.value) * 18.dp.toPx()
    }
}

@Composable
fun Navigation(routes: Routes) {
    val titles = orderedNames(Pref.current[Keys.navOrder], defaultTabs)
    val filled = listOf(Icons.Rounded.Home, Icons.Rounded.Search, Icons.Rounded.LibraryMusic)
    val outlined = listOf(Icons.Outlined.Home, Icons.Outlined.Search, Icons.Outlined.LibraryMusic)
    BoxWithConstraints(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        val cell = maxWidth / 3
        val left by
            animateDpAsState(
                cell * titles.indexOf(defaultTabs[routes.tab]) + (cell - 68.dp) / 2,
                if (Pref.current.motionEnabled()) spring(.78f, 380f) else snap(),
                label = "Navigation pill",
            )
        Box(
            Modifier.graphicsLayer { translationX = left.toPx() }
                .size(68.dp, 34.dp)
                .clip(CircleShape)
                .background(Accent.copy(.19f))
        )
        Row(Modifier.fillMaxWidth()) {
            titles.forEach { title ->
                val i = defaultTabs.indexOf(title)
                val active = i == routes.tab
                val color by
                    animateColorAsState(
                        if (active) Accent else Dim,
                        if (Pref.current.motionEnabled()) tween(180) else snap(),
                        label = "Tab",
                    )
                val source = remember { MutableInteractionSource() }
                Column(
                    Modifier.weight(1f).pressMotion(source, .92f).clip(CircleShape).selectable(
                        active,
                        interactionSource = source,
                        indication = LocalIndication.current,
                        role = Role.Tab,
                    ) {
                        routes.detail = null
                        routes.folder = ""
                        routes.tab = i
                    },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(Modifier.height(34.dp), contentAlignment = Alignment.Center) {
                        Icon(
                            if (active) filled[i] else outlined[i],
                            null,
                            Modifier.size(25.dp),
                            tint = color,
                        )
                    }
                    Text(
                        title,
                        Modifier.padding(top = 4.dp),
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        color = color,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                    )
                }
            }
        }
    }
}

// Enter one page at a time so switching tabs never keeps two active library collectors.
@Composable
fun Modifier.pageEntrance(): Modifier {
    if (!Pref.current.motionEnabled()) return this
    val phase = remember { Animatable(0f) }
    LaunchedEffect(Unit) { phase.animateTo(1f, tween(180, easing = FastOutSlowInEasing)) }
    return graphicsLayer {
        alpha = .5f + .5f * phase.value
        translationY = 9.dp.toPx() * (1f - phase.value)
    }
}

fun Modifier.edgeFade(state: LazyListState): Modifier =
    graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithCache {
            val width = 17.dp.toPx()
            val left = Brush.horizontalGradient(listOf(Color.Transparent, Color.Black), 0f, width)
            val right =
                Brush.horizontalGradient(
                    listOf(Color.Black, Color.Transparent),
                    size.width - width,
                    size.width,
                )
            val rtl = layoutDirection == LayoutDirection.Rtl
            onDrawWithContent {
                drawContent()
                if (if (rtl) state.canScrollForward else state.canScrollBackward)
                    drawRect(left, blendMode = BlendMode.DstIn)
                if (if (rtl) state.canScrollBackward else state.canScrollForward)
                    drawRect(right, blendMode = BlendMode.DstIn)
            }
        }
