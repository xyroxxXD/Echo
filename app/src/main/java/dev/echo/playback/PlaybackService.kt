package dev.echo.playback

import android.app.PendingIntent
import android.content.Intent
import android.os.SystemClock
import android.view.KeyEvent
import androidx.datastore.preferences.core.*
import androidx.glance.appwidget.updateAll
import androidx.media3.common.*
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.*
import dagger.hilt.android.AndroidEntryPoint
import dev.echo.data.local.*
import dev.echo.data.repository.*
import dev.echo.domain.usecase.continuation
import dev.echo.widget.EchoWidget
import javax.inject.Inject
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import org.json.JSONArray

/** Playing this long without an error clears the retry and skip limits. */
private const val STEADY_MS = 5_000L
private const val RETRY_DELAY_MS = 2_000L

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@AndroidEntryPoint
class PlaybackService : MediaLibraryService(), Player.Listener {
    @Inject lateinit var server: dev.echo.data.remote.Navidrome
    @Inject lateinit var db: LibraryDao
    @Inject lateinit var repository: LibraryRepository
    @Inject lateinit var bridge: Playback
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val writes =
        kotlinx.coroutines.channels.Channel<suspend () -> Unit>(
            kotlinx.coroutines.channels.Channel.UNLIMITED
        )
    private val writer =
        CoroutineScope(Dispatchers.IO).launch {
            for (write in writes) runCatching { write() }
                .onFailure { android.util.Log.e("Echo", "Playback save failed", it) }
        }
    internal lateinit var player: ExoPlayer
    private lateinit var session: MediaLibrarySession
    private var catalog = Catalog()
    private var prefs: Preferences = emptyPreferences()
    private var rack = Effects()
    private val crossfade = Crossfade { buildPlayer(false) }
    private val snapshots = mutableMapOf<String, List<String>>()
    private var queueName = "Main"
    private val saved = linkedMapOf<String, SavedQueue>()
    private var names = listOf("Main")
    private var speedOverride: Int? = null
    private var previousSpeedKey: Preferences.Key<Int>? = null

    private fun speedKey() =
        current?.takeIf { it.podcast }?.let { Keys.speed(it.folder) } ?: Keys.musicSpeed

    fun setQueueSpeed(steps: Int) {
        speedOverride = steps.coerceIn(10, 60)
        configure()
        store()
    }

    private var loading = false
    private var insertAt = -1
    private var repeatLeft = 0
    private var stopAfter = 0
    private var floatOutput = false
    private var route = Route()
    private val manager by lazy { getSystemService(android.media.AudioManager::class.java) }
    private var lastVolume = -1
    private var volumeAt = 0L
    private var initialized = false
    private val devices =
        object : android.media.AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out android.media.AudioDeviceInfo>) {
                val output = added.mapNotNull { it.route() }.lastOrNull { it.headset }
                if (output != null) {
                    if (!player.isPlaying) selectOutput(output)
                    if (
                        initialized &&
                            prefs[Keys.connectPlay] == true &&
                            player.mediaItemCount > 0 &&
                            !player.playWhenReady
                    )
                        player.play()
                }
                initialized = true
            }

            override fun onAudioDevicesRemoved(removed: Array<out android.media.AudioDeviceInfo>) {
                if (removed.any { it.route()?.id == route.id && route.headset }) {
                    player.pause()
                    selectOutput(Route())
                }
            }
        }

    private fun selectOutput(next: Route) {
        if (route == next) return
        route = next
        if (prefs[Keys.perDevice] == true)
            scope.launch { repository.edit { it.changeOutput(next.id) } }
    }

    private val routing =
        android.media.AudioRouting.OnRoutingChangedListener { source ->
            if (bridge.service === this) source.routedDevice?.route()?.let(::selectOutput)
        }
    private var speechFocus = false
    private var duckJob: Job? = null
    private var deferredPlay = false
    private var heldFocus = false
    private val request by lazy {
        android.media.AudioFocusRequest.Builder(android.media.AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener { change ->
                if (!speechFocus || !heldFocus) return@setOnAudioFocusChangeListener
                duckJob?.cancel()
                when (change) {
                    android.media.AudioManager.AUDIOFOCUS_GAIN -> {
                        if (deferredPlay) {
                            deferredPlay = false
                            player.play()
                        }
                    }
                    android.media.AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK ->
                        duckJob =
                            scope.launch {
                                delay(1800)
                                deferredPlay = player.playWhenReady
                                player.pause()
                            }
                    android.media.AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                        deferredPlay = player.playWhenReady
                        player.pause()
                    }
                    else -> {
                        deferredPlay = false
                        player.pause()
                        releaseSpeech()
                    }
                }
            }
            .build()
    }

    private fun releaseSpeech() {
        duckJob?.cancel()
        deferredPlay = false
        if (heldFocus) {
            heldFocus = false
            manager?.abandonAudioFocusRequest(request)
        }
    }

    private fun focusForSpeech(want: Boolean) {
        if (want != speechFocus) {
            releaseSpeech()
            speechFocus = want
            player.setAudioAttributes(attributes, !want)
        }
        if (want && player.playWhenReady && !heldFocus) {
            heldFocus =
                manager?.requestAudioFocus(request) ==
                    android.media.AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            if (!heldFocus) player.pause()
        }
    }

    fun insert(items: List<Track>) {
        val start = if (player.mediaItemCount > 0) player.currentMediaItemIndex + 1 else 0
        val at = insertAt.coerceIn(start, player.mediaItemCount)
        player.addMediaItems(at, items.map { it.item() })
        insertAt = at + items.size
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
    }

    fun clearRepeats() {
        repeatLeft = 0
    }

    fun repeatTimes(times: Int) {
        repeatLeft = if (times > 1) times else 0
        player.repeatMode =
            when (times) {
                0 -> Player.REPEAT_MODE_OFF
                1 -> Player.REPEAT_MODE_ALL
                else -> Player.REPEAT_MODE_ONE
            }
        wakeTicker.trySend(Unit)
    }

    fun until(epoch: Long) {
        sleep(0)
        deadline =
            SystemClock.elapsedRealtime() + (epoch - System.currentTimeMillis()).coerceAtLeast(1)
        wakeTicker.trySend(Unit)
    }

    private suspend fun restoreQueue(row: SavedQueue, resume: Boolean) {
        val catalogAtStart = catalog
        val snapshot = snapshots[row.name]
        val (items, index, pos) =
            withContext(Dispatchers.Default) {
                val ids =
                    snapshot
                        ?: JSONArray(row.ids).let { array ->
                            List(array.length()) { array.getString(it) }
                        }
                val list = ids.mapNotNull(catalogAtStart.index::get)
                val i =
                    ids.take(row.cursor.coerceAtLeast(0))
                        .count(catalogAtStart.index::containsKey)
                        .coerceAtMost(list.lastIndex)
                        .coerceAtLeast(0)
                Triple(
                    list,
                    i,
                    if (list.getOrNull(i)?.id == ids.getOrNull(row.cursor)) row.position else 0L,
                )
            }
        if (queueName != row.name) return
        loading = true
        try {
            speedOverride = row.speed.takeIf { it in 10..60 }
            player.shuffleModeEnabled = row.shuffle
            player.repeatMode = Player.REPEAT_MODE_OFF
            repeatLeft = 0
            if (items.isEmpty()) player.clearMediaItems()
            else {
                player.setMediaItems(items.map(Track::item), index, pos)
                configure()
                player.prepare()
                if (resume) player.play()
            }
        } finally {
            loading = false
        }
        store()
    }

    private var switching = false

    fun switchQueue(name: String) {
        val target = name.trim().take(48)
        if (switching || target.isBlank() || target == queueName) return
        switching = true
        val resume = player.isPlaying
        player.pause()
        store()
        val previous = queueName
        queueName = target
        scope.launch {
            try {
                restoreQueue(
                    saved[target] ?: SavedQueue(target, "[]", 0, 0, 20, false, true),
                    resume,
                )
            } catch (e: Exception) {
                queueName = previous
                message = "Cannot open queue"
            } finally {
                switching = false
            }
        }
    }

    fun dropQueue(name: String) {
        if (name == queueName || name == "Main") return
        saved.remove(name)
        snapshots.remove(name)
        names = names - name
        writes.trySend { db.dropQueue(name) }
    }

    private var deadline = 0L
    private var section: SectionLoop? = null
    private var fadeStart: Long? = null
    private val wakeTicker = Channel<Unit>(Channel.CONFLATED)
    private val shake = Shake()
    private var shaking = false
    private val sensors by lazy { getSystemService(android.hardware.SensorManager::class.java) }
    private val shakeListener =
        object : android.hardware.SensorEventListener {
            override fun onSensorChanged(e: android.hardware.SensorEvent) {
                // Count shakes only while audio plays, so a jolt in a pocket never resumes it.
                if (
                    shake.sample(
                        e.values[0],
                        e.values[1],
                        e.values[2],
                        SystemClock.elapsedRealtime(),
                    ) && player.isPlaying
                )
                    extendSleep()
            }

            override fun onAccuracyChanged(sensor: android.hardware.Sensor?, accuracy: Int) = Unit
        }

    // Listen to the accelerometer only while a sleep timer runs and the option is on.
    private fun watchShake() {
        val want = deadline != 0L && prefs[Keys.shake] != false
        if (want == shaking) return
        shaking = want
        val manager = sensors ?: return
        if (want)
            manager.getDefaultSensor(android.hardware.Sensor.TYPE_ACCELEROMETER)?.let {
                manager.registerListener(
                    shakeListener,
                    it,
                    android.hardware.SensorManager.SENSOR_DELAY_UI,
                )
            }
        else manager.unregisterListener(shakeListener)
    }

    /** Shake while the timer runs: ten more minutes, confirmed with a short buzz. */
    private fun extendSleep() {
        val now = SystemClock.elapsedRealtime()
        deadline =
            when {
                deadline > 0 -> maxOf(deadline, now) + 10 * 60_000L
                deadline < 0 ->
                    now +
                        ((player.duration - player.currentPosition).coerceAtLeast(0) /
                                player.playbackParameters.speed)
                            .toLong() +
                        10 * 60_000L
                else -> return
            }
        stopAfter = 0
        player.pauseAtEndOfMediaItems = false
        runCatching {
            @Suppress("DEPRECATION")
            val vibrator = getSystemService(android.os.Vibrator::class.java)
            vibrator?.vibrate(
                android.os.VibrationEffect.createWaveform(longArrayOf(0, 60, 80, 60), -1)
            )
        }
        wakeTicker.trySend(Unit)
    }

    fun loop(action: LoopAction) {
        if (player.currentMediaItem == null) return
        val pos = player.currentPosition.coerceAtLeast(0)
        section =
            when (action) {
                LoopAction.START -> SectionLoop(pos)
                LoopAction.END -> section?.closeAt(pos)
                LoopAction.CLEAR -> null
            }
        crossfade.cancel()
        val active = section
        if (action == LoopAction.END && active?.end != null) player.seekTo(active.start)
        bridge.mutable.value = bridge.mutable.value.copy(loop = section)
        wakeTicker.trySend(Unit)
    }

    fun loopBetween(start: Long, end: Long?) {
        if (player.currentMediaItem == null) return
        val a = start.coerceAtLeast(0)
        section = end?.let { SectionLoop(minOf(a, it)).closeAt(maxOf(a, it)) } ?: SectionLoop(a)
        crossfade.cancel()
        val active = section
        val pos = player.currentPosition
        if (active?.end != null && (pos < active.start || pos >= active.end))
            player.seekTo(active.start)
        bridge.mutable.value = bridge.mutable.value.copy(loop = section)
        wakeTicker.trySend(Unit)
    }

    private fun resumeAt(position: Long) =
        (position - (prefs[Keys.resumeBack] ?: 0).coerceIn(0, 30) * 1000L).coerceAtLeast(0)

    private var lastSave = 0L
    private val meter = PlayMeter()
    private var heardAt = 0L
    private var announced: String? = null
    private var steady = 0L
    private var retries = 0
    private var skips = 0
    private var recovering = false
    private var recoverJob: Job? = null
    private var extended: String? = null
    private var queue = listOf<String>()
    private var encodedQueue: Pair<List<String>, String>? = null
    private var message: String? = null
    private var clicks = 0
    private var keyJob: Job? = null
    private var restored = false
    private val current
        get() = catalog.index[player.currentMediaItem?.mediaId]

    private val attributes =
        AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

    private var silenceLevel = SilenceLevel.Normal

    // The silence threshold is fixed when the audio sink is built, so each player gets the level
    // in force at that moment and a change rebuilds the player (see rebuildPlayer).
    private fun buildPlayer(focus: Boolean): ExoPlayer {
        val level = silenceLevel
        val renderers =
            object : DefaultRenderersFactory(this) {
                override fun buildAudioSink(
                    context: android.content.Context,
                    enableFloatOutput: Boolean,
                    enableAudioTrackPlaybackParams: Boolean,
                ) =
                    androidx.media3.exoplayer.audio.DefaultAudioSink.Builder(context)
                        .setEnableFloatOutput(floatOutput)
                        .setAudioTrackProvider { config, attrs, id ->
                            androidx.media3.exoplayer.audio.DefaultAudioSink.AudioTrackProvider
                                .DEFAULT
                                .getAudioTrack(config, attrs, id)
                                .also {
                                    it.addOnRoutingChangedListener(
                                        routing,
                                        android.os.Handler(mainLooper),
                                    )
                                }
                        }
                        .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                        .setAudioProcessorChain(
                            androidx.media3.exoplayer.audio.DefaultAudioSink
                                .DefaultAudioProcessorChain(
                                    arrayOf(SignalProcessor(bridge.signal)),
                                    level.processor(),
                                    androidx.media3.common.audio.SonicAudioProcessor(),
                                )
                        )
                        .build()
            }
        return ExoPlayer.Builder(
                this,
                renderers
                    .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
                    .setEnableDecoderFallback(true),
            )
            .setMediaSourceFactory(
                androidx.media3.exoplayer.source.DefaultMediaSourceFactory(
                    androidx.media3.datasource.DefaultDataSource.Factory(
                        this,
                        androidx.media3.datasource.DataSource.Factory { ServerSource(server) },
                    )
                )
            )
            .setAudioAttributes(attributes, focus)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
    }

    /** Swap in a fresh player with the same queue, position and state (used for the sink). */
    private fun rebuildPlayer() {
        crossfade.cancel()
        val old = player
        val next = buildPlayer(false)
        val items = List(old.mediaItemCount) { old.getMediaItemAt(it) }
        if (items.isNotEmpty()) {
            next.setMediaItems(
                items,
                old.currentMediaItemIndex,
                old.currentPosition.coerceAtLeast(0),
            )
            next.prepare()
        }
        // Keep the same shuffled order, so "up next" does not change under the listener.
        next.keepShuffleOrder(old)
        next.repeatMode = old.repeatMode
        next.shuffleModeEnabled = old.shuffleModeEnabled
        next.pauseAtEndOfMediaItems = old.pauseAtEndOfMediaItems
        next.playbackParameters = old.playbackParameters
        next.skipSilenceEnabled = old.skipSilenceEnabled
        next.volume = old.volume
        val resume = old.playWhenReady
        old.removeListener(this)
        rack.release()
        player = next
        session.setPlayer(next)
        old.release()
        next.setAudioAttributes(attributes, !speechFocus)
        // Listen only now, so loading the same queue does not count as a new play.
        next.addListener(this)
        next.playWhenReady = resume
        configure()
        wakeTicker.trySend(Unit)
    }

    override fun onCreate() {
        super.onCreate()
        player = buildPlayer(true)
        player.addListener(this)
        val builder =
            MediaLibrarySession.Builder(
                this,
                player,
                object : AutoBrowser(scope, repository, db, ::shareHeart) {
                    override fun onMediaButtonEvent(
                        session: MediaSession,
                        controllerInfo: MediaSession.ControllerInfo,
                        intent: Intent,
                    ): Boolean {
                        @Suppress("DEPRECATION")
                        val event =
                            intent.getParcelableExtra<KeyEvent>(Intent.EXTRA_KEY_EVENT)
                                ?: return false
                        if (
                            event.keyCode !in
                                listOf(
                                    KeyEvent.KEYCODE_HEADSETHOOK,
                                    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                                )
                        )
                            return false
                        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                            clicks++
                            keyJob?.cancel()
                            keyJob =
                                scope.launch {
                                    delay(310)
                                    when (clicks) {
                                        1 -> toggle()
                                        2 -> player.seekToNextMediaItem()
                                        else -> player.seekToPreviousMediaItem()
                                    }
                                    clicks = 0
                                }
                        }
                        return true
                    }
                },
            )
        // Target the activity itself: the launcher alias can change while playback runs.
        builder.setSessionActivity(
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, dev.echo.MainActivity::class.java)
                    .setAction(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_LAUNCHER)
                    .addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
                    ),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        )
        session = builder.build()
        // The heart in the media notification and on the lock screen follows the current song.
        scope.launch {
            combine(
                    repository.catalog,
                    bridge.state.map { it.id }.distinctUntilChanged(),
                ) { data, id ->
                    data.index[id]?.favorite
                }
                .distinctUntilChanged()
                .collect { session.setCustomLayout(listOfNotNull(it?.let(::favoriteButton))) }
        }
        bridge.service = this
        manager?.registerAudioDeviceCallback(devices, android.os.Handler(mainLooper))
        repository.observe()
        scope.launch {
            bridge.state
                .map { it.id to it.playing }
                .distinctUntilChanged()
                .collect {
                    runCatching { EchoWidget().updateAll(this@PlaybackService) }
                    runCatching {
                        dev.echo.widget.TurntableWidget().updateAll(this@PlaybackService)
                    }
                    runCatching {
                        dev.echo.widget.AlbumCardWidget().updateAll(this@PlaybackService)
                    }
                }
        }
        scope.launch {
            repository.options.collect {
                if (
                    prefs[Keys.fade] != it[Keys.fade] ||
                        prefs[Keys.musicSpeed] != it[Keys.musicSpeed] ||
                        prefs[Keys.gapless] != it[Keys.gapless]
                )
                    crossfade.cancel()
                val before = prefs
                val speedKey =
                    current?.takeIf { it.podcast }?.let { Keys.speed(it.folder) } ?: Keys.musicSpeed
                if (before[speedKey] != it[speedKey] && restored && before.asMap().isNotEmpty())
                    speedOverride = null
                prefs = it
                val plan = withContext(Dispatchers.Default) { Plan.from(it) }
                if (plan != bridge.signal.plan) bridge.signal.plan = plan
                val useFloat = it[Keys.hiRes] == true && plan == Plan()
                val rebuild = useFloat != floatOutput
                floatOutput = useFloat
                if (it[Keys.perDevice] == true && it[Keys.outputProfile] != route.id)
                    repository.edit { p -> p.changeOutput(route.id) }
                val level = SilenceLevel.of(it)
                if (rebuild || level != silenceLevel) {
                    silenceLevel = level
                    rebuildPlayer()
                }
                configure()
            }
        }
        scope.launch {
            repository.catalog.collect {
                catalog = it
                if (!restored && it.index.isNotEmpty()) {
                    restored = true
                    val existing = db.queues()
                    if (existing.isNotEmpty()) {
                        existing.forEach { row -> saved[row.name] = row }
                        names = (listOf("Main") + saved.keys).distinct()
                    }
                    val row =
                        existing.firstOrNull { r -> r.active }
                            ?: db.transport()?.let { v ->
                                SavedQueue("Main", v.queue, v.index, v.position, 0, false, true)
                            }
                    if (row != null && player.mediaItemCount == 0) {
                        queueName = row.name
                        restoreQueue(row, false)
                    }
                }
            }
        }
        // Run after Media3 finishes dispatching callbacks, including on an early wake.
        scope.launch(Dispatchers.Main) {
            while (isActive) {
                tick()
                val remaining =
                    ((player.duration - player.currentPosition) / player.playbackParameters.speed)
                        .toLong()
                val interval =
                    when {
                        !player.isPlaying -> 300L
                        section?.end != null || fadeStart != null -> 30L
                        remaining in 1..15000 || deadline > 0 -> 40L
                        else -> 180L
                    }
                withTimeoutOrNull(interval) { wakeTicker.receive() }
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? =
        session.takeIf {
            controllerInfo.isTrusted ||
                controllerInfo.uid == applicationInfo.uid ||
                it.isAutoCompanionController(controllerInfo) ||
                it.isAutomotiveController(controllerInfo)
        }

    fun start(list: List<Track>, index: Int, shuffle: Boolean) {
        if (switching) return
        if (list.getOrNull(index)?.podcast == true) speedOverride = null
        if (repeatLeft > 0) repeatTimes(0)
        val i = index.coerceIn(list.indices)
        val track = list[i]
        val pos =
            if (track.podcast)
                resumeAt(catalog.progress[track.id]?.takeUnless { it.done }?.position ?: 0)
            else 0
        message = null
        player.shuffleModeEnabled = shuffle
        if (track.podcast) player.repeatMode = Player.REPEAT_MODE_OFF
        player.setMediaItems(list.map(Track::item), i, pos)
        player.prepare()
        player.play()
    }

    fun toggle() {
        if (player.playWhenReady && player.playbackState != Player.STATE_ENDED) player.pause()
        else {
            if (player.playbackState == Player.STATE_ENDED) player.seekToDefaultPosition(0)
            if (player.playbackState == Player.STATE_IDLE) {
                retries = 0
                skips = 0
                player.prepare()
            }
            player.play()
        }
    }

    fun sleep(minutes: Int) {
        deadline =
            if (minutes > 0) SystemClock.elapsedRealtime() + minutes * 60000L else minutes.toLong()
        stopAfter = (-minutes).coerceIn(0, 99)
        player.pauseAtEndOfMediaItems = stopAfter == 1
        wakeTicker.trySend(Unit)
        crossfade.cancel()
    }

    private fun configure() {
        val t = current
        focusForSpeech(t?.podcast == true && prefs[Keys.duckGrace] == true)
        val speed =
            speedOverride?.let { it / 20f }
                ?: if (t?.podcast == true)
                    (prefs[Keys.speed(t.folder)] ?: 20).coerceIn(10, 60) / 20f
                else (prefs[Keys.musicSpeed] ?: 20).coerceIn(10, 60) / 20f
        player.playbackParameters = PlaybackParameters(speed, pitchRatio(prefs[Keys.pitch] ?: 0))
        // DefaultAudioSink's processor chain routes this to SilenceSkippingAudioProcessor.
        player.skipSilenceEnabled = prefs[Keys.silence] == true
        // Keep Wi-Fi awake for streams, or they can stall once the screen turns off.
        player.setWakeMode(if (t?.remote == true) C.WAKE_MODE_NETWORK else C.WAKE_MODE_LOCAL)
    }

    private fun tick() {
        val now = SystemClock.elapsedRealtime()
        listen(now)
        extendQueue()
        if (player.isPlaying) section?.restartAt(player.currentPosition)?.let { player.seekTo(it) }
        if (now - volumeAt >= 300) {
            volumeAt = now
            val v = manager?.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) ?: -1
            if (v == 0 && lastVolume > 0 && prefs[Keys.zeroPause] == true) player.pause()
            lastVolume = v
        }
        val left = player.duration - player.currentPosition
        val realTimeLeft = (left / player.playbackParameters.speed).toLong()
        val remaining =
            when {
                stopAfter == 1 && player.duration > 0 ->
                    (left / player.playbackParameters.speed).toLong()
                deadline > 0 -> deadline - now
                else -> Long.MAX_VALUE
            }
        if (remaining <= 0) {
            player.pause()
            sleep(0)
        }
        watchShake()
        val fade =
            fadeStart?.let { started ->
                if (!player.isPlaying) return@let 0f
                val progress =
                    ((now - started) / (prefs[Keys.fadeIn] ?: 0).coerceAtLeast(1).toFloat())
                        .coerceIn(0f, 1f)
                if (progress >= 1f) fadeStart = null
                progress
            } ?: 1f
        val timer =
            (remaining / ((prefs[Keys.sleepFade] ?: 15).coerceIn(5, 60) * 1000f)).coerceIn(0f, 1f) *
                fade
        val t = current
        val normal = rack.apply(player, prefs, t) * timer
        val next = player.nextMediaItemIndex
        val target = if (next >= 0) catalog.index[player.getMediaItemAt(next).mediaId] else null
        if (
            t != null &&
                target != null &&
                player.isPlaying &&
                deadline >= 0 &&
                section == null &&
                realTimeLeft in 1..14500 &&
                (prefs[Keys.fade] ?: 0) > 0
        ) {
            val swap = crossfade.tick(player, realTimeLeft, t, target, prefs, normal, timer)
            if (swap != null) {
                val old = player
                old.removeListener(this)
                player = swap.first
                session.setPlayer(player)
                rack.release()
                old.release()
                player.setAudioAttributes(attributes, true)
                player.addListener(this)
                rack = swap.second
                meter.reset()
                configure()
                measure()
                store()
            }
        } else {
            crossfade.cancel()
            if (player.volume != normal) player.volume = normal
        }
        if (player.isPlaying && now - lastSave >= 3000) store()
        val state =
            Now(
                queue,
                player.currentMediaItemIndex,
                player.currentPosition,
                player.duration.takeIf { it > 0 } ?: t?.duration ?: 0,
                player.isPlaying,
                player.shuffleModeEnabled,
                player.repeatMode,
                if (deadline > 0 || (stopAfter == 1 && player.duration > 0))
                    remaining.coerceAtLeast(0)
                else deadline,
                message,
                section,
                player.nextMediaItemIndex,
                route.label,
                queueName,
                names,
                stopAfter,
                repeatLeft,
                (player.playbackParameters.speed * 20f).toInt(),
            )
        bridge.mutable.value = state
    }

    private fun progress(id: String?, position: Long, ended: Boolean = false) {
        val t = catalog.index[id] ?: return
        if (!t.podcast) return
        val done =
            ended ||
                (t.duration > 0 && position >= t.duration * 95 / 100) ||
                catalog.progress[id]?.done == true
        val value = PodcastProgress(t.id, position, done, System.currentTimeMillis())
        writes.trySend { db.save(value) }
    }

    private var measured: String? = null
    private var measuredAt = 0L

    // Count one wall-clock interval, even when two decoders overlap or the user seeks.
    private fun measure() {
        val now = SystemClock.elapsedRealtime()
        val previous = measured
        val delta = now - measuredAt
        if (previous != null && delta > 0) {
            val month = java.time.YearMonth.now().toString()
            writes.trySend { db.listened(previous, month, delta) }
        }
        measuredAt = now
        measured = if (player.isPlaying) player.currentMediaItem?.mediaId else null
    }

    /** Loads the saved queue into an empty player, as at startup or after a backup restore. */
    /**
     * A backup restore may have written the active queue; load it now if nothing is queued. Before
     * the first catalog load the startup restore picks it up instead.
     */
    internal fun resumeSaved() {
        scope.launch {
            if (!restored || player.mediaItemCount != 0) return@launch
            val row = db.queues().firstOrNull { it.active } ?: return@launch
            saved[row.name] = row
            snapshots.remove(row.name)
            if (row.name !in names) names = names + row.name
            queueName = row.name
            restoreQueue(row, false)
        }
    }

    private fun store() {
        measure()
        lastSave = SystemClock.elapsedRealtime()
        if (loading || !restored && queue.isEmpty()) return
        val ids = queue
        val index = player.currentMediaItemIndex
        val pos = player.currentPosition.coerceAtLeast(0)
        progress(player.currentMediaItem?.mediaId, pos, player.playbackState == Player.STATE_ENDED)
        val row =
            SavedQueue(
                queueName,
                "",
                index,
                pos,
                (player.playbackParameters.speed * 20f).toInt(),
                player.shuffleModeEnabled,
                true,
            )
        saved[queueName] = row
        snapshots[queueName] = ids
        if (queueName !in names) names = names + queueName
        writes.trySend {
            val encoded =
                encodedQueue?.takeIf { it.first === ids }?.second
                    ?: JSONArray(ids).toString().also { encodedQueue = ids to it }
            db.checkpoint(row.copy(ids = encoded))
        }
    }

    /** Counts a play once enough of the current song was heard, not when it starts. */
    private fun listen(now: Long) {
        val last = heardAt
        heardAt = if (player.isPlaying) now else 0L
        if (last == 0L || heardAt == 0L) return
        val id = player.currentMediaItem?.mediaId ?: return
        val step = ((now - last) * player.playbackParameters.speed).toLong()
        steady += step
        if (steady >= STEADY_MS) {
            retries = 0
            skips = 0
        }
        val length = player.duration.takeIf { it > 0 } ?: current?.duration ?: 0L
        if (announced != id) {
            announced = id
            sharePlay(id, false)
        }
        if (meter.add(step, length)) {
            writes.trySend { db.played(id, System.currentTimeMillis()) }
            sharePlay(id, true)
        }
    }

    /** Tells the user's own server about a play, if they asked for that. Best effort. */
    private fun sharePlay(id: String, finished: Boolean) {
        if (!id.startsWith("nav:") || prefs[Keys.serverPlays] != true) return
        val time = System.currentTimeMillis()
        scope.launch { ignoringNetwork { server.scrobble(id, time, finished) } }
    }

    private fun shareHeart(id: String, on: Boolean) {
        if (!id.startsWith("nav:") || prefs[Keys.serverHearts] != true) return
        scope.launch { ignoringNetwork { server.star(id, on) } }
    }

    private suspend fun ignoringNetwork(action: suspend () -> Unit) {
        try {
            action()
        } catch (e: java.io.IOException) {
            android.util.Log.w("Echo", "Navidrome was not updated")
        }
    }

    /** Endless queue: adds similar songs from the library while the last one plays. */
    private fun extendQueue() {
        if (prefs[Keys.endless] != true || !player.isPlaying || player.hasNextMediaItem()) return
        val t = current ?: return
        if (
            t.podcast ||
                t.remote ||
                extended == t.id ||
                stopAfter > 0 ||
                section != null ||
                player.repeatMode != Player.REPEAT_MODE_OFF
        )
            return
        extended = t.id
        val library = catalog.tracks
        val used = queue.toHashSet()
        scope.launch {
            val more =
                withContext(Dispatchers.Default) {
                    library.continuation(t, used, System.currentTimeMillis())
                }
            if (
                more.isNotEmpty() &&
                    player.currentMediaItem?.mediaId == t.id &&
                    !player.hasNextMediaItem()
            )
                player.addMediaItems(more.map(Track::item))
        }
    }

    override fun onTimelineChanged(timeline: Timeline, reason: Int) {
        if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) {
            crossfade.cancel()
            insertAt = -1
            queue = List(player.mediaItemCount) { player.getMediaItemAt(it).mediaId }
            store()
        }
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        insertAt = -1
        if (!loading) {
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT && repeatLeft > 0) {
                repeatLeft--
                if (repeatLeft <= 1) {
                    player.repeatMode = Player.REPEAT_MODE_OFF
                    repeatLeft = 0
                }
            } else if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) {
                if (repeatLeft > 0) repeatTimes(0)
                if (speedKey() != previousSpeedKey) speedOverride = null
            }
            if (
                stopAfter > 1 &&
                    (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO ||
                        reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT)
            ) {
                stopAfter--
                player.pauseAtEndOfMediaItems = stopAfter == 1
            }
        }
        previousSpeedKey = speedKey()
        section = null
        meter.reset()
        extended = null
        recoverJob?.cancel()
        message = null
        crossfade.cancel()
        configure()
        val t = current
        if (
            t?.podcast == true &&
                player.currentPosition == 0L &&
                !loading &&
                reason != Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT
        )
            catalog.progress[t.id]
                ?.takeUnless { it.done }
                ?.let { player.seekTo(resumeAt(it.position)) }
        measure()
    }

    override fun onPositionDiscontinuity(
        oldPosition: Player.PositionInfo,
        newPosition: Player.PositionInfo,
        reason: Int,
    ) {
        crossfade.cancel()
        val skipped = oldPosition.mediaItem?.mediaId
        if (
            skipped != null &&
                !recovering &&
                earlySkip(
                    reason,
                    skipped,
                    newPosition.mediaItem?.mediaId,
                    oldPosition.positionMs,
                    catalog.index[skipped]?.podcast != false,
                    player.playWhenReady,
                )
        ) {
            val skip =
                Skip(
                    trackId = skipped,
                    time = System.currentTimeMillis(),
                    position = oldPosition.positionMs,
                )
            writes.trySend { db.addSkip(skip) }
        }
        if (
            oldPosition.mediaItemIndex != newPosition.mediaItemIndex ||
                oldPosition.mediaItem != newPosition.mediaItem
        )
            progress(
                oldPosition.mediaItem?.mediaId,
                oldPosition.positionMs,
                reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION,
            )
        if (reason == Player.DISCONTINUITY_REASON_SEEK && !player.isPlaying) store()
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        if (speechFocus) {
            if (playWhenReady) focusForSpeech(true) else if (!deferredPlay) releaseSpeech()
        }
        if (playWhenReady && (prefs[Keys.fadeIn] ?: 0) > 0) {
            player.volume = 0f
            fadeStart = SystemClock.elapsedRealtime()
        } else fadeStart = null
        if (!playWhenReady) {
            if (deadline < 0 && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM)
                sleep(0)
            store()
        }
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        if (isPlaying) {
            if (fadeStart != null) fadeStart = SystemClock.elapsedRealtime()
            message = null
            wakeTicker.trySend(Unit)
            measure()
        } else {
            crossfade.cancel()
            store()
        }
    }

    override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
        crossfade.cancel()
        if (!loading && queue.isNotEmpty()) store()
    }

    override fun onRepeatModeChanged(repeatMode: Int) {
        crossfade.cancel()
    }

    override fun onPlayerError(error: PlaybackException) {
        val t = current
        val id = player.currentMediaItem?.mediaId
        val connection = t?.remote == true && error.errorCode in 2000..2999
        steady = 0
        recoverJob?.cancel()
        val hasNext = player.hasNextMediaItem()
        when (recovery(player.playWhenReady, connection, retries, skips, hasNext)) {
            Recovery.RETRY -> {
                retries++
                message = "Reconnecting…"
                recoverJob =
                    scope.launch(Dispatchers.Main) {
                        delay(RETRY_DELAY_MS * retries)
                        if (player.playWhenReady && player.currentMediaItem?.mediaId == id)
                            player.prepare()
                    }
            }
            Recovery.SKIP -> {
                skips++
                bridge.note("Skipped “${t?.title ?: "a song"}”. It can't be played.")
                // Runs after this callback, so the seek reports its events in order.
                recoverJob =
                    scope.launch(Dispatchers.Main) {
                        if (player.currentMediaItem?.mediaId != id) return@launch
                        recovering = true
                        player.seekToNextMediaItem()
                        player.prepare()
                        recovering = false
                    }
            }
            Recovery.STOP ->
                message =
                    if (t?.remote == true)
                        "Stream unavailable. Check your connection or reconnect to Navidrome."
                    else error.errorCodeName
        }
    }

    override fun onDestroy() {
        if (player.mediaItemCount > 0) store()
        releaseSpeech()
        manager?.unregisterAudioDeviceCallback(devices)
        bridge.service = null
        bridge.mutable.value = bridge.mutable.value.copy(playing = false, sleep = 0)
        // A last refresh outside the closing scope, so the turntable widget stops spinning.
        val context = applicationContext
        CoroutineScope(Dispatchers.Default).launch {
            runCatching { dev.echo.widget.TurntableWidget().updateAll(context) }
        }
        scope.cancel()
        writes.close()
        crossfade.cancel()
        rack.release()
        if (shaking) sensors?.unregisterListener(shakeListener)
        player.removeListener(this)
        session.release()
        player.release()
        super.onDestroy()
    }
}
