package dev.echo.data.repository

import dev.echo.data.local.Track
import dev.echo.playback.Now
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

interface PlaybackRepository {
    val connected: StateFlow<Boolean>
    val state: StateFlow<Now>

    /** One-off messages from playback, such as a skipped file. */
    val notices: Flow<String>

    suspend fun connect()

    fun play(tracks: List<Track>, index: Int = 0, shuffle: Boolean = false)

    fun toggle()

    fun next()

    fun previous()

    fun seek(time: Long)

    fun shuffle()

    fun repeat()

    val peaks: StateFlow<Float>
    val spectrum: StateFlow<List<Float>>

    fun sleep(minutes: Int)

    fun until(epoch: Long)

    fun repeatTimes(times: Int)

    fun insert(items: List<Track>)

    fun setQueueSpeed(steps: Int)

    fun switchQueue(name: String)

    fun dropQueue(name: String)

    fun loop(action: LoopAction)

    /** Loop between two points picked on the timeline; an end of null leaves B open. */
    fun loopBetween(start: Long, end: Long?)

    fun queue(items: List<Track>, next: Boolean)

    fun move(a: Int, b: Int)

    fun remove(index: Int)

    fun jump(index: Int)

    /** Loads the queue saved in the database into an empty player, e.g. after a restore. */
    fun resumeSaved()
}

enum class LoopAction {
    START,
    END,
    CLEAR,
}
