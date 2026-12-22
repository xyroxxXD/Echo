package dev.echo.data.remote

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.echo.data.local.*
import java.io.*
import java.util.concurrent.TimeUnit
import javax.inject.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import okhttp3.*
import org.json.*

data class ServerAccount(val label: String, val scope: String)

data class Page(val kind: String, val title: String = kind, val id: String = "")

data class Listing(
    val pages: List<Page> = emptyList(),
    val songs: List<Track> = emptyList(),
    val more: Boolean = false,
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
    val artist = optString("artist").ifBlank { "Unknown artist" }
    val album = optString("album").ifBlank { "Unknown album" }
    val cover =
        optString("coverArt")
            .takeIf { it.isNotBlank() && it != "null" }
            ?.let { remoteId(scope, it) }
    return Track(
        ref,
        ref,
        ref,
        "Navidrome",
        optString("title").ifBlank { "Untitled" },
        artist,
        album,
        optString("albumArtist").ifBlank { artist },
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

    internal fun artwork(ref: String): ByteArray? {
        val file = File(artDir, fingerprint(ref))
        if (file.isFile) return file.inputStream().use { it.limited(5 * 1024 * 1024) }
        val bytes =
            media(ref, "getCoverArt").use {
                requireNotNull(it.body).byteStream().limited(5 * 1024 * 1024)
            }
        runCatching {
            artDir.mkdirs()
            val temp = File.createTempFile("art", ".tmp", artDir)
            try {
                temp.writeBytes(bytes)
                if ((artDir.listFiles()?.size ?: 0) > 240)
                    artDir
                        .listFiles()
                        ?.filter { it.name.length == 64 }
                        ?.sortedBy { it.lastModified() }
                        ?.take(32)
                        ?.forEach { it.delete() }
                temp.renameTo(file)
            } finally {
                temp.delete()
            }
        }
        return bytes
    }

    suspend fun load(page: Page, offset: Int): Listing =
        withContext(Dispatchers.IO) {
            val s = required()
            val size = 100
            fun fetch(method: String, vararg options: Pair<String, String>) =
                json(s, method, options.toMap())
            fun pages(kind: String, rows: List<JSONObject>) =
                rows.map {
                    Page(
                        kind,
                        it.optString("name").ifBlank { it.optString("title") },
                        it.getString("id"),
                    )
                }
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
                                fetch("getPlaylists").getJSONObject("playlists").rows("playlist"),
                            )
                        )
                    "Playlist" ->
                        Listing(
                            songs =
                                songs(
                                    fetch("getPlaylist", "id" to page.id)
                                        .getJSONObject("playlist")
                                        .rows("entry")
                                )
                        )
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
