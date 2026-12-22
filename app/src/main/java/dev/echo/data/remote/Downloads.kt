package dev.echo.data.remote

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.SystemClock
import androidx.work.*
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.echo.Echo
import dev.echo.data.local.*
import java.io.*
import java.util.concurrent.TimeUnit
import javax.inject.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.*
import org.json.JSONArray

private const val ID = "song"
private const val TAG = "navidrome-audio"

private fun jobKey(id: String) = "echo-download-" + fingerprint(id)

internal fun audioFile(context: Context, id: String) =
    File(File(context.filesDir, "offline"), fingerprint(id))

@Singleton
class Downloads
@Inject
constructor(
    @ApplicationContext private val context: Context,
    private val dao: LibraryDao,
    private val server: Navidrome,
    private val settings: Settings,
) {
    private val work
        get() = WorkManager.getInstance(context)

    private val lock = Mutex()
    private val permits = Semaphore(2)
    val entries = dao.downloads()
    val collections =
        dao.offlineGroups()
            .map { groups ->
                groups.map { group ->
                    val ids = JSONArray(group.ids)
                    group to List(ids.length()) { ids.getString(it) }
                }
            }
            .flowOn(Dispatchers.Default)

    suspend fun enqueue(songs: List<Track>, group: Page? = null) =
        withContext(Dispatchers.IO) {
            if (songs.isEmpty()) return@withContext
            require(songs.all { it.remote })
            val wifi = settings.flow.first()[Keys.wifiOnly] == true
            val unique = songs.distinctBy { it.id }
            server.remember(unique)
            if (group != null) {
                val scope = songs.first().id.substringBeforeLast(':')
                dao.putGroup(
                    OfflineGroup(
                        fingerprint("$scope:${group.kind}:${group.id}"),
                        group.title,
                        group.kind,
                        JSONArray(songs.map { it.id }).toString(),
                    )
                )
            }
            val conditions =
                Constraints.Builder()
                    .setRequiredNetworkType(
                        if (wifi) NetworkType.UNMETERED else NetworkType.CONNECTED
                    )
                    .setRequiresStorageNotLow(true)
                    .build()
            for (song in unique) lock.withLock {
                val old = dao.download(song.id)
                if (old?.state == "Ready" && audioFile(context, song.id).length() == old.bytes)
                    return@withLock
                if (
                    old?.state in listOf("Waiting", "Downloading", "Unmetered", "Retrying") &&
                        work.getWorkInfosForUniqueWork(jobKey(song.id)).get().any {
                            !it.state.isFinished
                        }
                )
                    return@withLock
                val request =
                    OneTimeWorkRequestBuilder<SongWorker>()
                        .addTag(TAG)
                        .setInputData(workDataOf(ID to song.id))
                        .setConstraints(conditions)
                        .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 20, TimeUnit.SECONDS)
                        .build()
                val entry =
                    OfflineSong(
                        song.id,
                        request.id.toString(),
                        if (wifi) "Unmetered" else "Waiting",
                    )
                dao.putDownload(entry)
                try {
                    work
                        .enqueueUniqueWork(jobKey(song.id), ExistingWorkPolicy.REPLACE, request)
                        .result
                        .get()
                } catch (e: Exception) {
                    dao.putDownload(
                        entry.copy(state = "Failed", error = "Unable to schedule. Tap retry.")
                    )
                    throw ServerFailure("Could not schedule downloads.")
                }
            }
        }

    suspend fun remove(id: String) =
        withContext(Dispatchers.IO) {
            lock.withLock {
                val old = dao.download(id) ?: return@withLock
                work.cancelUniqueWork(jobKey(id)).result.get()
                val file = audioFile(context, id)
                if (file.exists() && !file.delete())
                    throw ServerFailure("Could not remove the downloaded file.")
                partial(file, old.job).delete()
                dao.dropDownload(id)
                if (dao.downloads().first().isEmpty()) dao.dropGroups()
            }
        }

    suspend fun clear() {
        for (entry in entries.first()) remove(entry.song)
    }

    suspend fun reconcile() =
        withContext(Dispatchers.IO) {
            lock.withLock {
                val rows = entries.first()
                val pending = rows.filter { it.state != "Ready" && it.state != "Failed" }
                val active =
                    if (pending.isEmpty()) emptySet()
                    else
                        work
                            .getWorkInfosByTag(TAG)
                            .get()
                            .filterNot { it.state.isFinished }
                            .map { it.id.toString() }
                            .toSet()
                for (row in rows) {
                    val file = audioFile(context, row.song)
                    if (row.state == "Ready" && (row.bytes <= 0 || file.length() != row.bytes)) {
                        dao.putDownload(
                            row.copy(state = "Failed", error = "Missing or incomplete file. Retry.")
                        )
                    } else if (row in pending && row.job !in active) {
                        partial(file, row.job).delete()
                        dao.putDownload(
                            row.copy(state = "Failed", error = "Transfer interrupted. Retry.")
                        )
                    }
                }
            }
        }

    private fun partial(target: File, job: String) =
        File(target.parentFile, target.name + "." + job + ".part")

    internal suspend fun run(worker: SongWorker, id: String): ListenableWorker.Result =
        withContext(Dispatchers.IO) {
            permits.withPermit {
                val job = worker.id.toString()
                val initial =
                    dao.download(id)?.takeIf { it.job == job }
                        ?: return@withPermit ListenableWorker.Result.success()
                val file = audioFile(context, id)
                file.parentFile?.mkdirs()
                val tmp = partial(file, job)
                try {
                    val track =
                        dao.get(id) ?: throw ServerFailure("Refresh this album or playlist.")
                    val expected =
                        track.stamp.substringAfterLast(':').toLongOrNull()?.takeIf { it > 0 }
                    val bytes =
                        server.media(id, "download").use { response ->
                            val body = requireNotNull(response.body)
                            val length = body.contentLength().takeIf { it >= 0 } ?: expected ?: -1L
                            if (expected != null && expected != length)
                                throw ServerFailure("Song size changed. Reload the server listing.")
                            var last = -1000L
                            val contextJob = currentCoroutineContext()
                            // Only use actually free storage. Never ask Android to evict caches.
                            val space = { android.os.StatFs(context.filesDir.path).availableBytes }
                            transfer(body.byteStream(), tmp, length, space) { done ->
                                contextJob.ensureActive()
                                if (worker.isStopped) throw CancellationException()
                                val now = SystemClock.elapsedRealtime()
                                if (now - last > 650) {
                                    last = now
                                    runBlocking {
                                        dao.downloadProgress(
                                            id,
                                            job,
                                            "Downloading",
                                            done,
                                            length,
                                            null,
                                        )
                                    }
                                }
                            }
                        }
                    checkAudio(tmp)
                    lock.withLock {
                        ensureActive()
                        if (worker.isStopped || dao.download(id)?.job != job)
                            throw CancellationException()
                        publishAudio(tmp, file)
                        dao.putDownload(initial.copy(state = "Ready", bytes = bytes, total = bytes))
                    }
                    if (track.cover != null) runCatching { server.artwork(track.cover) }
                    if (!worker.isStopped) runCatching { server.fetchLyrics(track) }
                    ListenableWorker.Result.success()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val again =
                        e is IOException && e !is ServerFailure && worker.runAttemptCount < 3
                    dao.downloadProgress(
                        id,
                        job,
                        if (again) "Retrying" else "Failed",
                        0,
                        0,
                        if (e is ServerFailure) safeError(e)
                        else "Transfer failed. Check signal and free space.",
                    )
                    if (again) ListenableWorker.Result.retry()
                    else ListenableWorker.Result.failure()
                } finally {
                    tmp.delete()
                }
            }
        }

    private fun checkAudio(file: File) {
        val valid =
            runCatching {
                    val reader = MediaExtractor()
                    try {
                        reader.setDataSource(file.path)
                        (0 until reader.trackCount).any {
                            reader
                                .getTrackFormat(it)
                                .getString(MediaFormat.KEY_MIME)
                                ?.startsWith("audio/") == true
                        }
                    } finally {
                        reader.release()
                    }
                }
                .getOrDefault(false)
        if (!valid)
            throw ServerFailure("Android could not verify this audio file. Try streaming instead.")
    }
}

class SongWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val id = inputData.getString(ID) ?: return Result.failure()
        return (applicationContext as Echo).downloads.run(this, id)
    }
}
