package dev.echo.ui

import android.Manifest
import android.app.Activity
import android.app.RecoverableSecurityException
import android.content.Context
import android.content.IntentSender
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.echo.data.local.*
import dev.echo.data.repository.Catalog
import dev.echo.ui.icons.Check
import dev.echo.ui.icons.DeleteOutline
import dev.echo.ui.icons.PlayArrow
import dev.echo.ui.icons.Radar
import java.io.File
import kotlin.math.abs
import kotlinx.coroutines.*

/** Library category that shows the Skip Radar deck instead of a list. */
const val SKIP_RADAR = "Skip Radar"

/** A track the listener keeps skipping early, with how often and when it last happened. */
data class Skipped(val track: Track, val times: Long, val last: Long)

/** Early skips joined with the library: music still in the catalog, most recent first. */
fun radar(skips: List<SkipCount>, catalog: Catalog) =
    skips
        .mapNotNull { s ->
            val track =
                catalog.index[s.trackId]?.takeUnless {
                    it.podcast || it.cueStart != null || it.uri.startsWith("nav:")
                }
            track?.let { Skipped(it, s.times, s.last) }
        }
        .sortedByDescending { it.last }

fun skipSummary(times: Long, last: Long, now: Long): String {
    val count = if (times == 1L) "Skipped once" else "Skipped $times times"
    val minutes = (now - last).coerceAtLeast(0) / 60_000
    val ago =
        when {
            minutes < 1 -> "just now"
            minutes < 60 -> "$minutes min ago"
            minutes < 60 * 24 -> "${minutes / 60} h ago"
            minutes < 60 * 24 * 2 -> "yesterday"
            else -> "${minutes / (60 * 24)} days ago"
        }
    return "$count  •  last $ago"
}

@Composable
fun rememberRadar(): List<Skipped> {
    val vm = VM.current
    val db = DB.current
    val skips by vm.skips.collectAsStateWithLifecycle(emptyList())
    return remember(skips, db) { radar(skips, db) }
}

/** Home card shown while there are tracks on the radar. */
@Composable
fun SkipRadarCard() {
    val nav = Nav.current
    val list = rememberRadar()
    if (list.isEmpty()) return
    Row(
        Modifier.padding(horizontal = 18.dp, vertical = 10.dp)
            .fillMaxWidth()
            .clip(CardShape)
            .background(Raised)
            .cardPress {
                nav.detail = null
                nav.folder = ""
                nav.category = SKIP_RADAR
                nav.tab = 2
            }
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Radar, null, Modifier.size(30.dp), tint = Accent)
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text("Skip Radar", fontWeight = FontWeight.Bold, fontSize = 17.sp)
            Label(
                if (list.size == 1) "1 song you skip in its first seconds"
                else "${list.size} songs you skip in their first seconds"
            )
        }
        Art(list.first().track, Modifier.size(48.dp), 12)
    }
}

@Composable
fun SkipRadarScreen(close: () -> Unit) {
    val vm = VM.current
    val list = rememberRadar()
    val delete = rememberDeleter()
    BackHandler(onBack = close)
    Column(Modifier.fillMaxSize()) {
        Top(SKIP_RADAR, close)
        Text(
            "Songs you skipped in their first ${EARLY_SECONDS} seconds. " +
                "Swipe right to keep a song, or left to delete the file.",
            Modifier.padding(horizontal = 20.dp),
            color = Dim,
            fontSize = 14.sp,
        )
        if (list.isEmpty()) {
            Empty("Nothing on the radar. Songs you skip early show up here.")
            return@Column
        }
        Label(
            if (list.size == 1) "1 song" else "${list.size} songs",
            Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
        )
        Box(
            Modifier.weight(1f).fillMaxWidth().padding(horizontal = 28.dp, vertical = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            // The next card peeks out behind the top one.
            list.getOrNull(1)?.let { next ->
                key(next.track.id) {
                    RadarCard(
                        next,
                        Modifier.graphicsLayer {
                            scaleX = .92f
                            scaleY = .92f
                            translationY = 26.dp.toPx()
                            alpha = .6f
                        },
                    )
                }
            }
            val top = list.first()
            key(top.track.id) { SwipeCard(top, { vm.keep(top.track) }, { delete(top.track) }) }
        }
        val top = list.first()
        Row(
            Modifier.fillMaxWidth().padding(20.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedButton(onClick = { delete(top.track) }, Modifier.weight(1f)) {
                Icon(Icons.Rounded.DeleteOutline, null)
                Text(" Delete")
            }
            FilledTonalButton(
                onClick = { vm.play(listOf(top.track), explicit = true) },
                Modifier.weight(1f),
            ) {
                Icon(Icons.Rounded.PlayArrow, null)
                Text(" Play")
            }
            Button(onClick = { vm.keep(top.track) }, Modifier.weight(1f)) {
                Icon(Icons.Rounded.Check, null)
                Text(" Keep")
            }
        }
    }
}

private val EARLY_SECONDS = dev.echo.playback.EARLY_SKIP_MS / 1000

@Composable
private fun SwipeCard(item: Skipped, keep: () -> Unit, delete: () -> Unit) {
    val scope = rememberCoroutineScope()
    val offset = remember { Animatable(0f) }
    var width by remember { mutableIntStateOf(1) }
    // A delete that the system or the listener cancels brings the card back.
    LaunchedEffect(item.track.id, item.times) { offset.snapTo(0f) }
    val shift = offset.value / width
    RadarCard(
        item,
        Modifier.onSizeChanged { width = it.width.coerceAtLeast(1) }
            .graphicsLayer {
                translationX = offset.value
                rotationZ = shift * 12f
            }
            .pointerInput(item.track.id) {
                detectHorizontalDragGestures(
                    onDragEnd = {
                        scope.launch {
                            val threshold = width * .3f
                            when {
                                offset.value > threshold -> {
                                    offset.animateTo(width * 1.4f, tween(180))
                                    keep()
                                }
                                offset.value < -threshold -> {
                                    offset.animateTo(0f, spring(.7f, 400f))
                                    delete()
                                }
                                else -> offset.animateTo(0f, spring(.7f, 400f))
                            }
                        }
                    },
                    onDragCancel = { scope.launch { offset.animateTo(0f) } },
                ) { change, amount ->
                    change.consume()
                    scope.launch { offset.snapTo(offset.value + amount) }
                }
            },
        hint = shift,
    )
}

@Composable
private fun RadarCard(item: Skipped, modifier: Modifier, hint: Float = 0f) {
    val now = remember(item) { System.currentTimeMillis() }
    Column(
        modifier
            .fillMaxWidth()
            .shadow(10.dp, RoundedCornerShape(28.dp))
            .clip(RoundedCornerShape(28.dp))
            .background(Raised)
            .padding(18.dp)
    ) {
        // The art shrinks first, so the title and skip count always fit on small screens.
        Box(Modifier.weight(1f, fill = false).fillMaxWidth(), contentAlignment = Alignment.Center) {
            Art(item.track, Modifier.aspectRatio(1f), 20)
            val label = if (hint > .08f) "Keep" else if (hint < -.08f) "Delete" else null
            if (label != null)
                Text(
                    label,
                    Modifier.align(if (hint > 0) Alignment.TopStart else Alignment.TopEnd)
                        .padding(14.dp)
                        .alpha((abs(hint) * 3).coerceIn(0f, 1f))
                        .background(
                            if (hint > 0) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.error,
                            RoundedCornerShape(10.dp),
                        )
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    color =
                        if (hint > 0) MaterialTheme.colorScheme.onPrimary
                        else MaterialTheme.colorScheme.onError,
                    fontWeight = FontWeight.Bold,
                )
        }
        Spacer(Modifier.height(14.dp))
        Text(
            item.track.title,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Label(item.track.artist, size = 15)
        Spacer(Modifier.height(6.dp))
        Label(skipSummary(item.times, item.last, now))
    }
}

/**
 * Deletes a track's file, always behind a confirmation: the system dialog from
 * MediaStore.createDeleteRequest on Android 11+, and Echo's own dialog before the
 * RecoverableSecurityException flow on Android 10 or a plain file delete on older versions.
 */
@Composable
fun rememberDeleter(): (Track) -> Unit {
    val vm = VM.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val db = DB.current
    // Saved, so a system dialog result still lands after the activity is recreated.
    var pendingId by rememberSaveable { mutableStateOf<String?>(null) }
    // If the track left the catalog meanwhile, the rescan has already dropped it from the radar.
    fun pending() = pendingId?.let { db.index[it] }
    var confirm by remember { mutableStateOf<Track?>(null) }
    fun finish(t: Track, deleted: Boolean) {
        pendingId = null
        if (deleted) {
            vm.deleted(t)
            vm.messages.tryEmit("Deleted ${t.title}")
        }
    }
    suspend fun attempt(t: Track, retry: (IntentSender) -> Unit) {
        when (val result = withContext(Dispatchers.IO) { removeFile(context, t) }) {
            is Removal.Done -> finish(t, true)
            is Removal.Ask -> retry(result.sender)
            is Removal.Failed -> {
                pendingId = null
                vm.messages.tryEmit(result.reason)
            }
        }
    }
    val system =
        rememberLauncherForActivityResult(StartIntentSenderForResult()) { result ->
            val t = pending()
            if (t == null) {
                pendingId = null
                return@rememberLauncherForActivityResult
            }
            if (result.resultCode != Activity.RESULT_OK) finish(t, false)
            else if (Build.VERSION.SDK_INT >= 30) finish(t, true)
            // Android 10 granted access to this one file; delete it now.
            else scope.launch { attempt(t) { finish(t, false) } }
        }
    fun ask(sender: IntentSender) = system.launch(IntentSenderRequest.Builder(sender).build())
    val permission =
        rememberLauncherForActivityResult(RequestPermission()) { granted ->
            val t = pending()
            if (t == null) {
                pendingId = null
                return@rememberLauncherForActivityResult
            }
            if (granted) scope.launch { attempt(t, ::ask) }
            else {
                pendingId = null
                vm.messages.tryEmit("Echo needs storage access to delete files")
            }
        }
    confirm?.let { t ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("Delete this file?") },
            text = { Text("${t.title} will be removed from this device.\n\n${t.path}") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirm = null
                        pendingId = t.id
                        val legacy =
                            Build.VERSION.SDK_INT <= 28 && Uri.parse(t.uri).authority == "media"
                        if (
                            legacy &&
                                ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.WRITE_EXTERNAL_STORAGE,
                                ) != PackageManager.PERMISSION_GRANTED
                        )
                            permission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                        else scope.launch { attempt(t, ::ask) }
                    }
                ) {
                    Text("Delete")
                }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } },
        )
    }
    return { t ->
        val uri = Uri.parse(t.uri)
        if (pendingId == null) {
            if (Build.VERSION.SDK_INT >= 30 && uri.authority == MediaStore.AUTHORITY) {
                pendingId = t.id
                runCatching {
                        ask(
                            MediaStore.createDeleteRequest(context.contentResolver, listOf(uri))
                                .intentSender
                        )
                    }
                    .onFailure {
                        pendingId = null
                        vm.messages.tryEmit("Could not delete ${t.title}")
                    }
            } else confirm = t
        }
    }
}

private sealed interface Removal {
    data object Done : Removal

    data class Ask(val sender: IntentSender) : Removal

    data class Failed(val reason: String) : Removal
}

/** Deletes the file once the listener has confirmed. Runs on an IO thread. */
private fun removeFile(context: Context, t: Track): Removal {
    val cr = context.contentResolver
    val uri = Uri.parse(t.uri)
    return try {
        when {
            uri.authority == MediaStore.AUTHORITY -> {
                val rows = cr.delete(uri, null, null)
                // Below Android 10 the legacy write permission also lets Echo remove the file.
                val legacy = Build.VERSION.SDK_INT <= 28
                val file = File(t.path)
                if (legacy && file.exists()) file.delete()
                if (rows > 0 || (legacy && !file.exists())) Removal.Done
                else Removal.Failed("Could not delete ${t.title}")
            }
            DocumentsContract.isDocumentUri(context, uri) ->
                if (DocumentsContract.deleteDocument(cr, uri)) Removal.Done
                else Removal.Failed("Could not delete ${t.title}")
            uri.scheme == "file" ->
                if (File(uri.path.orEmpty()).delete()) Removal.Done
                else Removal.Failed("Could not delete ${t.title}")
            else -> Removal.Failed("Could not delete ${t.title}")
        }
    } catch (e: SecurityException) {
        if (Build.VERSION.SDK_INT >= 29 && e is RecoverableSecurityException)
            Removal.Ask(e.userAction.actionIntent.intentSender)
        else if (DocumentsContract.isDocumentUri(context, uri))
            Removal.Failed("Echo can only read this folder. Delete the file in a file manager.")
        else Removal.Failed("Echo is not allowed to delete ${t.title}")
    } catch (e: Exception) {
        Removal.Failed(e.message ?: "Could not delete ${t.title}")
    }
}
