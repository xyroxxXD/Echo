package dev.echo

import dev.echo.data.local.*
import dev.echo.data.remote.*
import dev.echo.data.remote.Page
import dev.echo.data.repository.Catalog
import dev.echo.domain.usecase.*
import dev.echo.ui.*
import java.time.ZoneOffset
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val DAY = 86_400_000L
private const val NOW = 1_000 * DAY

private fun song(
    id: String,
    genre: String = "",
    year: Int = 2020,
    plays: Int = 0,
    last: Long = 0,
    added: Long = 0,
    codec: String = "MP3",
    favorite: Boolean = false,
) =
    Track(
        id,
        "content://$id",
        "/m/$id",
        "/m",
        id,
        "artist",
        "album",
        "artist",
        "album",
        1,
        1,
        year,
        genre,
        60000,
        added,
        "",
        codec,
        320,
        44100,
        16,
        null,
        null,
        false,
        null,
        null,
        favorite,
        plays,
        last,
    )

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SmartListRulesTest {
    private val data =
        Catalog(
            listOf(
                song("a", "Rock", 1994, 9, NOW - 200 * DAY, NOW - 400 * DAY, "FLAC", true),
                song("b", "Jazz", 1999, 0, 0, NOW - 3 * DAY),
                song("c", "rock", 2004, 2, NOW - DAY, NOW - 20 * DAY, favorite = true),
                song("d", "", 0, 30, NOW - 100 * DAY, NOW - 500 * DAY, "ALAC"),
            )
        )

    private fun ids(rule: SmartList) = data.matching(rule, NOW).joinToString("") { it.id }

    private val any = SmartList("1", "Any", order = "A–Z")

    @Test
    fun everyRuleNarrowsTheList() {
        assertEquals("abcd", ids(any))
        assertEquals("ac", ids(any.copy(favorites = true)))
        assertEquals("ad", ids(any.copy(lossless = true)))
        assertEquals("b", ids(any.copy(plays = SmartList.NEVER)))
        assertEquals("ad", ids(any.copy(plays = 5)))
        assertEquals("bc", ids(any.copy(added = 30)))
        assertEquals("Never played counts as rested", "abd", ids(any.copy(rested = 90)))
        assertEquals("ab", ids(any.copy(decade = 1990)))
        assertEquals("Genres ignore case", "ac", ids(any.copy(genres = setOf("Rock"))))
        assertEquals("a", ids(any.copy(favorites = true, rested = 30)))
    }

    @Test
    fun orderAndLimitApplyAfterTheRules() {
        assertEquals("da", ids(any.copy(order = "Most played", limit = 2)))
        assertEquals("bcad", ids(any.copy(order = "Recently added")))
        assertEquals("badc", ids(any.copy(order = "Least recently played")))
        val shuffled = any.copy(order = "Shuffled daily")
        assertEquals(ids(shuffled), ids(shuffled))
        assertEquals(4, ids(shuffled).length)
    }

    @Test
    fun rulesSurviveSavingAndDamage() {
        val list = SmartList("x", "Mine", true, true, -1, 7, 30, 1980, setOf("Rock"), "A–Z", 25)
        assertEquals(listOf(list, any), smartLists(listOf(list, any).encoded()))
        assertTrue(smartLists(null).isEmpty())
        assertTrue(smartLists("nonsense").isEmpty())
        assertEquals("Ok", smartLists("""[3,{"id":""},{"id":"k","name":"Ok"}]""").single().name)
    }

    @Test
    fun savedRulesBecomeSmartPlaylists() {
        val shelf = data.copy(recipes = listOf(any)).smart().last()
        assertTrue(shelf.custom)
        assertEquals("Any", shelf.title)
        assertFalse(data.smart().any { it.custom })
    }
}

class PageRulesTest {
    @Test
    fun greetingFollowsTheClock() {
        assertEquals(DayPart.Morning, dayPart(5))
        assertEquals(DayPart.Afternoon, dayPart(12))
        assertEquals(DayPart.Evening, dayPart(18))
        assertEquals(DayPart.Night, dayPart(23))
        assertEquals(DayPart.Night, dayPart(4))
    }

    @Test
    fun fastScrollCoversTheWholeList() {
        assertEquals(0, fastRow(0f, 500))
        assertEquals(499, fastRow(1f, 500))
        assertEquals(499, fastRow(3f, 500))
        assertEquals(0, fastRow(.5f, 0))
        val s = song("élan", year = 1987, plays = 4, added = 1_700_000_000_000).row()
        assertEquals("É", s.landmark("Alphabetical"))
        assertEquals("#", song("99").row().landmark("Alphabetical"))
        assertEquals("1987", s.landmark("Year"))
        assertTrue(s.landmark("Recently Added", ZoneOffset.UTC).endsWith("2023"))
    }

    @Test
    fun lyricsCardKeepsTheActiveLineInView() {
        assertEquals(0, lyricWindow(-1, 20))
        assertEquals(0, lyricWindow(1, 20))
        assertEquals(9, lyricWindow(10, 20))
        assertEquals(16, lyricWindow(19, 20))
        assertEquals(0, lyricWindow(1, 2))
    }

    @Test
    fun popularSongsNeedPlays() {
        val songs = listOf(song("a"), song("b", plays = 2), song("c", plays = 9))
        assertEquals(listOf("c", "b"), songs.popular().map { it.id })
    }

    @Test
    fun collectionsOpenOnTopOfEachOther() {
        val nav = Routes()
        val artist = Shelf("One", emptyList(), "Artists")
        val album = Shelf("Two", emptyList(), "Albums")
        nav.detail = artist
        nav.push(album)
        nav.push(album)
        assertEquals(album, nav.detail)
        nav.pop()
        assertEquals(artist, nav.detail)
        nav.push(album)
        nav.detail = null
        nav.pop()
        assertNull(nav.detail)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ServerDiscoveryTest {
    private fun albums(name: String) =
        JSONObject()
            .put(
                "albumList2",
                JSONObject().put("album", JSONArray().put(JSONObject("""{"id":"1","name":"$name"}"""))),
            )

    @Test
    fun discoverIsCachedUntilRefreshed() {
        val types = java.util.Collections.synchronizedList(mutableListOf<String>())
        ServerFixture.exercise({ req ->
            types += req.url.queryParameter("type")!!
            ServerFixture.ok(albums(req.url.queryParameter("type")!!))
        }) { server ->
            val shelves = server.discover()
            assertEquals("newest", shelves.first().albums.single().title)
            assertEquals(4, shelves.size)
            server.discover()
            assertEquals(4, types.size)
            server.discover(true)
            assertEquals(8, types.size)
        }
    }

    @Test
    fun heartsAndPlaysReachTheRightSong() {
        val calls = mutableListOf<String>()
        ServerFixture.exercise({ req ->
            val u = req.url
            calls +=
                u.pathSegments.last() + ":" + u.queryParameter("id") + ":" +
                    u.queryParameter("submission")
            ServerFixture.ok()
        }) { server ->
            val ref = remoteId(ServerFixture.login.scope, "s7")
            server.star(ref, true)
            server.star(ref, false)
            server.scrobble(ref, 5, false)
            server.scrobble(ref, 5, true)
        }
        assertEquals(
            listOf(
                "star.view:s7:null",
                "unstar.view:s7:null",
                "scrobble.view:s7:false",
                "scrobble.view:s7:true",
            ),
            calls,
        )
    }

    @Test
    fun favoritesListStarredItems() {
        ServerFixture.exercise({ req ->
            assertEquals("getStarred2.view", req.url.pathSegments.last())
            ServerFixture.ok(
                JSONObject(
                    """{"starred2":{"album":[{"id":"1","name":"A"}],
                    "song":[{"id":"2","title":"S","starred":"2026-01-01T00:00:00Z"}]}}"""
                )
            )
        }) { server ->
            val found = server.load(Page("Favorites"), 0)
            assertEquals("A", found.pages.single().title)
            val song = found.songs.single()
            assertTrue(song.favorite)
            assertFalse("A heart must not turn a song into a podcast", song.podcast)
        }
    }
}
