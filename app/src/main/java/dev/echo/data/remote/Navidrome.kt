package dev.echo.data.remote

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.echo.data.local.*
import java.io.*
import java.util.concurrent.TimeUnit
import javax.inject.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.*
import org.json.*

data class ServerAccount(val label: String, val scope: String)

internal const val PAGE_SIZE = 100
private const val DISCOVER_MS = 10 * 60_000L

data class ServerShelf(val title: String, val albums: List<Page>)

/** Subsonic album list types with the titles Echo shows for them. */
private val serverShelves =
    listOf(
        "newest" to "Recently added",
        "recent" to "Recently played",
        "frequent" to "Most played",
        "random" to "Something different",
    )

internal fun parseEnvelope(bytes: ByteArray): JSONObject {
    val root = JSONObject(String(bytes, Charsets.UTF_8)).getJSONObject("subsonic-response")
    if (root.optString("status") != "ok")
        throw ServerFailure(
            when (root.optJSONObject("error")?.optInt("code")) {
                40,
                41 -> "Sign-in failed. Check your username and password."
                50 -> "This account does not have permission for that action."
                70 -> "The requested item no longer exists."
                20,
                30 -> "Incompatible Subsonic API version."
                else -> "Navidrome could not complete this request."
            }
        )
    return root
}

internal fun JSONObject.rows(key: String): List<JSONObject> =
    optJSONArray(key)?.let { a -> List(a.length()) { a.getJSONObject(it) } }.orEmpty()

internal fun JSONObject.asLyrics(): String? {
    val versions = rows("structuredLyrics")
    val primary =
        versions.firstOrNull {
            it.optBoolean("synced") && it.rows("line").any { row -> row.has("start") }
        } ?: versions.firstOrNull() ?: return null
    val timed = primary.optBoolean("synced")
    val translations =
        versions
            .firstOrNull { it !== primary && it.optBoolean("synced") }
            ?.rows("line")
            ?.associateBy { it.optLong("start", -1) }
    val shift = primary.optLong("offset", 0).coerceIn(-3600000, 3600000)
    return buildList<String> {
            for (row in primary.rows("line")) {
                val start = row.optLong("start", -1)
                val word = row.optString("value").replace('\n', ' ')
                if (timed && start >= 0) {
                    val tag = "[" + dev.echo.domain.usecase.Lrc.stamp(start + shift, 3) + "]"
                    add(tag + word)
                    val translated = translations?.get(start)?.optString("value")
                    if (!translated.isNullOrBlank() && translated != word) add(tag + translated)
                } else add(word)
            }
        }
        .joinToString("\n")
}

internal fun JSONObject.song(scope: String): Track {
    val ref = remoteId(scope, getString("id"))
    val artist = tag("artist").ifBlank { "Unknown artist" }
    val album = tag("album").ifBlank { "Unknown album" }
    val cover = coverRef(scope)
    return Track(
        ref,
        ref,
        ref,
        "Navidrome",
        tag("title").ifBlank { "Untitled" },
        artist,
        album,
        tag("albumArtist").ifBlank { artist },
        remoteId(scope, optString("albumId").ifBlank { getString("id") }),
        optInt("track"),
        optInt("discNumber"),
        optInt("year"),
        optString("genre"),
        (optDouble("duration", 0.0) * 1000).toLong().coerceAtLeast(0L),
        0,
        optString("created") + ":" + optLong("size"),
        optString("suffix").uppercase(),
        optInt("bitRate"),
        optInt("samplingRate"),
        optInt("bitDepth"),
        null,
        null,
        false,
        cover,
        null,
        favorite = tag("starred").isNotEmpty(),
    )
}

@Singleton
class Navidrome
internal constructor(
    private val context: Context,
    private val dao: LibraryDao,
    private val vault: AccountStore,
    private val http: OkHttpClient,
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        dao: LibraryDao,
    ) : this(
        context,
        dao,
        ServerVault(context),
        OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build(),
    )

    private val current = MutableStateFlow<ServerAccount?>(null)
    val account = current.asStateFlow()
    @Volatile private var login: Login? = null
    private var loaded = false

    private fun publish(value: Login?) {
        loaded = true
        login = value
        current.value = value?.let { ServerAccount(it.user + " · " + it.base.host, it.scope) }
    }

    @Synchronized
    private fun session(): Login? {
        if (!loaded)
            try {
                publish(vault.read())
            } catch (e: Exception) {
                throw ServerFailure("Unlock the device or reconnect to restore this account.")
            }
        return login
    }

    suspend fun restore() =
        withContext(Dispatchers.IO) {
            session()
            Unit
        }

    suspend fun connect(url: String, user: String, password: String) =
        withContext(Dispatchers.IO) {
            if (user.isBlank() || password.isEmpty())
                throw ServerFailure("Enter both username and password.")
            val test = Login(serverUrl(url), user.trim(), password)
            json(test, "ping")
            ensureActive()
            synchronized(this@Navidrome) {
                try {
                    vault.write(test)
                } catch (e: Exception) {
                    throw ServerFailure("Android could not securely save the account.")
                }
                publish(test)
            }
        }

    suspend fun disconnect() =
        withContext(Dispatchers.IO) {
            synchronized(this@Navidrome) {
                publish(null)
                http.dispatcher.cancelAll()
                vault.wipe()
                clearArtwork()
            }
        }

    private fun required() = session() ?: throw ServerFailure("Connect to Navidrome in Settings.")

    private fun json(
        s: Login,
        method: String,
        params: Map<String, String> = emptyMap(),
    ): JSONObject =
        http.newCall(s.request(method, params)).execute().checked().use {
            parseEnvelope(requireNotNull(it.body).byteStream().limited(12 * 1024 * 1024))
        }

    internal fun media(ref: String, method: String, position: Long = 0): Response {
        val s = required()
        val params = mutableMapOf("id" to songId(ref, s.scope))
        if (method == "getCoverArt") params["size"] = "900"
        if (method == "stream") params["format"] = "raw"
        val call = http.newCall(s.request(method, params, position))
        if (s !== login) throw ServerFailure("Account changed.")
        return call.execute().checked(true)
    }

    /** Media3 calls open on a loader thread. Ignore interrupted or truncated copies. */
    internal fun offlineFile(ref: String): File? {
        val file = audioFile(context, ref)
        if (!file.isFile) return null
        val row = runBlocking { dao.download(ref) } ?: return null
        return file.takeIf { row.state == "Ready" && row.bytes > 0 && it.length() == row.bytes }
    }

    internal val artDir
        get() = File(context.cacheDir, "server-art")

    // Bound duplicate fetches from the list, album grid, palette and download worker.
    private val artLocks = Array(24) { Any() }
    private val trimLock = Any()

    internal fun artwork(ref: String, revision: String = ""): ByteArray? {
        val key = fingerprint(ref + revision)
        return synchronized(artLocks[(key.hashCode() and Int.MAX_VALUE) % artLocks.size]) {
            val file = File(artDir, key)
            val previous =
                if (file.isFile)
                    runCatching { file.inputStream().use { it.limited(5 * 1024 * 1024) } }
                        .getOrNull()
                else null
            if (
                previous != null &&
                    (revision.isEmpty() ||
                        System.currentTimeMillis() - file.lastModified() < 86400000L)
            )
                return@synchronized previous
            val bytes =
                try {
                    media(ref, "getCoverArt").use {
                        requireNotNull(it.body).byteStream().limited(5 * 1024 * 1024)
                    }
                } catch (e: IOException) {
                    return@synchronized previous
                }
            if (bytes.isEmpty()) return@synchronized previous
            val image = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, image)
            if (image.outWidth <= 0 || image.outHeight <= 0) return@synchronized previous
            runCatching {
                artDir.mkdirs()
                val temp = File.createTempFile("art", ".tmp", artDir)
                try {
                    temp.writeBytes(bytes)
                    temp.renameTo(file)
                } finally {
                    temp.delete()
                }
                synchronized(trimLock) {
                    val files = artDir.listFiles()?.filter { it.name.length == 64 }.orEmpty()
                    var total = files.sumOf { it.length() }
                    if (files.size > 320 || total > 96L * 1024 * 1024) {
                        for ((index, old) in files.sortedBy { it.lastModified() }.withIndex()) {
                            if (files.size - index <= 288 && total <= 80L * 1024 * 1024) break
                            val length = old.length()
                            if (old.delete()) total -= length
                        }
                    }
                }
            }
            bytes
        }
    }

    /** Adds or removes the server's own favorite mark. */
    suspend fun star(ref: String, on: Boolean) =
        withContext(Dispatchers.IO) {
            val s = required()
            json(s, if (on) "star" else "unstar", mapOf("id" to songId(ref, s.scope)))
            Unit
        }

    /** Reports a song as playing now, or as played once [finished]. */
    suspend fun scrobble(ref: String, time: Long, finished: Boolean) =
        withContext(Dispatchers.IO) {
            val s = required()
            val params =
                mapOf(
                    "id" to songId(ref, s.scope),
                    "time" to "$time",
                    "submission" to "$finished",
                )
            // A replayed request would count the play twice.
            writer.newCall(s.request("scrobble", params)).execute().checked().use {
                parseEnvelope(requireNotNull(it.body).byteStream().limited(1024 * 1024))
            }
            Unit
        }

    private class Discovery(val scope: String, val at: Long, val shelves: List<ServerShelf>)

    @Volatile private var discovery: Discovery? = null

    /** Album shelves for Home and Discover, kept for a while so tab changes do not reload them. */
    suspend fun discover(fresh: Boolean = false): List<ServerShelf> =
        withContext(Dispatchers.IO) {
            val s = required()
            discovery
                ?.takeIf {
                    !fresh &&
                        it.scope == s.scope &&
                        System.currentTimeMillis() - it.at in 0 until DISCOVER_MS
                }
                ?.let {
                    return@withContext it.shelves
                }
            val shelves =
                coroutineScope {
                        serverShelves.map { (type, title) ->
                            async {
                                val rows =
                                    json(
                                            s,
                                            "getAlbumList2",
                                            mapOf("type" to type, "size" to "20", "offset" to "0"),
                                        )
                                        .optJSONObject("albumList2")
                                        ?.rows("album")
                                        .orEmpty()
                                ServerShelf(title, rows.map { it.page("Album", s.scope) })
                            }
                        }
                    }
                    .awaitAll()
                    .filter { it.albums.isNotEmpty() }
            if (s !== login) throw ServerFailure("Account changed.")
            discovery = Discovery(s.scope, System.currentTimeMillis(), shelves)
            shelves
        }

    suspend fun load(page: Page, offset: Int): Listing =
        withContext(Dispatchers.IO) {
            val s = required()
            val size = PAGE_SIZE
            fun fetch(method: String, vararg options: Pair<String, String>) =
                json(s, method, options.toMap())
            if (page.scope.isNotEmpty() && page.scope != s.scope)
                throw ServerFailure("Account changed.")
            fun pages(kind: String, rows: List<JSONObject>) = rows.map { it.page(kind, s.scope) }
            fun songs(rows: List<JSONObject>) =
                rows.filterNot { it.optBoolean("isVideo") }.map { it.song(s.scope) }
            val data =
                when (page.kind) {
                    "Albums" -> {
                        val rows =
                            fetch(
                                    "getAlbumList2",
                                    "type" to "alphabeticalByName",
                                    "size" to "$size",
                                    "offset" to "$offset",
                                )
                                .getJSONObject("albumList2")
                                .rows("album")
                        Listing(pages("Album", rows), more = rows.size == size)
                    }
                    "Artists" ->
                        Listing(
                            pages(
                                "Artist",
                                fetch("getArtists").getJSONObject("artists").rows("index").flatMap {
                                    it.rows("artist")
                                },
                            )
                        )
                    "Artist" ->
                        Listing(
                            pages(
                                "Album",
                                fetch("getArtist", "id" to page.id)
                                    .getJSONObject("artist")
                                    .rows("album"),
                            )
                        )
                    "Album" ->
                        Listing(
                            songs =
                                songs(
                                    fetch("getAlbum", "id" to page.id)
                                        .getJSONObject("album")
                                        .rows("song")
                                )
                        )
                    "Playlists" ->
                        Listing(
                            pages(
                                "Playlist",
                                fetch("getPlaylists")
                                    .optJSONObject("playlists")
                                    ?.rows("playlist")
                                    .orEmpty(),
                            )
                        )
                    "Playlist" ->
                        fetch("getPlaylist", "id" to page.id)
                            .getJSONObject("playlist")
                            .playlistContents(s.scope)
                    "Favorites" -> {
                        val starred = fetch("getStarred2").optJSONObject("starred2") ?: JSONObject()
                        Listing(
                            pages("Artist", starred.rows("artist")) +
                                pages("Album", starred.rows("album")),
                            songs(starred.rows("song")),
                        )
                    }
                    "Search",
                    "Songs" -> {
                        val count = if (page.kind == "Search") "$size" else "0"
                        val search =
                            fetch(
                                    "search3",
                                    "query" to page.id,
                                    "songCount" to "$size",
                                    "artistCount" to count,
                                    "albumCount" to count,
                                    "songOffset" to "$offset",
                                    "artistOffset" to "$offset",
                                    "albumOffset" to "$offset",
                                )
                                .getJSONObject("searchResult3")
                        val lists =
                            if (page.kind == "Search" && offset == 0)
                                pages(
                                    "Playlist",
                                    fetch("getPlaylists")
                                        .optJSONObject("playlists")
                                        ?.rows("playlist")
                                        .orEmpty()
                                        .filter { it.optString("name").contains(page.id, true) },
                                )
                            else emptyList()
                        Listing(
                            lists +
                                pages("Artist", search.rows("artist")) +
                                pages("Album", search.rows("album")),
                            songs(search.rows("song")),
                            listOf("album", "artist", "song").any { search.rows(it).size == size },
                        )
                    }
                    else -> Listing()
                }
            ensureActive()
            if (s !== login) throw ServerFailure("Account changed.")
            data
        }

    private val playlistLock = Mutex()
    private val changes = MutableStateFlow(0)
    val playlistChanges = changes.asStateFlow()
    // Never transparently replay a non-idempotent append after a connection failure.
    private val writer = http.newBuilder().retryOnConnectionFailure(false).build()

    suspend fun editPlaylist(
        edit: PlaylistEdit,
        target: Page? = null,
        expected: List<Track> = emptyList(),
    ): Page? =
        withContext(Dispatchers.IO) {
            playlistLock.withLock {
                val s = required()
                val mutation = edit.request(s.scope, target, expected)
                if (target != null && edit !is PlaylistEdit.Add) {
                    val latest = load(target, 0)
                    val current = latest.playlist
                    if (
                        current == null ||
                            current.id != target.id ||
                            current.readOnly ||
                            current.title != target.title ||
                            current.revision != target.revision ||
                            latest.songs.map { it.id } != expected.map { it.id }
                    ) {
                        changes.value++
                        throw ServerFailure(
                            "Playlist changed on the server. Review the refreshed playlist before editing."
                        )
                    }
                }
                ensureActive()
                if (s !== login) throw ServerFailure("Account changed.")
                val body =
                    FormBody.Builder()
                        .apply { mutation.form.forEach { (key, value) -> add(key, value) } }
                        .build()
                val request =
                    s.request(mutation.endpoint, emptyMap()).newBuilder().post(body).build()
                val reply =
                    try {
                        writer.newCall(request).execute().checked().use {
                            parseEnvelope(
                                requireNotNull(it.body).byteStream().limited(12 * 1024 * 1024)
                            )
                        }
                    } catch (e: ServerFailure) {
                        throw e
                    } catch (e: Exception) {
                        changes.value++
                        throw ServerFailure(
                            "Could not confirm the change. Check the server playlist before retrying."
                        )
                    }
                changes.value++
                if (s !== login) throw ServerFailure("Account changed.")
                when (edit) {
                    is PlaylistEdit.Create ->
                        reply.optJSONObject("playlist")?.page("Playlist", s.scope)
                    is PlaylistEdit.Rename -> target?.copy(title = edit.name.trim())
                    else -> null
                }
            }
        }

    suspend fun fetchLyrics(track: Track): Boolean =
        withContext(Dispatchers.IO) {
            if (!track.remote || dao.lyricsOf(track.id)?.text?.isNotEmpty() == true)
                return@withContext false
            val s = required()
            val key = songId(track.id, s.scope)
            val modern =
                try {
                    json(s, "getLyricsBySongId", mapOf("id" to key))
                        .optJSONObject("lyricsList")
                        ?.asLyrics()
                } catch (e: ServerFailure) {
                    null
                }
            val text =
                modern?.takeIf { it.isNotBlank() }
                    ?: json(s, "getLyrics", mapOf("artist" to track.artist, "title" to track.title))
                        .optJSONObject("lyrics")
                        ?.optString("value")
                        .orEmpty()
            ensureActive()
            if (text.isBlank() || text.length > 512000 || s !== login) return@withContext false
            dao.atomically {
                val current = dao.lyricsOf(track.id)
                if (current?.text.isNullOrEmpty())
                    dao.storeLyrics(Lyrics(track.id, text, current?.offset ?: 0))
            }
            true
        }

    suspend fun remember(items: List<Track>) =
        withContext(Dispatchers.IO) { dao.rememberServer(items.distinctBy { it.id }) }
}
