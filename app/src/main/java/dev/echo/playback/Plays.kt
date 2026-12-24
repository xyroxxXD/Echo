package dev.echo.playback

private const val LONG_PLAY_MS = 240_000L
private const val UNKNOWN_LENGTH_MS = 30_000L

/** Audio that must be heard before a song counts as played: half of it, or four minutes. */
fun playThreshold(duration: Long): Long =
    if (duration <= 0) UNKNOWN_LENGTH_MS else minOf(duration / 2, LONG_PLAY_MS)

/**
 * Adds up how much of the current queue item was really heard, so songs skipped early never reach
 * Most Played, Wrapped or the mixes. Seeking adds nothing, because only elapsed playback counts.
 */
class PlayMeter {
    private var heard = 0L
    private var counted = false

    fun reset() {
        heard = 0
        counted = false
    }

    /** Adds [step] ms of heard audio. True exactly once per item, when it becomes a play. */
    fun add(step: Long, duration: Long): Boolean {
        if (counted || step <= 0) return false
        heard += step
        counted = heard >= playThreshold(duration)
        return counted
    }
}
