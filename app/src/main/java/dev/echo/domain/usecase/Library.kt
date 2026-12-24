package dev.echo.domain.usecase

import androidx.datastore.preferences.core.Preferences
import dev.echo.data.local.*
import dev.echo.data.repository.LibraryRepository
import javax.inject.Inject

class Library
@Inject
constructor(
    private val repo: LibraryRepository,
    private val files: dev.echo.data.repository.PlaylistFiles,
    private val lyrics: dev.echo.data.repository.LyricsFiles,
    private val backup: dev.echo.data.repository.Backup,
) {
    suspend fun backUp(uri: android.net.Uri) = backup.write(uri)

    suspend fun restore(uri: android.net.Uri) = backup.read(uri)

    suspend fun load(uri: android.net.Uri, db: dev.echo.data.repository.Catalog) =
        files.read(uri, db)

    suspend fun export(uri: android.net.Uri, items: List<Track>, relative: Boolean) =
        files.write(uri, items, relative)

    val recap = repo.recap
    val features = repo.features
    val history = repo.history
    val catalog = repo.catalog
    val rules = repo.rules
    val options = repo.options
    val status = repo.status

    suspend fun observe() = repo.observe()

    suspend fun stored() = repo.stored()

    suspend fun scan() = repo.refresh()

    val skips = repo.skips

    suspend fun keep(track: Track) = repo.keep(track.id)

    suspend fun deleted(track: Track) = repo.deleted(track.id)

    suspend fun favorite(track: Track) = repo.favorite(track.id)

    /** Returns true when the shift was written into the track's .lrc file. */
    suspend fun shift(track: Track, delta: Long) = lyrics.shift(track, delta)

    /** Registers a granted folder, then writes the track's pending lyric offset into its .lrc. */
    suspend fun allowLyricsFolder(id: String, rule: FolderRule): Boolean {
        repo.rule(rule)
        return lyrics.retry(id)
    }

    suspend fun saveLyrics(track: Track, text: String) = lyrics.save(track, text)

    suspend fun storeLyrics(track: Track, text: String) = lyrics.store(track, text)

    suspend fun storage(clear: String) = repo.storage(clear)

    suspend fun peaks(track: Track) = repo.peaks(track)

    fun cues(track: Track) = repo.cues(track.id)

    suspend fun chapters(track: Track) = repo.chapters(track)

    suspend fun addCue(track: Track, position: Long, color: Int) =
        repo.addCue(HotCue(trackId = track.id, position = position, color = color))

    suspend fun removeCue(cue: HotCue) = repo.removeCue(cue.id)

    suspend fun save(name: String, items: List<Track>, list: Long? = null) {
        require(name.isNotBlank())
        repo.save(name.trim(), items.map { it.id }, list)
    }

    suspend fun move(list: Long, from: Int, to: Int) = repo.move(list, from, to)

    suspend fun delete(id: Long) = repo.delete(id)

    suspend fun remove(list: Long, ordinal: Int) = repo.remove(list, ordinal)

    suspend fun edit(transform: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) =
        repo.edit(transform)

    suspend fun <T> set(key: Preferences.Key<T>, value: T) = repo.set(key, value)

    suspend fun rule(rule: FolderRule, remove: Boolean = false) = repo.rule(rule, remove)
}
