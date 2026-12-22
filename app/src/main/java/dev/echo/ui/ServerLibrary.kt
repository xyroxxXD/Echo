package dev.echo.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.echo.data.local.*
import dev.echo.data.remote.Listing
import dev.echo.data.remote.Page as ServerPage
import dev.echo.data.remote.safeError
import kotlinx.coroutines.*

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
    var stack by remember(account) { mutableStateOf(listOf(ServerPage("Albums"))) }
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
        Chips(
            listOf("Albums", "Artists", "Songs", "Playlists"),
            if (query.isBlank()) page.kind else "",
        ) {
            query = ""
            stack = listOf(ServerPage(it))
        }
    }
    val request =
        if (atRoot && query.isNotBlank()) ServerPage("Search", id = query.trim()) else page
    key(request, account) { ServerResults(request) { stack = stack + it } }
}

@Composable
private fun ServerResults(page: ServerPage, open: (ServerPage) -> Unit) {
    val vm = VM.current
    var data by remember { mutableStateOf(Listing()) }
    var offset by remember { mutableIntStateOf(0) }
    var attempt by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(true) }
    var failure by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(offset, attempt) {
        busy = true
        failure = null
        if (page.kind == "Search") delay(300)
        try {
            val next = vm.server.load(page, offset)
            data =
                if (offset == 0) next
                else Listing(data.pages + next.pages, data.songs + next.songs, next.more)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failure = safeError(e)
        } finally {
            busy = false
        }
    }
    val entries by vm.offline.collectAsStateWithLifecycle()
    val states = remember(entries) { entries.associateBy { it.song } }
    val songs = data.songs
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
    ) {
        if (songs.isNotEmpty())
            item("actions") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FilledTonalButton({ vm.playServer(songs, 0) }) { Text("Play · " + songs.size) }
                    if (page.kind == "Album" || page.kind == "Playlist")
                        TextButton({ vm.download(songs, page) }) { Text("Download") }
                    Btn(Icons.Rounded.Add, "Add to queue") { vm.playServer(songs, 0, true) }
                }
            }
        itemsIndexed(data.pages, key = { i, p -> "folder:$i:${p.id}" }) { _, child ->
            Row(
                Modifier.fillMaxWidth().clickable { open(child) }.padding(vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    when (child.kind) {
                        "Artist" -> Icons.Rounded.Person
                        "Album" -> Icons.Rounded.Album
                        else -> Icons.Rounded.LibraryMusic
                    },
                    null,
                    Modifier.size(48.dp).background(Raised, CardShape).padding(10.dp),
                    tint = Accent,
                )
                Names(child.title, child.kind, Modifier.weight(1f).padding(horizontal = 12.dp))
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = Dim)
            }
        }
        itemsIndexed(songs, key = { i, t -> "song:$i:${t.id}" }) { i, t ->
            Row(
                Modifier.fillMaxWidth()
                    .clickable { vm.playServer(songs, i) }
                    .padding(vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Art(t, Modifier.size(52.dp))
                Names(
                    t.title,
                    t.artist + " · " + t.album,
                    Modifier.weight(1f).padding(horizontal = 10.dp),
                )
                DownloadButton(t, states[t.id])
                Btn(Icons.Rounded.Add, "Queue " + t.title) { vm.playServer(listOf(t), 0, true) }
            }
        }
        item("status") {
            when {
                busy -> LinearProgressIndicator(Modifier.fillMaxWidth())
                failure != null ->
                    Column {
                        Text(failure.orEmpty(), color = MaterialTheme.colorScheme.error)
                        TextButton({ attempt++ }) { Text("Retry") }
                    }
                data.more ->
                    OutlinedButton({ offset += 100 }, Modifier.fillMaxWidth()) { Text("Load more") }
                songs.isEmpty() && data.pages.isEmpty() -> Empty("No results on this server.")
            }
        }
    }
}
