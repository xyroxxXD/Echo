package dev.echo.ui

import android.Manifest
import android.app.RecoverableSecurityException
import android.content.IntentSender
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.MediaStore
import androidx.activity.compose.*
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.animation.core.withInfiniteAnimationFrameMillis
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.echo.data.local.*
import dev.echo.domain.usecase.*
import dev.echo.playback.Now
import dev.echo.ui.icons.Pause
import dev.echo.ui.icons.PlayArrow
import dev.echo.ui.icons.Replay5
import kotlinx.coroutines.flow.collectLatest

/**
 * The playback position, estimated every frame between the player's coarser updates. It watches
 * [now] in an effect, so the caller does not recompose on every update; read the result as late as
 * possible (in a leaf composable, a lambda or a click handler).
 */
@Composable
fun smoothPosition(now: State<Now>): State<Long> {
    val position = remember { mutableLongStateOf(now.value.position) }
    // The last update and the rate seen between updates, which follows the playback speed.
    val last = remember { longArrayOf(now.value.position, SystemClock.uptimeMillis()) }
    val rate = remember { floatArrayOf(1f) }
    LaunchedEffect(now) {
        snapshotFlow { now.value.position to now.value.playing }
            .collectLatest { (at, playing) ->
                val updated = SystemClock.uptimeMillis()
                if (playing) rate[0] = Lrc.rate(last[0], at, updated - last[1], rate[0])
                last[0] = at
                last[1] = updated
                position.longValue = at
                if (playing)
                    while (true) {
                        withInfiniteAnimationFrameMillis {
                            position.longValue =
                                Lrc.extrapolate(
                                    at,
                                    updated,
                                    SystemClock.uptimeMillis(),
                                    true,
                                    rate[0],
                                )
                        }
                    }
            }
    }
    return position
}

private val taggable = listOf("mp3", "ogg", "oga", "opus", "flac")

/** The running timestamp in the sync bar; the only part of the editor that updates per frame. */
@Composable
private fun StampClock(here: Boolean, position: () -> Long, modifier: Modifier) {
    Text(
        if (here) Lrc.stamp(position()) else "Play this song to stamp lines",
        modifier,
        fontWeight = FontWeight.Bold,
        fontSize = if (here) 18.sp else 14.sp,
    )
}

/** Tap-to-sync editor: paste plain lyrics, play the track and stamp each line as it starts. */
@Composable
fun LyricsEditor(t: Track, close: () -> Unit) {
    val vm = VM.current
    val context = LocalContext.current
    val stored = DB.current.lyrics[t.id]
    val existing =
        remember(t.id) {
            LyricsParser.parse(stored?.text.orEmpty()).filter { it.text.isNotBlank() }
        }
    val offset = stored?.offset ?: 0
    var text by rememberSaveable(t.id) { mutableStateOf(existing.joinToString("\n") { it.text }) }
    var syncing by rememberSaveable(t.id) { mutableStateOf(false) }
    val lines = remember(text) { Lrc.plain(text) }
    // Keep times from the current lyrics, with the stored offset baked in, while lines match.
    val times =
        remember(lines) {
            mutableStateListOf<Long?>().apply {
                lines.forEachIndexed { i, line ->
                    val old = existing.getOrNull(i)
                    val time = old?.time?.takeIf { old.text == line }
                    add(time?.let { (it + offset).coerceAtLeast(0) })
                }
            }
        }
    var cursor by
        remember(lines) {
            mutableIntStateOf(times.indexOfFirst { it == null }.takeIf { it >= 0 } ?: lines.size)
        }
    var selected by remember(lines) { mutableIntStateOf(-1) }
    var preview by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val now = vm.audio.state.collectAsStateWithLifecycle()
    // Read only in StampClock, the preview target and click handlers, so the editor does not
    // recompose every frame while the song plays.
    val position = smoothPosition(now)
    // The position only belongs to this track while it is the one playing.
    val here by remember(t.id) { derivedStateOf { now.value.id == t.id } }
    val playing by now.select { it.playing }
    val list = rememberLazyListState()

    // Enhanced LRC word timings ride along with their line while its text is unchanged.
    fun lrc() =
        Lrc.buildWithWords(
            times.zip(lines),
            lines.mapIndexed { i, line -> existing.getOrNull(i)?.takeIf { it.text == line } },
        )
    val complete = times.all { it != null } || times.all { it == null }

    var consent by remember { mutableStateOf<IntentSender?>(null) }
    fun done(message: String) {
        vm.messages.tryEmit(message)
        close()
    }
    fun writeTag() {
        busy = true
        vm.run {
            try {
                val lrc = lrc()
                val original = vm.tags.read(t)
                vm.tags.save(t, original, original + ("LYRICS" to lrc), null)
                vm.storeLyrics(t, lrc)
                done("Lyrics saved to the file's tags")
            } catch (e: Exception) {
                if (Build.VERSION.SDK_INT == 29 && e is RecoverableSecurityException)
                    consent = e.userAction.actionIntent.intentSender
                else error = e.message ?: "Unable to write file"
            } finally {
                busy = false
            }
        }
    }
    val request =
        rememberLauncherForActivityResult(StartIntentSenderForResult()) {
            if (it.resultCode == android.app.Activity.RESULT_OK) writeTag()
            else {
                busy = false
                error = "Write access declined"
            }
        }
    LaunchedEffect(consent) {
        consent?.let {
            request.launch(IntentSenderRequest.Builder(it).build())
            consent = null
        }
    }
    // Returns true when it hands off to the tag writer, which clears busy itself.
    fun tagFallback(): Boolean {
        val uri = Uri.parse(t.uri)
        when {
            // The scanner prefers the .lrc file, so a tag would stay hidden behind it.
            t.sidecar != null ->
                error =
                    "The .lrc file for this track is read-only. Grant folder access in " +
                        "Settings, Local library."
            t.path.substringAfterLast('.').lowercase() !in taggable ->
                error =
                    "Echo can't write a .lrc file in this folder, and this format has no " +
                        "writable lyrics tag. Grant folder access in Settings, Local library."
            uri.authority == "media" && Build.VERSION.SDK_INT >= 30 -> {
                consent =
                    MediaStore.createWriteRequest(context.contentResolver, listOf(uri)).intentSender
                return true
            }
            else -> {
                writeTag()
                return true
            }
        }
        return false
    }
    fun save() {
        busy = true
        error = ""
        vm.run {
            var handedOff = false
            try {
                if (vm.saveLyrics(t, lrc()))
                    done(if (t.remote) "Saved on this device" else "Saved as a .lrc file")
                else handedOff = tagFallback()
            } finally {
                if (!handedOff) busy = false
            }
        }
    }
    val legacy = rememberLauncherForActivityResult(RequestPermission()) { save() }
    fun start() {
        val write = Manifest.permission.WRITE_EXTERNAL_STORAGE
        if (
            !t.remote &&
                Build.VERSION.SDK_INT <= 28 &&
                ContextCompat.checkSelfPermission(context, write) !=
                    PackageManager.PERMISSION_GRANTED
        )
            legacy.launch(write)
        else save()
    }

    fun back() {
        if (!busy) if (syncing) syncing = false else close()
    }
    BackHandler(onBack = ::back)
    val target by
        remember(times) {
            derivedStateOf {
                if (preview && here)
                    times.indices.lastOrNull { (times[it] ?: Long.MAX_VALUE) <= position.value }
                        ?: -1
                else cursor
            }
        }
    LaunchedEffect(target, syncing) {
        if (syncing && target in lines.indices)
            list.animateScrollToItem((target - 2).coerceAtLeast(0))
    }

    Column(
        Modifier.fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .pointerInput(Unit) {}
            .systemBarsPadding()
    ) {
        Top(if (syncing) "Sync lyrics" else "Edit lyrics", ::back) {
            if (syncing)
                TextButton(enabled = !busy && complete && lines.isNotEmpty(), onClick = ::start) {
                    Text(if (busy) "Saving…" else "Save")
                }
            else
                TextButton(enabled = lines.isNotEmpty(), onClick = { syncing = true }) {
                    Text("Next")
                }
        }
        if (error.isNotBlank())
            Text(
                error,
                Modifier.padding(horizontal = 18.dp, vertical = 6.dp),
                color = MaterialTheme.colorScheme.error,
            )
        if (!syncing) {
            Label(
                "Paste the plain lyrics, one line per row. Next, play the song and stamp each " +
                    "line as it starts.",
                Modifier.padding(horizontal = 18.dp),
            )
            OutlinedTextField(
                text,
                { text = it },
                Modifier.fillMaxWidth().weight(1f).padding(18.dp),
                label = { Text("Lyrics") },
            )
        } else {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Btn(Icons.Rounded.Replay5, "Back 5 seconds") {
                    if (here) vm.audio.seek(position.value - 5000)
                }
                Btn(
                    if (playing && here) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    "Play or pause",
                ) {
                    if (here) vm.audio.toggle()
                }
                StampClock(here, { position.value }, Modifier.weight(1f))
                FilterChip(preview, { preview = !preview }, { Text("Preview") }, enabled = here)
            }
            LazyColumn(Modifier.weight(1f), state = list, contentPadding = PaddingValues(12.dp)) {
                itemsIndexed(lines) { i, line ->
                    val highlight = i == target
                    Column(
                        Modifier.fillMaxWidth()
                            .clip(CardShape)
                            .background(
                                when {
                                    i == selected -> Raised
                                    highlight -> Accent.copy(.14f)
                                    else -> Color.Transparent
                                }
                            )
                            .clickable { selected = if (selected == i) -1 else i }
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                times[i]?.let(Lrc::stamp) ?: "--:--.--",
                                Modifier.width(84.dp),
                                color = if (times[i] == null) Dim else Accent,
                                fontSize = 14.sp,
                            )
                            Text(
                                line,
                                color = if (highlight) Ink else Ink.copy(.7f),
                                fontWeight = if (highlight) FontWeight.Bold else FontWeight.Normal,
                            )
                        }
                        val time = times[i]
                        if (i == selected)
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                TextButton(
                                    enabled = time != null,
                                    onClick = { times[i] = (time!! - 100).coerceAtLeast(0) },
                                ) {
                                    Text("−0.1s")
                                }
                                TextButton(
                                    enabled = time != null,
                                    onClick = { times[i] = time!! + 100 },
                                ) {
                                    Text("+0.1s")
                                }
                                TextButton(
                                    enabled = time != null && here,
                                    onClick = { vm.audio.seek(time!! - 1500) },
                                ) {
                                    Text("Play")
                                }
                                TextButton(
                                    onClick = {
                                        cursor = i
                                        selected = -1
                                    }
                                ) {
                                    Text("Stamp from here")
                                }
                            }
                    }
                }
            }
            if (!complete)
                Label(
                    "Stamp every line, or none to save plain lyrics.",
                    Modifier.padding(horizontal = 18.dp),
                )
            Row(
                Modifier.fillMaxWidth().padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(
                    enabled = cursor > 0,
                    onClick = {
                        cursor--
                        times[cursor] = null
                    },
                    modifier = Modifier.height(72.dp),
                ) {
                    Text("Undo")
                }
                Button(
                    enabled = here && cursor in lines.indices,
                    onClick = {
                        times[cursor] = position.value
                        cursor++
                    },
                    modifier = Modifier.weight(1f).height(72.dp),
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Stamp line", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        Text(
                            lines.getOrNull(cursor) ?: "All lines stamped",
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}
