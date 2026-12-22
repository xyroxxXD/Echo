package dev.echo.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.echo.data.local.Track
import dev.echo.data.remote.*
import dev.echo.data.remote.Page as ServerPage
import kotlinx.coroutines.*

@Composable
internal fun ServerPlaylistPicker(song: Track, close: () -> Unit) {
    val server = VM.current.server
    var folder by remember(song.id) { mutableStateOf<ServerPage?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var create by remember { mutableStateOf(false) }
    var edit by remember { mutableStateOf<PlaylistEdit?>(null) }
    var data by remember(folder, attempt) { mutableStateOf<Listing?>(null) }
    var error by remember(folder, attempt) { mutableStateOf<String?>(null) }
    LaunchedEffect(folder, attempt) {
        try {
            server.restore()
            val account =
                server.account.value ?: throw ServerFailure("Connect to Navidrome in Settings.")
            songId(song.id, account.scope)
            data = server.load(folder ?: ServerPage("Playlists"), 0)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = safeError(e)
        }
    }
    fun back() {
        if (folder != null) folder = null else close()
    }
    if (create) {
        CreateServerPlaylist(song, { create = false }) { close() }
        return
    }
    val contents = data
    val change = edit
    if (change != null && contents != null) {
        PlaylistEditDialog(
            change,
            contents,
            {
                edit = null
                attempt++
            },
        ) {
            close()
        }
        return
    }
    AlertDialog(
        onDismissRequest = ::back,
        title = { Text(folder?.title ?: "Navidrome playlists") },
        text = {
            Column {
                Names(song.title, song.artist, Modifier.padding(bottom = 12.dp))
                when {
                    error != null -> {
                        Text(error.orEmpty(), color = MaterialTheme.colorScheme.error)
                        TextButton({ attempt++ }) { Text("Retry") }
                    }
                    contents == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    folder == null -> {
                        TextButton({ create = true }) { Text("New playlist with this song") }
                        LazyColumn(Modifier.heightIn(max = 320.dp)) {
                            items(contents.pages, key = { it.id }) { page ->
                                Row(
                                    Modifier.fillMaxWidth()
                                        .cardPress { folder = page }
                                        .padding(vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    ServerCover(page, Modifier.size(44.dp))
                                    Names(
                                        page.title,
                                        page.subtitle,
                                        Modifier.weight(1f).padding(start = 10.dp),
                                    )
                                }
                            }
                        }
                    }
                    contents.playlist?.readOnly != false -> Text("This playlist is read only.")
                    else -> {
                        val indices =
                            remember(contents, song.id) {
                                contents.songs.indices.filter { contents.songs[it].id == song.id }
                            }
                        FilledTonalButton({ edit = PlaylistEdit.Add(song) }) {
                            Text(if (indices.isEmpty()) "Add song" else "Add another copy")
                        }
                        if (indices.isNotEmpty()) {
                            Section("In this playlist")
                            LazyColumn(Modifier.heightIn(max = 210.dp)) {
                                items(indices) { i ->
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text("Track ${i+1}", Modifier.weight(1f))
                                        if (contents.songs.size > 1)
                                            Btn(Icons.Rounded.SwapVert, "Move track ${i+1}") {
                                                edit = PlaylistEdit.Move(i, i)
                                            }
                                        Btn(
                                            Icons.Rounded.RemoveCircleOutline,
                                            "Remove track ${i+1}",
                                        ) {
                                            edit = PlaylistEdit.Remove(i)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(::back) { Text(if (folder == null) "Close" else "Back") } },
    )
}

@Composable
internal fun CreateServerPlaylist(song: Track?, cancel: () -> Unit, done: (ServerPage?) -> Unit) =
    PlaylistEditDialog(PlaylistEdit.Create("", song), Listing(), cancel, done)

@Composable
internal fun PlaylistEditDialog(
    action: PlaylistEdit,
    listing: Listing,
    cancel: () -> Unit,
    done: (ServerPage?) -> Unit,
) {
    // Capture the original order so a refresh cannot retarget an edit while confirming.
    val snapshot = remember(action) { listing }
    val vm = VM.current
    val scope = rememberCoroutineScope()
    val current = snapshot.playlist
    var busy by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    var input by
        remember(action) { mutableStateOf(if (action is PlaylistEdit.Rename) action.name else "") }
    val destination = input.toIntOrNull()?.minus(1) ?: -1
    val valid =
        when (action) {
            is PlaylistEdit.Create -> input.isNotBlank()
            is PlaylistEdit.Rename -> input.isNotBlank() && input.trim() != action.name
            is PlaylistEdit.Move ->
                destination in snapshot.songs.indices && destination != action.from
            else -> true
        }
    val title =
        when (action) {
            is PlaylistEdit.Create -> "New Navidrome playlist"
            is PlaylistEdit.Rename -> "Rename playlist"
            is PlaylistEdit.Move -> "Move to position"
            is PlaylistEdit.Remove -> "Remove song?"
            is PlaylistEdit.Add -> "Add song?"
            PlaylistEdit.Delete -> "Delete playlist?"
        }
    AlertDialog(
        onDismissRequest = { if (!busy) cancel() },
        title = { Text(title) },
        text = {
            Column {
                when (action) {
                    is PlaylistEdit.Create,
                    is PlaylistEdit.Rename ->
                        OutlinedTextField(
                            input,
                            { input = it.take(200) },
                            label = { Text("Playlist name") },
                            singleLine = true,
                            enabled = !busy,
                        )
                    is PlaylistEdit.Move -> {
                        Text(
                            "Move “${snapshot.songs[action.from].title}” from position ${action.from+1}."
                        )
                        OutlinedTextField(
                            input,
                            { input = it.filter(Char::isDigit).take(7) },
                            label = { Text("Position · 1–${snapshot.songs.size}") },
                            singleLine = true,
                            enabled = !busy,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        )
                    }
                    is PlaylistEdit.Remove ->
                        Text(
                            "Remove “${snapshot.songs[action.index].title}” at position ${action.index+1} from “${current?.title}”? Your audio file stays on the server."
                        )
                    is PlaylistEdit.Add ->
                        Text("Add “${action.track.title}” to “${current?.title}” on Navidrome?")
                    PlaylistEdit.Delete ->
                        Text(
                            "Delete “${current?.title}” on Navidrome for all listeners? This cannot be undone. Your audio files stay on the server."
                        )
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 14.dp))
                failure?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button(
                enabled = valid && !busy && failure == null,
                onClick = {
                    busy = true
                    scope.launch {
                        try {
                            val change =
                                when (action) {
                                    is PlaylistEdit.Create -> action.copy(name = input)
                                    is PlaylistEdit.Rename -> action.copy(name = input)
                                    is PlaylistEdit.Move -> action.copy(to = destination)
                                    else -> action
                                }
                            val updated = vm.server.editPlaylist(change, current, snapshot.songs)
                            vm.messages.tryEmit(
                                if (action == PlaylistEdit.Delete) "Playlist deleted"
                                else "Playlist saved on Navidrome"
                            )
                            done(updated)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            failure = safeError(e)
                        } finally {
                            busy = false
                        }
                    }
                },
            ) {
                Text(
                    when (action) {
                        is PlaylistEdit.Create -> "Create"
                        is PlaylistEdit.Remove -> "Remove"
                        is PlaylistEdit.Add -> "Add"
                        PlaylistEdit.Delete -> "Delete"
                        else -> "Save"
                    }
                )
            }
        },
        dismissButton = {
            TextButton(cancel, enabled = !busy) { Text(if (failure == null) "Cancel" else "Close") }
        },
    )
}
