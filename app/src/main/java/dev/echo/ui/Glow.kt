package dev.echo.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.palette.graphics.Palette
import dev.echo.data.local.*
import dev.echo.domain.usecase.Shelf
import java.time.LocalTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Part of the day, for the greeting and the glow on Home. */
enum class DayPart(val greeting: String, val color: Color) {
    Morning("Good morning", Color(0xffe39a55)),
    Afternoon("Good afternoon", Color(0xff3f9fa8)),
    Evening("Good evening", Color(0xff8a5bd6)),
    // "Good night" would be a goodbye.
    Night("Good evening", Color(0xff4456b8)),
}

fun dayPart(hour: Int) =
    when (hour) {
        in 5..11 -> DayPart.Morning
        in 12..17 -> DayPart.Afternoon
        in 18..22 -> DayPart.Evening
        else -> DayPart.Night
    }

@Composable
fun rememberDayPart(): DayPart {
    var part by remember { mutableStateOf(dayPart(LocalTime.now().hour)) }
    LaunchedEffect(Unit) {
        while (true) {
            part = dayPart(LocalTime.now().hour)
            kotlinx.coroutines.delay(60_000)
        }
    }
    return part
}

@Composable
private fun Color.asBackdrop(): Color {
    val base = MaterialTheme.colorScheme.background
    return Color(
        readableTones(
                toArgb(),
                toArgb(),
                light = base.luminance() > .5f,
                black = base == Color.Black,
                dynamic = true,
            )
            .background
    )
}

/** The backdrop color of a collection, taken from its own cover instead of the playing song. */
@Composable
fun shelfTint(shelf: Shelf): Color {
    if (!Pref.current.dynamicArtwork()) return Tint.current
    val context = LocalContext.current
    val art = shelf.cover?.art.takeUnless { shelf.kind == "Smart" }
    val sleeve = remember(shelf.key, shelf.kind, shelf.cover?.id) { shelf.sleeveColor() }
    var found by remember(shelf.key, shelf.kind) { mutableStateOf<Color?>(null) }
    LaunchedEffect(art) {
        found =
            art?.bitmap(context, 160)?.let { image ->
                withContext(Dispatchers.Default) {
                    val palette = Palette.from(image).generate()
                    (palette.vibrantSwatch ?: palette.dominantSwatch)?.rgb?.let(::Color)
                }
            }
    }
    val color by
        animateColorAsState(
            (found ?: sleeve).asBackdrop(),
            if (Pref.current.motionEnabled()) tween(520) else snap(),
            label = "Collection tint",
        )
    return color
}

/** A soft light behind the top of Home. It follows the playing song, or the time of day. */
@Composable
fun Modifier.homeGlow(list: LazyListState, part: DayPart): Modifier {
    val playing = Active.current != null && Pref.current.dynamicArtwork()
    val target = if (playing) Tint.current else part.color.asBackdrop()
    val color by
        animateColorAsState(
            target,
            if (Pref.current.motionEnabled()) tween(700) else snap(),
            label = "Home glow",
        )
    val base = MaterialTheme.colorScheme.background
    return drawBehind {
        val reach = 380.dp.toPx()
        // Read while drawing, so scrolling never recomposes Home.
        val away =
            if (list.firstVisibleItemIndex > 1) reach
            else if (list.firstVisibleItemIndex == 1) reach * .3f + list.firstVisibleItemScrollOffset
            else list.firstVisibleItemScrollOffset.toFloat()
        val strength = (1f - away / reach).coerceIn(0f, 1f)
        if (strength == 0f) return@drawBehind
        drawRect(
            Brush.verticalGradient(
                0f to color.copy(alpha = strength),
                1f to base.copy(alpha = 0f),
                endY = reach,
            )
        )
        drawCircle(
            Brush.radialGradient(
                listOf(color.copy(alpha = .8f * strength), Color.Transparent),
                Offset(size.width * .88f, 0f),
                size.width * .8f,
            ),
            size.width * .8f,
            Offset(size.width * .88f, 0f),
        )
    }
}
