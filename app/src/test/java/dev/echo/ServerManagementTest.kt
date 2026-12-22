package dev.echo

import android.graphics.Bitmap
import androidx.room.Room
import dev.echo.ServerFixture.exercise
import dev.echo.ServerFixture.login
import dev.echo.ServerFixture.ok
import dev.echo.data.local.EchoDb
import dev.echo.data.remote.*
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

internal object ServerFixture {
    val login =
        Login(
            HttpUrl.Builder()
                .scheme("https")
                .host(InetAddress.getLoopbackAddress().hostAddress!!)
                .build(),
            "listener",
            UUID.randomUUID().toString(),
        )
    private val store =
        object : AccountStore {
            override fun read() = login

            override fun write(login: Login) = Unit

            override fun wipe() = Unit
        }

    fun exercise(handler: (Request) -> ResponseBody, test: suspend (Navidrome) -> Unit) =
        withServer(handler) { server -> runBlocking { test(server) } }

    fun withServer(handler: (Request) -> ResponseBody, test: (Navidrome) -> Unit) {
        val app = RuntimeEnvironment.getApplication()
        val db =
            Room.inMemoryDatabaseBuilder(app, EchoDb::class.java).allowMainThreadQueries().build()
        val http =
            OkHttpClient.Builder()
                .addInterceptor { chain ->
                    val request = chain.request()
                    assertFalse(request.url.queryParameter("t").isNullOrEmpty())
                    Response.Builder()
                        .request(request)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(handler(request))
                        .build()
                }
                .build()
        try {
            test(Navidrome(app, db.library(), store, http))
        } finally {
            db.close()
        }
    }

    fun ok(result: JSONObject = JSONObject()) =
        JSONObject()
            .put("subsonic-response", result.put("status", "ok"))
            .toString()
            .toResponseBody()
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ServerManagementTest {
    @Test
    fun metadataPagingAndOverlap() {
        val album =
            JSONObject()
                .put("id", "A")
                .put("name", "[Unknown Album]")
                .put("artist", "An artist")
                .put("year", 2021)
                .put("songCount", 7)
                .put("coverArt", "cover")
        val item = album.page("Album", login.scope)
        assertEquals("Untitled album", item.title)
        assertEquals("An artist · 2021 · 7 songs", item.subtitle)
        assertEquals("cover", songId(item.artwork!!, login.scope))
        assertEquals(
            "2 albums",
            JSONObject().put("id", "b").put("albumCount", 2).page("Artist", login.scope).subtitle,
        )
        val one = Listing(listOf(item), more = true)
        assertFalse(one.append(one).more)
        val offsets = mutableListOf<String?>()
        exercise({ req ->
            offsets.add(req.url.queryParameter("offset"))
            val rows = JSONArray()
            if (offsets.size == 1)
                repeat(PAGE_SIZE) {
                    rows.put(JSONObject().put("id", it.toString()).put("name", "Album $it"))
                }
            else rows.put(album)
            ok(JSONObject().put("albumList2", JSONObject().put("album", rows)))
        }) { server ->
            val page = Page("Albums")
            val first = server.load(page, 0)
            assertTrue(first.more)
            val all = first.append(server.load(page, PAGE_SIZE))
            assertEquals(101, all.pages.size)
            assertEquals(listOf("0", "100"), offsets)
            assertFalse(all.more)
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun cachedCoverCoalescesParallelRequests() {
        val ref = remoteId(login.scope, UUID.randomUUID().toString())
        val image = Bitmap.createBitmap(12, 12, Bitmap.Config.ARGB_8888)
        val bytes =
            ByteArrayOutputStream()
                .also { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
                .toByteArray()
        val calls = AtomicInteger()
        exercise({ req ->
            assertEquals("getCoverArt.view", req.url.pathSegments.last())
            calls.incrementAndGet()
            bytes.toResponseBody("image/png".toMediaType())
        }) { server ->
            coroutineScope {
                List(4) { async(Dispatchers.IO) { server.artwork(ref, "page/1") } }
                    .awaitAll()
                    .forEach { assertArrayEquals(bytes, it) }
            }
            assertEquals(1, calls.get())
            assertArrayEquals(bytes, server.artwork(ref, "page/2"))
            assertEquals(2, calls.get())
        }
    }

    @Test
    fun playlistMutationsAndStaleOrder() {
        val calls = mutableListOf<Pair<String, List<Pair<String, String>>>>()
        val ids = mutableListOf("A", "B", "A")
        fun document() =
            JSONObject()
                .put(
                    "playlist",
                    JSONObject()
                        .put("id", "p")
                        .put("name", "Road")
                        .put("songCount", ids.size)
                        .put("entry", JSONArray(ids.map { JSONObject().put("id", it) })),
                )
        exercise({ req ->
            val method = req.url.pathSegments.last().substringBefore(".")
            if (method == "getPlaylist") ok(document())
            else {
                assertEquals("POST", req.method)
                val form = req.body as FormBody
                calls.add(method to List(form.size) { form.name(it) to form.value(it) })
                ok(if (method == "createPlaylist") document() else JSONObject())
            }
        }) { server ->
            val list = server.load(Page("Playlist", id = "p"), 0)
            val target = requireNotNull(list.playlist)
            val tracks = list.songs
            assertEquals(
                "Road",
                server.editPlaylist(PlaylistEdit.Create(" Road ", tracks.first()))?.title,
            )
            server.editPlaylist(PlaylistEdit.Add(tracks[1]), target)
            server.editPlaylist(PlaylistEdit.Rename("Trip & return"), target, tracks)
            server.editPlaylist(PlaylistEdit.Move(1, 2), target, tracks)
            server.editPlaylist(PlaylistEdit.Remove(2), target, tracks)
            server.editPlaylist(PlaylistEdit.Delete, target, tracks)
            assertEquals(
                listOf(
                    "createPlaylist",
                    "updatePlaylist",
                    "updatePlaylist",
                    "createPlaylist",
                    "updatePlaylist",
                    "deletePlaylist",
                ),
                calls.map { it.first },
            )
            assertEquals(listOf("name" to "Road", "songId" to "A"), calls[0].second)
            assertEquals("songIdToAdd" to "B", calls[1].second.last())
            assertEquals("name" to "Trip & return", calls[2].second.last())
            assertEquals(listOf("p", "A", "A", "B"), calls[3].second.map { it.second })
            assertEquals("songIndexToRemove" to "2", calls[4].second.last())
            assertEquals("id" to "p", calls[5].second.single())
            ids.removeAt(0)
            assertTrue(
                runCatching { server.editPlaylist(PlaylistEdit.Remove(0), target, tracks) }
                    .exceptionOrNull() is ServerFailure
            )
            assertTrue(
                runCatching {
                        server.editPlaylist(
                            PlaylistEdit.Delete,
                            target.copy(scope = "other"),
                            tracks,
                        )
                    }
                    .exceptionOrNull() is ServerFailure
            )
            assertTrue(
                runCatching {
                        server.editPlaylist(
                            PlaylistEdit.Add(tracks.first()),
                            target.copy(readOnly = true),
                        )
                    }
                    .exceptionOrNull() is ServerFailure
            )
            assertEquals(6, calls.size)
        }
    }
}
