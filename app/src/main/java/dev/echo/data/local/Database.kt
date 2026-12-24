package dev.echo.data.local

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity(indices = [Index("albumId"), Index("folder"), Index("artist")])
data class Track(
    @PrimaryKey val id: String,
    val uri: String,
    val path: String,
    val folder: String,
    val title: String,
    val artist: String,
    val album: String,
    val albumArtist: String,
    val albumId: String,
    val number: Int,
    val disc: Int,
    val year: Int,
    val genre: String,
    val duration: Long,
    val added: Long,
    val stamp: String,
    val codec: String,
    val kbps: Int,
    val hz: Int,
    val bits: Int,
    val trackGain: Float?,
    val albumGain: Float?,
    val podcast: Boolean,
    val cover: String?,
    val sidecar: String?,
    val favorite: Boolean = false,
    val plays: Int = 0,
    val lastPlayed: Long = 0,
    val available: Boolean = true,
    val cueStart: Long? = null,
)

@Entity
data class OfflineSong(
    @PrimaryKey val song: String,
    val job: String,
    val state: String,
    val bytes: Long = 0,
    val total: Long = 0,
    val error: String? = null,
)

@Entity
data class OfflineGroup(
    @PrimaryKey val id: String,
    val title: String,
    val kind: String,
    val ids: String,
)

val Track.remote: Boolean
    get() = uri.startsWith("nav:")

@Entity
data class SavedQueue(
    @PrimaryKey val name: String,
    val ids: String,
    val cursor: Int,
    val position: Long,
    val speed: Int,
    val shuffle: Boolean,
    val active: Boolean,
)

@Entity data class Album(@PrimaryKey val id: String, val title: String, val artist: String)

@Entity data class Artist(@PrimaryKey val name: String)

@Entity
data class Playlist(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val created: Long,
)

@Entity(
    primaryKeys = ["playlistId", "ordinal"],
    indices = [Index("trackId")],
    foreignKeys =
        [
            ForeignKey(
                entity = Playlist::class,
                parentColumns = ["id"],
                childColumns = ["playlistId"],
                onDelete = ForeignKey.CASCADE,
            )
        ],
)
data class Entry(val playlistId: Long, val ordinal: Int, val trackId: String)

@Entity(indices = [Index("trackId")])
data class PlayHistory(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val trackId: String,
    val time: Long,
)

@Entity
data class PodcastProgress(
    @PrimaryKey val id: String,
    val position: Long,
    val done: Boolean,
    val updated: Long,
)

enum class Mode {
    AUTO,
    MUSIC,
    PODCAST,
    EXCLUDE,
}

@Entity data class FolderRule(@PrimaryKey val path: String, val tree: String?, val mode: Mode)

@Entity data class Lyrics(@PrimaryKey val id: String, val text: String, val offset: Long)

@Entity
data class Transport(
    @PrimaryKey val key: Int = 1,
    val queue: String,
    val index: Int,
    val position: Long,
)

/** A track skipped by the listener; Skip Radar lists tracks skipped in their first seconds. */
@Entity(indices = [Index("trackId")])
data class Skip(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val trackId: String,
    val time: Long,
    val position: Long,
)

/** Offline tempo and energy estimate for one file version (stamp), filled after scans. */
@Entity
data class TrackFeatures(
    @PrimaryKey val trackId: String,
    val stamp: String,
    val bpm: Float,
    val energy: Float,
)

/** Decoded amplitude peaks for one file version (uri|stamp), as little-endian floats. */
@Entity data class WaveformCache(@PrimaryKey val key: String, val peaks: ByteArray)

/** A colored marker a listener dropped on the waveform, to jump straight to a drop or segment. */
@Entity(indices = [Index("trackId")])
data class HotCue(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val trackId: String,
    val position: Long,
    val color: Int,
)

@Entity(primaryKeys = ["trackId", "month"])
data class Listening(val trackId: String, val month: String, val millis: Long = 0)

data class SkipCount(val trackId: String, val times: Long, val last: Long)

data class MonthlyPlay(
    val trackId: String,
    val title: String,
    val artist: String,
    val month: String,
    val plays: Long,
    val millis: Long,
)

@Dao
abstract class LibraryDao {
    @Insert abstract suspend fun addSkip(skip: Skip)

    /** Tracks skipped before [within] ms, with how often, most recent first. */
    @Query(
        "SELECT trackId, COUNT(*) AS times, MAX(time) AS last FROM Skip WHERE position < :within GROUP BY trackId ORDER BY last DESC"
    )
    abstract fun earlySkips(within: Long): kotlinx.coroutines.flow.Flow<List<SkipCount>>

    @Query("DELETE FROM Skip WHERE trackId=:id") abstract suspend fun clearSkips(id: String)

    @Query("SELECT * FROM TrackFeatures")
    abstract fun features(): kotlinx.coroutines.flow.Flow<List<TrackFeatures>>

    @Query("SELECT * FROM TrackFeatures") abstract suspend fun allFeatures(): List<TrackFeatures>

    @Query("SELECT * FROM PlayHistory") abstract fun history(): Flow<List<PlayHistory>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun saveFeatures(rows: List<TrackFeatures>)

    @Query("SELECT peaks FROM WaveformCache WHERE `key`=:key")
    abstract suspend fun peaks(key: String): ByteArray?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun savePeaks(row: WaveformCache)

    @Query("SELECT * FROM HotCue WHERE trackId=:id ORDER BY position")
    abstract fun cues(id: String): kotlinx.coroutines.flow.Flow<List<HotCue>>

    @Insert abstract suspend fun addCue(cue: HotCue): Long

    @Query("DELETE FROM HotCue WHERE id=:id") abstract suspend fun removeCue(id: Long)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    protected abstract suspend fun startMonth(row: Listening)

    @Query("UPDATE Listening SET millis=millis+:delta WHERE trackId=:id AND month=:month")
    protected abstract suspend fun addTime(id: String, month: String, delta: Long)

    @Transaction
    open suspend fun listened(id: String, month: String, delta: Long) {
        if (delta <= 0) return
        startMonth(Listening(id, month))
        addTime(id, month, delta)
    }

    @Query(
        """SELECT t.id AS trackId,t.title,t.artist,h.month,SUM(h.starts) AS plays,SUM(h.ms) AS millis
        FROM (SELECT trackId,strftime('%Y-%m', time/1000,'unixepoch','localtime') AS month,COUNT(*) AS starts,0 AS ms
        FROM PlayHistory GROUP BY trackId,month
        UNION ALL SELECT trackId,month,0,millis FROM Listening) h
        JOIN Track t ON t.id=h.trackId GROUP BY t.id,h.month ORDER BY h.month DESC"""
    )
    abstract fun recap(): Flow<List<MonthlyPlay>>

    @Query(
        "SELECT * FROM Track WHERE available ORDER BY albumId, disc, number, title COLLATE NOCASE"
    )
    abstract fun tracks(): Flow<List<Track>>

    @Query("SELECT * FROM Track") abstract suspend fun all(): List<Track>

    @Query("SELECT * FROM Track WHERE id=:id") abstract suspend fun get(id: String): Track?

    @Query("SELECT * FROM Playlist ORDER BY created DESC")
    abstract fun lists(): Flow<List<Playlist>>

    @Query("SELECT * FROM Entry ORDER BY ordinal") abstract fun entries(): Flow<List<Entry>>

    @Query("SELECT * FROM FolderRule") abstract fun rules(): Flow<List<FolderRule>>

    @Query("SELECT * FROM Lyrics") abstract fun lyrics(): Flow<List<Lyrics>>

    @Query("SELECT * FROM PodcastProgress") abstract fun progress(): Flow<List<PodcastProgress>>

    @Query("SELECT * FROM PodcastProgress WHERE id=:id")
    abstract suspend fun resume(id: String): PodcastProgress?

    @Query("SELECT * FROM SavedQueue ORDER BY name COLLATE NOCASE")
    abstract suspend fun queues(): List<SavedQueue>

    @Query("UPDATE SavedQueue SET active=0 WHERE active=1 AND name!=:name")
    protected abstract suspend fun deactivate(name: String)

    @Query("DELETE FROM SavedQueue WHERE name=:name AND active=0")
    abstract suspend fun dropQueue(name: String)

    @Upsert protected abstract suspend fun writeQueue(value: SavedQueue)

    @Transaction
    open suspend fun checkpoint(value: SavedQueue) {
        deactivate(value.name)
        writeQueue(value)
    }

    @Query("SELECT COALESCE(SUM(length(peaks)),0) FROM WaveformCache")
    abstract suspend fun peakSize(): Long

    @Query("DELETE FROM WaveformCache") abstract suspend fun clearPeaks()

    @Query("SELECT * FROM Transport") abstract suspend fun transport(): Transport?

    @Upsert abstract suspend fun save(value: Transport)

    @Upsert abstract suspend fun save(value: PodcastProgress)

    @Upsert abstract suspend fun save(value: FolderRule)

    @Query("DELETE FROM FolderRule WHERE path=:path") abstract suspend fun forget(path: String)

    @Query("UPDATE Track SET favorite=NOT favorite WHERE id=:id")
    abstract suspend fun heart(id: String)

    @Query("UPDATE Track SET plays=plays+1,lastPlayed=:time WHERE id=:id")
    protected abstract suspend fun count(id: String, time: Long)

    @Insert protected abstract suspend fun log(event: PlayHistory)

    @Transaction
    open suspend fun played(id: String, time: Long) {
        count(id, time)
        log(PlayHistory(trackId = id, time = time))
    }

    @Insert protected abstract suspend fun create(list: Playlist): Long

    @Insert protected abstract suspend fun add(rows: List<Entry>)

    @Query("SELECT COALESCE(MAX(ordinal),-1)+1 FROM Entry WHERE playlistId=:id")
    protected abstract suspend fun next(id: Long): Int

    @Transaction
    open suspend fun playlist(name: String, ids: List<String>, existing: Long? = null) {
        val key = existing ?: create(Playlist(name = name, created = System.currentTimeMillis()))
        val start = next(key)
        add(ids.mapIndexed { i, id -> Entry(key, start + i, id) })
    }

    @Query("SELECT * FROM Entry WHERE playlistId=:id ORDER BY ordinal")
    protected abstract suspend fun rows(id: Long): List<Entry>

    @Query("DELETE FROM Entry WHERE playlistId=:id")
    protected abstract suspend fun clearRows(id: Long)

    /** Moves one playlist entry to the place of another; both are named by their ordinals. */
    @Transaction
    open suspend fun move(id: Long, from: Int, to: Int) {
        val rows = rows(id).toMutableList()
        val start = rows.indexOfFirst { it.ordinal == from }
        val end = rows.indexOfFirst { it.ordinal == to }
        if (start < 0 || end < 0 || start == end) return
        rows.add(end, rows.removeAt(start))
        clearRows(id)
        add(rows.mapIndexed { i, row -> row.copy(ordinal = i) })
    }

    @Query("DELETE FROM Playlist WHERE id=:id") abstract suspend fun deleteList(id: Long)

    @Query("DELETE FROM Entry WHERE playlistId=:list AND ordinal=:ordinal")
    abstract suspend fun remove(list: Long, ordinal: Int)

    @Query("UPDATE Lyrics SET offset=offset+:delta WHERE id=:id")
    abstract suspend fun shift(id: String, delta: Long)

    @Query("SELECT * FROM Lyrics WHERE id=:id")
    protected abstract suspend fun words(id: String): Lyrics?

    @Upsert protected abstract suspend fun writeLyrics(value: Lyrics)

    /** Lyrics studio: the stored lyrics row, and text written back with its offset reset. */
    @Query("SELECT * FROM Lyrics WHERE id=:id") abstract suspend fun lyricsOf(id: String): Lyrics?

    @Upsert abstract suspend fun storeLyrics(value: Lyrics)

    @Upsert protected abstract suspend fun write(tracks: List<Track>)

    @Query("UPDATE Track SET available=0 WHERE id IN (:missing)")
    protected abstract suspend fun hide(missing: List<String>)

    @Query("DELETE FROM Album") protected abstract suspend fun clearAlbums()

    @Query("DELETE FROM Artist") protected abstract suspend fun clearArtists()

    @Query(
        "INSERT OR IGNORE INTO Album SELECT albumId,album,albumArtist FROM Track WHERE available AND uri NOT LIKE 'nav:%'"
    )
    protected abstract suspend fun albums()

    @Query(
        "INSERT OR IGNORE INTO Artist SELECT artist FROM Track WHERE available AND uri NOT LIKE 'nav:%' UNION SELECT albumArtist FROM Track WHERE available AND uri NOT LIKE 'nav:%'"
    )
    protected abstract suspend fun artists()

    @Query("UPDATE Entry SET trackId=:to WHERE trackId=:from")
    protected abstract suspend fun moveEntries(from: String, to: String)

    @Query("UPDATE PlayHistory SET trackId=:to WHERE trackId=:from")
    protected abstract suspend fun moveHistory(from: String, to: String)

    @Query("UPDATE OR REPLACE Listening SET trackId=:to WHERE trackId=:from")
    protected abstract suspend fun moveListening(from: String, to: String)

    @Query("UPDATE OR REPLACE PodcastProgress SET id=:to WHERE id=:from")
    protected abstract suspend fun moveProgress(from: String, to: String)

    @Query("UPDATE HotCue SET trackId=:to WHERE trackId=:from")
    protected abstract suspend fun moveCues(from: String, to: String)

    @Query("UPDATE Skip SET trackId=:to WHERE trackId=:from")
    protected abstract suspend fun moveSkips(from: String, to: String)

    @Query("DELETE FROM Lyrics WHERE id=:id") protected abstract suspend fun dropLyrics(id: String)

    @Query("DELETE FROM Track WHERE id=:id") protected abstract suspend fun dropTrack(id: String)

    /** Hands everything saved about the track at [from] to the same file, now found at [to]. */
    private suspend fun relocate(from: String, to: String) {
        val before = get(from) ?: return
        val now = get(to) ?: return
        write(
            listOf(
                now.copy(
                    favorite = before.favorite,
                    plays = before.plays,
                    lastPlayed = before.lastPlayed,
                    added = before.added,
                )
            )
        )
        moveEntries(from, to)
        moveHistory(from, to)
        moveListening(from, to)
        moveProgress(from, to)
        moveCues(from, to)
        moveSkips(from, to)
        words(from)?.let { old ->
            val text = old.text.ifBlank { words(to)?.text.orEmpty() }
            writeLyrics(Lyrics(to, text, old.offset))
            dropLyrics(from)
        }
        dropTrack(from)
    }

    @Transaction
    open suspend fun synchronize(
        changed: List<Track>,
        texts: Map<String, String>,
        missing: List<String>,
        moved: Map<String, String> = emptyMap(),
    ) {
        // Re-read user state inside the transaction since playback can continue during a scan.
        write(
            changed.map { t ->
                get(t.id)?.let {
                    t.copy(plays = it.plays, lastPlayed = it.lastPlayed, favorite = it.favorite)
                } ?: t
            }
        )
        texts.forEach { (id, text) -> writeLyrics(Lyrics(id, text, words(id)?.offset ?: 0)) }
        missing.chunked(800).forEach { hide(it) }
        moved.forEach { (to, from) -> relocate(from, to) }
        clearAlbums()
        clearArtists()
        albums()
        artists()
    }

    // --- Backup and restore (data/repository/Backup.kt) ---

    @Transaction
    open suspend fun rememberServer(items: List<Track>) {
        require(items.all { it.remote && it.id == it.uri })
        write(
            items.map { song ->
                get(song.id)?.let {
                    song.copy(favorite = it.favorite, plays = it.plays, lastPlayed = it.lastPlayed)
                } ?: song
            }
        )
    }

    @Query("SELECT * FROM OfflineSong ORDER BY rowid")
    abstract fun downloads(): Flow<List<OfflineSong>>

    @Query("SELECT * FROM OfflineSong WHERE song=:id")
    abstract suspend fun download(id: String): OfflineSong?

    @Upsert abstract suspend fun putDownload(row: OfflineSong)

    @Query("DELETE FROM OfflineSong WHERE song=:id") abstract suspend fun dropDownload(id: String)

    @Query(
        "UPDATE OfflineSong SET state=:state,bytes=:bytes,total=:total,error=:error WHERE song=:id AND job=:job"
    )
    abstract suspend fun downloadProgress(
        id: String,
        job: String,
        state: String,
        bytes: Long,
        total: Long,
        error: String?,
    )

    @Upsert abstract suspend fun putGroup(group: OfflineGroup)

    @Query("SELECT * FROM OfflineGroup ORDER BY title COLLATE NOCASE")
    abstract fun offlineGroups(): Flow<List<OfflineGroup>>

    @Query("DELETE FROM OfflineGroup") abstract suspend fun dropGroups()

    /** Runs [block] in one database transaction. */
    @Transaction open suspend fun atomically(block: suspend () -> Unit) = block()

    @Query("SELECT id, path, favorite, plays, lastPlayed FROM Track")
    abstract suspend fun backupTracks(): List<TrackState>

    @Query("SELECT id FROM Track WHERE path=:path LIMIT 1")
    abstract suspend fun idForPath(path: String): String?

    @Query("UPDATE Track SET favorite=:favorite, plays=:plays, lastPlayed=:lastPlayed WHERE id=:id")
    abstract suspend fun restoreState(id: String, favorite: Boolean, plays: Int, lastPlayed: Long)

    @Query("SELECT * FROM Playlist") abstract suspend fun allPlaylists(): List<Playlist>

    @Query("SELECT * FROM Entry ORDER BY playlistId, ordinal")
    abstract suspend fun allEntries(): List<Entry>

    @Insert abstract suspend fun restorePlaylist(list: Playlist): Long

    @Insert abstract suspend fun restoreEntries(rows: List<Entry>)

    @Query("SELECT * FROM PlayHistory ORDER BY time")
    abstract suspend fun allHistory(): List<PlayHistory>

    @Insert abstract suspend fun restoreHistory(rows: List<PlayHistory>)

    @Query("SELECT * FROM Listening") abstract suspend fun allListening(): List<Listening>

    @Upsert abstract suspend fun restoreListening(rows: List<Listening>)

    @Query("SELECT * FROM PodcastProgress")
    abstract suspend fun allProgress(): List<PodcastProgress>

    @Upsert abstract suspend fun restoreProgress(rows: List<PodcastProgress>)

    @Query("SELECT * FROM HotCue ORDER BY trackId, position")
    abstract suspend fun allCues(): List<HotCue>

    @Insert abstract suspend fun restoreCues(rows: List<HotCue>)

    @Query("SELECT id, offset FROM Lyrics") abstract suspend fun lyricOffsets(): List<LyricOffset>

    @Query("SELECT * FROM FolderRule ORDER BY path")
    abstract suspend fun allRules(): List<FolderRule>

    @Query("UPDATE Lyrics SET offset=:offset WHERE id=:id")
    abstract suspend fun restoreOffset(id: String, offset: Long): Int
}

data class TrackState(
    val id: String,
    val path: String,
    val favorite: Boolean,
    val plays: Int,
    val lastPlayed: Long,
)

data class LyricOffset(val id: String, val offset: Long)

@Database(
    entities =
        [
            Track::class,
            Album::class,
            Artist::class,
            Playlist::class,
            Entry::class,
            PlayHistory::class,
            Listening::class,
            PodcastProgress::class,
            FolderRule::class,
            Lyrics::class,
            Transport::class,
            SavedQueue::class,
            WaveformCache::class,
            HotCue::class,
            Skip::class,
            TrackFeatures::class,
            OfflineSong::class,
            OfflineGroup::class,
        ],
    version = 6,
    autoMigrations =
        [
            AutoMigration(from = 1, to = 2),
            AutoMigration(from = 2, to = 3),
            AutoMigration(from = 3, to = 4),
            AutoMigration(from = 4, to = 5),
            AutoMigration(from = 5, to = 6),
        ],
)
abstract class EchoDb : RoomDatabase() {
    abstract fun library(): LibraryDao
}
