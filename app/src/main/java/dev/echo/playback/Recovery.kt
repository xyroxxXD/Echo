package dev.echo.playback

enum class Recovery {
    RETRY,
    SKIP,
    STOP,
}

const val RETRY_LIMIT = 3
const val SKIP_LIMIT = 5

/**
 * What to do after the current item fails. A dropped stream is retried in place and then stops,
 * since skipping would only run through the queue without a connection. A file that cannot be
 * played is skipped, up to [SKIP_LIMIT] in a row.
 */
fun recovery(
    playing: Boolean,
    connection: Boolean,
    retries: Int,
    skips: Int,
    hasNext: Boolean,
): Recovery =
    when {
        !playing -> Recovery.STOP
        connection -> if (retries < RETRY_LIMIT) Recovery.RETRY else Recovery.STOP
        hasNext && skips < SKIP_LIMIT -> Recovery.SKIP
        else -> Recovery.STOP
    }
