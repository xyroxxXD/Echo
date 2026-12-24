package dev.echo.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.echo.data.remote.Page as ServerPage
import dev.echo.data.remote.ServerShelf
import dev.echo.data.remote.safeError
import dev.echo.ui.icons.Refresh
import kotlinx.coroutines.CancellationException

private data class Discovered(
    val shelves: List<ServerShelf> = emptyList(),
    val busy: Boolean = true,
    val failure: String? = null,
)

/** Loads the server's album shelves. Raising [attempt] asks the server again. */
@Composable
private fun rememberDiscovery(attempt: Int): Discovered {
    val server = VM.current.server
    val account by server.account.collectAsStateWithLifecycle()
    var state by remember(account) { mutableStateOf(Discovered()) }
    LaunchedEffect(server, account, attempt) {
        state = state.copy(busy = true, failure = null)
        state =
            try {
                server.restore()
                if (server.account.value == null) Discovered(busy = false)
                else Discovered(server.discover(attempt > 0), false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                state.copy(busy = false, failure = safeError(e))
            }
    }
    return state
}

@Composable
private fun AlbumStrip(shelf: ServerShelf, open: (ServerPage) -> Unit) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 18.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        itemsIndexed(shelf.albums, key = { _, p -> p.id }) { i, page ->
            Column(Modifier.width(151.dp).arrive(i + 1).cardPress { open(page) }) {
                ServerCover(page, Modifier.fillMaxWidth().aspectRatio(1f))
                Spacer(Modifier.height(9.dp))
                Names(page.title, page.subtitle, Modifier.padding(horizontal = 3.dp))
            }
        }
    }
}

/** The Discover page of the Navidrome library. */
@Composable
fun ServerDiscover(open: (ServerPage) -> Unit) {
    var attempt by remember { mutableIntStateOf(0) }
    val found = rememberDiscovery(attempt)
    LazyColumn(
        Modifier.fillMaxSize().pageEntrance(),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        items(found.shelves, key = { it.title }) { shelf ->
            Heading(shelf.title)
            AlbumStrip(shelf, open)
        }
        item {
            when {
                found.busy ->
                    LinearProgressIndicator(
                        Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 24.dp)
                    )
                found.failure != null ->
                    Column(Modifier.padding(18.dp)) {
                        Text(found.failure, color = MaterialTheme.colorScheme.error)
                        TextButton({ attempt++ }) { Text("Retry") }
                    }
                found.shelves.isEmpty() -> Empty("No albums on this server yet.")
                else ->
                    TextButton(
                        { attempt++ },
                        Modifier.fillMaxWidth().padding(top = 16.dp),
                    ) {
                        Icon(Icons.Rounded.Refresh, null)
                        Text("  Refresh")
                    }
            }
        }
    }
}

/** The server's newest albums on Home. Shows nothing without an account or a connection. */
@Composable
fun ServerHome() {
    val nav = Nav.current
    val shelf = rememberDiscovery(0).shelves.firstOrNull() ?: return
    fun open(page: ServerPage?) {
        nav.serverPage = page
        nav.detail = null
        nav.category = "Navidrome"
        nav.tab = 2
    }
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { Heading("New on Navidrome") }
            TextButton({ open(null) }, Modifier.padding(top = 14.dp, end = 8.dp)) { Text("See all") }
        }
        AlbumStrip(shelf, ::open)
    }
}
