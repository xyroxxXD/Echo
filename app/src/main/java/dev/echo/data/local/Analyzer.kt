package dev.echo.data.local

import android.content.Context
import android.media.*
import android.net.Uri
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.echo.domain.usecase.failedStamp
import dev.echo.domain.usecase.needsAnalysis
import java.nio.*
import javax.inject.*
import kotlin.math.max
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel

/** Collects about 30 s of decoded PCM as mono floats at a reduced rate. */
internal class Excerpt(private val fromUs: Long, private val untilUs: Long) {
    private var samples = FloatArray(0)
    private var count = 0
    var rate = 0
        private set

    private var factor = 1
    private var sum = 0f
    private var pending = 0

    val full
        get() = rate > 0 && count >= (untilUs - fromUs) * rate / 1000000L

    fun accept(buffer: ByteBuffer, startUs: Long, sourceRate: Int, channels: Int, encoding: Int) {
        buffer.order(ByteOrder.nativeOrder())
        val bytes =
            when (encoding) {
                AudioFormat.ENCODING_PCM_FLOAT,
                AudioFormat.ENCODING_PCM_32BIT -> 4
                AudioFormat.ENCODING_PCM_24BIT_PACKED -> 3
                AudioFormat.ENCODING_PCM_8BIT -> 1
                else -> 2
            }
        val step = bytes * channels
        require(step > 0 && sourceRate > 0)
        if (rate == 0) {
            factor = Tempo.factor(sourceRate)
            rate = sourceRate / factor
            samples = FloatArray(((untilUs - fromUs) * rate / 1000000L).toInt() + 1)
        }
        var frame = 0L
        while (buffer.remaining() >= step) {
            val us = startUs + frame * 1000000L / sourceRate
            frame++
            if (us < fromUs || us >= untilUs || count >= samples.size) {
                buffer.position(buffer.position() + step)
                continue
            }
            var mix = 0f
            repeat(channels) {
                mix +=
                    when (encoding) {
                        AudioFormat.ENCODING_PCM_FLOAT -> buffer.float
                        AudioFormat.ENCODING_PCM_32BIT -> buffer.int / 2147483648f
                        AudioFormat.ENCODING_PCM_24BIT_PACKED -> {
                            buffer.get()
                            buffer.short / 32768f
                        }
                        AudioFormat.ENCODING_PCM_8BIT ->
                            ((buffer.get().toInt() and 255) - 128) / 128f
                        else -> buffer.short / 32768f
                    }
            }
            sum += mix / channels
            if (++pending == factor) {
                samples[count++] = sum / factor
                sum = 0f
                pending = 0
            }
        }
    }

    fun pcm() = samples.copyOf(count)
}

/**
 * Fills [TrackFeatures] in the background after library scans. One pass at a time on a single
 * low-priority worker; tracks already analyzed for their current stamp are skipped, so a pass that
 * is cut short resumes where it stopped.
 */
@Singleton
class Analyzer
@Inject
constructor(@ApplicationContext private val context: Context, private val dao: LibraryDao) {
    @OptIn(ExperimentalCoroutinesApi::class)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
    private val wake = Channel<Unit>(Channel.CONFLATED)

    init {
        scope.launch {
            for (signal in wake) {
                // Let the scan settle and the UI catch up before decoding.
                delay(3000)
                try {
                    pass()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {}
            }
        }
    }

    /** Ask for a pass; requests made while one runs collapse into a single follow-up pass. */
    fun start() {
        wake.trySend(Unit)
    }

    fun stop() = scope.coroutineContext.cancelChildren()

    private suspend fun pass() {
        val done = dao.allFeatures().associateBy { it.trackId }
        val version = version()
        val now = System.currentTimeMillis()
        val todo =
            dao.all().filter {
                it.available &&
                    !it.remote &&
                    !it.podcast &&
                    needsAnalysis(it.stamp, done[it.id], version, now)
            }
        val batch = mutableListOf<TrackFeatures>()
        try {
            for (t in todo) {
                yield()
                val pulse = measure(t)?.takeIf { (it.bpm ?: 0f) > 0f || it.energy > 0f }
                // A file that cannot be decoded still gets a row, marked so it is retried only
                // after an app update or a week, not on every scan.
                batch +=
                    if (pulse == null) {
                        val stamp = failedStamp(t.stamp, version, System.currentTimeMillis())
                        TrackFeatures(t.id, stamp, 0f, 0f)
                    } else TrackFeatures(t.id, t.stamp, pulse.bpm ?: 0f, pulse.energy)
                if (batch.size >= 10) {
                    dao.saveFeatures(batch.toList())
                    batch.clear()
                }
            }
        } finally {
            if (batch.isNotEmpty())
                withContext(NonCancellable) { runCatching { dao.saveFeatures(batch) } }
        }
    }

    private fun version() =
        runCatching {
                androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(
                    context.packageManager.getPackageInfo(context.packageName, 0)
                )
            }
            .getOrDefault(0L)

    private suspend fun measure(track: Track): Pulse? {
        val source = MediaExtractor()
        return try {
            source.setDataSource(context, Uri.parse(track.uri), null)
            val index =
                (0 until source.trackCount).first {
                    source
                        .getTrackFormat(it)
                        .getString(MediaFormat.KEY_MIME)
                        ?.startsWith("audio/") == true
                }
            source.selectTrack(index)
            val format = source.getTrackFormat(index)
            val mime = requireNotNull(format.getString(MediaFormat.KEY_MIME))
            val duration =
                if (track.cueStart != null) track.duration * 1000
                else if (format.containsKey(MediaFormat.KEY_DURATION))
                    format.getLong(MediaFormat.KEY_DURATION)
                else track.duration * 1000
            val start = (track.cueStart ?: 0) * 1000
            val from = start + max(0L, duration / 2 - WINDOW_US / 2)
            val excerpt = Excerpt(from, minOf(start + duration, from + WINDOW_US))
            if (from > 0) source.seekTo(from, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val codec = if (mime == "audio/raw") null else MediaCodec.createDecoderByType(mime)
            try {
                codec?.configure(format, null, null, 0)
                codec?.start()
                val raw = if (codec == null) ByteBuffer.allocateDirect(1024 * 1024) else null
                val info = MediaCodec.BufferInfo()
                var output = format
                var ended = false
                var stalled = 0
                while (!excerpt.full) {
                    currentCoroutineContext().ensureActive()
                    check(stalled++ < 500)
                    if (!ended) {
                        val i = codec?.dequeueInputBuffer(5000) ?: 0
                        if (i >= 0) {
                            val input = raw ?: requireNotNull(codec?.getInputBuffer(i))
                            input.clear()
                            val time = source.sampleTime
                            val n = source.readSampleData(input, 0)
                            ended = n < 0
                            if (codec != null)
                                codec.queueInputBuffer(
                                    i,
                                    0,
                                    max(0, n),
                                    time.coerceAtLeast(0),
                                    if (ended) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0,
                                )
                            else if (ended) break else info.set(0, n, time, 0)
                            if (!ended) source.advance()
                            stalled = 0
                        }
                    }
                    val i = codec?.dequeueOutputBuffer(info, 5000) ?: 0
                    if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED)
                        output = requireNotNull(codec).outputFormat
                    if (i < 0) continue
                    stalled = 0
                    if (info.size > 0) {
                        val data = raw ?: requireNotNull(codec?.getOutputBuffer(i))
                        data.position(info.offset)
                        data.limit(info.offset + info.size)
                        excerpt.accept(
                            data,
                            info.presentationTimeUs,
                            output.getInteger(MediaFormat.KEY_SAMPLE_RATE),
                            output.getInteger(MediaFormat.KEY_CHANNEL_COUNT),
                            if (output.containsKey(MediaFormat.KEY_PCM_ENCODING))
                                output.getInteger(MediaFormat.KEY_PCM_ENCODING)
                            else AudioFormat.ENCODING_PCM_16BIT,
                        )
                    }
                    codec?.releaseOutputBuffer(i, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    // Stop at the window's end even if timestamp rounding left it a frame short.
                    if (info.presentationTimeUs >= from + WINDOW_US) break
                }
            } finally {
                codec?.release()
            }
            val pcm = excerpt.pcm()
            check(pcm.size >= excerpt.rate * 4)
            // The excerpt is already near Tempo.RATE, so analyze() will not reduce it again.
            Tempo.analyze(pcm, excerpt.rate)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } finally {
            source.release()
        }
    }

    private companion object {
        const val WINDOW_US = 30_000_000L
    }
}
