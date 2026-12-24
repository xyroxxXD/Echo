package dev.echo.data.repository

import android.content.*
import android.database.ContentObserver
import android.net.Uri
import android.provider.MediaStore
import androidx.datastore.preferences.core.Preferences
import coil.imageLoader
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.echo.data.local.*
import dev.echo.domain.usecase.SmartList
import dev.echo.domain.usecase.SplitPolicy
import dev.echo.domain.usecase.smartLists
import javax.inject.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.*

data class Catalog(
    val tracks: List<Track> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
    val entries: List<Entry> = emptyList(),
    val progress: Map<String, PodcastProgress> = emptyMap(),
    val lyrics: Map<String, Lyrics> = emptyMap(),
    val split: SplitPolicy = SplitPolicy(),
    val originals: List<Track> = emptyList(),
    /** The user's own smart playlists. */
    val recipes: List<SmartList> = emptyList(),
) {
    val index by lazy { (originals + tracks).associateBy { it.id } }

    fun playlist(id: Long) = playable(id).mapNotNull { index[it.trackId] }

    /** The entries behind [playlist], in the same order, without songs missing from the library. */
    fun playable(id: Long) = entries.filter { it.playlistId == id && it.trackId in index }
}

@Singleton
class LibraryRepository
@Inject
constructor(
    @ApplicationContext private val context: Context,
    private val dao: LibraryDao,
    private val scanner: Scanner,
    private val settings: Settings,
    private val analyzer: Analyzer,
) {
    @OptIn(coil.annotation.ExperimentalCoilApi::class)
    suspend fun storage(clear: String = "") =
        withContext(Dispatchers.IO) {
            val serverArt = java.io.File(context.cacheDir, "server-art")
            val loader = context.imageLoader
            if (clear == "art") {
                clearArtwork()
                serverArt.listFiles()?.forEach { it.delete() }
                loader.memoryCache?.clear()
                loader.diskCache?.clear()
            }
            if (clear == "peaks") {
                dao.clearPeaks()
                Waveform.clear()
            }
            val size =
                artworkBytes() +
                    (serverArt.listFiles()?.sumOf { it.length() } ?: 0L) +
                    (loader.memoryCache?.size ?: 0) +
                    (loader.diskCache?.size ?: 0L)
            val db =
                listOf("echo.db", "echo.db-wal", "echo.db-shm").sumOf {
                    context.getDatabasePath(it).length()
                }
            listOf(size, dao.peakSize(), db)
        }

    // Track ids are file paths, so stats can guess missing artists like the catalog does.
    val recap =
        dao.recap()
            .map { rows ->
                rows.map { row ->
                    dev.echo.domain.usecase.shownArtist(row.artist, row.title, row.trackId).let {
                        if (it == row.artist) row else row.copy(artist = it)
                    }
                }
            }
            .flowOn(Dispatchers.Default)
    val features = dao.features()
    val history = dao.history()
    val catalog =
        combine(
                // Display only: tracks without an artist tag borrow one from "Artist - Title".
                dao.tracks().map { list ->
                    list.map { dev.echo.domain.usecase.withGuessedArtist(it) }
                },
                dao.lists(),
                dao.entries(),
                dao.progress(),
                dao.lyrics(),
            ) { tracks, lists, entries, progress, lyrics ->
                val parents =
                    tracks
                        .asSequence()
                        .filter { it.cueStart != null }
                        .map { it.id.substringBeforeLast("#cue:") }
                        .toHashSet()
                Catalog(
                    tracks.filterNot { it.remote || it.id in parents },
                    lists,
                    entries,
                    progress.associateBy { it.id },
                    lyrics.associateBy { it.id },
                    originals = tracks.filter { it.remote || it.id in parents },
                )
            }
            .combine(
                settings.flow
                    .map {
                        SplitPolicy(
                            it[Keys.artistSplit].orEmpty(),
                            it[Keys.genreSplit].orEmpty(),
                            it[Keys.extractFeat] == true,
                        ) to it[Keys.smartLists]
                    }
                    .distinctUntilChanged()
            ) { c, (policy, lists) ->
                c.copy(split = policy, recipes = smartLists(lists)).also { it.index }
            }
            .flowOn(Dispatchers.Default)
    val rules = dao.rules()
    val options = settings.flow
    val status = scanner.status.asStateFlow()

    suspend fun refresh() = scanner.scan().also { analyzer.start() }

    /** Tracks as stored, without the display-only artist adjustments of the catalog. */
    suspend fun stored() = dao.all().filterNot { it.remote }

    /** Tracks skipped in their first seconds, most recent first (Skip Radar). */
    val skips = dao.earlySkips(dev.echo.playback.EARLY_SKIP_MS)

    suspend fun keep(id: String) = dao.clearSkips(id)

    /** Forgets a deleted file's skips and rescans so it leaves the library. */
    suspend fun deleted(id: String) {
        dao.clearSkips(id)
        refresh()
    }

    /** Toggles the heart and returns whether the song has one now. */
    suspend fun favorite(id: String): Boolean {
        dao.heart(id)
        return dao.get(id)?.favorite == true
    }

    suspend fun shift(id: String, delta: Long) = dao.shift(id, delta)

    suspend fun peaks(track: Track) = dev.echo.data.local.Waveform.load(context, track, dao)

    fun cues(id: String) = dao.cues(id)

    suspend fun chapters(track: Track) = dev.echo.data.local.Chapters.load(context, track)

    suspend fun addCue(cue: HotCue) = dao.addCue(cue)

    suspend fun removeCue(id: Long) = dao.removeCue(id)

    suspend fun save(name: String, ids: List<String>, list: Long?) = dao.playlist(name, ids, list)

    suspend fun move(list: Long, from: Int, to: Int) = dao.move(list, from, to)

    suspend fun delete(id: Long) = dao.deleteList(id)

    suspend fun remove(list: Long, ordinal: Int) = dao.remove(list, ordinal)

    suspend fun edit(transform: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) =
        settings.edit(transform)

    suspend fun <T> set(key: Preferences.Key<T>, value: T) {
        settings.set(key, value)
        if (key == Keys.classify || key == Keys.whitelist) refresh()
    }

    suspend fun rule(rule: FolderRule, remove: Boolean = false) {
        if (remove) {
            dao.forget(rule.path)
            rule.tree?.let { tree ->
                val uri = Uri.parse(tree)
                context.contentResolver.persistedUriPermissions
                    .firstOrNull { it.uri == uri }
                    ?.let {
                        context.contentResolver.releasePersistableUriPermission(
                            uri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION or
                                (if (it.isWritePermission) Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                                else 0),
                        )
                    }
            }
        } else dao.save(rule)
        refresh()
    }

    // One watcher per process, started by the UI or the playback service, whichever comes first.
    // It lives as long as the process, so downloads appear while either one is alive.
    private val watcher = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val watching = java.util.concurrent.atomic.AtomicBoolean()

    /** Starts watching MediaStore and SAF folders for new or removed audio; safe to call often. */
    fun observe() {
        if (watching.compareAndSet(false, true)) watcher.launch { watch() }
    }

    @OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
    private suspend fun watch() {
        analyzer.start()
        combine(options.map { it[Keys.automatic] != false }.distinctUntilChanged(), rules) {
                enabled,
                folders ->
                enabled to folders.mapNotNull { it.tree?.takeIf { _ -> it.mode != Mode.EXCLUDE } }
            }
            .distinctUntilChanged()
            .flatMapLatest { (enabled, trees) ->
                if (!enabled) emptyFlow()
                else
                    callbackFlow<Unit> {
                        val observer =
                            object : ContentObserver(null) {
                                override fun onChange(selfChange: Boolean) {
                                    trySend(Unit)
                                }
                            }
                        val cr = context.contentResolver
                        runCatching {
                            cr.registerContentObserver(
                                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                                true,
                                observer,
                            )
                        }
                        // Documents providers only report changes in folders with an open cursor.
                        val cursors =
                            withContext(Dispatchers.IO) {
                                trees.flatMap {
                                    runCatching { scanner.watch(Uri.parse(it), observer) }
                                        .getOrDefault(emptyList())
                                }
                            }
                        trySend(Unit)
                        awaitClose {
                            cr.unregisterContentObserver(observer)
                            cursors.forEach { runCatching { it.close() } }
                        }
                    }
            }
            // Downloaders write, tag and rename a file in quick steps; wait for them to settle.
            .debounce(WATCH_SETTLE_MS)
            .conflate()
            .collect { runCatching { refresh() } }
    }
}

const val WATCH_SETTLE_MS = 3000L
