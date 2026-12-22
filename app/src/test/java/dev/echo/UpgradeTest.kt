package dev.echo

import android.graphics.*
import androidx.datastore.preferences.core.preferencesOf
import androidx.room.Room
import dev.echo.data.local.*
import dev.echo.domain.usecase.LyricsParser
import dev.echo.playback.*
import dev.echo.ui.renderCard
import dev.echo.widget.turntable
import java.io.File
import java.nio.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.*

class AudioUpgradeTest {
    @Test
    fun oldBandCurveAndPitch() {
        val old = preferencesOf(Keys.preset to "Custom", Keys.bands to "6,4,0,-1,2,3,5")
        val converted = old.levels()
        assertEquals(10, converted.size)
        assertEquals(6, converted.first())
        assertEquals(-1, converted[5])
        assertEquals(5, converted.last())
        assertTrue(presets.values.all { it.size == frequencies.size })
        assertEquals(.5f, pitchRatio(-12), .0001f)
        assertEquals(2f, pitchRatio(12), .0001f)
        assertEquals("AMOLED", preferencesOf(Keys.oled to true).themeName())
    }

    @Test
    fun fadeCurves() {
        for (curve in listOf("DJ", "Equal power", "Linear")) {
            assertEquals(1f, mixLevels(0.0, curve).first, 1e-5f)
            assertEquals(1f, mixLevels(1.0, curve).second, 1e-5f)
            assertEquals(0f, mixLevels(1.0, curve).first, 1e-5f)
        }
        assertTrue(mixLevels(.25, "DJ").second < mixLevels(.25, null).second)
        assertEquals(.5f, mixLevels(.5, "Linear").second, 1e-5f)
    }

    @Test
    fun pcmMapsBothChannelsToTimeline() {
        val pcm = ByteBuffer.allocate(16).order(ByteOrder.nativeOrder())
        listOf(0, 0, 0, -8192, -32768, 0, 0, 0).forEach { pcm.putShort(it.toShort()) }
        pcm.flip()
        val bins = Peaks(1000000, 4)
        bins.accept(pcm, 0, 4, 2, android.media.AudioFormat.ENCODING_PCM_16BIT)
        assertArrayEquals(floatArrayOf(0f, .5f, 1f, 0f), bins.normalized(), .001f)
    }

    @Test
    fun mixedLineAndWordTimestamps() {
        val lines = LyricsParser.parse("[00:01.00]First <00:01.52>word\n[00:02.30]Second line")
        assertEquals("First word", lines.first().words.joinToString("") { it.text })
        assertEquals(1520L, lines.first().words.last().time)
        assertEquals(2300L, lines.last().time)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MigrationTest {
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    @Test
    fun decodedStereoProcessors() {
        val bus = SignalBus()
        val processor = SignalProcessor(bus)
        processor.configure(
            androidx.media3.common.audio.AudioProcessor.AudioFormat(
                48000,
                2,
                androidx.media3.common.C.ENCODING_PCM_16BIT,
            )
        )
        fun render(plan: Plan): Pair<Int, Int> {
            bus.plan = plan
            processor.flush()
            val block = ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder())
            block.putShort(24000).putShort(0).flip()
            processor.queueInput(block)
            val result = processor.output.order(ByteOrder.nativeOrder())
            return result.short.toInt() to result.short.toInt()
        }
        assertEquals(24000 to 0, render(Plan()))
        assertEquals(12000 to 12000, render(Plan(mono = true)))
        assertEquals(0 to 0, render(Plan(pan = 1.0)))
        assertTrue(render(Plan(feed = .3)).second > 0)
        assertTrue(render(Plan(gain = 8.0, limit = true)).first in 30000..31700)
        processor.reset()
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    @Test
    fun signalProcessorTakesAnEmptyBufferFirst() {
        val processor = SignalProcessor(SignalBus())
        processor.configure(
            androidx.media3.common.audio.AudioProcessor.AudioFormat(
                44100,
                2,
                androidx.media3.common.C.ENCODING_PCM_16BIT,
            )
        )
        processor.flush()
        // Pass-through plan: this threw "The source buffer is this buffer" and stopped playback.
        processor.queueInput(androidx.media3.common.audio.AudioProcessor.EMPTY_BUFFER)
        assertFalse(processor.output.hasRemaining())
        processor.reset()
    }

    @Test
    fun migrateReleasedDatabase() {
        val context = RuntimeEnvironment.getApplication()
        val file = "migration.db"
        context.deleteDatabase(file)
        val schema =
            JSONObject(File("schemas/dev.echo.data.local.EchoDb/1.json").readText())
                .getJSONObject("database")
        context.openOrCreateDatabase(file, 0, null).use { sql ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                fun create(item: JSONObject) =
                    sql.execSQL(
                        item
                            .getString("createSql")
                            .replace("\${TABLE_NAME}", entity.getString("tableName"))
                    )
                create(entity)
                entity.optJSONArray("indices")?.let { indices ->
                    for (j in 0 until indices.length()) create(indices.getJSONObject(j))
                }
            }
            sql.execSQL(
                "INSERT INTO Track VALUES ('a','u','/a','/','title','artist','album','artist','album',1,1,2026,'',60000,0,'','FLAC',900,48000,24,NULL,NULL,0,NULL,NULL,1,1,1705320000000,1)"
            )
            sql.execSQL("INSERT INTO Playlist VALUES (1,'Road trip',1)")
            sql.execSQL("INSERT INTO Entry VALUES (1,0,'a')")
            sql.execSQL("INSERT INTO PlayHistory VALUES (1,'a',1705320000000)")
            sql.execSQL("INSERT INTO PodcastProgress VALUES ('a',34000,0,1)")
            sql.execSQL("INSERT INTO Lyrics VALUES ('a','Hello',500)")
            sql.version = 1
        }
        val db =
            Room.databaseBuilder(context, EchoDb::class.java, file).allowMainThreadQueries().build()
        try {
            runBlocking {
                val dao = db.library()
                assertTrue(dao.downloads().first().isEmpty())
                assertTrue(dao.offlineGroups().first().isEmpty())
                dao.putDownload(OfflineSong("a", "first", "Waiting"))
                dao.downloadProgress("a", "stale", "Ready", 1, 1, null)
                assertEquals("Waiting", dao.download("a")?.state)
                dao.dropDownload("a")
                assertTrue(dao.get("a")!!.favorite)
                assertEquals("Road trip", dao.lists().first().single().name)
                assertEquals("a", dao.entries().first().single().trackId)
                assertEquals(34000L, dao.resume("a")!!.position)
                assertEquals(500L, dao.lyrics().first().single().offset)
                assertEquals(1L, dao.recap().first().single().plays)
                dao.listened("a", "2024-01", 45000)
                dao.listened("a", "2024-01", 15000)
                dao.played("a", 1707998400000L)
                dao.listened("a", "2024-02", 20000)
                val months = dao.recap().first()
                assertEquals(listOf("2024-02", "2024-01"), months.map { it.month })
                assertEquals(listOf(20000L, 60000L), months.map { it.millis })
                assertEquals(2L, months.sumOf { it.plays })
                // Version 3 adds cached waveform peaks and hot cues.
                val peaks = floatArrayOf(0f, .5f, 1f)
                dao.savePeaks(WaveformCache("u|1", encodePeaks(peaks)))
                assertArrayEquals(peaks, decodePeaks(dao.peaks("u|1")!!), 0f)
                val id = dao.addCue(HotCue(trackId = "a", position = 42000, color = 7))
                dao.addCue(HotCue(trackId = "a", position = 1000, color = 8))
                assertEquals(listOf(1000L, 42000L), dao.cues("a").first().map { it.position })
                dao.removeCue(id)
                assertEquals(listOf(1000L), dao.cues("a").first().map { it.position })
                // Version 4 adds skips and tempo/energy features.
                dao.addSkip(Skip(trackId = "a", time = 5, position = 3000))
                dao.addSkip(Skip(trackId = "a", time = 9, position = 60000))
                assertEquals(1L, dao.earlySkips(10_000).first().single().times)
                dao.saveFeatures(listOf(TrackFeatures("a", "1", 128f, .7f)))
                assertEquals(128f, dao.allFeatures().single().bpm)
                assertNull(dao.get("a")!!.cueStart)
                val settings = androidx.datastore.preferences.core.mutablePreferencesOf()
                settings.changeOutput("speaker")
                settings[Keys.bassBoost] = 372
                settings.changeOutput("wired")
                settings[Keys.bassBoost] = 25
                settings.changeOutput("speaker")
                assertEquals(372, settings[Keys.bassBoost])
                settings.changeOutput("wired")
                assertEquals(25, settings[Keys.bassBoost])
                val queue = SavedQueue("Main", "[\"a\"]", 0, 3421, 23, true, true)
                dao.checkpoint(queue)
                dao.checkpoint(queue.copy(name = "Gym", position = 8971))
                assertEquals("Gym", dao.queues().single { it.active }.name)
                assertEquals(3421L, dao.queues().single { !it.active }.position)
            }
        } finally {
            db.close()
            context.deleteDatabase(file)
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun shareImageAndVinyl() {
        val track =
            Track(
                "a",
                "u",
                "/a",
                "/",
                "Still Water",
                "Echo",
                "album",
                "artist",
                "album",
                1,
                1,
                2026,
                "",
                60000,
                0,
                "",
                "FLAC",
                900,
                48000,
                24,
                null,
                null,
                false,
                null,
                null,
            )
        val cover =
            Bitmap.createBitmap(150, 100, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.CYAN) }
        val image = renderCard(cover, track, "A first verse\nA second line", 0xff38412c.toInt())
        assertEquals(1080, image.width)
        assertEquals(Color.CYAN, image.getPixel(150, image.height - 150))
        for (theme in dev.echo.ui.CardTheme.entries) {
            val big = renderCard(cover, track, "A line", 0xff38412c.toInt(), theme, false, 2f)
            assertEquals(2160, big.width)
            assertNotEquals(Color.CYAN, big.getPixel(300, big.height - 300))
        }
        val data = java.io.ByteArrayOutputStream()
        assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, data))
        assertEquals(1080, BitmapFactory.decodeByteArray(data.toByteArray(), 0, data.size()).width)
        val disc = turntable(cover, true)
        assertEquals(Color.CYAN, disc.getPixel(180, 160))
        assertFalse(disc.sameAs(turntable(cover, false)))
    }
}
