package dev.echo.playback

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.*
import dev.echo.data.remote.*
import java.io.*

/** DefaultDataSource handles local files. The fallback accepts only Echo's opaque IDs. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class ServerSource(private val server: Navidrome) : BaseDataSource(true) {
    private var uri: Uri? = null
    private var stream: InputStream? = null
    private var remaining = C.LENGTH_UNSET.toLong()

    override fun getUri() = uri

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        val ref = dataSpec.uri.toString()
        if (dataSpec.uri.scheme != "nav") throw IOException("Unsupported media source")
        try {
            val local = server.offlineFile(ref)
            if (local != null) {
                val input = local.inputStream()
                stream = input
                val size = input.channel.size()
                if (dataSpec.position > size) throw EOFException()
                input.channel.position(dataSpec.position)
                remaining =
                    (size - dataSpec.position).let {
                        if (dataSpec.length >= 0) minOf(it, dataSpec.length) else it
                    }
                uri = dataSpec.uri
                transferStarted(dataSpec)
                return remaining
            }
            val response = server.media(ref, "stream", dataSpec.position)
            val body = requireNotNull(response.body)
            val input = body.byteStream()
            stream = input
            val skip =
                if (response.code == 206) {
                    val start =
                        response
                            .header("Content-Range")
                            ?.substringAfter("bytes ")
                            ?.substringBefore('-')
                            ?.toLongOrNull()
                    if (start != dataSpec.position) throw IOException("Invalid media range")
                    0L
                } else dataSpec.position
            skipFully(input, skip)
            remaining =
                when {
                    dataSpec.length >= 0 -> dataSpec.length
                    body.contentLength() >= 0 -> (body.contentLength() - skip).coerceAtLeast(0)
                    else -> C.LENGTH_UNSET.toLong()
                }
            uri = dataSpec.uri
            transferStarted(dataSpec)
            return remaining
        } catch (e: Exception) {
            close()
            throw IOException(safeError(e))
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        val n =
            try {
                requireNotNull(stream)
                    .read(
                        buffer,
                        offset,
                        if (remaining < 0) length else minOf(length.toLong(), remaining).toInt(),
                    )
            } catch (e: IOException) {
                throw IOException("Audio connection interrupted")
            }
        if (n < 0) {
            if (remaining > 0) throw EOFException("Incomplete audio")
            return C.RESULT_END_OF_INPUT
        }
        if (remaining >= 0) remaining -= n
        bytesTransferred(n)
        return n
    }

    override fun close() {
        try {
            stream?.close()
        } finally {
            stream = null
            if (uri != null) {
                uri = null
                transferEnded()
            }
        }
    }
}

internal fun skipFully(input: InputStream, length: Long) {
    var left = length
    while (left > 0) {
        val skipped = input.skip(left)
        if (skipped > 0) left -= skipped else if (input.read() < 0) throw EOFException() else left--
    }
}
