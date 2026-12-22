package dev.echo.data.local

import android.content.Context
import android.graphics.*
import android.graphics.drawable.BitmapDrawable
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import coil.ImageLoader
import coil.decode.DataSource
import coil.fetch.*
import coil.request.Options
import coil.size.Dimension
import kotlinx.coroutines.*

data class Artwork(val uri: String, val fallback: String?, val stamp: String)

val Track.art
    get() = Artwork(uri, cover, stamp)
private val decodePool = Dispatchers.IO.limitedParallelism(2)
private val thumbs =
    object : LruCache<Artwork, Bitmap>(6 * 1024 * 1024) {
        override fun sizeOf(key: Artwork, value: Bitmap) = value.allocationByteCount
    }

internal fun artworkBytes() = thumbs.size().toLong()

internal fun clearArtwork() = thumbs.evictAll()

private fun decode(size: Int, read: (BitmapFactory.Options) -> Bitmap?): Bitmap? {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    read(options)
    val longest = maxOf(options.outWidth, options.outHeight)
    if (options.outWidth <= 0 || options.outHeight <= 0 || longest > 65536) return null
    // Android treats an unset sample size as one only inside the decoder.
    options.inSampleSize = 1
    while (longest / options.inSampleSize > size.coerceIn(64, 1440) * 2) options.inSampleSize *= 2
    options.inJustDecodeBounds = false
    return read(options)
}

private fun Artwork.load(context: Context, size: Int): Bitmap? {
    if (uri.startsWith("nav:")) {
        val ref = fallback ?: return null
        return runCatching {
                val data =
                    (context.applicationContext as dev.echo.Echo)
                        .server
                        .artwork(ref, stamp.takeIf { it.startsWith("page/") }.orEmpty())
                        ?: return null
                decode(size) { BitmapFactory.decodeByteArray(data, 0, data.size, it) }
            }
            .getOrNull()
    }
    val audio = Uri.parse(uri)
    fun open(location: Uri) =
        if (location.scheme == "file") java.io.File(requireNotNull(location.path)).inputStream()
        else context.contentResolver.openInputStream(location)
    val native =
        runCatching {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(context, audio)
                    retriever.embeddedPicture?.let { data ->
                        decode(size) { BitmapFactory.decodeByteArray(data, 0, data.size, it) }
                    }
                } finally {
                    retriever.release()
                }
            }
            .getOrNull()
    if (native != null) return native
    val tagged =
        runCatching {
                open(audio)
                    ?.use { CoverTags.read(it) }
                    ?.let { data ->
                        decode(size) { BitmapFactory.decodeByteArray(data, 0, data.size, it) }
                    }
            }
            .getOrNull()
    if (tagged != null) return tagged
    return fallback?.let { path ->
        runCatching {
                decode(size) { opts ->
                    open(Uri.parse(path))?.use { BitmapFactory.decodeStream(it, null, opts) }
                }
            }
            .getOrNull()
    }
}

suspend fun Artwork.bitmap(context: Context, size: Int): Bitmap? =
    withContext(decodePool) {
        if (size <= 256)
            thumbs.get(this@bitmap)?.let {
                return@withContext it
            }
        load(context, if (size <= 256) 256 else size)?.also {
            if (size <= 256) thumbs.put(this@bitmap, it)
        }
    }

class ArtworkFetcher : Fetcher.Factory<Artwork> {
    override fun create(data: Artwork, options: Options, imageLoader: ImageLoader) =
        object : Fetcher {
            override suspend fun fetch(): FetchResult? {
                val size = (options.size.width as? Dimension.Pixels)?.px?.coerceIn(64, 1440) ?: 768
                val bitmap = data.bitmap(options.context, size) ?: return null
                return DrawableResult(
                    BitmapDrawable(options.context.resources, bitmap),
                    true,
                    DataSource.DISK,
                )
            }
        }
}
