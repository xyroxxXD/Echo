package dev.echo.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.echo.data.local.*

private const val CARD_LINES = 4

/** First line the card shows, so that the line being sung is second from the top. */
fun lyricWindow(active: Int, size: Int, room: Int = CARD_LINES): Int =
    (active - 1).coerceIn(0, (size - room).coerceAtLeast(0))

/** The current lyrics under the player controls; tap to open them full screen. */
@Composable
fun LyricsCard(t: Track) {
    val all = lines(t)
    val words = remember(all) { all.filter { it.text.isNotBlank() } }
    if (words.isEmpty()) return
    val nav = Nav.current
    val now = VM.current.audio.state.collectAsStateWithLifecycle()
    val shift by rememberUpdatedState(DB.current.lyrics[t.id]?.offset ?: 0L)
    val active by remember(words) { derivedStateOf { words.active(now.value.position - shift) } }
    val motion = Pref.current.motionEnabled()
    val top = Accent.copy(.30f)
    val open = { nav.lyrics = true }
    Column(
        Modifier.padding(vertical = 8.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(26.dp))
            .background(Brush.linearGradient(listOf(top, Ink.copy(.07f))))
            .cardPress(onClick = open)
            // One button for screen readers, not four lines that change every few seconds.
            .clearAndSetSemantics {
                contentDescription = "Open full lyrics"
                role = Role.Button
                onClick {
                    open()
                    true
                }
            }
            .padding(horizontal = 20.dp, vertical = 18.dp)
    ) {
        Label("LYRICS", color = Accent, size = 11)
        AnimatedContent(
            lyricWindow(active, words.size),
            Modifier.padding(top = 8.dp).fillMaxWidth(),
            transitionSpec = {
                if (!motion) EnterTransition.None togetherWith ExitTransition.None
                else {
                    val way = if (targetState > initialState) 1 else -1
                    (fadeIn(tween(300)) + slideInVertically(tween(340)) { it / 5 * way }) togetherWith
                        (fadeOut(tween(160)) + slideOutVertically(tween(300)) { -it / 5 * way })
                }
            },
            label = "Lyrics card",
        ) { first ->
            Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                words.drop(first).take(CARD_LINES).forEachIndexed { i, line ->
                    val on = first + i == active
                    val color by
                        animateColorAsState(
                            Ink.copy(if (on || line.time == null) 1f else .42f),
                            if (motion) tween(260) else snap(),
                            label = "Line",
                        )
                    Text(
                        line.text,
                        color = color,
                        fontSize = 20.sp,
                        lineHeight = 25.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
