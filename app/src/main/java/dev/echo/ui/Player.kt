@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.foundation.ExperimentalFoundationApi::class,
)

package dev.echo.ui

import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.echo.data.local.*
import dev.echo.domain.usecase.*
import dev.echo.playback.*
import dev.echo.ui.icons.Bedtime
import dev.echo.ui.icons.Edit
import dev.echo.ui.icons.Favorite
import dev.echo.ui.icons.FavoriteBorder
import dev.echo.ui.icons.KeyboardArrowDown
import dev.echo.ui.icons.List
import dev.echo.ui.icons.MoreVert
import dev.echo.ui.icons.Pause
import dev.echo.ui.icons.PlayArrow
import dev.echo.ui.icons.Repeat
import dev.echo.ui.icons.RepeatOne
import dev.echo.ui.icons.Replay
import dev.echo.ui.icons.Share
import dev.echo.ui.icons.Shuffle
import dev.echo.ui.icons.SkipNext
import dev.echo.ui.icons.SkipPrevious
import dev.echo.ui.icons.Update
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

@Composable
fun Modifier.skipGesture(audio: Listen): Modifier {
    if (Pref.current[Keys.skipSwipe] == false) return this
    val feedback = LocalHapticFeedback.current
    val haptic = Pref.current[Keys.haptic] != false
    val animated = Pref.current.motionEnabled()
    val shift = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    return graphicsLayer { translationX = shift.value }
        .pointerInput(audio, haptic, animated) {
            var distance = 0f
            detectHorizontalDragGestures(
                onDragStart = { distance = 0f },
                onDragEnd = {
                    scope.launch { shift.animateTo(0f, spring(.72f, 340f)) }
                    if (haptic && kotlin.math.abs(distance) > 64.dp.toPx())
                        feedback.performHapticFeedback(
                            androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress
                        )
                    if (distance > 64.dp.toPx()) audio.previous()
                    if (distance < -64.dp.toPx()) audio.next()
                },
                onDragCancel = { scope.launch { shift.animateTo(0f) } },
            ) { change, dx ->
                change.consume()
                distance += dx
                if (animated) {
                    val target = distance.coerceIn(-180.dp.toPx(), 180.dp.toPx()) * .30f
                    scope.launch { shift.snapTo(target) }
                }
            }
        }
}

@Composable
fun Heart(t: Track) {
    val vm = VM.current
    val motion = Pref.current.motionEnabled()
    val burst = remember(t.id) { Animatable(1f) }
    var known by remember(t.id) { mutableStateOf(t.favorite) }
    LaunchedEffect(t.id, t.favorite) {
        if (t.favorite == known) return@LaunchedEffect
        known = t.favorite
        if (motion && t.favorite) {
            burst.snapTo(0f)
            burst.animateTo(1f, tween(560, easing = LinearOutSlowInEasing))
        }
    }
    val color by
        animateColorAsState(
            if (t.favorite) Accent else Ink,
            if (motion) tween(200) else snap(),
            label = "Heart",
        )
    val spark = Accent
    Box(
        Modifier.drawBehind {
                val p = burst.value
                if (p >= 1f) return@drawBehind
                drawCircle(
                    spark.copy(alpha = .5f * (1f - p)),
                    size.minDimension * (.18f + .34f * p),
                    style = Stroke(5.dp.toPx() * (1f - p)),
                )
                repeat(7) { i ->
                    val angle = Math.toRadians(i * 360.0 / 7 - 90)
                    val reach = size.minDimension * (.24f + .36f * p)
                    drawCircle(
                        spark.copy(alpha = 1f - p),
                        2.6.dp.toPx() * (1f - .6f * p),
                        center +
                            Offset(
                                (kotlin.math.cos(angle) * reach).toFloat(),
                                (kotlin.math.sin(angle) * reach).toFloat(),
                            ),
                    )
                }
            }
            .graphicsLayer {
                // Dips, then overshoots, and is back at rest when the burst ends.
                val p = burst.value
                val pop = if (p < 1f) kotlin.math.sin(p * Math.PI * 2.0 - .9) * (1f - p) * .5 else 0.0
                scaleX = (1.0 + pop).toFloat()
                scaleY = scaleX
            }
    ) {
        Btn(
            if (t.favorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
            "Favorite",
            color,
        ) {
            vm.heart(t)
        }
    }
}

/**
 * One field of the playback state. The caller recomposes when that field changes instead of on
 * every position update, which arrive up to 33 times a second near the end of a track. [pick] is
 * remembered once, so it must not capture values that change.
 */
@Composable
fun <T> State<Now>.select(pick: (Now) -> T): State<T> =
    remember(this) { derivedStateOf { pick(value) } }

@Composable
fun Mini(t: Track, sheet: PlayerSheet, motion: PlayerMotion) {
    val nav = Nav.current
    val audio = VM.current.audio
    val now = audio.state.collectAsStateWithLifecycle()
    val playing by now.select { it.playing }
    val error by now.select { it.error }
    val color = Tint.current
    val mini = Pref.current[Keys.mini] ?: "Floating"
    val compact = mini == "Compact"
    val docked = mini == "Docked"
    Box(
        Modifier.testTag("mini")
            .sheetAnchor(sheet)
            .padding(horizontal = if (docked) 0.dp else 9.dp, vertical = 4.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(if (docked) 0.dp else if (compact) 32.dp else 22.dp))
            .background(Brush.horizontalGradient(listOf(color, lerp(color, Raised, 0.42f))))
            .reactive(false)
            .clickable { nav.player = true }
            .miniGestures(audio, sheet)
    ) {
        if (Pref.current.backgroundStyle() in listOf("Flow", "Blur"))
            SoftCover(t, Modifier.matchParentSize(), .14f)
        Row(
            Modifier.padding(
                start = 9.dp,
                end = 4.dp,
                top = if (compact) 2.dp else 9.dp,
                bottom = if (compact) 4.dp else 11.dp,
            ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Art(
                t,
                Modifier.size(if (compact) 38.dp else 46.dp).then(motion.art),
                if (compact) 28 else 13,
            )
            if (playing) PlayingBars(Modifier.padding(start = 8.dp))
            TrackChange(
                t,
                Modifier.weight(1f).padding(horizontal = 10.dp).then(motion.metadata),
            ) { song ->
                Names(
                    song.title,
                    error?.takeIf { song.id == t.id } ?: song.artist,
                    Modifier.fillMaxWidth(),
                    marquee = true,
                )
            }
            if (!compact) Box(motion.favorite) { Heart(t) }
            Box(motion.playback) {
                val press = remember { MutableInteractionSource() }
                IconButton(
                    onClick = { audio.toggle() },
                    interactionSource = press,
                    modifier = Modifier.pressMotion(press),
                ) {
                    MorphIcon(
                        if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        if (playing) "Pause" else "Play",
                        31.dp,
                        Accent,
                    )
                }
            }
            if (docked || compact) Btn(Icons.Rounded.SkipNext, "Skip forward") { audio.next() }
        }
        MiniProgress(now, Modifier.align(Alignment.BottomCenter))
    }
}

/** The mini player's progress line, kept apart so position updates recompose only this. */
@Composable
private fun MiniProgress(now: State<Now>, modifier: Modifier) {
    val progress by
        animateFloatAsState(
            (now.value.position.toFloat() / now.value.duration.coerceAtLeast(1)).coerceIn(0f, 1f),
            tween(120),
            label = "Playback",
        )
    LinearProgressIndicator(
        progress = { progress },
        modifier = modifier.fillMaxWidth().padding(horizontal = 15.dp).height(3.dp),
        color = Accent,
        trackColor = Accent.copy(0.18f),
    )
}

fun Track.quality() =
    buildList {
            add(codec)
            if (bits > 0 && hz > 0)
                add("$bits-bit / ${(hz/1000f).toString().removeSuffix(".0")} kHz")
            else if (kbps > 0) add("$kbps kbps") else if (hz > 0) add("${hz/1000f} kHz")
        }
        .joinToString("  •  ")

@Composable
fun FullPlayer(t: Track, sheet: PlayerSheet, motion: PlayerMotion) {
    val style = Pref.current.playerStyle()
    val scrollText = Pref.current[Keys.scrollTitles] != false && Pref.current.motionEnabled()
    val glass = style == "Liquid Glass"
    val radius =
        when (style) {
            "Expressive" -> 42
            "SoundCloud" -> 6
            else -> 18
        }
    val ratio =
        when (style) {
            "Expressive" -> .43f
            "SoundCloud" -> .32f
            "Liquid Glass" -> .37f
            "Turntable" -> .41f
            else -> .395f
        }
    val nav = Nav.current
    val audio = VM.current.audio
    val scroll = rememberScrollState()
    val height = LocalConfiguration.current.screenHeightDp
    val width = LocalConfiguration.current.screenWidthDp
    fun dismiss() {
        nav.player = false
    }
    BackHandler { dismiss() }
    // Dragging down moves the whole sheet with the finger; see PlayerSheet.
    val drag = Modifier.sheetDrag(sheet) { scroll.value == 0 }
    Box(Modifier.fillMaxSize()) {
        Backdrop(t) {
            Column(Modifier.fillMaxSize().systemBarsPadding()) {
                Column(
                    Modifier.fillMaxWidth().then(drag),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        Modifier.padding(top = 6.dp)
                            .width(40.dp)
                            .height(4.dp)
                            .clip(CircleShape)
                            .background(Ink.copy(0.4f))
                    )
                    Row(
                        Modifier.fillMaxWidth().padding(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Btn(Icons.Rounded.KeyboardArrowDown, "Minimize", size = 32) { dismiss() }
                        Column(
                            Modifier.weight(1f),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                t.album.takeIf {
                                    it.isNotBlank() &&
                                        !it.equals(t.title, true) &&
                                        it != "<unknown>"
                                } ?: t.artist,
                                fontSize = 14.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Btn(Icons.Rounded.MoreVert, "Track options") { nav.options(t.row()) }
                    }
                }
                Column(
                    Modifier.weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(scroll)
                        .padding(horizontal = 22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        PlayerCover(
                            t,
                            Modifier.padding(vertical = 12.dp)
                                .size(
                                    minOf(width - 48, (height * ratio).toInt())
                                        .coerceIn(160, 520)
                                        .dp
                                )
                                .then(motion.art)
                                .coverMotion(
                                    t.id,
                                    LocalPlaying.current,
                                    rests = style != "Turntable",
                                )
                                .reactive(true)
                                .shadow(
                                    15.dp,
                                    when {
                                        style == "Turntable" -> CircleShape
                                        Pref.current[Keys.coverShape] == "Vinyl" -> CircleShape
                                        Pref.current[Keys.coverShape] == "Square" ->
                                            RoundedCornerShape(4.dp)
                                        else -> RoundedCornerShape(radius.dp)
                                    },
                                    // The tonearm reaches past the record, which clips itself.
                                    clip = style != "Turntable",
                                )
                                .skipGesture(audio)
                                .then(drag),
                            radius,
                        )
                    }
                    if (Pref.current[Keys.showQuality] != false)
                        Label(
                            t.quality(),
                            Modifier.padding(vertical = 6.dp)
                                .clip(CircleShape)
                                .background(Accent.copy(0.13f))
                                .clickable { nav.sheet = "Audio signal specs" }
                                .padding(horizontal = 13.dp, vertical = 5.dp),
                            Ink,
                            12,
                        )
                    Row(
                        Modifier.fillMaxWidth().padding(top = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (glass) Spacer(Modifier.width(48.dp))
                        TrackChange(t, Modifier.weight(1f).then(motion.metadata)) { song ->
                            Column(
                                Modifier.fillMaxWidth(),
                                horizontalAlignment =
                                    if (glass) Alignment.CenterHorizontally else Alignment.Start,
                            ) {
                                Text(
                                    song.title,
                                    if (scrollText)
                                        Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                    else Modifier,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 25.sp,
                                    maxLines = 1,
                                )
                                Label(
                                    song.artist,
                                    if (scrollText) Modifier.basicMarquee() else Modifier,
                                    size = 17,
                                )
                            }
                        }
                        Box(motion.favorite) { Heart(t) }
                    }
                    SeekBar(t)
                    Controls(t, motion)
                    if (Pref.current[Keys.showNext] != false) NextCard()
                    if (Pref.current[Keys.lyricsCard] != false) LyricsCard(t)
                    Spacer(Modifier.height(12.dp))
                }
                PlayerDock()
            }
        }
    }
}

private const val UNDO_SEEK_MS = 10_000L

@Composable
fun SeekBar(t: Track) {
    val audio = VM.current.audio
    val now by audio.state.collectAsStateWithLifecycle()
    var drag by remember(now.id) { mutableStateOf<Float?>(null) }
    // Where playback was before a long jump on the bar, so an accidental tap can be undone.
    var crumb by remember(now.id) { mutableStateOf<Long?>(null) }
    LaunchedEffect(crumb) {
        if (crumb != null) {
            delay(6000)
            crumb = null
        }
    }
    val vm = VM.current
    val cues by remember(t.id) { vm.cues(t) }.collectAsStateWithLifecycle(emptyList())
    var chapters by remember(t.id, t.stamp) { mutableStateOf(emptyList<Chapter>()) }
    LaunchedEffect(t.id, t.stamp) { chapters = vm.chapters(t) }
    // A long press opens the marker menu instead of seeking where the finger landed.
    var held by remember { mutableStateOf<Long?>(null) }
    var dragged by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf<Long?>(null) }
    val position = drag?.toLong() ?: now.position
    val ink = Ink
    val loop = now.loop
    // Built once per change instead of on every position update.
    val markers =
        remember(chapters, cues, loop, ink) {
            chapters.drop(1).map { Marker(it.start, ink.copy(.75f), chapter = true) } +
                cues.map { Marker(it.position, Color(it.color)) } +
                listOfNotNull(loop?.start, loop?.end).map { Marker(it, ink) }
        }
    Box {
        TimelineSlider(
            t,
            now.playing,
            position,
            now.duration,
            { drag = it },
            {
                drag?.let {
                    // A tap close to a chapter tick lands exactly on the chapter start.
                    val target =
                        if (dragged) it.toLong()
                        else snapToChapter(it.toLong(), chapters, now.duration)
                    if (held == null) {
                        if (kotlin.math.abs(target - now.position) >= UNDO_SEEK_MS)
                            crumb = now.position
                        audio.seek(target)
                    }
                }
                held = null
                drag = null
            },
            markers = markers,
            hold = { at ->
                held = at
                menu = at
            },
            moved = { dragged = it },
        )
        val at = menu
        DropdownMenu(
            at != null,
            {
                menu = null
                held = null
                drag = null
            },
        ) {
            if (at != null) {
                DropdownMenuItem(
                    { Text("Add hot cue at " + clock(at)) },
                    {
                        vm.addCue(t, at, cueColors[cues.size % cueColors.size].toArgb())
                        menu = null
                    },
                    leadingIcon = {
                        Box(
                            Modifier.size(12.dp)
                                .background(cueColors[cues.size % cueColors.size], CircleShape)
                        )
                    },
                )
                DropdownMenuItem(
                    { Text("Loop from here (A)") },
                    {
                        audio.loopBetween(at, now.loop?.end?.takeIf { it > at + 500 })
                        menu = null
                    },
                )
                val start = now.loop?.start
                if (start != null && kotlin.math.abs(at - start) >= 500)
                    DropdownMenuItem(
                        { Text("Loop to here (B)") },
                        {
                            audio.loopBetween(start, at)
                            menu = null
                        },
                    )
                if (now.loop != null)
                    DropdownMenuItem(
                        { Text("Clear loop") },
                        {
                            audio.loop(dev.echo.data.repository.LoopAction.CLEAR)
                            menu = null
                        },
                    )
            }
        }
    }
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Label(clock(position))
        val nav = Nav.current
        val back = crumb
        if (back != null && drag == null)
            Text(
                "Jump back to " + clock(back),
                Modifier.clip(CircleShape)
                    .background(Accent)
                    .clickable {
                        audio.seek(back)
                        crumb = null
                    }
                    .padding(horizontal = 12.dp, vertical = 5.dp),
                color = OnAccent,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
            )
        else
            now.loop?.let { loop ->
                Label(
                    "A " + clock(loop.start) + "  ·  B " + (loop.end?.let { clock(it) } ?: "—"),
                    Modifier.clickable { nav.sheet = "Speed" },
                    Accent,
                )
            }
        if (drag != null && now.loop == null)
            Label(
                (if (position >= now.position) "+" else "−") +
                    clock(kotlin.math.abs(position - now.position)),
                color = Accent,
            )
        Label("−" + clock(now.duration - position))
    }
    val current = chapters.lastOrNull { it.start <= position }
    if (current != null) {
        val nav = Nav.current
        val number = chapters.indexOf(current) + 1
        Row(
            Modifier.fillMaxWidth()
                .padding(top = 4.dp)
                .clip(CircleShape)
                .clickable(onClickLabel = "Show chapters") { nav.sheet = "Chapters" }
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.AutoMirrored.Rounded.List, null, Modifier.size(18.dp), tint = Accent)
            Text(
                "Chapter $number of ${chapters.size} · ${current.title}",
                Modifier.padding(start = 8.dp).weight(1f),
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
    if (cues.isNotEmpty()) CueChips(cues)
}

/** Hot cue chips under the seek bar, apart from it so position updates skip them. */
@Composable
private fun CueChips(cues: List<HotCue>) {
    val vm = VM.current
    val audio = vm.audio
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        cues.forEachIndexed { i, cue ->
            Row(
                Modifier.clip(CircleShape)
                    .background(Raised)
                    .combinedClickable(
                        onClickLabel = "Jump to cue",
                        onLongClickLabel = "Remove cue",
                        onLongClick = { vm.removeCue(cue) },
                    ) {
                        audio.seek(cue.position)
                    }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(9.dp).background(Color(cue.color), CircleShape))
                Text(
                    "${i + 1}  " + clock(cue.position),
                    Modifier.padding(start = 6.dp),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

/**
 * A tap (not a drag) within 1.5 % of the bar from a chapter start snaps to it, so ticks act as
 * targets. The reach is capped at 20 seconds, so long audiobooks stay precise.
 */
fun snapToChapter(target: Long, chapters: List<Chapter>, duration: Long): Long {
    val reach = minOf(duration * 15 / 1000, 20_000L)
    return chapters
        .minByOrNull { kotlin.math.abs(it.start - target) }
        ?.start
        ?.takeIf { kotlin.math.abs(it - target) <= reach } ?: target
}

/** Hot cue colors, used in order as cues are added. */
val cueColors =
    listOf(
        Color(0xffff5a5f),
        Color(0xffffb020),
        Color(0xff3ddc84),
        Color(0xff4fc3f7),
        Color(0xffd57bff),
    )

@Composable
fun Controls(t: Track, motion: PlayerMotion) {
    val audio = VM.current.audio
    val nav = Nav.current
    val prefs = Pref.current
    val now = audio.state.collectAsStateWithLifecycle()
    val playing by now.select { it.playing }
    val shuffle by now.select { it.shuffle }
    val repeat by now.select { it.repeat }
    val speed by now.select { it.speed }
    val sleeping by now.select { it.sleep != 0L }
    val back = prefs[Keys.back] ?: 15
    val forward = prefs[Keys.forward] ?: 30
    Row(
        Modifier.fillMaxWidth().padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (t.podcast) {
            Text(
                "${speed/20f}×",
                Modifier.clip(CircleShape)
                    .background(Raised)
                    .clickable { nav.sheet = "Speed" }
                    .padding(9.dp),
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
            )
            Jump(back, false) { audio.seek(audio.state.value.position - back * 1000L) }
        } else {
            Btn(Icons.Rounded.Shuffle, "Shuffle", if (shuffle) Accent else Dim) { audio.shuffle() }
            Transport(Icons.Rounded.SkipPrevious, "Previous") { audio.previous() }
        }
        Box(motion.playback) {
            Transport(
                if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                if (playing) "Pause" else "Play",
                true,
                audio::toggle,
            )
        }
        if (t.podcast) {
            Jump(forward, true) { audio.seek(audio.state.value.position + forward * 1000L) }
            Btn(Icons.Rounded.Bedtime, "Sleep timer", if (sleeping) Accent else Dim) {
                nav.sheet = "Sleep timer"
            }
        } else {
            Transport(Icons.Rounded.SkipNext, "Next") { audio.next() }
            Btn(
                if (repeat == 1) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                "Repeat",
                if (repeat > 0) Accent else Dim,
            ) {
                nav.sheet = "Repeat"
            }
        }
    }
}

@Composable
fun Jump(seconds: Int, forward: Boolean, action: () -> Unit) {
    Box(
        Modifier.size(48.dp).clip(CircleShape).clickable(onClick = action),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            if (forward) Icons.Rounded.Update else Icons.Rounded.Replay,
            "Jump $seconds seconds",
            Modifier.size(38.dp),
            tint = Ink.copy(0.36f),
        )
        Text("$seconds", fontWeight = FontWeight.Bold, fontSize = 14.sp)
    }
}

@Composable
fun lines(t: Track): List<Line> {
    val source = DB.current.lyrics[t.id]?.text.orEmpty()
    return remember(source) { LyricsParser.parse(source) }
}

fun List<Line>.active(time: Long): Int {
    if (firstOrNull()?.time == null) return -1
    val result = binarySearch { it.time!!.compareTo(time) }
    return if (result < 0) -result - 2 else result
}

@Composable
fun LyricsScreen(t: Track) {
    val nav = Nav.current
    val vm = VM.current
    var loading by remember(t.id) { mutableStateOf(false) }
    var error by remember(t.id) { mutableStateOf<String?>(null) }
    var retry by remember(t.id) { mutableIntStateOf(0) }
    val raw = lines(t)
    LaunchedEffect(t.id, retry) {
        if (t.remote && raw.isEmpty()) {
            loading = true
            error = null
            try {
                vm.server.fetchLyrics(t)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = dev.echo.data.remote.safeError(e)
            } finally {
                loading = false
            }
        }
    }
    val lines = remember(raw) { focusLines(raw) }
    val offset = DB.current.lyrics[t.id]?.offset ?: 0
    val now = vm.audio.state.collectAsStateWithLifecycle()
    val playing by now.select { it.playing }
    val shift by rememberUpdatedState(offset)
    // Recompose the screen when the sung line changes, not on every position update.
    val active by remember(lines) { derivedStateOf { lines.active(now.value.position - shift) } }
    val list = rememberLazyListState()

    val prefs = Pref.current
    val font = (prefs[Keys.lyricFont] ?: 30).coerceIn(20, 42)
    val center = prefs[Keys.lyricAlign] == "Center"
    val view = LocalView.current
    val awake = prefs[Keys.keepAwake] == true && playing
    DisposableEffect(view, awake) {
        val original = view.keepScreenOn
        if (awake) view.keepScreenOn = true
        onDispose { view.keepScreenOn = original }
    }
    var following by remember(t.id) { mutableStateOf(true) }
    val scrolling by list.interactionSource.collectIsDraggedAsState()
    LaunchedEffect(scrolling) { if (scrolling) following = false }
    var selecting by remember(t.id) { mutableStateOf(false) }
    val chosen = remember(t.id, lines) { mutableStateListOf<Int>() }
    // The editor and card studio keep the track they opened with, even if the song changes.
    var editing by remember { mutableStateOf<Track?>(null) }
    var card by remember { mutableStateOf<Pair<Track, String>?>(null) }
    val smooth =
        if (prefs.motionEnabled() && lines.getOrNull(active)?.words?.isNotEmpty() == true)
            smoothPosition(now)
        else null
    BackHandler { if (selecting) selecting = false else nav.lyrics = false }
    val measured = LocalDensity.current
    LaunchedEffect(active, t.id, selecting, following, font, center, prefs[Keys.translations]) {
        if (!selecting && following && active >= 0) {
            val guess = with(measured) { (font + 31).sp.roundToPx() }
            // Leave room above long wrapped lines, even in a short landscape viewport.
            val headroom =
                (-list.layoutInfo.viewportStartOffset - with(measured) { 32.dp.roundToPx() })
                    .coerceAtLeast(0)
            val offsetPx =
                (list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == active }?.size
                    ?: guess) / 2
            if (prefs.motionEnabled()) list.animateScrollToItem(active, minOf(headroom, offsetPx))
            else list.scrollToItem(active, minOf(headroom, offsetPx))
            // Center the measured block, including wrapped words and any translation.
            val info = list.layoutInfo
            val row = info.visibleItemsInfo.firstOrNull { it.index == active }
            if (row != null && following) {
                val correction =
                    row.offset +
                        minOf(
                            row.size / 2,
                            (-info.viewportStartOffset - with(measured) { 32.dp.roundToPx() })
                                .coerceAtLeast(0),
                        )
                if (kotlin.math.abs(correction) > 1) {
                    if (prefs.motionEnabled())
                        list.animateScrollBy(correction.toFloat(), tween(150))
                    else list.scrollBy(correction.toFloat())
                }
            }
        }
    }
    Box(Modifier.fillMaxSize()) {
        Backdrop(t) {
            Column(Modifier.fillMaxSize().systemBarsPadding()) {
                Top(
                    if (selecting) "Select lines" else "Lyrics",
                    { if (selecting) selecting = false else nav.lyrics = false },
                ) {
                    if (selecting) {
                        TextButton(
                            enabled = chosen.isNotEmpty(),
                            onClick = {
                                card = t to chosen.sorted().joinToString("\n") { lines[it].text }
                            },
                        ) {
                            Text("Create card · " + chosen.size)
                        }
                    } else {
                        Btn(Icons.Rounded.Edit, "Edit lyrics") { editing = t }
                        if (lines.isNotEmpty())
                            Btn(Icons.Rounded.Share, "Share lyric card") {
                                chosen.clear()
                                if (active >= 0 && !lines[active].gap) chosen.add(active)
                                selecting = true
                            }
                    }
                }
                if (!selecting && lines.firstOrNull()?.time != null)
                    Row(
                        Modifier.align(Alignment.CenterHorizontally)
                            .clip(CircleShape)
                            .background(Ink.copy(.06f))
                            .padding(horizontal = 4.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(onClick = { vm.shift(t, -500) }) { Text("−0.5s") }
                        Text("${offset/1000f}s")
                        TextButton(onClick = { vm.shift(t, 500) }) { Text("+0.5s") }
                    }
                if (!following && !selecting && active >= 0)
                    FilledTonalButton(
                        onClick = { following = true },
                        modifier = Modifier.align(Alignment.CenterHorizontally),
                    ) {
                        Text("Follow")
                    }
                if (lines.isEmpty()) {
                    if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                    Empty(
                        error ?: if (loading) "Looking for lyrics…" else "No lyrics for this track."
                    )
                    if (error != null)
                        TextButton({ retry++ }, Modifier.align(Alignment.CenterHorizontally)) {
                            Text("Retry")
                        }
                    FilledTonalButton(
                        onClick = { editing = t },
                        modifier = Modifier.align(Alignment.CenterHorizontally),
                    ) {
                        Text("Add lyrics")
                    }
                }
                BoxWithConstraints(Modifier.weight(1f)) {
                    val synced = lines.firstOrNull()?.time != null
                    val margin = if (synced) minOf(maxHeight * .30f, 116.dp) else 12.dp
                    LazyColumn(
                        Modifier.fillMaxSize().fadingEdges(top = 38.dp, bottom = 44.dp),
                        state = list,
                        contentPadding =
                            PaddingValues(
                                start = 24.dp,
                                end = 24.dp,
                                top = margin,
                                bottom = if (synced) maxHeight - margin else 24.dp,
                            ),
                    ) {
                        itemsIndexed(lines, key = { i, l -> i }) { i, line ->
                            if (line.gap) {
                                if (i == active && !selecting) {
                                    GapDots(lines.getOrNull(i + 1)?.time ?: 0, now, offset)
                                } else {
                                    Spacer(Modifier.height(2.dp))
                                }
                                return@itemsIndexed
                            }
                            val focus = if (selecting) i in chosen else i == active
                            val emphasis by
                                animateFloatAsState(
                                    if (focus) 1f else 0f,
                                    if (prefs.motionEnabled()) spring(.86f, 290f) else snap(),
                                    label = "Active lyric",
                                )
                            val color by
                                animateColorAsState(
                                    if (selecting && focus) Accent
                                    else if (focus && line.words.isEmpty()) Accent
                                    else if (focus || (!selecting && line.time == null)) Ink
                                    else
                                        Ink.copy(
                                            if (prefs[Keys.dimLyrics] == false) .89f else .63f
                                        ),
                                    animationSpec =
                                        if (prefs.motionEnabled()) tween(175) else snap(),
                                    label = "Line",
                                )
                            // Karaoke: each word fills with the accent as it is sung. The text is
                            // built inside LyricText, so only that recomposes every frame.
                            val karaoke = !selecting && i == active && line.words.isNotEmpty()
                            val end = lines.getOrNull(i + 1)?.time
                            val ink = Ink
                            val accent = Accent
                            LyricText(
                                {
                                    if (karaoke) {
                                        val fill =
                                            Lrc.fill(
                                                line.words,
                                                (smooth?.value ?: now.value.position) - offset,
                                                end,
                                            )
                                        buildAnnotatedString {
                                            line.words.forEachIndexed { k, word ->
                                                val fraction = fill[k].coerceIn(0f, 1f)
                                                val smoothFill =
                                                    fraction * fraction * (3 - 2 * fraction)
                                                withStyle(
                                                    SpanStyle(
                                                        color = lerp(ink, accent, smoothFill),
                                                        shadow =
                                                            Shadow(
                                                                accent.copy(
                                                                    .7f *
                                                                        kotlin.math
                                                                            .sin(
                                                                                Math.PI.toFloat() *
                                                                                    fraction
                                                                            )
                                                                            .coerceIn(0f, 1f)
                                                                ),
                                                                blurRadius = 16f,
                                                            ),
                                                    )
                                                ) {
                                                    append(word.text)
                                                }
                                            }
                                        }
                                    } else AnnotatedString(line.text)
                                },
                                Modifier.fillMaxWidth()
                                    .graphicsLayer {
                                        transformOrigin =
                                            TransformOrigin(if (center) .5f else 0f, .5f)
                                        scaleX =
                                            if (prefs.motionEnabled()) .89f + .10f * emphasis
                                            else 1f
                                        scaleY = scaleX
                                        translationY =
                                            if (prefs.motionEnabled()) (1 - emphasis) * 5.dp.toPx()
                                            else 0f
                                    }
                                    .clip(CardShape)
                                    .background(
                                        if (selecting && focus) Accent.copy(.12f)
                                        else Color.Transparent
                                    )
                                    .clickable(enabled = selecting || line.time != null) {
                                        if (selecting) {
                                            if (!chosen.remove(i)) {
                                                if (chosen.size < 5) chosen.add(i)
                                                else vm.messages.tryEmit("Choose up to five lines")
                                            }
                                        } else
                                            line.time?.let {
                                                following = true
                                                vm.audio.seek((it + offset).coerceAtLeast(0))
                                            }
                                    }
                                    .padding(vertical = 11.dp),
                                font,
                                center,
                                color,
                                line.translation.takeIf { prefs[Keys.translations] != false },
                            )
                        }
                    }
                }
                LyricTransport(t, now)
            }
        }
        editing?.let { LyricsEditor(it) { editing = null } }
        card?.let { (track, quote) -> CardStudio(track, quote) { card = null } }
        LrcAccess()
    }
}

/** One lyric line. [text] is read here, so the karaoke fill recomposes only this Text. */
@Composable
private fun LyricText(
    text: () -> AnnotatedString,
    modifier: Modifier,
    font: Int,
    center: Boolean,
    color: Color,
    translation: String?,
) {
    val muted = Ink.copy(.76f)
    Text(
        buildAnnotatedString {
            append(text())
            if (!translation.isNullOrBlank())
                withStyle(
                    SpanStyle(
                        color = muted,
                        fontSize = (font * .66f).sp,
                        fontWeight = FontWeight.Medium,
                    )
                ) {
                    append("\n" + translation)
                }
        },
        modifier,
        fontSize = font.sp,
        textAlign = if (center) TextAlign.Center else TextAlign.Start,
        lineHeight = (font + 9).sp,
        color = color,
        fontWeight = FontWeight.Bold,
    )
}
