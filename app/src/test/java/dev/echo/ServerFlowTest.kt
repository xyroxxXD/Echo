package dev.echo

import android.net.Uri
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.room.Room
import dev.echo.data.local.EchoDb
import dev.echo.data.local.OfflineSong
import dev.echo.data.remote.*
import dev.echo.playback.ServerSource
import java.io.File
import java.net.InetAddress
import kotlinx.coroutines.runBlocking
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.Config

/** An in-process HTTP fixture. Never sends a request outside the test process. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ServerFlowTest {
    @Test
    fun loginBrowseStreamSeekAndPlayDownloadedCopyAfterSignOut() {
        val app = RuntimeEnvironment.getApplication()
        val db =
            Room.inMemoryDatabaseBuilder(app, EchoDb::class.java).allowMainThreadQueries().build()
        val requests = mutableListOf<String>()
        val vault =
            object : AccountStore {
                var saved: Login? = null

                override fun read() = saved

                override fun write(login: Login) {
                    saved = login
                }

                override fun wipe() {
                    saved = null
                }
            }
        val song = """{"id":"7","title":"Seven","artist":"Anna","album":"Collection"}"""
        val http =
            OkHttpClient.Builder()
                .addInterceptor { chain ->
                    val req = chain.request()
                    val method = req.url.pathSegments.last().substringBefore(".")
                    requests.add(method)
                    assertFalse(req.url.queryParameter("t").isNullOrEmpty())
                    val obj =
                        when (method) {
                            "ping" -> ""
                            "getAlbumList2" ->
                                ""","albumList2":{"album":[{"name":"Collection","id":"a"}]}"""
                            "getAlbum" -> ""","album":{"song":[$song]}"""
                            "getArtists" ->
                                ""","artists":{"index":[{"artist":[{"id":"1","name":"Anna"}]}]}"""
                            "getArtist" ->
                                ""","artist":{"album":[{"id":"a","name":"Collection"}]}"""
                            "getPlaylists" ->
                                ""","playlists":{"playlist":[{"name":"Seven","id":"p"}]}"""
                            "getPlaylist" ->
                                ""","playlist":{"name":"Seven","id":"p","entry":[$song,$song]}"""
                            "search3" -> ""","searchResult3":{"song":[$song]}"""
                            "download",
                            "stream" -> null
                            else -> error(method)
                        }
                    val response =
                        Response.Builder().request(req).protocol(Protocol.HTTP_1_1).message("OK")
                    if (method == "download") {
                        assertEquals("7", req.url.queryParameter("id"))
                        response
                            .code(200)
                            .body(
                                byteArrayOf(1, 2, 3, 4, 5)
                                    .toResponseBody("audio/mpeg".toMediaType())
                            )
                    } else if (obj == null) {
                        assertEquals("bytes=2-", req.header("Range"))
                        response
                            .code(206)
                            .header("Content-Range", "bytes 2-4/5")
                            .body(byteArrayOf(3, 4, 5).toResponseBody("audio/mpeg".toMediaType()))
                    } else
                        response
                            .code(200)
                            .body("""{"subsonic-response":{"status":"ok"$obj}}""".toResponseBody())
                    response.build()
                }
                .build()
        val server = Navidrome(app, db.library(), vault, http)
        try {
            runBlocking {
                val url =
                    HttpUrl.Builder()
                        .scheme("https")
                        .host(InetAddress.getLoopbackAddress().hostAddress!!)
                        .build()
                server.connect(url.toString(), "user", java.util.UUID.randomUUID().toString())
                val artist = server.load(Page("Artists"), 0).pages.single()
                val album = server.load(Page("Albums"), 0).pages.single()
                assertEquals(album, server.load(artist, 0).pages.single())
                val songRow = server.load(album, 0).songs.single()
                val search = server.load(Page("Search", id = "Seven"), 0)
                assertEquals(songRow, search.songs.single())
                val playlist = server.load(search.pages.single(), 0)
                assertEquals(2, playlist.songs.size)
                server.remember(playlist.songs)
                assertEquals(songRow, db.library().get(songRow.id))
                val spec = DataSpec.Builder().setUri(Uri.parse(songRow.uri)).setPosition(2).build()
                fun read() {
                    val source = DefaultDataSource(app, ServerSource(server))
                    try {
                        assertEquals(3L, source.open(spec))
                        val bytes = ByteArray(3)
                        assertEquals(3, source.read(bytes, 0, 3))
                        assertArrayEquals(byteArrayOf(3, 4, 5), bytes)
                    } finally {
                        source.close()
                    }
                }
                read()
                val file = audioFile(app, songRow.id)
                file.parentFile?.mkdirs()
                try {
                    val tmp = File.createTempFile("audio", ".part", file.parentFile)
                    val progress = mutableListOf<Long>()
                    val copied =
                        server.media(songRow.id, "download").use { response ->
                            transfer(
                                requireNotNull(response.body).byteStream(),
                                tmp,
                                5,
                                { Long.MAX_VALUE },
                            ) {
                                progress.add(it)
                            }
                        }
                    assertEquals(5L, progress.last())
                    publishAudio(tmp, file)
                    assertNull(server.offlineFile(songRow.id))
                    db.library()
                        .putDownload(OfflineSong(songRow.id, "test", "Ready", copied, copied))
                    server.disconnect()
                    assertNull(vault.saved)
                    read()
                    assertEquals(1, requests.count { it == "stream" })
                    assertEquals(1, requests.count { it == "download" })
                    file.writeBytes(byteArrayOf(1, 2))
                    assertNull(server.offlineFile(songRow.id))
                } finally {
                    file.delete()
                }
            }
        } finally {
            db.close()
        }
    }
}
