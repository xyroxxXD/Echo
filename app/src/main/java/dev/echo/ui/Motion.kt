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
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridItemScope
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import dev.echo.data.local.Keys
import dev.echo.data.local.Track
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

/** Where the visible page sits: its place in the tab bar, and whether a collection is open. */
class PageTrail {
    private var place = 0
    private var deep = false
    private var started = false

    /** Records the page now shown and returns how it should enter, relative to the last one. */
    fun visit(place: Int, deep: Boolean): PageEntry {
        val entry =
            when {
                !started -> PageEntry.Rise
                deep != this.deep -> if (deep) PageEntry.Open else PageEntry.Close
                place > this.place -> PageEntry.Forward
                place < this.place -> PageEntry.Backward
                else -> PageEntry.Rise
            }
        this.place = place
        this.deep = deep
        started = true
        return entry
    }
}

enum class PageEntry {
    Rise,
    Forward,
    Backward,
    Open,
    Close,
}

// Enter one page at a time so switching tabs never keeps two active library collectors. Tabs come
// in from their side of the bar; a collection grows open and its list settles back behind it.
@Composable
fun Modifier.pageEntrance(entry: PageEntry = PageEntry.Rise): Modifier {
    if (!Pref.current.motionEnabled()) return this
    val phase = remember { Animatable(0f) }
    LaunchedEffect(Unit) { phase.animateTo(1f, tween(260, easing = EnterEasing)) }
    return graphicsLayer {
        val left = 1f - phase.value
        alpha = (.25f + phase.value).coerceAtMost(1f)
        when (entry) {
            PageEntry.Rise -> translationY = 9.dp.toPx() * left
            PageEntry.Forward -> translationX = 44.dp.toPx() * left
            PageEntry.Backward -> translationX = -44.dp.toPx() * left
            PageEntry.Open -> {
                translationY = 36.dp.toPx() * left
                scaleX = 1f - .05f * left
                scaleY = scaleX
            }
            PageEntry.Close -> {
                scaleX = 1f + .035f * left
                scaleY = scaleX
            }
        }
    }
}

/** Starts fast and lands softly, so a page answers the tap at once. */
private val EnterEasing = CubicBezierEasing(.05f, .7f, .1f, 1f)

/** Full-screen pages such as Settings and Wrapped slide in from the side they lead to. */
@Composable
fun BoxScope.ScreenLayer(visible: Boolean, content: @Composable () -> Unit) {
    val motion = Pref.current.motionEnabled()
    AnimatedVisibility(
        visible,
        Modifier.matchParentSize(),
        enter =
            if (motion)
                fadeIn(tween(200)) + slideInHorizontally(tween(320, easing = EnterEasing)) { it / 5 }
            else EnterTransition.None,
        exit =
            if (motion)
                fadeOut(tween(170)) + slideOutHorizontally(tween(200, easing = Early)) { it / 6 }
            else ExitTransition.None,
        label = "Screen",
    ) {
        content()
    }
}

private val Glide = spring(.86f, 420f, IntOffset.VisibilityThreshold)

/** Rows glide to their new place when a list is sorted, filtered or loses an item. */
@Composable
fun Modifier.glide(scope: LazyItemScope): Modifier {
    if (!Pref.current.motionEnabled()) return this
    return with(scope) { animateItem(null, Glide, tween(120)) }
}

@Composable
fun Modifier.glide(scope: LazyGridItemScope): Modifier {
    if (!Pref.current.motionEnabled()) return this
    return with(scope) { animateItem(null, Glide, tween(120)) }
}

/** An icon that turns into the next one instead of switching, as play does into pause. */
@Composable
fun MorphIcon(icon: ImageVector, label: String, size: Dp, tint: Color) {
    if (!Pref.current.motionEnabled()) {
        Icon(icon, label, Modifier.size(size), tint = tint)
        return
    }
    AnimatedContent(
        icon to label,
        transitionSpec = {
            (scaleIn(spring(.55f, 520f), .45f) + fadeIn(tween(110))) togetherWith
                (scaleOut(tween(110), .45f) + fadeOut(tween(90))) using
                SizeTransform(clip = false)
        },
        contentAlignment = Alignment.Center,
        contentKey = { it.second },
        label = "Icon",
    ) { (shape, name) ->
        // Only the current icon speaks for the button while both are on screen.
        Icon(shape, name.takeIf { it == label }, Modifier.size(size), tint = tint)
    }
}

/** Carries the title and artist from one song to the next. */
@Composable
fun TrackChange(t: Track, modifier: Modifier = Modifier, content: @Composable (Track) -> Unit) {
    if (!Pref.current.motionEnabled()) {
        Box(modifier) { content(t) }
        return
    }
    AnimatedContent(
        t,
        modifier,
        transitionSpec = {
            (slideInVertically(tween(300, easing = EnterEasing)) { it / 2 } +
                fadeIn(tween(220, delayMillis = 60))) togetherWith
                (slideOutVertically(tween(180)) { -it / 3 } + fadeOut(tween(120))) using
                SizeTransform(clip = false)
        },
        contentKey = { it.id },
        label = "Track",
    ) {
        content(it)
    }
}

/**
 * The Now Playing cover rests slightly smaller while paused, grows as music starts and settles
 * with a small bounce when the song changes.
 */
@Composable
fun Modifier.coverMotion(id: String, playing: Boolean, rests: Boolean): Modifier {
    if (!Pref.current.motionEnabled()) return this
    val rest by
        animateFloatAsState(
            if (playing || !rests) 1f else .9f,
            spring(.62f, 260f),
            label = "Cover rest",
        )
    val arrival = remember { Animatable(1f) }
    var shown by remember { mutableStateOf(id) }
    LaunchedEffect(id) {
        if (id == shown) return@LaunchedEffect
        shown = id
        arrival.snapTo(.93f)
        arrival.animateTo(1f, spring(.5f, 320f))
    }
    return graphicsLayer {
        scaleX = rest * arrival.value
        scaleY = scaleX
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
