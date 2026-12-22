package dev.echo

import dev.echo.data.remote.*
import dev.echo.playback.skipFully
import java.io.*
import java.net.InetAddress
import java.security.MessageDigest
import okhttp3.HttpUrl
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ServerTest {
    private val endpoint =
        HttpUrl.Builder()
            .scheme("https")
            .host(InetAddress.getLoopbackAddress().hostAddress!!)
            .addPathSegment("music")
            .build()

    @Test
    fun signedRequestsAreScopedAndNeverContainThePassword() {
        val secret = java.util.UUID.randomUUID().toString()
        val account = Login(serverUrl(endpoint.toString()), "A & B", secret)
        val raw = "song/日本+#?"
        val ref = remoteId(account.scope, raw)
        val request = account.request("stream", mapOf("id" to songId(ref, account.scope)), 4096)
        assertEquals("/music/rest/stream.view", request.url.encodedPath)
        assertEquals("bytes=4096-", request.header("Range"))
        assertEquals(raw, request.url.queryParameter("id"))
        assertEquals("A & B", request.url.queryParameter("u"))
        val salt = request.url.queryParameter("s")!!
        assertNotEquals(salt, account.request("ping", emptyMap()).url.queryParameter("s"))
        val expected =
            MessageDigest.getInstance("MD5").digest((secret + salt).toByteArray()).joinToString(
                ""
            ) {
                "%02x".format(it)
            }
        assertEquals(expected, request.url.queryParameter("t"))
        assertFalse(request.url.toString().contains(secret))
        assertThrows(ServerFailure::class.java) { songId(ref, "another") }
        assertThrows(ServerFailure::class.java) {
            serverUrl(endpoint.newBuilder().scheme("http").build().toString())
        }
        assertThrows(ServerFailure::class.java) {
            serverUrl(endpoint.newBuilder().password(secret).build().toString())
        }
    }

    @Test
    fun badAuthenticationAndOversizedReplies() {
        val error =
            JSONObject()
                .put("status", "failed")
                .put("error", JSONObject().put("code", 40).put("message", "private"))
        val response = JSONObject().put("subsonic-response", error)
        val failure =
            assertThrows(ServerFailure::class.java) {
                parseEnvelope(response.toString().toByteArray())
            }
        assertFalse(safeError(failure).contains("private"))
        assertThrows(ServerFailure::class.java) {
            ByteArrayInputStream(ByteArray(513)).limited(512)
        }
        assertFalse(safeError(IOException("sensitive")).contains("sensitive"))
    }

    @Test
    fun serverLyricsKeepMillisecondsAndTranslations() {
        fun version(text: String) =
            JSONObject()
                .put("synced", true)
                .put(
                    "line",
                    org.json.JSONArray().put(JSONObject().put("start", 2654).put("value", text)),
                )
        val lyrics =
            JSONObject()
                .put(
                    "structuredLyrics",
                    org.json.JSONArray().put(version("One")).put(version("Uno")),
                )
        val line =
            dev.echo.domain.usecase
                .focusLines(dev.echo.domain.usecase.LyricsParser.parse(lyrics.asLyrics()!!))
                .last()
        assertEquals(2654L, line.time)
        assertEquals("Uno", line.translation)
    }

    @Test
    fun playlistOrderAndStreamSeek() {
        val entry = JSONObject().put("id", "a").put("duration", 2.5).put("coverArt", "cover")
        val response =
            JSONObject()
                .put(
                    "subsonic-response",
                    JSONObject()
                        .put("status", "ok")
                        .put(
                            "playlist",
                            JSONObject()
                                .put(
                                    "entry",
                                    org.json
                                        .JSONArray()
                                        .put(entry)
                                        .put(JSONObject().put("id", "b"))
                                        .put(entry),
                                ),
                        ),
                )
        val songs =
            parseEnvelope(response.toString().toByteArray())
                .getJSONObject("playlist")
                .rows("entry")
                .map { it.song("scope") }
        assertEquals(listOf("a", "b", "a"), songs.map { songId(it.id, "scope") })
        assertEquals(2500L, songs[0].duration)
        assertEquals("cover", songId(songs[0].cover!!, "scope"))
        val input = ByteArrayInputStream(byteArrayOf(1, 2, 3))
        skipFully(input, 2)
        assertEquals(3, input.read())
        assertThrows(EOFException::class.java) { skipFully(input, 1) }
    }
}
