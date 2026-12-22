package dev.echo.ui

import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.echo.data.local.*

@Composable
fun DownloadButton(track: Track, row: OfflineSong?) {
    val vm = VM.current
    val nav = Nav.current
    when (row?.state) {
        null,
        "Failed" ->
            Btn(Icons.Rounded.Download, "Download " + track.title) { vm.download(listOf(track)) }
        "Ready" ->
            Btn(Icons.Rounded.OfflinePin, "Saved offline", Accent) { nav.category = "Downloads" }
        else ->
            Btn(Icons.Rounded.Downloading, "View progress", Accent) { nav.category = "Downloads" }
    }
}

@Composable
fun DownloadSpace() {
    val vm = VM.current
    val nav = Nav.current
    val rows by vm.offline.collectAsStateWithLifecycle()
    val size = Formatter.formatFileSize(LocalContext.current, rows.sumOf { it.bytes })
    Section("Offline music")
    Toggle("Unmetered downloads only", Keys.wifiOnly)
    Text("Applies to new downloads. Unmetered networks usually include Wi-Fi.", color = Dim)
    TextButton({
        nav.settings = false
        nav.detail = null
        nav.tab = 2
        nav.category = "Downloads"
    }) {
        Text("Manage downloads · $size")
    }
}

@Composable
fun OfflineLibrary(close: () -> Unit) {
    val vm = VM.current
    val nav = Nav.current
    val db = DB.current
    val context = LocalContext.current
    val rows by vm.offline.collectAsStateWithLifecycle()
    val groups by vm.offlineGroups.collectAsStateWithLifecycle()
    var group by remember { mutableStateOf<OfflineGroup?>(null) }
    var delete by remember { mutableStateOf<OfflineSong?>(null) }
    var clear by remember { mutableStateOf(false) }
    val lookup = remember(rows) { rows.associateBy { it.song } }
    val filtered =
        remember(group, lookup, groups) {
            groups.find { it.first == group }?.second?.mapNotNull { lookup[it] } ?: rows
        }
    val tracks =
        remember(db, filtered) {
            filtered.filter { it.state == "Ready" }.mapNotNull { db.index[it.song] }
        }
    fun up() {
        if (group != null) group = null else close()
    }
    BackHandler(!nav.player && !nav.settings) { up() }
    LaunchedEffect(Unit) { vm.run { vm.downloads.reconcile() } }
    Top(group?.title ?: "Downloads", ::up) {
        if (group == null && rows.isNotEmpty())
            Btn(Icons.Rounded.DeleteOutline, "Clear all downloads") { clear = true }
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
    ) {
        item {
            Label(
                "${tracks.size} offline · " +
                    Formatter.formatFileSize(
                        context,
                        filtered.distinctBy { it.song }.sumOf { it.bytes },
                    )
            )
            if (tracks.isNotEmpty())
                FilledTonalButton(
                    { vm.run { vm.audio.play(tracks) } },
                    Modifier.padding(vertical = 8.dp),
                ) {
                    Text("Play offline")
                }
            if (group == null) Toggle("Unmetered downloads only", Keys.wifiOnly)
            if (rows.isEmpty()) {
                Section("Take your music with you")
                Text("Choose a song, album or playlist in Navidrome and tap Download.", color = Dim)
                TextButton({ nav.category = "Navidrome" }) { Text("Open Navidrome") }
            }
        }
        if (group == null)
            items(groups.filter { it.second.any(lookup::containsKey) }, key = { it.first.id }) {
                (folder, ids) ->
                Row(
                    Modifier.fillMaxWidth().clickable { group = folder }.padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Names(
                        folder.title,
                        folder.kind +
                            " · " +
                            ids.count { lookup[it]?.state == "Ready" } +
                            " / " +
                            ids.size,
                        Modifier.weight(1f),
                    )
                    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null)
                }
            }
        if (group == null && rows.isNotEmpty()) item { Section("All songs") }
        itemsIndexed(filtered, key = { i, r -> "$i:${r.song}" }) { i, row ->
            val t = db.index[row.song] ?: return@itemsIndexed
            val ready = row.state == "Ready"
            val failed = row.state == "Failed"
            val status =
                when (row.state) {
                    "Ready" -> t.artist + " · " + Formatter.formatFileSize(context, row.bytes)
                    "Downloading" ->
                        if (row.total > 0) "${row.bytes*100/row.total}% downloaded"
                        else Formatter.formatFileSize(context, row.bytes)
                    "Unmetered" -> "Waiting for unmetered network"
                    "Waiting" -> "Queued · waiting for network or storage"
                    "Retrying" -> "Retrying transfer"
                    else -> row.error ?: "Transfer interrupted"
                }
            Row(
                Modifier.fillMaxWidth()
                    .clickable(enabled = ready) {
                        val index =
                            filtered.take(i).count { it.state == "Ready" && it.song in db.index }
                        if (index in tracks.indices) vm.run { vm.audio.play(tracks, index) }
                    }
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Art(t, Modifier.size(46.dp))
                Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                    Text(t.title, maxLines = 2)
                    Text(
                        status,
                        color = if (failed) MaterialTheme.colorScheme.error else Dim,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (row.state == "Downloading") {
                        if (row.total > 0)
                            LinearProgressIndicator(
                                progress = { row.bytes.toFloat() / row.total },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        else LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                }
                if (failed)
                    Btn(Icons.Rounded.Refresh, "Retry " + t.title) { vm.download(listOf(t)) }
                Btn(
                    if (ready) Icons.Rounded.DeleteOutline else Icons.Rounded.Close,
                    (if (ready) "Remove " else "Cancel ") + t.title,
                ) {
                    if (ready) delete = row else vm.run { vm.downloads.remove(row.song) }
                }
            }
        }
    }
    if (delete != null || clear)
        AlertDialog(
            onDismissRequest = {
                delete = null
                clear = false
            },
            title = { Text(if (clear) "Clear all downloads?" else "Remove downloaded song?") },
            text = {
                Text(
                    if (clear)
                        "Cancel transfers and remove all offline music from this device. Your server and local library stay unchanged."
                    else
                        "This removes the offline copy from every downloaded collection. Your original stays on Navidrome."
                )
            },
            confirmButton = {
                TextButton({
                    val item = delete
                    vm.run {
                        if (item == null) vm.downloads.clear() else vm.downloads.remove(item.song)
                    }
                    clear = false
                    delete = null
                }) {
                    Text("Remove")
                }
            },
            dismissButton = {
                TextButton({
                    clear = false
                    delete = null
                }) {
                    Text("Keep")
                }
            },
        )
}
