package dev.echo.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import dev.echo.data.local.*
import dev.echo.data.remote.Listing
import dev.echo.data.remote.PAGE_SIZE
import dev.echo.data.remote.Page as ServerPage
import dev.echo.data.remote.PlaylistEdit
import dev.echo.data.remote.append
import dev.echo.data.remote.safeError
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

@Composable
fun ServerSettings(onBrowse: () -> Unit = {}) {
    val nav = Nav.current
    val vm = VM.current
    val server = vm.server
    val account by server.account.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    // Credentials deliberately do not survive saved-instance-state serialization.
    var address by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
    LaunchedEffect(server) {
        try {
            server.restore()
        } catch (e: Exception) {
            error = safeError(e)
        }
    }
    Section(if (account == null) "Connect your server" else "Your server")
    if (account == null) {
        Text(
            "Use the HTTPS address of your Navidrome installation, including its base path. Local playback needs no account.",
            color = Dim,
        )
        OutlinedTextField(
            address,
            { address = it },
            Modifier.fillMaxWidth().padding(top = 16.dp),
            singleLine = true,
            label = { Text("Server URL") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        )
        OutlinedTextField(
            user,
            { user = it },
            Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("Username") },
        )
        OutlinedTextField(
            secret,
            { secret = it },
            Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("Password") },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        )
        Button(
            {
                focus.clearFocus()
                scope.launch {
                    busy = true
                    error = null
                    try {
                        server.connect(address, user, secret)
                        secret = ""
                        user = ""
                        address = ""
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        error = safeError(e)
                    } finally {
                        busy = false
                    }
                }
            },
            Modifier.padding(top = 14.dp),
            enabled = !busy && address.isNotBlank() && user.isNotBlank() && secret.isNotEmpty(),
        ) {
            Text(if (busy) "Checking connection…" else "Connect")
        }
        Text(
            "Echo encrypts your account on this device using Android Keystore. It is excluded from Echo backups.",
            color = Dim,
        )
    } else {
        Text(account?.label.orEmpty(), color = Accent)
        Toggle("Send hearts to Navidrome", Keys.serverHearts)
        Toggle("Send plays to Navidrome", Keys.serverPlays)
        Text(
            "Your server then shows the songs you heart and play in Echo.",
            color = Dim,
        )
        Button(
            {
                nav.detail = null
                nav.tab = 2
                nav.category = "Navidrome"
                nav.settings = false
                onBrowse()
            },
            Modifier.padding(vertical = 12.dp),
        ) {
            Text("Browse server")
        }
        OutlinedButton({
            scope.launch {
                if (
                    vm.audio.state.value.playing &&
                        vm.audio.state.value.id?.startsWith("nav:") == true
                )
                    vm.audio.toggle()
                try {
                    server.disconnect()
                    error = null
                } catch (e: Exception) {
                    error = "Could not clear the account. Unlock the device and retry."
                }
            }
        }) {
            Text("Sign out")
        }
        Text(
            "Signing out removes saved credentials. Tracks already saved on this device remain here.",
            color = Dim,
        )
    }
    error?.let {
        Text(it, Modifier.padding(vertical = 12.dp), color = MaterialTheme.colorScheme.error)
    }
}

@Composable
fun ServerLibrary(close: () -> Unit) {
    val server = VM.current.server
    val account by server.account.collectAsStateWithLifecycle()
    val nav = Nav.current
    var stack by remember(account) {
        mutableStateOf(listOf(ServerPage("Discover")) + listOfNotNull(nav.serverPage))
    }
    LaunchedEffect(Unit) { nav.serverPage = null }
    var query by remember(account) { mutableStateOf("") }
    var settings by remember { mutableStateOf(false) }
    LaunchedEffect(server) { runCatching { server.restore() } }
    val page = stack.last()
    val atRoot = stack.size == 1
    fun up() {
        when {
            settings -> settings = false
            !atRoot -> stack = stack.dropLast(1)
            query.isNotEmpty() -> query = ""
            else -> close()
        }
    }
    BackHandler(!nav.player && !nav.settings) { up() }
    Top(if (atRoot || settings) "Navidrome" else page.title, ::up) {
        if (
            account != null &&
                !settings &&
                page.kind in listOf("Albums", "Artist") &&
                query.isBlank()
        ) {
            val grid = Pref.current[Keys.serverGrid] == true
            val vm = VM.current
            Btn(
                if (grid) Icons.AutoMirrored.Rounded.List else Icons.Rounded.GridView,
                if (grid) "Show album list" else "Show album grid",
            ) {
                vm.set(Keys.serverGrid, !grid)
            }
        }
        Btn(Icons.Rounded.Download, "Downloads") { nav.category = "Downloads" }
        if (account != null)
            Btn(Icons.Rounded.AccountCircle, "Server account") { settings = !settings }
    }
    if (settings || account == null) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)
        ) {
            ServerSettings { settings = false }
            if (account != null) TextButton({ settings = false }) { Text("Return to music") }
        }
        return
    }
    if (atRoot) {
        OutlinedTextField(
            query,
            { query = it },
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            shape = CircleShape,
            singleLine = true,
            leadingIcon = { Icon(Icons.Rounded.Search, null) },
            trailingIcon = {
                if (query.isNotEmpty())
                    Btn(Icons.Rounded.Close, "Clear server search") { query = "" }
            },
            placeholder = { Text("Search Navidrome") },
        )
        Spacer(Modifier.height(10.dp))
        Chips(
            listOf("Discover", "Albums", "Artists", "Songs", "Playlists", "Favorites"),
            if (query.isBlank()) page.kind else "",
        ) {
            query = ""
            stack = listOf(ServerPage(it))
        }
    }
    val request =
        if (atRoot && query.isNotBlank()) ServerPage("Search", id = query.trim()) else page
    key(request, account) {
        if (request.kind == "Discover") ServerDiscover { stack = stack + it }
        else ServerResults(request, { stack = stack + it }, ::up)
    }
}

@Composable
private fun ServerResults(page: ServerPage, open: (ServerPage) -> Unit, back: () -> Unit) {
    val vm = VM.current
    val nav = Nav.current
    val server = vm.server
    val grid = Pref.current[Keys.serverGrid] == true && page.kind in listOf("Albums", "Artist")
    val state = rememberLazyGridState()
    var data by remember { mutableStateOf(Listing()) }
    var offset by remember { mutableIntStateOf(0) }
    var attempt by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(true) }
    var failure by remember { mutableStateOf<String?>(null) }
    val version by server.playlistChanges.collectAsStateWithLifecycle()
    val revision = if (page.kind in listOf("Playlist", "Playlists", "Search")) version else 0
    var loadedRevision by remember { mutableIntStateOf(revision) }
    LaunchedEffect(offset, attempt, revision) {
        busy = true
        failure = null
        if (revision != loadedRevision) {
            loadedRevision = revision
            if (offset != 0) {
                offset = 0
                return@LaunchedEffect
            }
        }
        if (page.kind == "Search") delay(300)
        try {
            val next = server.load(page, offset)
            val previous = data
            data =
                if (offset == 0) next
                else withContext(Dispatchers.Default) { previous.append(next) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failure = safeError(e)
        } finally {
            busy = false
        }
    }
    // A single collector per page. Wait for layout before asking for the next window.
    LaunchedEffect(data, busy, failure) {
        if (busy || failure != null || !data.more) return@LaunchedEffect
        val expected = data.pages.size + data.songs.size
        snapshotFlow {
                val info = state.layoutInfo
                info.totalItemsCount >= expected &&
                    (info.visibleItemsInfo.lastOrNull()?.index ?: -1) >= info.totalItemsCount - 7
            }
            .first { it }
        busy = true
        offset += PAGE_SIZE
    }
    val entries by vm.offline.collectAsStateWithLifecycle()
    val states = remember(entries) { entries.associateBy { it.song } }
    val songs = data.songs
    val detail = data.playlist
    var create by remember { mutableStateOf(false) }
    var action by remember { mutableStateOf<PlaylistEdit?>(null) }
    if (create)
        CreateServerPlaylist(null, { create = false }) {
            create = false
            if (it != null) open(it)
        }
    action?.let { edit ->
        PlaylistEditDialog(edit, data, { action = null }) { updated ->
            action = null
            when (edit) {
                PlaylistEdit.Delete -> back()
                is PlaylistEdit.Rename ->
                    if (updated != null) {
                        back()
                        open(updated)
                    }
                else -> Unit
            }
        }
    }
    LazyVerticalGrid(
        columns = if (grid) GridCells.Adaptive(140.dp) else GridCells.Fixed(1),
        state = state,
        modifier = Modifier.fillMaxSize().pageEntrance(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (page.kind == "Playlists")
            item("create", span = { GridItemSpan(maxLineSpan) }) {
                TextButton({ create = true }, Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.Add, null)
                    Text("New playlist")
                }
            }
        if (page.kind == "Album")
            item("cover", span = { GridItemSpan(maxLineSpan) }) {
                Column(
                    Modifier.fillMaxWidth().padding(vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    ServerCover(page, Modifier.size(210.dp))
                    Label(page.subtitle, Modifier.padding(top = 14.dp), size = 14)
                }
            }
        if (detail != null)
            item("detail", span = { GridItemSpan(maxLineSpan) }) {
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ServerCover(detail, Modifier.size(62.dp))
                    Names(
                        detail.title,
                        trackCount(songs.size) + if (detail.readOnly) " · Read only" else "",
                        Modifier.weight(1f).padding(horizontal = 10.dp),
                    )
                    if (!detail.readOnly && !busy && failure == null) {
                        Btn(Icons.Rounded.Edit, "Rename playlist") {
                            action = PlaylistEdit.Rename(detail.title)
                        }
                        Btn(Icons.Rounded.DeleteOutline, "Delete playlist") {
                            action = PlaylistEdit.Delete
                        }
                    }
                }
            }
        if (songs.isNotEmpty())
            item("actions", span = { GridItemSpan(maxLineSpan) }) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    FilledTonalButton({ vm.playServer(songs, 0) }) { Text("Play · " + songs.size) }
                    if (page.kind == "Album" || detail != null)
                        TextButton({ vm.download(songs, detail ?: page) }) { Text("Download") }
                    Spacer(Modifier.weight(1f))
                    Btn(Icons.Rounded.Add, "Add to queue") { vm.playServer(songs, 0, true) }
                }
            }
        itemsIndexed(data.pages, key = { i, p -> "folder:$i:${p.kind}:${p.id}" }) { _, child ->
            ServerCollection(child, grid) { open(child) }
        }
        itemsIndexed(songs, key = { i, t -> "song:$i:${t.id}" }) { i, t ->
            var menu by remember { mutableStateOf(false) }
            Row(
                Modifier.fillMaxWidth()
                    .clip(MaterialTheme.shapes.medium)
                    .cardPress({ menu = true }) { vm.playServer(songs, i) }
                    .padding(vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Art(t, Modifier.size(50.dp))
                Names(
                    t.title,
                    t.artist + " · " + t.album,
                    Modifier.weight(1f).padding(horizontal = 10.dp),
                    active = Active.current?.id == t.id,
                )
                DownloadButton(t, states[t.id])
                Box {
                    Btn(Icons.Rounded.MoreVert, "Options for " + t.title) { menu = true }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem(
                            { Text("Add to queue") },
                            {
                                menu = false
                                vm.playServer(listOf(t), 0, true)
                            },
                        )
                        DropdownMenuItem(
                            { Text("Add to Navidrome playlist") },
                            {
                                menu = false
                                nav.serverSong = t
                            },
                        )
                        if (detail != null && !detail.readOnly && !busy && failure == null) {
                            if (songs.size > 1)
                                DropdownMenuItem(
                                    { Text("Move to position") },
                                    {
                                        menu = false
                                        action = PlaylistEdit.Move(i, i)
                                    },
                                )
                            DropdownMenuItem(
                                { Text("Remove from playlist") },
                                {
                                    menu = false
                                    action = PlaylistEdit.Remove(i)
                                },
                            )
                        }
                    }
                }
            }
        }
        // The initial skeleton must not anchor the viewport to the footer when rows arrive.
        item(span = { GridItemSpan(maxLineSpan) }) {
            when {
                busy && songs.isEmpty() && data.pages.isEmpty() ->
                    Column { repeat(5) { ServerSkeleton() } }
                busy -> LinearProgressIndicator(Modifier.fillMaxWidth())
                failure != null ->
                    Column {
                        Text(failure.orEmpty(), color = MaterialTheme.colorScheme.error)
                        TextButton({ attempt++ }) { Text("Retry") }
                    }
                songs.isEmpty() && data.pages.isEmpty() ->
                    Empty(
                        if (detail != null) "Add songs from a track’s menu."
                        else "No results on this server."
                    )
            }
        }
    }
}

@Composable
private fun ServerCollection(page: ServerPage, grid: Boolean, open: () -> Unit) {
    val row = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).cardPress(onClick = open)
    if (grid) {
        Column(row.padding(vertical = 8.dp)) {
            ServerCover(page, Modifier.fillMaxWidth().aspectRatio(1f))
            Names(page.title, page.subtitle, Modifier.fillMaxWidth().padding(top = 7.dp))
        }
    } else {
        Row(row.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            ServerCover(page, Modifier.size(54.dp))
            Names(page.title, page.subtitle, Modifier.weight(1f).padding(horizontal = 12.dp))
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = Dim)
        }
    }
}

@Composable
internal fun ServerCover(page: ServerPage, modifier: Modifier) {
    val context = LocalContext.current
    val motion = Pref.current.motionEnabled()
    val model =
        remember(page.artwork, page.revision) {
            page.artwork?.let { Artwork(it, it, "page/" + page.revision) }
        }
    val request =
        remember(model, context, motion) {
            model?.let {
                ImageRequest.Builder(context)
                    .data(it)
                    .memoryCacheKey(it.toString())
                    .crossfade(if (motion) 170 else 0)
                    .build()
            }
        }
    var loading by remember(model) { mutableStateOf(request != null) }
    val shape = if (page.kind == "Artist") CircleShape else MaterialTheme.shapes.medium
    Box(modifier.clip(shape), contentAlignment = Alignment.Center) {
        SleeveArt(page.id, page.kind + "s", Modifier.matchParentSize())
        if (request != null) {
            AsyncImage(
                request,
                null,
                Modifier.matchParentSize(),
                contentScale = ContentScale.Crop,
                onLoading = { loading = true },
                onSuccess = { loading = false },
                onError = { loading = false },
            )
            if (loading) Box(Modifier.matchParentSize().background(Raised))
        }
    }
}

@Composable
private fun ServerSkeleton() {
    Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        val surface = Raised
        Spacer(Modifier.size(54.dp).background(surface, MaterialTheme.shapes.medium))
        Column(
            Modifier.weight(1f).padding(start = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Spacer(Modifier.fillMaxWidth(.7f).height(14.dp).background(surface, CircleShape))
            Spacer(Modifier.fillMaxWidth(.44f).height(10.dp).background(surface, CircleShape))
        }
    }
}
