package dev.echo.data.remote

import java.io.*
import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal const val FREE_SPACE = 16L * 1024 * 1024

/** Never expose an unfinished download to the player. Keep a previous copy on failure. */
internal fun transfer(
    input: InputStream,
    tmp: File,
    expected: Long,
    room: () -> Long,
    progress: (Long) -> Unit,
): Long {
    if (expected == 0L) throw ServerFailure("The server returned an empty song.")
    if (expected > room() - FREE_SPACE) throw ServerFailure("Not enough free space.")
    var count = 0L
    var nextCheck = 0L
    val buf = ByteArray(65536)
    FileOutputStream(tmp).use { out ->
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            if (count >= nextCheck) {
                if (room() < FREE_SPACE)
                    throw ServerFailure("Storage is full. Free space and retry.")
                nextCheck = count + 1024 * 1024
            }
            if (expected > 0 && count + n > expected)
                throw ServerFailure("The downloaded size did not match the song.")
            progress(count)
            out.write(buf, 0, n)
            count += n
        }
        if (count == 0L || expected > 0 && count != expected)
            throw ServerFailure("The transfer was incomplete. Retry the song.")
        out.fd.sync()
    }
    progress(count)
    return count
}

internal fun publishAudio(tmp: File, target: File) {
    Files.move(
        tmp.toPath(),
        target.toPath(),
        StandardCopyOption.ATOMIC_MOVE,
        StandardCopyOption.REPLACE_EXISTING,
    )
}
