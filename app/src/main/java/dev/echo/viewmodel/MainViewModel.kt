package dev.echo.viewmodel

import android.net.Uri
import androidx.datastore.preferences.core.*
import androidx.lifecycle.*
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.echo.data.local.*
import dev.echo.data.repository.Catalog
import dev.echo.domain.usecase.*
import dev.echo.playback.*
import javax.inject.Inject
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

@HiltViewModel
class MainViewModel
@Inject
constructor(
    val downloads: dev.echo.data.remote.Downloads,
    val server: dev.echo.data.remote.Navidrome,
    private val library: Library,
    val audio: Listen,
    val tags: EditTags,
) : ViewModel() {
    private fun <T> Flow<T>.live(initial: T) =
        stateIn(viewModelScope, SharingStarted.Eagerly, initial)

    val offline = downloads.entries.live(emptyList())
    val offlineGroups = downloads.collections.live(emptyList())

    fun download(items: List<Track>, group: dev.echo.data.remote.Page? = null) = run {
        downloads.enqueue(items, group)
        messages.emit("See Downloads for progress")
    }

    val recap = library.recap
    val history = library.history

    /** Tracks with their stored tags, for tools that rewrite tags. */
    suspend fun storedTracks() = library.stored()

    val features = library.features.live(emptyList())
    val db = library.catalog.live(Catalog())
    val initialTab =
        viewModelScope.async {
            when (library.options.first()[Keys.startTab]) {
                "Search" -> 1
                "Library" -> 2
                else -> 0
            }
        }
    val prefs = library.options.live(emptyPreferences())
    val rules = library.rules.live(emptyList())
    val scan = library.status
    val messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val query = MutableStateFlow("")
    val category = MutableStateFlow("All")
    @OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
    val results =
        combine(query.debounce(180), category, db) { q, c, d -> Triple(q, c, d) }
            .mapLatest { (q, c, d) -> withContext(Dispatchers.Default) { d.search(q, c) } }
            .live(emptyList())

    init {
        run { library.observe() }
        run { audio.connect() }
        run { audio.notices.collect { messages.emit(it) } }
    }

    fun run(action: suspend () -> Unit) =
        viewModelScope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                messages.emit(e.message ?: "Action unavailable")
            }
        }

    fun load(uri: Uri) = run { messages.emit(library.load(uri, db.value)) }

    suspend fun storage(clear: String) = library.storage(clear)

    suspend fun peaks(track: Track) = library.peaks(track)

    fun cues(track: Track) = library.cues(track)

    suspend fun chapters(track: Track) = library.chapters(track)

    fun addCue(track: Track, position: Long, color: Int) = run {
        library.addCue(track, position, color)
    }

    fun removeCue(cue: HotCue) = run { library.removeCue(cue) }

    fun export(uri: Uri, list: List<Track>, relative: Boolean) = run {
        messages.emit(library.export(uri, list, relative))
    }

    fun backUp(uri: Uri) = run { messages.emit(library.backUp(uri)) }

    fun restore(uri: Uri) = run {
        messages.emit(library.restore(uri))
        library.scan()
        audio.resumeSaved()
    }

    fun voiceSearch(query: String) = run {
        val catalog = library.catalog.first()
        val matches =
            withContext(Dispatchers.Default) {
                catalog.tracks.filter {
                    it.title.contains(query, true) ||
                        it.artist.contains(query, true) ||
                        it.album.contains(query, true)
                }
            }
        if (matches.isEmpty()) messages.emit("No matching audio in the library")
        else {
            check(withTimeoutOrNull(5000) { audio.connected.first { it } } == true) {
                "Player unavailable"
            }
            audio.start(catalog, matches, 0, query.isBlank(), false)
        }
    }

    fun playServer(songs: List<Track>, index: Int, enqueue: Boolean = false) = run {
        server.remember(songs)
        if (enqueue) audio.queue(songs, false) else audio.play(songs, index)
    }

    fun playResult(track: Track, results: List<Shelf>, mode: String?) = run {
        val catalog = db.value
        val list =
            withContext(Dispatchers.Default) {
                when (mode) {
                    "Results" ->
                        results.filter { it.single }.mapNotNull { it.cover }.distinctBy { it.id }
                    "Album" -> catalog.tracks.filter { it.albumId == track.albumId }
                    "Artist" -> {
                        val name = catalog.split.names(track.artist).firstOrNull()
                        catalog.tracks.filter { name in catalog.split.names(it.artist) }
                    }
                    else -> listOf(track)
                }
            }
        play(list, list.indexOfFirst { it.id == track.id }.coerceAtLeast(0), explicit = true)
    }

    fun coListening(track: Track) = run {
        val index = db.value.index
        val queue = withContext(Dispatchers.Default) { together(track, history.first(), index) }
        if (queue.size > 1) play(queue, explicit = true)
        else messages.emit("Play this alongside other songs to build a mix.")
    }

    fun refresh() = run { library.scan() }

    // Skip Radar
    val skips = library.skips

    fun keep(track: Track) = run { library.keep(track) }

    fun deleted(track: Track) = run { library.deleted(track) }

    fun rule(item: FolderRule, remove: Boolean = false) = run { library.rule(item, remove) }

    fun update(transform: (MutablePreferences) -> Unit) = run { library.edit(transform) }

    fun <T> set(key: Preferences.Key<T>, value: T) = run { library.set(key, value) }

    fun heart(track: Track) = run {
        val on = library.favorite(track)
        if (track.remote && prefs.value[Keys.serverHearts] == true)
            try {
                server.star(track.id, on)
            } catch (e: java.io.IOException) {
                messages.emit("Saved in Echo. Navidrome could not be updated.")
            }
    }

    fun saveSmart(list: SmartList) = update {
        val all = smartLists(it[Keys.smartLists])
        it[Keys.smartLists] =
            (if (all.any { old -> old.id == list.id })
                    all.map { old -> if (old.id == list.id) list else old }
                else all + list)
                .encoded()
    }

    fun deleteSmart(key: String) = update {
        it[Keys.smartLists] =
            smartLists(it[Keys.smartLists]).filterNot { list -> list.key == key }.encoded()
    }

    private val readOnlyLyrics = mutableSetOf<String>()

    /** A track whose .lrc file Echo could not write, offered folder access once (LrcAccess). */
    val lrcAccess = MutableStateFlow<Track?>(null)

    fun shift(t: Track, delta: Long) = run {
        if (!library.shift(t, delta) && t.sidecar != null && readOnlyLyrics.add(t.id))
            lrcAccess.value = t
    }

    /** Adds folder [uri] as Settings does, then saves track [id]'s offset into its .lrc. */
    fun allowLyricsFolder(id: String, uri: Uri) = run {
        val rule = folderRule(uri, Mode.AUTO)
        // Keep the mode the scanner already uses here, from the closest enclosing rule.
        val mode =
            rules.value
                .filter { rule.path == it.path || rule.path.startsWith(it.path + "/") }
                .maxByOrNull { it.path.length }
                ?.mode
        val saved =
            library.allowLyricsFolder(
                id,
                if (mode == null || mode == Mode.EXCLUDE) rule else rule.copy(mode = mode),
            )
        if (saved) {
            readOnlyLyrics.remove(id)
            messages.emit("Offset saved to the .lrc file")
        } else messages.emit("Still can't write the .lrc file. Offset kept in Echo.")
    }

    /** Lyrics studio: false when no .lrc file could be written next to the audio. */
    suspend fun saveLyrics(t: Track, text: String): Boolean {
        if (!t.remote) return library.saveLyrics(t, text)
        library.storeLyrics(t, text)
        return true
    }

    suspend fun storeLyrics(t: Track, text: String) = library.storeLyrics(t, text)

    fun save(name: String, items: List<Track>, list: Long? = null) = run {
        library.save(name, items, list)
        messages.emit("Saved to $name")
    }

    /** Moves the playlist entry with ordinal [from] to where the one with ordinal [to] is. */
    fun move(list: Long, from: Int, to: Int) = run { library.move(list, from, to) }

    fun delete(id: Long) = run { library.delete(id) }

    fun remove(list: Long, ordinal: Int) = run { library.remove(list, ordinal) }

    fun play(
        list: List<Track>,
        index: Int = 0,
        shuffle: Boolean = false,
        explicit: Boolean = false,
    ) = run { audio.start(db.value, list, index, shuffle, explicit) }

    private fun folderRule(uri: Uri, mode: Mode) = FolderRule(treePath(uri), uri.toString(), mode)

    fun tree(uri: Uri, mode: Mode) = rule(folderRule(uri, mode))
}
