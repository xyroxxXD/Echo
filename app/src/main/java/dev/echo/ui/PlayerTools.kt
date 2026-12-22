@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package dev.echo.ui

import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.*
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.echo.data.local.*
import dev.echo.domain.usecase.*
import dev.echo.playback.*
import dev.echo.ui.icons.Bedtime
import dev.echo.ui.icons.Close
import dev.echo.ui.icons.GraphicEq
import dev.echo.ui.icons.Lyrics
import dev.echo.ui.icons.Pause
import dev.echo.ui.icons.PlayArrow
import dev.echo.ui.icons.PlaylistPlay
import dev.echo.ui.icons.Timer
import dev.echo.ui.icons.Tune
import java.time.ZonedDateTime
import kotlin.math.*
import kotlinx.coroutines.*

fun Color.mutedCover() = maxOf(red, green, blue) - minOf(red, green, blue) < .085f

@Composable
fun AmbientMesh(modifier: Modifier) {
    val ink = Accent
    val random = remember {
        kotlin.random.Random(83).let { r -> List(3500) { Offset(r.nextFloat(), r.nextFloat()) } }
    }
    Spacer(
        modifier.drawWithCache {
            val width = size.width
            val h = size.height
            val points = random.map { Offset(it.x * width, it.y * h) }
            val spots =
                listOf(ink, Color(0xff70bcdf), Color(0xffba73ac)).mapIndexed { i, c ->
                    Brush.radialGradient(
                        listOf(c.copy(.19f), c.copy(.06f), Color.Transparent),
                        Offset(width * listOf(.17f, .96f, .32f)[i], h * (.12f + .34f * i)),
                        size.maxDimension * .59f,
                    )
                }
            onDrawBehind {
                spots.forEach { drawRect(it) }
                drawPoints(points, PointMode.Points, Color.White.copy(.045f), .8.dp.toPx())
            }
        }
    )
}

@Composable
fun PlayerDock() {
    val nav = Nav.current
    val now = VM.current.audio.state.collectAsStateWithLifecycle()
    val seconds by now.select { it.sleep / 1000 }
    val tracks by now.select { it.stopAfter }
    Row(
        Modifier.fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(Ink.copy(.07f))
            .pointerInput(Unit) {
                var dy = 0f
                detectVerticalDragGestures(
                    onDragStart = { dy = 0f },
                    onDragEnd = { if (dy < -20.dp.toPx()) nav.lyrics = true },
                ) { c, y ->
                    c.consume()
                    dy += y
                }
            }
            .padding(horizontal = 6.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        listOf("Lyrics", "Up next", "Audio info").forEachIndexed { i, title ->
            Column(
                Modifier.weight(1f)
                    .clickable {
                        when (i) {
                            0 -> nav.lyrics = true
                            1 -> nav.sheet = "Queue"
                            else -> nav.sheet = "Audio signal specs"
                        }
                    }
                    .padding(vertical = 9.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(
                    listOf(
                        Icons.Rounded.Lyrics,
                        Icons.AutoMirrored.Rounded.PlaylistPlay,
                        Icons.Rounded.GraphicEq,
                    )[i],
                    listOf("Lyrics", "Queue", "Audio info")[i],
                    Modifier.size(21.dp),
                    tint = Accent,
                )
                Text(title, fontSize = 11.sp, lineHeight = 15.sp)
            }
        }
        Btn(Icons.Rounded.Tune, "Audio FX", Accent) { nav.sheet = "Audio" }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Btn(
                Icons.Rounded.Timer,
                "Sleep timer",
                if (seconds > 0 || tracks > 0) Accent else Ink,
            ) {
                nav.sheet = "Sleep timer"
            }
            if (seconds > 0 || tracks > 0)
                Label(
                    if (tracks > 1) "×$tracks" else clock(seconds * 1000),
                    color = Accent,
                    size = 11,
                )
        }
    }
}

@Composable
fun LyricTransport(t: Track, state: State<Now>) {
    val audio = VM.current.audio
    val playing by state.select { it.playing }
    Column(
        Modifier.fillMaxWidth()
            .background(Ink.copy(.055f))
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))
            .padding(start = 18.dp, end = 18.dp, top = 10.dp, bottom = 12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Art(t, Modifier.size(46.dp))
            Names(t.title, t.artist, Modifier.weight(1f).padding(horizontal = 12.dp))
            Btn(
                if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                "Play or pause",
                Accent,
            ) {
                audio.toggle()
            }
        }
        key(t.id) { LyricSeek(state) }
    }
}

@Composable
private fun LyricSeek(state: State<Now>) {
    val audio = VM.current.audio
    val duration by state.select { it.duration.coerceAtLeast(1) }
    var drag by remember { mutableStateOf<Float?>(null) }
    val pos = drag ?: state.value.position.toFloat().coerceIn(0f, duration.toFloat())
    Row(verticalAlignment = Alignment.CenterVertically) {
        Label(clock(pos.toLong()))
        CompactSlider(
            pos,
            { drag = it },
            Modifier.weight(1f).padding(horizontal = 10.dp),
            valueRange = 0f..duration.toFloat(),
            label = "Seek lyrics",
            onValueChangeFinished = {
                drag?.let { audio.seek(it.toLong()) }
                drag = null
            },
        )
        Label("−" + clock(duration - pos.toLong()))
    }
}

@Composable
fun GapDots(next: Long, state: State<Now>, offset: Long) {
    val left = (next + offset - state.value.position).coerceAtLeast(0)
    val animated = Pref.current.motionEnabled()
    Row(
        Modifier.fillMaxWidth().height(56.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(3) { i ->
            val pulse = if (animated) (.7f + .3f * cos(left * .005f + i * 1.6f)) else 1f
            Box(
                Modifier.padding(5.dp)
                    .size(12.dp)
                    .scale(pulse)
                    .background(Accent.copy(pulse), CircleShape)
            )
        }
        Label("  " + clock(left + 999), color = Accent)
    }
}

@Composable
fun SignalPanel(t: Track, now: State<Now>) {
    val context = LocalContext.current
    var channels by remember(t.uri) { mutableStateOf("—") }
    var bytes by remember(t.uri) { mutableStateOf("—") }
    LaunchedEffect(t.uri, t.stamp) {
        withContext(Dispatchers.IO) {
            val uri = Uri.parse(t.uri)
            runCatching {
                context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { fd ->
                    if (fd.length >= 0)
                        bytes = android.text.format.Formatter.formatFileSize(context, fd.length)
                }
            }
            val ex = MediaExtractor()
            try {
                ex.setDataSource(context, uri, null)
                for (i in 0 until ex.trackCount) {
                    val f = ex.getTrackFormat(i)
                    if (f.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                        channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT).toString()
                        break
                    }
                }
            } catch (_: Exception) {} finally {
                ex.release()
            }
        }
    }
    val route by now.select { it.route }
    Column(
        Modifier.verticalScroll(rememberScrollState())
            .padding(horizontal = 22.dp)
            .padding(bottom = 26.dp)
    ) {
        Label("OUTPUT", color = Accent)
        Title(route)
        listOf(
                "Codec" to t.codec,
                "Bitrate" to t.kbps.takeIf { it > 0 }?.let { "$it kbps" },
                "Sample rate" to t.hz.takeIf { it > 0 }?.let { "$it Hz" },
                "Channels" to channels,
                "Track ReplayGain" to t.trackGain?.let { "$it dB" },
                "Album ReplayGain" to t.albumGain?.let { "$it dB" },
                "File size" to bytes,
            )
            .forEach { (k, v) ->
                Row(Modifier.fillMaxWidth().padding(vertical = 9.dp)) {
                    Text(k, Modifier.weight(1f), color = Dim)
                    Text(v ?: "—")
                }
            }
        Section("Storage path")
        androidx.compose.foundation.text.selection.SelectionContainer {
            Text(if (t.remote) "Navidrome" else t.path, fontSize = 14.sp)
        }
        if (t.cueStart != null) Label("Starts at " + clock(t.cueStart))
    }
}

@Composable
fun SleepPanel(state: State<Now>, close: () -> Unit) {
    val vm = VM.current
    val audio = vm.audio
    val context = LocalContext.current
    val remaining by state.select { it.sleep / 1000 }
    val count by state.select { it.stopAfter }
    var duration by remember { mutableFloatStateOf(30f) }
    var number by remember { mutableIntStateOf(2) }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        if (count > 0 || remaining > 0)
            Action(
                "Cancel · " + if (count > 1) "$count tracks" else clock(remaining * 1000),
                Icons.Rounded.Close,
            ) {
                audio.sleep(0)
                close()
            }
        Chips(listOf("5", "15", "30", "45", "60").map { "$it min" }, "") {
            audio.sleep(it.substringBefore(" ").toInt())
            close()
        }
        Column(Modifier.padding(horizontal = 20.dp)) {
            Section("Custom · " + duration.roundToInt() + " min")
            Slider(duration, { duration = it }, valueRange = 1f..180f)
            Button({
                audio.sleep(duration.roundToInt())
                close()
            }) {
                Icon(Icons.Rounded.HourglassBottom, null)
                Text("  Start timer")
            }
            Adjust("Tracks including this one", number, 1..99) { number = it }
        }
        Action(
            "Stop after $number " + if (number == 1) "track" else "tracks",
            Icons.Rounded.StopCircle,
        ) {
            audio.sleep(-number)
            close()
        }
        Action("End of current track", Icons.Rounded.Bedtime) {
            audio.sleep(-1)
            close()
        }
        Action("Stop at clock time", Icons.Rounded.Schedule) {
            val now = ZonedDateTime.now()
            android.app
                .TimePickerDialog(
                    context,
                    { _, h, m ->
                        val instant = ZonedDateTime.now()
                        val choice = instant.withHour(h).withMinute(m).withSecond(0).withNano(0)
                        audio.until(
                            (if (choice > instant) choice else choice.plusDays(1))
                                .toInstant()
                                .toEpochMilli()
                        )
                        close()
                    },
                    now.hour,
                    now.minute,
                    android.text.format.DateFormat.is24HourFormat(context),
                )
                .show()
        }
        Column(Modifier.padding(horizontal = 20.dp)) {
            Section("Fade out")
            Choices(
                listOf(5, 15, 30, 60).map { "$it s" },
                (Pref.current[Keys.sleepFade] ?: 15).toString() + " s",
            ) {
                vm.set(Keys.sleepFade, it.substringBefore(" ").toInt())
            }
            Toggle("Shake phone to add 10 minutes", Keys.shake, true)
        }
    }
}

@Composable
fun RepeatPanel(state: State<Now>, close: () -> Unit) {
    val audio = VM.current.audio
    val n = state.value
    val options = mapOf("Off" to 0, "All" to 1, "One" to -1, "2×" to 2, "3×" to 3, "5×" to 5)
    Column(Modifier.padding(20.dp)) {
        if (n.repeatLeft > 0) Label("Plays remaining including this one · " + n.repeatLeft)
        Choices(
            options.keys.toList(),
            options.entries
                .firstOrNull {
                    it.value ==
                        when {
                            n.repeatLeft > 0 -> n.repeatLeft
                            n.repeat == 1 -> -1
                            n.repeat == 2 -> 1
                            else -> 0
                        }
                }
                ?.key
                .orEmpty(),
        ) {
            audio.repeatTimes(options.getValue(it))
            close()
        }
        Text(
            "A numbered repeat includes the current play.",
            Modifier.padding(vertical = 12.dp),
            color = Dim,
        )
    }
}
