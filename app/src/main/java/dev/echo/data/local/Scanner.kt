package dev.echo.data.local

import android.Manifest
import android.content.*
import android.content.pm.PackageManager
import android.media.*
import android.media.MediaMetadataRetriever as Meta
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract as Docs
import android.provider.DocumentsContract.Document as Doc
import android.provider.MediaStore.Audio.Media as Audio
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.*

val readPermission
    get() =
        if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO
        else Manifest.permission.READ_EXTERNAL_STORAGE

fun Context.canRead() =
    ContextCompat.checkSelfPermission(this, readPermission) == PackageManager.PERMISSION_GRANTED

fun treePath(uri: Uri): String {
    val id = Docs.getTreeDocumentId(uri)
    if (uri.authority != "com.android.externalstorage.documents")
        return "/Documents/${uri.authority}/${id.replace('/','_')}"
    val volume = id.substringBefore(':')
    return (if (volume == "primary") "/storage/emulated/${android.os.Process.myUid()/100000}"
    else "/storage/$volume") + ("/" + id.substringAfter(':', "")).trimEnd('/')
}

fun classify(folder: String, duration: Long, mode: Mode?, auto: Boolean) =
    when (mode) {
        Mode.PODCAST -> true
        Mode.MUSIC -> false
        else ->
            auto &&
                (duration > 1200000 ||
                    folder.split('/').any {
                        it.lowercase() in listOf("podcast", "podcasts", "audiobook", "audiobooks")
                    })
    }

private val formats =
    setOf("mp3", "flac", "m4a", "aac", "opus", "ogg", "oga", "wav", "alac", "m4b", "mp4")
private val covers =
    listOf(
        "cover.jpg",
        "folder.jpg",
        "front.png",
        "albumart.jpg",
        "cover.png",
        "folder.png",
        "cover.webp",
        "cover.jpeg",
        "Cover.jpg",
        "Folder.jpg",
    )
private val imageTypes = listOf("jpg", "jpeg", "png", "webp")

private data class Source(val path: String, val uri: Uri, val stamp: String, val added: Long = 0)

data class Scan(val busy: Boolean = false, val count: Int = 0, val error: String? = null)

@Singleton
class Scanner
@Inject
constructor(
    @ApplicationContext private val context: Context,
    private val db: LibraryDao,
    private val prefs: Settings,
) {
    private val cr = context.contentResolver
    private val mutex = Mutex()
    private val waiting = java.util.concurrent.atomic.AtomicBoolean()
    val status = MutableStateFlow(Scan())

    /**
     * Opens a cursor on [tree]'s root folder and its direct subfolders (at most [limit]) so the
     * documents provider watches them, and reports changes to [observer]. Close the cursors to
     * stop. Folders already indexed by MediaStore are also caught by the MediaStore observer.
     */
    fun watch(
        tree: Uri,
        observer: android.database.ContentObserver,
        limit: Int = 24,
    ): List<android.database.Cursor> {
        val root = Docs.getTreeDocumentId(tree)
        val columns = arrayOf(Doc.COLUMN_DOCUMENT_ID, Doc.COLUMN_MIME_TYPE)
        val open = mutableListOf<android.database.Cursor>()
        val folders = ArrayDeque(listOf(root))
        while (folders.isNotEmpty() && open.size < limit) {
            val id = folders.removeFirst()
            val children = Docs.buildChildDocumentsUriUsingTree(tree, id)
            val c =
                runCatching { cr.query(children, columns, null, null, null) }.getOrNull()
                    ?: continue
            c.registerContentObserver(observer)
            open += c
            if (id == root)
                while (c.moveToNext()) if (c.getString(1) == Doc.MIME_TYPE_DIR)
                    folders += c.getString(0)
        }
        return open
    }

    private fun media(files: MutableMap<String, Source>) {
        val columns =
            arrayOf(Audio._ID, Audio.DATA, Audio.DATE_MODIFIED, Audio.SIZE, Audio.DATE_ADDED)
        requireNotNull(cr.query(Audio.EXTERNAL_CONTENT_URI, columns, null, null, null)).use { rows
            ->
            while (rows.moveToNext()) {
                val path = rows.getString(1) ?: continue
                files[path] =
                    Source(
                        path,
                        ContentUris.withAppendedId(Audio.EXTERNAL_CONTENT_URI, rows.getLong(0)),
                        "${rows.getLong(2)}-${rows.getLong(3)}",
                        rows.getLong(4) * 1000,
                    )
            }
        }
    }

    private fun tree(
        root: Uri,
        id: String,
        path: String,
        files: MutableMap<String, Source>,
        visited: MutableSet<String>,
    ) {
        if (!visited.add(id)) return
        val directory = Docs.buildChildDocumentsUriUsingTree(root, id)
        val columns =
            arrayOf(
                Doc.COLUMN_DOCUMENT_ID,
                Doc.COLUMN_DISPLAY_NAME,
                Doc.COLUMN_MIME_TYPE,
                Doc.COLUMN_LAST_MODIFIED,
                Doc.COLUMN_SIZE,
            )
        val children = mutableListOf<Pair<String, String>>()
        requireNotNull(cr.query(directory, columns, null, null, null)).use { c ->
            while (c.moveToNext()) {
                val doc = c.getString(0)
                val child = "$path/${c.getString(1)}"
                if (c.getString(2) == Doc.MIME_TYPE_DIR) children.add(doc to child)
                else
                    files[child] =
                        Source(
                            child,
                            Docs.buildDocumentUriUsingTree(root, doc),
                            "${c.getLong(3)}-${c.getLong(4)}",
                            files[child]?.added ?: 0,
                        )
            }
        }
        children.forEach { tree(root, it.first, it.second, files, visited) }
    }

    /**
     * Rescans the library. A plain rescan asked for while another one already waits joins that one,
     * so bursts of change notifications never stack up; the mutex keeps scans from overlapping.
     * [force] re-reads one file's tags and always runs.
     */
    suspend fun scan(force: String? = null) {
        if (force != null) return synchronize(force) {}
        if (!waiting.compareAndSet(false, true)) return
        var started = false
        try {
            synchronize(null) {
                started = true
                waiting.set(false)
            }
        } finally {
            if (!started) waiting.set(false)
        }
    }

    private suspend fun synchronize(force: String?, locked: () -> Unit) =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                locked()
                status.value = Scan(true)
                try {
                    val rules = db.rules().first().sortedByDescending { it.path.length }
                    val options = prefs.flow.first()
                    val files = linkedMapOf<String, Source>()
                    val warnings = mutableSetOf<String>()
                    if (context.canRead()) media(files)
                    rules
                        .filter { it.tree != null && it.mode != Mode.EXCLUDE }
                        .forEach {
                            val root = Uri.parse(it.tree)
                            try {
                                tree(
                                    root,
                                    Docs.getTreeDocumentId(root),
                                    it.path,
                                    files,
                                    hashSetOf(),
                                )
                            } catch (e: Exception) {
                                warnings.add("Check folder access for ${it.path}")
                            }
                        }
                    val old = db.all().filterNot { it.remote }.associateBy { it.id }
                    val seen = hashSetOf<String>()
                    val changed = mutableListOf<Track>()
                    val texts = hashMapOf<String, String>()
                    val extras =
                        files.values
                            .filter {
                                it.path.substringAfterLast('.').lowercase() in imageTypes ||
                                    it.path.endsWith(".lrc", true) ||
                                    it.path.endsWith(".cue", true)
                            }
                            .associateBy { it.path.lowercase() }
                    fun extra(path: String): Source? =
                        extras[path.lowercase()]
                            ?: File(path)
                                .takeIf { it.isFile && it.canRead() }
                                ?.let {
                                    Source(path, Uri.fromFile(it), it.lastModified().toString())
                                }
                    val cueFiles =
                        extras.values
                            .filter { it.path.endsWith(".cue", true) }
                            .groupBy { it.path.substringBeforeLast('/') }
                    val sheets = mutableMapOf<Uri, String>()
                    val folderCovers = mutableMapOf<String, Source?>()
                    var failures = 0
                    for ((path, file) in files) {
                        ensureActive()
                        if (
                            path.substringAfterLast('.').lowercase() !in formats &&
                                file.uri.authority != "media"
                        )
                            continue
                        val folder = path.substringBeforeLast('/')
                        val mode =
                            rules
                                .firstOrNull {
                                    folder == it.path || folder.startsWith(it.path + "/")
                                }
                                ?.mode
                        if (
                            mode == Mode.EXCLUDE ||
                                (mode == null && options[Keys.whitelist] == true)
                        )
                            continue
                        val prev = old[path]
                        val stem = path.substringBeforeLast('.')
                        val art =
                            imageTypes.firstNotNullOfOrNull { extra("$stem.$it") }
                                ?: folderCovers.getOrPut(folder) {
                                    covers.firstNotNullOfOrNull { extra("$folder/$it") }
                                }
                        val lyrics = extra(path.substringBeforeLast('.') + ".lrc")
                        val stamp =
                            "${file.stamp}:${lyrics?.stamp}:${art?.stamp}:${art?.path}:${lyrics?.path}"
                        seen.add(path)
                        val base =
                            if (
                                prev != null &&
                                    prev.stamp == stamp &&
                                    prev.cover == art?.uri?.toString() &&
                                    prev.uri == file.uri.toString() &&
                                    force != path
                            )
                                prev
                            else
                                try {
                                    val (item, text) =
                                        inspect(file, folder, stamp, art?.uri, lyrics?.uri)
                                    texts[path] = text
                                    item.copy(added = prev?.added ?: item.added)
                                } catch (e: Exception) {
                                    failures++
                                    continue
                                }
                        val result =
                            base.copy(
                                available = true,
                                podcast =
                                    classify(
                                        folder,
                                        base.duration,
                                        mode,
                                        options[Keys.classify] != false,
                                    ),
                            )
                        if (result != prev) changed += result
                        if (mode != Mode.PODCAST) {
                            val cue = extra("$stem.cue") ?: cueFiles[folder]?.singleOrNull()
                            if (cue != null) {
                                val text =
                                    sheets.getOrPut(cue.uri) {
                                        runCatching {
                                                cr.openInputStream(cue.uri)
                                                    ?.bufferedReader()
                                                    ?.use { r ->
                                                        val data = CharArray(512 * 1024)
                                                        var n = 0
                                                        while (n < data.size) {
                                                            val read =
                                                                r.read(data, n, data.size - n)
                                                            if (read < 0) break
                                                            n += read
                                                        }
                                                        if (n == data.size) ""
                                                        else String(data, 0, n)
                                                    }
                                                    .orEmpty()
                                            }
                                            .getOrDefault("")
                                    }
                                CueSheet.split(result, text).forEach { piece ->
                                    seen.add(piece.id)
                                    val before = old[piece.id]
                                    val update =
                                        piece.copy(
                                            favorite = before?.favorite ?: false,
                                            plays = before?.plays ?: 0,
                                            lastPlayed = before?.lastPlayed ?: 0,
                                        )
                                    if (update != before) changed += update
                                }
                            }
                        }
                        if (seen.size % 25 == 0) status.value = Scan(true, seen.size)
                    }
                    val missing =
                        if (warnings.isEmpty())
                            old.values.filter { it.available && it.id !in seen }.map { it.id }
                        else emptyList()
                    if (changed.isNotEmpty() || texts.isNotEmpty() || missing.isNotEmpty())
                        db.synchronize(
                            changed,
                            texts,
                            missing,
                            movedFiles(
                                changed.filter { it.id !in old },
                                missing.toHashSet().let { lost ->
                                    old.values.filter { !it.available && it.id !in seen || it.id in lost }
                                },
                            ),
                        )
                    if (failures > 0) warnings.add("$failures files could not be read")
                    status.value =
                        Scan(false, seen.size - failures, warnings.joinToString().ifEmpty { null })
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    status.value = Scan(error = e.message ?: "Scan failed")
                } finally {
                    status.value = status.value.copy(busy = false)
                }
            }
        }

    private fun inspect(
        file: Source,
        folder: String,
        stamp: String,
        art: Uri?,
        sidecar: Uri?,
    ): Pair<Track, String> {
        val m = Meta()
        val h = Headers()
        val path = file.path
        val ext = path.substringAfterLast('.').uppercase()
        runCatching {
            cr.openInputStream(file.uri)?.use { stream ->
                if (ext in listOf("M4A", "M4B", "ALAC", "MP4", "WAV")) h.probeContainer(stream)
                else h.read(stream)
            }
        }
        if (ext in listOf("M4A", "M4B"))
            runCatching { cr.openInputStream(file.uri)?.use { Mp4Tags.read(it).tags["LYRICS"] } }
                .getOrNull()
                ?.let { h.tags["LYRICS"] = it }
        try {
            val read = runCatching { m.setDataSource(context, file.uri) }.isSuccess
            require(read || h.codec.isNotEmpty()) { "Unsupported file: $path" }
            fun tag(key: Int, name: String) =
                (h.tags[name] ?: if (read) m.extractMetadata(key) else null)
                    ?.trim()
                    ?.takeUnless { it == "<unknown>" }
                    .orEmpty()
            fun number(key: Int, name: String) =
                tag(key, name).takeWhile { it.isDigit() }.toIntOrNull() ?: 0
            val artist = tag(Meta.METADATA_KEY_ARTIST, "ARTIST").ifBlank { "Unknown artist" }
            val albumArtist =
                tag(Meta.METADATA_KEY_ALBUMARTIST, "ALBUMARTIST").ifBlank {
                    h.tags["ALBUM ARTIST"] ?: artist
                }
            val album =
                tag(Meta.METADATA_KEY_ALBUM, "ALBUM").ifBlank { folder.substringAfterLast('/') }
            var rate = h.rate
            var bits = h.bits
            if (Build.VERSION.SDK_INT >= 31) {
                if (rate == 0) rate = number(Meta.METADATA_KEY_SAMPLERATE, "SAMPLERATE")
                if (bits == 0) bits = number(Meta.METADATA_KEY_BITS_PER_SAMPLE, "BITS")
            }
            var codec = h.codec.ifBlank { ext }
            if (rate == 0 || (h.codec.isEmpty() && ext in listOf("M4A", "MP4", "M4B", "WAV"))) {
                val x = MediaExtractor()
                try {
                    x.setDataSource(context, file.uri, null)
                    val f =
                        (0 until x.trackCount)
                            .map { x.getTrackFormat(it) }
                            .first {
                                it.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
                            }
                    rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    codec =
                        when (val mime = f.getString(MediaFormat.KEY_MIME)) {
                            "audio/mp4a-latm" -> "AAC"
                            "audio/raw",
                            "audio/mpeg" -> ext
                            else -> mime?.substringAfter('/')?.uppercase() ?: codec
                        }
                    if (f.containsKey("bits-per-sample")) bits = f.getInteger("bits-per-sample")
                } catch (_: Exception) {
                    /* Retriever fields remain usable. */
                } finally {
                    x.release()
                }
            }
            val text =
                sidecar
                    ?.let {
                        runCatching {
                                cr.openInputStream(it)?.bufferedReader()?.use { r -> r.readText() }
                            }
                            .getOrNull()
                    }
                    ?.takeIf { it.isNotBlank() } ?: h.embedded(rate)
            return Track(
                path,
                file.uri.toString(),
                path,
                folder,
                tag(Meta.METADATA_KEY_TITLE, "TITLE").ifBlank { File(path).nameWithoutExtension },
                artist,
                album,
                albumArtist,
                "$albumArtist\u001f$album".lowercase(),
                number(Meta.METADATA_KEY_CD_TRACK_NUMBER, "TRACKNUMBER"),
                number(Meta.METADATA_KEY_DISC_NUMBER, "DISCNUMBER"),
                number(Meta.METADATA_KEY_YEAR, "DATE"),
                tag(Meta.METADATA_KEY_GENRE, "GENRE"),
                tag(Meta.METADATA_KEY_DURATION, "DURATION_MS").toLongOrNull() ?: 0,
                file.added.takeIf { it > 0 } ?: System.currentTimeMillis(),
                stamp,
                codec,
                number(Meta.METADATA_KEY_BITRATE, "BITRATE") / 1000,
                rate,
                bits,
                h.gain("TRACK"),
                h.gain("ALBUM"),
                false,
                art?.toString(),
                sidecar?.toString(),
            ) to text
        } finally {
            m.release()
        }
    }
}
