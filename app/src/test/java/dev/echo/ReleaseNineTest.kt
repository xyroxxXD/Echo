package dev.echo

import androidx.room.Room
import dev.echo.data.local.*
import dev.echo.data.repository.Catalog
import dev.echo.domain.usecase.*
import dev.echo.playback.*
import dev.echo.ui.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

private fun song(path: String, title: String = path, bytes: Int = 5000, artist: String = "artist") =
    Track(
        path,
        "content://media/$path",
        path,
        path.substringBeforeLast('/'),
        title,
        artist,
        "album",
        artist,
        "album",
        1,
        1,
        2026,
        "",
        60000,
        0,
        "17-$bytes:null:null",
        "MP3",
        320,
        44100,
        16,
        null,
        null,
        false,
        null,
        null,
    )

class PlaybackRulesTest {
    @Test
    fun aPlayNeedsHalfTheSongOrFourMinutes() {
        assertEquals(90_000L, playThreshold(180_000))
        assertEquals(240_000L, playThreshold(3_600_000))
        assertEquals(30_000L, playThreshold(0))
        val meter = PlayMeter()
        assertFalse(meter.add(89_000, 180_000))
        assertTrue(meter.add(1_000, 180_000))
        assertFalse("One item counts once", meter.add(180_000, 180_000))
        meter.reset()
        assertFalse(meter.add(5_000, 180_000))
    }

    @Test
    fun failuresRetryStreamsAndSkipFiles() {
        assertEquals(Recovery.RETRY, recovery(true, true, 0, 0, true))
        assertEquals(Recovery.STOP, recovery(true, true, RETRY_LIMIT, 0, true))
        assertEquals(Recovery.SKIP, recovery(true, false, 0, 0, true))
        assertEquals(Recovery.STOP, recovery(true, false, 0, SKIP_LIMIT, true))
        assertEquals(Recovery.STOP, recovery(true, false, 0, 0, false))
        assertEquals("Never moves on while paused", Recovery.STOP, recovery(false, false, 0, 0, true))
    }

    @Test
    fun endlessQueueAddsNewSongsOnlySimilarFirst() {
        val a = song("/a", artist = "One")
        val near = song("/b", artist = "One")
        val far = song("/c", artist = "Two")
        val heard = song("/d", artist = "One")
        val next = listOf(far, heard, a, near).continuation(a, setOf("/a", "/d"), 3)
        assertEquals(listOf("/b", "/c"), next.map { it.id })
        assertTrue(listOf(a).continuation(a, setOf("/a"), 3).isEmpty())
    }

    @Test
    fun heartedServerSongsAreFavorites() {
        val local = song("/a").copy(favorite = true)
        val remote = song("/r").copy(id = "nav:s:1", uri = "nav:s:1", favorite = true)
        val other = remote.copy(id = "nav:s:2", uri = "nav:s:2", favorite = false)
        val data = Catalog(tracks = listOf(local), originals = listOf(remote, other))
        assertEquals(listOf("/a", "nav:s:1"), data.smart().first().items.map { it.id })
    }

    @Test
    fun rowsMakeWayForTheDraggedOne() {
        assertEquals(listOf(0, 0, -1, -1, 0), (0..4).map { displaced(it, 1, 3) })
        assertEquals(listOf(0, 1, 1, 0, 0), (0..4).map { displaced(it, 3, 1) })
        assertEquals(listOf(0, 0, 0), (0..2).map { displaced(it, -1, -1) })
        assertEquals(listOf("b", "c", "a"), listOf("a", "b", "c").moved(0, 2))
        assertEquals(listOf("a"), listOf("a").moved(0, 4))
    }

    @Test
    fun pagesEnterFromTheirSide() {
        val trail = PageTrail()
        assertEquals(PageEntry.Rise, trail.visit(0, false))
        assertEquals(PageEntry.Forward, trail.visit(2, false))
        assertEquals(PageEntry.Open, trail.visit(2, true))
        assertEquals(PageEntry.Close, trail.visit(2, false))
        assertEquals(PageEntry.Backward, trail.visit(1, false))
    }

    @Test
    fun movedFilesNeedOneClearMatch() {
        val old = song("/old/a.mp3", "A")
        assertEquals(
            mapOf("/new/a.mp3" to "/old/a.mp3"),
            movedFiles(listOf(song("/new/a.mp3", "Other tag")), listOf(old)),
        )
        assertEquals(
            mapOf("/old/b.mp3" to "/old/a.mp3"),
            movedFiles(listOf(song("/old/b.mp3", "A")), listOf(old)),
        )
        assertTrue(movedFiles(listOf(song("/n/a.mp3", "A", 5001)), listOf(old)).isEmpty())
        assertTrue(movedFiles(listOf(song("/n/x.mp3", "X")), listOf(old)).isEmpty())
        val copies = listOf(song("/n/a.mp3", "A"), song("/m/a.mp3", "A"))
        assertTrue(movedFiles(copies, listOf(old)).isEmpty())
        assertTrue(movedFiles(listOf(copies[0]), listOf(old, song("/x/a.mp3", "A"))).isEmpty())
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LibraryMoveTest {
    private fun <T> withDao(block: suspend (LibraryDao) -> T) = runBlocking {
        val db =
            Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), EchoDb::class.java)
                .build()
        try {
            block(db.library())
        } finally {
            db.close()
        }
    }

    @Test
    fun aMovedFileKeepsItsHistory() = withDao { dao ->
        val old = song("/old/a.mp3", "A")
        dao.synchronize(listOf(old), mapOf(old.id to "Words"), emptyList())
        dao.heart(old.id)
        dao.played(old.id, 1000)
        dao.listened(old.id, "2026-12", 5000)
        dao.playlist("Mine", listOf(old.id))
        dao.addCue(HotCue(trackId = old.id, position = 5, color = 1))
        dao.save(PodcastProgress(old.id, 42, false, 1))
        dao.shift(old.id, 300)

        val now = song("/new/a.mp3", "A")
        dao.synchronize(
            listOf(now),
            mapOf(now.id to "Words"),
            listOf(old.id),
            movedFiles(listOf(now), listOf(old)),
        )

        assertNull(dao.get(old.id))
        val kept = dao.get(now.id)!!
        assertTrue(kept.favorite && kept.available)
        assertEquals(1, kept.plays)
        assertEquals(now.id, dao.allEntries().single().trackId)
        assertEquals(now.id, dao.allHistory().single().trackId)
        assertEquals(now.id, dao.allListening().single().trackId)
        assertEquals(now.id, dao.allCues().single().trackId)
        assertEquals(42L, dao.resume(now.id)!!.position)
        assertEquals(300L, dao.lyricsOf(now.id)!!.offset)
        assertNull(dao.lyricsOf(old.id))
    }

    @Test
    fun playlistEntriesMoveAndKeepRepeats() = withDao { dao ->
        dao.playlist("Mine", listOf("a", "b", "a", "c"))
        val id = dao.lists().first().single().id
        suspend fun order() = dao.allEntries().joinToString("") { it.trackId }
        dao.move(id, 0, 2)
        assertEquals("baac", order())
        dao.move(id, 3, 0)
        assertEquals("cbaa", order())
        dao.remove(id, 1)
        dao.move(id, 3, 0)
        assertEquals("aca", order())
        dao.move(id, 9, 0)
        assertEquals("aca", order())
    }
}
