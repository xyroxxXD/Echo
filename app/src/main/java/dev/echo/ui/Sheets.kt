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
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.echo.data.local.*
import dev.echo.domain.usecase.*
import dev.echo.playback.*
import dev.echo.ui.icons.Album
import dev.echo.ui.icons.Close
import dev.echo.ui.icons.Delete
import dev.echo.ui.icons.DeleteOutline
import dev.echo.ui.icons.DirectionsCar
import dev.echo.ui.icons.Edit
import dev.echo.ui.icons.Favorite
import dev.echo.ui.icons.FileUpload
import dev.echo.ui.icons.Person
import dev.echo.ui.icons.PlaylistAdd
import dev.echo.ui.icons.PlaylistPlay
import dev.echo.ui.icons.QueueMusic
import dev.echo.ui.icons.Radio
import dev.echo.ui.icons.RemoveCircleOutline
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

@Composable
fun Action(label: String, icon: ImageVector, click: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .clickable(onClick = click)
            .padding(horizontal = 21.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = Accent)
        Text(label, Modifier.padding(start = 16.dp), fontSize = 16.sp)
    }
}

@Composable
fun Sheets(name: String) {
    val nav = Nav.current
    val vm = VM.current
    // Kept as State: each sheet reads only the fields it shows, so position updates do not
    // recompose the whole sheet.
    val now = vm.audio.state.collectAsStateWithLifecycle()
    val t = Active.current
    val prefs = Pref.current
    val data = DB.current
    var relative by remember { mutableStateOf(false) }
    val export =
        rememberLauncherForActivityResult(CreateDocument("audio/x-mpegurl")) { uri ->
            if (uri != null) nav.menu?.let { vm.export(uri, it.items, relative) }
            nav.sheet = ""
        }
    fun close() {
        nav.sheet = ""
    }
    ModalBottomSheet(
        onDismissRequest = ::close,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Title(
            when (name) {
                "Audio",
                "Speed",
                "Equalizer" -> "Audio FX"
                else -> name
            },
            Modifier.padding(start = 20.dp, bottom = 15.dp),
        )
        when (name) {
            "Mix builder" -> MixBuilder()
            "Smart playlist" -> SmartListEditor(nav.recipe)
            "Daily mix" -> DailyMixOptions()
            "Equalizer",
            "Audio" -> AudioFx("Equalizer")
            "Speed" -> AudioFx("Speed & pitch")
            "Queue" -> Queue(now)
            "Saved queues" -> SavedQueues(now)
            "Chapters" ->
                if (t != null) {
                    var chapters by remember(t.id) { mutableStateOf(emptyList<Chapter>()) }
                    LaunchedEffect(t.id) { chapters = vm.chapters(t) }
                    val current by
                        remember(chapters) {
                            derivedStateOf {
                                chapters.lastOrNull { it.start <= now.value.position }
                            }
                        }
                    LazyColumn(Modifier.fillMaxHeight(0.7f)) {
                        items(chapters) { c ->
                            val playing = current == c
                            Row(
                                Modifier.fillMaxWidth()
                                    .clickable {
                                        vm.audio.seek(c.start)
                                        close()
                                    }
                                    .padding(horizontal = 21.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Label(
                                    clock(c.start),
                                    Modifier.width(72.dp),
                                    if (playing) Accent else Dim,
                                )
                                Text(
                                    c.title,
                                    color = if (playing) Accent else Ink,
                                    fontWeight = if (playing) FontWeight.Bold else null,
                                )
                            }
                        }
                    }
                }
            "Sleep timer" -> SleepPanel(now, ::close)
            "Audio signal specs" -> t?.let { SignalPanel(it, now) }
            "Repeat" -> RepeatPanel(now, ::close)
            "Edit album tracks" ->
                LazyColumn {
                    items(
                        nav.menu?.items.orEmpty().filter {
                            it.cueStart == null && !it.uri.startsWith("nav:")
                        }
                    ) { item ->
                        Action(item.title, Icons.Rounded.Edit) {
                            nav.editor = item
                            close()
                        }
                    }
                }
            "Options" ->
                nav.menu?.let { s ->
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        Row(
                            Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ShelfArt(s, Modifier.size(58.dp))
                            Names(
                                s.title,
                                s.description(),
                                Modifier.weight(1f).padding(start = 12.dp),
                            )
                        }
                        val track = s.cover
                        if (s.single && track != null) {
                            if (track.remote)
                                Action(
                                    "Add to Navidrome playlist",
                                    Icons.AutoMirrored.Rounded.PlaylistAdd,
                                ) {
                                    nav.serverSong = track
                                    close()
                                }
                            else
                                Action("Often played together", Icons.Rounded.Radio) {
                                    vm.coListening(track)
                                    close()
                                }
                            Action(
                                if (track.favorite) "Remove from favorites" else "Add to favorites",
                                Icons.Rounded.Favorite,
                            ) {
                                vm.heart(track)
                                close()
                            }
                            val playlist =
                                nav.detail?.takeIf { it.kind == "Playlists" }?.key?.toLongOrNull()
                            if (playlist != null) {
                                val entry =
                                    data.entries.firstOrNull {
                                        it.playlistId == playlist && it.trackId == track.id
                                    }
                                if (entry != null)
                                    Action(
                                        "Remove from playlist",
                                        Icons.Rounded.RemoveCircleOutline,
                                    ) {
                                        vm.remove(playlist, entry.ordinal)
                                        close()
                                    }
                            }
                        }
                        if (s.single && track != null && !track.remote && !track.podcast) {
                            Action("Start local radio", Icons.Rounded.Radio) {
                                close()
                                vm.run {
                                    val radio =
                                        kotlinx.coroutines.withContext(
                                            kotlinx.coroutines.Dispatchers.Default
                                        ) {
                                            data.tracks.radio(track, System.currentTimeMillis())
                                        }
                                    vm.play(radio, explicit = true)
                                }
                            }
                            Action("Go to album", Icons.Rounded.Album) {
                                nav.push(
                                    Shelf(
                                        track.album,
                                        data.tracks.filter {
                                            it.albumId == track.albumId && !it.podcast
                                        },
                                        "Albums",
                                        track.albumId,
                                        track.albumArtist,
                                    )
                                )
                                nav.lyrics = false
                                nav.player = false
                                close()
                            }
                            Action("Go to artist", Icons.Rounded.Person) {
                                nav.push(
                                    Shelf(
                                        track.artist,
                                        data.tracks.filter {
                                            !it.podcast &&
                                                (it.artist == track.artist ||
                                                    it.albumArtist == track.artist)
                                        },
                                        "Artists",
                                    )
                                )
                                nav.lyrics = false
                                nav.player = false
                                close()
                            }
                        }
                        Action("Play next", Icons.AutoMirrored.Rounded.PlaylistPlay) {
                            vm.audio.queue(s.items, true)
                            close()
                        }
                        Action(
                            "Insert after latest inserted",
                            Icons.AutoMirrored.Rounded.PlaylistPlay,
                        ) {
                            vm.audio.insert(s.items)
                            close()
                        }
                        Action("Add to queue", Icons.AutoMirrored.Rounded.QueueMusic) {
                            vm.audio.queue(s.items, false)
                            close()
                        }
                        Action("Add to playlist", Icons.AutoMirrored.Rounded.PlaylistAdd) {
                            nav.save = s.items
                            close()
                        }
                        if (s.single && track != null && track.id == t?.id)
                            Action("Drive mode", Icons.Rounded.DirectionsCar) {
                                nav.drive = true
                                close()
                            }
                        if (
                            s.single &&
                                track != null &&
                                track.cueStart == null &&
                                !track.uri.startsWith("nav:")
                        )
                            Action("Edit tags", Icons.Rounded.Edit) {
                                nav.editor = track
                                close()
                            }
                        if (s.kind == "Albums")
                            Action("Edit album tracks", Icons.Rounded.Edit) {
                                nav.sheet = "Edit album tracks"
                            }
                        if (s.kind in listOf("Playlists", "Smart"))
                            Action("Export playlist", Icons.Rounded.FileUpload) {
                                nav.sheet = "Export"
                            }
                        if (s.custom) {
                            Action("Edit smart playlist", Icons.Rounded.Edit) {
                                nav.recipe = data.recipes.firstOrNull { it.key == s.key }
                                nav.sheet = "Smart playlist"
                            }
                            Action("Delete smart playlist", Icons.Rounded.DeleteOutline) {
                                nav.sheet = "Delete smart playlist?"
                            }
                        }
                        if (s.kind == "Playlists")
                            Action("Delete playlist", Icons.Rounded.DeleteOutline) {
                                nav.sheet = "Delete playlist?"
                            }
                    }
                }
            "Export" ->
                listOf("m3u8", "m3u").forEach { extension ->
                    listOf(true, false).forEach { local ->
                        Action(
                            ".$extension · " + if (local) "Relative paths" else "Absolute paths",
                            Icons.Rounded.FileUpload,
                        ) {
                            relative = local
                            export.launch(nav.menu?.title + "." + extension)
                        }
                    }
                }
            "Delete smart playlist?" -> {
                Action("Delete the rules and keep the songs", Icons.Rounded.Delete) {
                    nav.menu?.let { vm.deleteSmart(it.key) }
                    nav.detail = null
                    close()
                }
                Action("Cancel", Icons.Rounded.Close, ::close)
            }
            "Delete playlist?" -> {
                Action("Delete playlist and keep audio files", Icons.Rounded.Delete) {
                    nav.menu?.key?.toLongOrNull()?.let { vm.delete(it) }
                    nav.detail = null
                    close()
                }
                Action("Cancel", Icons.Rounded.Close, ::close)
            }
        }
        Spacer(Modifier.height(18.dp))
    }
}

@Composable
fun Queue(now: State<Now>) {
    val data = DB.current
    val vm = VM.current
    val nav = Nav.current
    val ids by now.select { it.ids }
    val index by now.select { it.index }
    val playing by now.select { it.playing }
    val list = rememberLazyListState(index.coerceAtLeast(0))
    val reorder = rememberReorder(list)
    val queueName by now.select { it.queueName }
    // Moves and removals show at once; the player reports the same order a moment later.
    var shown by remember(ids) { mutableStateOf(ids) }
    Action("Switch queue · " + queueName, Icons.AutoMirrored.Rounded.QueueMusic) {
        nav.sheet = "Saved queues"
    }
    Action("Save queue as playlist", Icons.AutoMirrored.Rounded.PlaylistAdd) {
        nav.save = ids.mapNotNull(data.index::get)
        nav.sheet = ""
    }
    Box(Modifier.padding(horizontal = 21.dp)) { Toggle("Endless queue", Keys.endless) }
    LazyColumn(Modifier.fillMaxWidth().fillMaxHeight(0.74f), state = list) {
        itemsIndexed(shown, key = { i, id -> "$i:$id" }) { i, id ->
            val t = data.index[id]
            val current = i == index && shown == ids
            SwipeAway(
                Modifier.reorderRow(reorder, i, shown.size),
                {
                    if (shown.getOrNull(i) == id && shown == ids) {
                        shown = shown.filterIndexed { at, _ -> at != i }
                        vm.audio.remove(i)
                    }
                },
            ) {
                Row(
                    Modifier.height(ReorderHeight)
                        .fillMaxWidth()
                        .background(
                            if (reorder.dragged == i) Raised
                            else if (current)
                                Accent.copy(.10f)
                                    .compositeOver(MaterialTheme.colorScheme.surface)
                            else MaterialTheme.colorScheme.surface
                        )
                        .clickable { vm.audio.jump(i) }
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Art(t, Modifier.size(46.dp))
                    if (playing && current) PlayingBars(Modifier.padding(start = 8.dp))
                    Names(
                        t?.title ?: id.substringAfterLast('/'),
                        t?.artist.orEmpty(),
                        Modifier.weight(1f).padding(horizontal = 14.dp),
                        current,
                    )
                    if (t != null) Label(clock(t.duration), size = 12)
                    ReorderHandle(reorder, i, shown.size) { from, to ->
                        if (shown == ids) {
                            shown = shown.moved(from, to)
                            vm.audio.move(from, to)
                        }
                    }
                }
            }
        }
    }
}

/** A queue row that follows a sideways swipe, shows what it will do and flies out or back. */
@Composable
private fun SwipeAway(modifier: Modifier, remove: () -> Unit, content: @Composable () -> Unit) {
    val x = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val motion = Pref.current.motionEnabled()
    val action by rememberUpdatedState(remove)
    val warn = MaterialTheme.colorScheme.error
    var width by remember { mutableIntStateOf(1) }
    val armed by remember { derivedStateOf { kotlin.math.abs(x.value) > width / 3f } }
    val toRight by remember { derivedStateOf { x.value > 0f } }
    val moved by remember { derivedStateOf { x.value != 0f } }
    Box(
        modifier
            .onSizeChanged { width = it.width.coerceAtLeast(1) }
            .pointerInput(motion) {
                detectHorizontalDragGestures(
                    onDragEnd = {
                        scope.launch {
                            if (armed) {
                                val side = if (x.value > 0) width else -width
                                if (motion) x.animateTo(side.toFloat(), tween(150))
                                action()
                                x.snapTo(0f)
                            } else if (motion) x.animateTo(0f, spring(.7f, 420f))
                            else x.snapTo(0f)
                        }
                    },
                    onDragCancel = { scope.launch { x.snapTo(0f) } },
                ) { change, dx ->
                    change.consume()
                    scope.launch { x.snapTo(x.value + dx) }
                }
            }
    ) {
        if (moved)
            Box(
                Modifier.matchParentSize()
                    .background(warn.copy(if (armed) .34f else .14f))
                    .padding(horizontal = 24.dp),
                contentAlignment =
                    if (toRight) Alignment.CenterStart else Alignment.CenterEnd,
            ) {
                Icon(Icons.Rounded.Delete, null, tint = warn)
            }
        Box(Modifier.graphicsLayer { translationX = x.value }) { content() }
    }
}

@Composable
fun SaveDialog(items: List<Track>) {
    val vm = VM.current
    val nav = Nav.current
    val data = DB.current
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { nav.save = null },
        title = { Title("Save playlist") },
        text = {
            Column {
                OutlinedTextField(
                    name,
                    { name = it },
                    label = { Text("New playlist name") },
                    singleLine = true,
                )
                if (items.isNotEmpty())
                    LazyColumn(Modifier.heightIn(max = 260.dp)) {
                        items(data.playlists) { playlist ->
                            Action(playlist.name, Icons.AutoMirrored.Rounded.PlaylistAdd) {
                                vm.save(playlist.name, items, playlist.id)
                                nav.save = null
                            }
                        }
                    }
            }
        },
        confirmButton = {
            Button(
                enabled = name.isNotBlank(),
                onClick = {
                    vm.save(name, items)
                    nav.save = null
                },
            ) {
                Text("Create")
            }
        },
        dismissButton = { TextButton(onClick = { nav.save = null }) { Text("Cancel") } },
    )
}
