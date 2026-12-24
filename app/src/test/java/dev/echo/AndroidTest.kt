package dev.echo

import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.media3.session.MediaSessionService
import androidx.room.Room
import coil.imageLoader
import dev.echo.ServerFixture.withServer
import dev.echo.ServerFixture.ok
import dev.echo.data.local.*
import dev.echo.playback.PlaybackService
import dev.echo.playback.item
import dev.echo.viewmodel.MainViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h892dp-mdpi")
class AndroidTest {
    private lateinit var playback: PlaybackService
    @get:Rule(order = 0)
    val media: ExternalResource =
        object : ExternalResource() {
            private lateinit var service:
                org.robolectric.android.controller.ServiceController<PlaybackService>

            override fun before() {
                val context = RuntimeEnvironment.getApplication()
                org.robolectric.shadows.ShadowBinder.setCallingUid(context.applicationInfo.uid)
                shadowOf(context.packageManager)
                    .setPackagesForUid(context.applicationInfo.uid, context.packageName)
                val name = ComponentName(context, PlaybackService::class.java)
                val intent = Intent(MediaSessionService.SERVICE_INTERFACE).setComponent(name)
                // The first scan finds no real files and would hide the songs a test inserts. Turned
                // off any later, it still runs once the watcher has settled.
                // Settings outlive a test, so each one starts from the defaults.
                runBlocking {
                    Settings(context).edit {
                        it.clear()
                        it[Keys.automatic] = false
                    }
                }
                service = Robolectric.buildService(PlaybackService::class.java, intent).create()
                playback = service.get()
                shadowOf(context)
                    .setComponentNameAndServiceForBindService(name, service.get().onBind(intent))
            }

            override fun after() {
                service.destroy()
            }
        }
    @get:Rule(order = 1) val compose = createAndroidComposeRule<MainActivity>()

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun startupAndNavigation() {
        compose.waitForIdle()
        compose.onNodeWithText("Session rejected the connection request.").assertDoesNotExist()
        capture("")
        compose.onNodeWithText("Set up library").performScrollTo().performClick()
        compose.onNodeWithText("Local library").assertExists()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Search").performClick()
        compose.onNodeWithText("Artists, songs, lyrics…").assertExists()
        compose.onNodeWithText("Library").performClick()
        compose.waitUntil(5000) {
            compose.onAllNodesWithText("Favorites").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Favorites").assertExists()
    }

    private fun capture(suffix: String, sheet: Boolean = false) {
        compose.waitForIdle()
        System.getenv("ECHO_TEST_CAPTURE")?.let { path ->
            java.io.File(path + suffix).outputStream().use { out ->
                compose.runOnIdle {
                    // A bottom sheet lives in a window of its own.
                    val view =
                        if (sheet) android.view.inspector.WindowInspector.getGlobalWindowViews().last()
                        else compose.activity.window.decorView
                    val image =
                        Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
                    view.draw(Canvas(image))
                    image.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
            }
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun featuredAndSmartCovers() {
        compose.waitForIdle()
        val track =
            sample()
                .copy(
                    id = "episode",
                    title = "In the studio",
                    artist = "Field Notes",
                    album = "Field Notes",
                    podcast = true,
                    uri = "file:///music/episode.opus",
                    path = "/music/episode.opus",
                    codec = "OPUS",
                    duration = 1800000,
                )
        runBlocking {
            playback.db.synchronize(listOf(track), emptyMap(), emptyList())
            playback.db.save(PodcastProgress(track.id, 720000, false, System.currentTimeMillis()))
            playback.db.playlist("Sunday rotation", listOf(track.id))
        }
        compose.waitUntil(10000) {
            compose
                .onAllNodesWithContentDescription("Resume episode")
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        compose.onNodeWithText("18:00 left").assertIsDisplayed()
        compose.onAllNodesWithText("OPUS").onFirst().assertIsDisplayed()
        capture(".featured.png")
        compose.onNodeWithText("Library").performClick()
        compose.waitUntil(10000) {
            compose.onAllNodesWithText("Sunday rotation").fetchSemanticsNodes().isNotEmpty()
        }
        listOf("Favorites", "Most Played", "Recently Added", "Never Played").forEach {
            compose.onNodeWithText(it).assertIsDisplayed()
        }
        capture(".library.png")
        compose.onNodeWithText("Never Played").performClick()
        compose.onNodeWithText("30:00").assertExists()
        compose.onNodeWithText("OPUS").assertExists()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun coilLoadsEmbeddedArtFromApplication() {
        val context = compose.activity
        val cover = Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888)
        cover.eraseColor(android.graphics.Color.CYAN)
        val bytes =
            java.io
                .ByteArrayOutputStream()
                .also { cover.compress(Bitmap.CompressFormat.JPEG, 95, it) }
                .toByteArray()
        val file = java.io.File(context.cacheDir, "attached.mp3")
        file.outputStream().use {
            TagWriter(emptyMap(), Cover(bytes, 320, 180))
                .rewrite("mp3", (byteArrayOf(-1, -5) + ByteArray(30)).inputStream(), it)
        }
        val model = Artwork(android.net.Uri.fromFile(file).toString(), null, "embedded")
        val result = java.util.concurrent.atomic.AtomicReference<coil.request.ImageResult>()
        val request =
            coil.request.ImageRequest.Builder(context)
                .data(model)
                .size(192)
                .listener(
                    onSuccess = { _, success -> result.set(success) },
                    onError = { _, error -> result.set(error) },
                )
                .build()
        compose.runOnIdle { context.imageLoader.enqueue(request) }
        // The fetcher runs on IO and delivers the result to Robolectric's paused main looper.
        compose.waitUntil(10000) {
            shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(16))
            result.get() != null
        }
        val loaded = result.get()
        if (loaded is coil.request.ErrorResult) throw loaded.throwable
        val decoded = (loaded.drawable as android.graphics.drawable.BitmapDrawable).bitmap
        assertEquals(320, decoded.width)
        assertEquals(180, decoded.height)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun searchableSettingsAndVinyl() {
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.onNodeWithText("Search settings").assertExists()
        capture(".settings.png")
        compose.onNode(hasSetTextAction()).performTextInput("vinyl")
        compose.onNodeWithText("Player").performClick()
        compose.onNodeWithText("Now Playing layout").assertExists()
        compose.onNodeWithText("Vinyl").performScrollTo().performClick()
        compose.waitUntil(10000) {
            compose.onAllNodes(hasText("Vinyl") and isSelected()).fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals("Vinyl", runBlocking { playback.repository.options.first()[Keys.coverShape] })
        compose.onNodeWithText("Docked").performScrollTo().performClick()
        compose.waitUntil(10000) {
            compose
                .onAllNodes(hasText("Docked") and isSelected())
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        assertEquals("Docked", runBlocking { playback.repository.options.first()[Keys.mini] })
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithContentDescription("Clear settings search").performClick()
        compose.onNodeWithText("Lyrics").performScrollTo().performClick()
        compose.onNodeWithText("Center").performClick()
        compose.waitUntil(10000) {
            compose
                .onAllNodes(hasText("Center") and isSelected())
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        assertEquals("Center", runBlocking { playback.repository.options.first()[Keys.lyricAlign] })
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun mixBuilderFiltersByGenre() {
        val tracks =
            listOf("Folk", "Soul", "House").mapIndexed { i, genre ->
                sample()
                    .copy(
                        id = "id-" + i,
                        title = "Track " + i,
                        genre = genre,
                        artist = listOf("The Birches", "June Lake", "Prism Coast")[i],
                        albumArtist = listOf("The Birches", "June Lake", "Prism Coast")[i],
                        album = listOf("Daybreak", "In Bloom", "City Lights")[i],
                        albumId = genre,
                        uri = "file:///songs/" + i + ".mp3",
                    )
            }
        runBlocking {
            playback.db.synchronize(tracks, emptyMap(), emptyList())
        }
        compose.waitUntil(10000) {
            compose.onAllNodesWithText("Daily mix").fetchSemanticsNodes().isNotEmpty()
        }
        capture(".mix.png")
        compose.onNodeWithContentDescription("Customize daily mix").performClick()
        compose.onNodeWithText("Using your whole library").assertExists()
        compose.onNodeWithText("Build a custom mix").performClick()
        // Genre chips are built off the main thread; under load they can lag the sheet.
        compose.waitUntil(10000) {
            compose.onAllNodesWithText("Folk").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Folk").performClick()
        compose.waitUntil(10000) {
            compose.onAllNodesWithText("1 track  ·  1:00").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Save playlist").assertIsEnabled()
        compose.onNodeWithText("Unplayed").performClick()
        compose.onNodeWithText("Clear").performClick()
        compose.waitUntil(10000) {
            compose.onAllNodesWithText("3 tracks  ·  3:00").fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun sample() =
        Track(
            "a",
            "u",
            "/a",
            "/",
            "title",
            "artist",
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

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun playerStylesLyricsAndRecap() {
        val track =
            sample()
                .copy(
                    title = "Morning Light",
                    artist = "Northern Skies",
                    album = "After Hours",
                    uri = "file:///music/example.flac",
                )
        compose.waitForIdle()
        runBlocking {
            playback.db.synchronize(
                listOf(track),
                mapOf(track.id to "[00:00.00]First <00:01.00>verse\n[00:04.25]Another line"),
                emptyList(),
            )
            playback.db.played(track.id, System.currentTimeMillis())
            playback.db.listened(track.id, java.time.YearMonth.now().toString(), 84000)
        }
        compose.runOnIdle {
            playback.player.setMediaItem(track.item())
            shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(350))
            assertEquals(track.id, playback.bridge.state.value.id)
        }
        compose.mainClock.advanceTimeBy(600)
        compose.waitUntil(5000) {
            compose.onAllNodesWithTag("mini").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithContentDescription("Echo Wrapped").performClick()
        compose.waitUntil(5000) {
            compose.onAllNodesWithText("Top tracks").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Top artists").assertExists()
        compose.onNodeWithContentDescription("Back").performClick()
        for ((style, theme) in
            listOf(
                "Liquid Glass" to "Light",
                "SoundCloud" to "Dark",
                "Classic" to "AMOLED",
                "Expressive" to "Artwork",
            )) {
            runBlocking {
                playback.repository.set(Keys.style, style)
                playback.repository.set(Keys.theme, theme)
            }
            compose.onNodeWithTag("mini").performClick()
            compose.onNodeWithContentDescription("Minimize").assertExists()
            if (style == "Expressive") {
                compose.onNodeWithContentDescription("Previous").assertIsDisplayed()
                compose.onNodeWithContentDescription("Next").assertIsDisplayed()
                compose.onNodeWithContentDescription("Lyrics").assertIsDisplayed().performClick()
                compose.onNodeWithContentDescription("Share lyric card").performClick()
                compose.onNodeWithText("Create card · 1").performClick()
                compose.onNodeWithText("Share PNG").assertExists()
                compose.onNodeWithText("Blurred art").assertExists()
                compose.onAllNodesWithContentDescription("Back").onLast().performClick()
                compose.onAllNodesWithContentDescription("Back").onLast().performClick()
                compose.onAllNodesWithContentDescription("Back").onLast().performClick()
                compose.onNodeWithContentDescription("Audio FX").assertIsDisplayed().performClick()
                compose.onNodeWithText("16k").performScrollTo().assertIsDisplayed()
                compose.onNodeWithText("Effects").performClick()
                compose.onNodeWithText("Slowed + Reverb").assertExists()
                compose.onNodeWithText("Speed & pitch").performClick()
                compose.onNodeWithText("Pitch · semitones").assertExists()
            } else compose.onNodeWithContentDescription("Minimize").performClick()
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun miniPlayerDragsOpenAndClosed() {
        val track = sample().copy(title = "Morning Light", uri = "file:///music/example.flac")
        compose.waitForIdle()
        runBlocking {
            playback.db.synchronize(listOf(track), emptyMap(), emptyList())
        }
        compose.runOnIdle { playback.player.setMediaItem(track.item()) }
        // The service publishes the paused track on a 300 ms timer. Advance Robolectric's
        // main looper while waiting for both the playback tick and the Room catalog update.
        compose.waitUntil(10000) {
            shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50))
            playback.bridge.state.value.id == track.id &&
                compose.onAllNodesWithTag("mini").fetchSemanticsNodes().isNotEmpty()
        }
        compose.mainClock.advanceTimeBy(600)
        // A sideways swipe skips tracks and never opens the player.
        compose.onNodeWithTag("mini").performTouchInput { swipeLeft() }
        compose.onNodeWithContentDescription("Minimize").assertDoesNotExist()
        // Mid-drag the player follows the finger, so both players are on screen.
        compose.onNodeWithTag("mini").performTouchInput {
            down(center)
            moveBy(androidx.compose.ui.geometry.Offset(0f, -30f))
            moveBy(androidx.compose.ui.geometry.Offset(0f, -200f))
        }
        compose.onNodeWithTag("mini").assertExists()
        // The sheet's top edge is still near the finger, well below the top of the screen.
        val dragged = compose.onNodeWithContentDescription("Minimize").getBoundsInRoot().top
        assertTrue("Player top at $dragged", dragged.value > 300f)
        compose.onNodeWithTag("mini").performTouchInput { up() }
        compose.waitForIdle()
        val open = compose.onNodeWithContentDescription("Minimize").getBoundsInRoot().top
        assertTrue("Player top at $open", open.value < 100f)
        compose.onNodeWithTag("mini").assertDoesNotExist()
        // Dragging the header down closes it again.
        compose.onNodeWithContentDescription("Minimize").performTouchInput {
            down(center)
            moveBy(androidx.compose.ui.geometry.Offset(0f, 30f))
            moveBy(androidx.compose.ui.geometry.Offset(0f, 400f))
            up()
        }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Minimize").assertDoesNotExist()
        compose.onNodeWithTag("mini").assertExists()
        // Dragging past the top while still holding keeps the gesture alive until release.
        compose.onNodeWithTag("mini").performTouchInput {
            down(center)
            moveBy(androidx.compose.ui.geometry.Offset(0f, -30f))
            moveBy(androidx.compose.ui.geometry.Offset(0f, -850f))
        }
        compose.onNodeWithTag("mini").assertExists()
        compose.onNodeWithTag("mini").performTouchInput { up() }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Minimize").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("mini").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Minimize").assertExists()
        compose.onNodeWithContentDescription("Minimize").performClick()
        compose.waitForIdle()
        // With reduce motion nothing tracks the finger; the release decides.
        runBlocking { playback.repository.set(Keys.reduceMotion, true) }
        compose.waitForIdle()
        compose.onNodeWithTag("mini").performTouchInput {
            down(center)
            moveBy(androidx.compose.ui.geometry.Offset(0f, -30f))
            moveBy(androidx.compose.ui.geometry.Offset(0f, -200f))
        }
        compose.onNodeWithContentDescription("Minimize").assertDoesNotExist()
        compose.onNodeWithTag("mini").performTouchInput { up() }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Minimize").assertExists()
        compose.onNodeWithTag("mini").assertDoesNotExist()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun browseServerAndEditPlaylist() {
        val songs = mutableListOf("First", "Second")
        val playlist = JSONObject().put("id", "p").put("name", "Trip").put("songCount", 2)
        fun waitFor(matcher: SemanticsMatcher) {
            try {
                compose.waitUntil(10000) {
                    compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
                }
            } catch (e: ComposeTimeoutException) {
                throw AssertionError("Missing ${matcher.description}\n" + compose.onRoot().printToString(), e)
            }
        }
        withServer({ req ->
            val json = JSONObject()
            when (val api = req.url.pathSegments.last().substringBefore(".")) {
                "getAlbumList2" -> {
                    val offset = req.url.queryParameter("offset")!!.toInt()
                    val rows = JSONArray()
                    repeat(if (offset == 0) 100 else 1) {
                        rows.put(
                            JSONObject()
                                .put("id", (it + offset).toString())
                                .put("name", "Record ${it+offset}")
                                .put("artist", "Echo")
                                .put("year", 2026)
                        )
                    }
                    json.put("albumList2", JSONObject().put("album", rows))
                }
                "getPlaylists" ->
                    json.put("playlists", JSONObject().put("playlist", JSONArray().put(playlist)))
                "getPlaylist" ->
                    json.put(
                        "playlist",
                        playlist.put(
                            "entry",
                            JSONArray(songs.map { JSONObject().put("id", it).put("title", it) }),
                        ),
                    )
                "updatePlaylist" -> {
                    val form = req.body as okhttp3.FormBody
                    assertEquals("songIndexToRemove", form.name(1))
                    songs.removeAt(form.value(1).toInt())
                    playlist.put("songCount", songs.size)
                }
                else -> error("Unexpected API method $api")
            }
            ok(json)
        }) { server ->
            runBlocking {
                playback.repository.set(Keys.serverGrid, false)
                server.restore()
            }
            // Swap only the activity's server client. Every request is intercepted in memory.
            compose.runOnIdle {
                val model = ViewModelProvider(compose.activity)[MainViewModel::class.java]
                ReflectionHelpers.setField(model, "server", server)
                assertSame(server, model.server)
            }
            compose.onNodeWithText("Library").performClick()
            compose.onNodeWithText("Navidrome").performClick()
            waitFor(hasText("Recently added"))
            compose.mainClock.advanceTimeBy(900)
            capture(".discover.png")
            compose.onNodeWithText("Albums").performClick()
            waitFor(hasText("Recently added").not() and hasText("Record 0"))
            waitFor(hasContentDescription("Show album grid"))
            compose.onAllNodesWithText("Echo · 2026").onFirst().assertIsDisplayed()
            compose.onNodeWithContentDescription("Show album grid").performClick()
            waitFor(hasContentDescription("Show album list"))
            compose
                .onNode(hasScrollToIndexAction() and hasAnyDescendant(hasText("Record 0")))
                .performScrollToIndex(99)
            waitFor(hasText("Record 99"))
            compose.waitUntil(10000) {
                compose
                    .onNode(hasScrollToIndexAction() and hasAnyDescendant(hasText("Record 99")))
                    .performScrollToIndex(100)
                compose.onAllNodesWithText("Record 100").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Playlists").performScrollTo().performClick()
            waitFor(hasText("Trip"))
            compose.onNodeWithText("Trip").performClick()
            waitFor(hasContentDescription("Options for First"))
            compose.onNodeWithContentDescription("Options for First").performClick()
            compose.onNodeWithText("Remove from playlist").performClick()
            compose.onNodeWithText("Remove").performClick()
            waitFor(hasText("Play · 1"))
            compose.onNodeWithText("First").assertDoesNotExist()
            compose.onNodeWithText("Second").assertIsDisplayed()
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun serverAndDownloadsAreOptional() {
        compose.onNodeWithText("Library").performClick()
        compose.onNodeWithText("Navidrome").performClick()
        compose.onNodeWithText("Server URL").assertExists()
        compose.onNodeWithText("Password").assertExists()
        compose.onNodeWithText("Connect").assertIsNotEnabled()
        capture(".server.png")
        compose.onNodeWithContentDescription("Downloads").performClick()
        compose.onNodeWithText("Open Navidrome").assertExists()
        capture(".offline.png")
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithContentDescription("Settings").performClick()
        runBlocking {
            playback.repository.set(Keys.theme, "Dark")
            playback.repository.set(Keys.dynamic, true)
        }
        compose.onNodeWithText("Appearance").performClick()
        val dynamic = hasText("Dynamic artwork colors")
        compose.waitUntil(10000) {
            compose.onAllNodes(dynamic and isOn()).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNode(dynamic).performClick()
        compose.waitUntil(10000) {
            compose.onAllNodes(dynamic and isOff()).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Light").performClick()
        compose.waitUntil(10000) {
            compose.onAllNodes(hasText("Light") and isSelected()).fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals("Light", runBlocking { playback.repository.options.first().baseMode() })
        assertFalse(runBlocking { playback.repository.options.first().dynamicArtwork() })
        capture(".appearance.png")
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun playerDockAndQueueTools() {
        val song =
            sample()
                .copy(
                    title = "Morning Light",
                    artist = "Northern Skies",
                    album = "After Hours",
                    uri = "file:///music/test.flac",
                )
        val b = song.copy(id = "b", title = "B")
        val c = song.copy(id = "c", title = "C")
        runBlocking {
            playback.repository.set(Keys.theme, "Dark")
            playback.repository.set(Keys.dynamic, true)
            playback.repository.set(Keys.reduceMotion, true)
            playback.db.synchronize(
                listOf(song, b, c),
                mapOf(song.id to "[00:05]Early light\n[00:05]Luz temprana\n[00:12]Over the water"),
                emptyList(),
            )
        }
        compose.runOnIdle {
            playback.player.setMediaItem(song.item())
            playback.insert(listOf(b))
            playback.insert(listOf(c))
            assertEquals(
                listOf("a", "b", "c"),
                List(3) { playback.player.getMediaItemAt(it).mediaId },
            )
            playback.player.seekTo(1245L)
            playback.player.shuffleModeEnabled = true
            shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(380))
        }
        compose.waitUntil(10000) {
            compose.onAllNodesWithTag("mini").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("mini").performClick()
        compose.onNodeWithContentDescription("Audio info").assertIsDisplayed()
        compose.onAllNodesWithText("Morning Light").onLast().assertIsDisplayed()
        capture(".player.png")
        compose.onNodeWithContentDescription("Lyrics").performClick()
        compose.onNodeWithContentDescription("Play or pause").assertIsDisplayed()
        compose.onNodeWithText("Early light", substring = true).performClick()
        compose.waitUntil(10000) {
            shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(350))
            playback.bridge.state.value.position == 5000L
        }
        compose.onNodeWithText("Luz temprana", substring = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("Seek lyrics").assertIsDisplayed()
        capture(".lyrics.png")
        compose.runOnIdle {
            playback.player.seekTo(1245L)
            shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(350))
        }
        compose.onAllNodesWithContentDescription("Back").onLast().performClick()
        compose.onNodeWithContentDescription("Audio info").performClick()
        compose.onNodeWithText("Audio signal specs").assertExists()
        compose.onNodeWithText("Channels").assertExists()
        compose.runOnIdle { playback.switchQueue("Gym") }
        compose.waitUntil(10000) {
            shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(350))
            playback.bridge.state.value.queueName == "Gym" &&
                playback.bridge.state.value.ids.isEmpty()
        }
        compose.runOnIdle { playback.switchQueue("Main") }
        compose.waitUntil(10000) {
            shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(350))
            playback.bridge.state.value.queueName == "Main" &&
                playback.bridge.state.value.ids.size == 3
        }
        assertEquals(1245L, playback.bridge.state.value.position)
        assertTrue(playback.bridge.state.value.shuffle)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun reorderPlaylistAndQueue() {
        val names = listOf("Amber", "Birch", "Cedar", "Dune", "Ember", "Fjord", "Grove", "Harbor")
        val songs = names.mapIndexed { i, name ->
            sample().copy(id = name, title = name, albumId = "al$i", uri = "file:///music/$name")
        }
        // Long enough for the header to scroll away.
        val many = songs + List(12) { i -> songs[0].copy(id = "x$i", title = "Extra $i") }
        runBlocking {
            playback.db.synchronize(many, emptyMap(), emptyList())
            playback.db.playlist("Road trip", many.map { it.id })
        }
        fun waitFor(text: String) =
            compose.waitUntil(10000) {
                compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
            }
        compose.onNodeWithText("Library").performClick()
        waitFor("Road trip")
        compose.onNodeWithText("Road trip").performClick()
        capture(".detail.png")
        compose.onNodeWithContentDescription("Reorder songs").performClick()
        fun handle(row: Int) =
            compose.onAllNodesWithContentDescription("Drag to reorder", useUnmergedTree = true)[row]
        handle(0).performTouchInput {
            down(center)
            repeat(17) { moveBy(androidx.compose.ui.geometry.Offset(0f, 10f)) }
        }
        capture(".arrange.png")
        handle(0).performTouchInput { up() }
        compose.waitUntil(10000) {
            runBlocking { playback.db.allEntries() }.take(3).map { it.trackId } ==
                listOf("Birch", "Cedar", "Amber")
        }
        compose.onNodeWithContentDescription("Stop reordering").performClick()
        compose
            .onNode(hasScrollToIndexAction() and hasAnyDescendant(hasText("Birch")))
            .performScrollToIndex(9)
        compose.onNodeWithContentDescription("Play all").assertIsDisplayed()
        capture(".collapsed.png")
        compose.onNodeWithContentDescription("Back").performClick()
        waitFor("Never Played")

        // The software canvas behind capture() cannot draw shared elements.
        runBlocking { playback.repository.set(Keys.reduceMotion, true) }
        compose.runOnIdle {
            playback.player.setMediaItems(songs.map { it.item() })
            shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(380))
        }
        compose.waitUntil(10000) {
            compose.onAllNodesWithTag("mini").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("mini").performClick()
        capture(".now.png")
        compose.onNodeWithText("Up next").performClick()
        compose.onNodeWithText("Endless queue").assertIsDisplayed()
        compose.onAllNodesWithText("Birch").onLast().performTouchInput { swipeLeft() }
        // The sheet takes the next change once the player has reported this one.
        compose.waitUntil(10000) {
            shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50))
            playback.bridge.state.value.ids.size == 7
        }
        compose.waitForIdle()
        assertEquals("Cedar", playback.player.getMediaItemAt(1).mediaId)
        handle(1).performTouchInput {
            down(center)
            repeat(14) { moveBy(androidx.compose.ui.geometry.Offset(0f, 10f)) }
        }
        capture(".queue.png", sheet = true)
        handle(1).performTouchInput { up() }
        compose.waitUntil(10000) { playback.player.getMediaItemAt(3).mediaId == "Cedar" }
        assertEquals("Dune", playback.player.getMediaItemAt(1).mediaId)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun artistPagesSmartPlaylistsAndLyricsCard() {
        val titles =
            listOf("Glass Harbour", "Paper Suns", "Northbound", "Low Tide", "Small Hours", "Ember")
        val songs =
            List(48) { i ->
                val album = i / 6
                sample()
                    .copy(
                        id = "s$i",
                        title = titles[i % 6] + if (album > 0) " ${album + 1}" else "",
                        artist = if (album < 3) "Northern Skies" else "June Lake $album",
                        albumArtist = if (album < 3) "Northern Skies" else "June Lake $album",
                        album = listOf("After Hours", "Tidewater", "First Light")[album % 3],
                        albumId = "album$album",
                        year = 1994 + album * 4,
                        genre = if (album % 2 == 0) "Indie" else "Electronic",
                        plays = if (i < 9) 40 - i * 3 else 0,
                        uri = "file:///music/$i.flac",
                    )
            }
        val lyrics =
            listOf(
                    "Hold the light a little longer",
                    "While the water learns our names",
                    "Every window holds a morning",
                    "Every morning holds a train",
                )
                .mapIndexed { i, line -> "[00:0${i * 2}.00]$line" }
                .joinToString("\n")
        runBlocking { playback.db.synchronize(songs, mapOf("s0" to lyrics), emptyList()) }
        fun waitFor(text: String) =
            compose.waitUntil(10000) {
                shadowOf(android.os.Looper.getMainLooper())
                    .idleFor(java.time.Duration.ofMillis(50))
                compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
            }
        fun chip(from: String, to: String) {
            compose
                .onAllNodes(
                    hasScrollToIndexAction() and hasAnyDescendant(hasText(from) or hasText(to))
                )
                .onFirst()
                .performScrollToNode(hasText(to))
            compose.onNodeWithText(to).performClick()
        }
        waitFor("Recently Added")
        capture(".home.png")
        compose.onNodeWithText("Library").performClick()
        chip("Playlists", "Artists")
        waitFor("Northern Skies")
        compose.onNodeWithText("Northern Skies").performClick()
        waitFor("Popular")
        capture(".artist.png")
        compose
            .onNode(hasScrollToIndexAction() and hasAnyDescendant(hasText("Popular")))
            .performScrollToNode(hasText("Tidewater"))
        compose.onNodeWithText("Tidewater").performClick()
        waitFor("Albums")
        compose.mainClock.advanceTimeBy(900)
        capture(".album.png")
        compose
            .onNode(hasScrollToIndexAction() and hasAnyDescendant(hasText("Tidewater")))
            .performScrollToNode(hasText("More by Northern Skies"))
        // Back returns to the artist the album was opened from. It stays in reach while scrolled.
        compose.onAllNodesWithContentDescription("Back").onLast().assertIsDisplayed().performClick()
        waitFor("Popular")
        compose.onNodeWithContentDescription("Back").performClick()

        chip("Artists", "Playlists")
        compose.onNodeWithContentDescription("New smart playlist").performClick()
        compose.onNodeWithText("Name, such as Forgotten favorites").performTextInput("Nineties")
        chip("2020s", "1990s")
        compose.waitUntil(10000) {
            compose.onAllNodesWithText("12 tracks").fetchSemanticsNodes().isNotEmpty()
        }
        capture(".smart.png", sheet = true)
        compose.onNodeWithText("Save").performClick()
        waitFor("Nineties")
        compose.onNodeWithText("Nineties").performClick()
        compose.onAllNodesWithText("12 tracks", substring = true).onFirst().assertExists()
        compose.onNodeWithContentDescription("Back").performClick()

        waitFor("Never Played")
        compose.waitForIdle()
        chip("Playlists", "Songs")
        waitFor("Glass Harbour")
        compose
            .onNode(hasScrollToIndexAction() and hasAnyDescendant(hasText("Glass Harbour")))
            .performTouchInput { swipeUp() }
        capture(".songs.png")

        runBlocking { playback.repository.set(Keys.reduceMotion, true) }
        compose.runOnIdle {
            playback.player.setMediaItems(songs.take(3).map { it.item() })
            playback.player.seekTo(2500)
        }
        compose.waitUntil(10000) {
            shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50))
            compose.onAllNodesWithTag("mini").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("mini").performClick()
        compose.onNodeWithContentDescription("Open full lyrics").performScrollTo()
        capture(".card.png")
        compose.onNodeWithContentDescription("Open full lyrics").performClick()
        compose.onNodeWithContentDescription("Seek lyrics").assertIsDisplayed()
    }

    @Test
    fun scanPreservesState() {
        val db =
            Room.inMemoryDatabaseBuilder(compose.activity, EchoDb::class.java)
                .allowMainThreadQueries()
                .build()
        try {
            runBlocking {
                val dao = db.library()
                val track = sample()
                dao.synchronize(listOf(track), mapOf("a" to "Line"), emptyList())
                dao.heart("a")
                dao.played("a", 1234)
                dao.shift("a", 500)
                dao.playlist("List", listOf("a", "a"))
                dao.synchronize(emptyList(), emptyMap(), listOf("a"))
                assertTrue(dao.tracks().first().isEmpty())
                dao.synchronize(
                    listOf(track.copy(title = "New title")),
                    mapOf("a" to "New line"),
                    emptyList(),
                )
                val row = dao.tracks().first().single()
                assertEquals(1, row.plays)
                assertTrue(row.favorite)
                assertEquals(500L, dao.lyrics().first().single().offset)
                assertEquals(2, dao.entries().first().size)
            }
        } finally {
            db.close()
        }
    }
}
