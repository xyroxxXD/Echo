package dev.echo

import dev.echo.data.remote.*
import java.io.*
import java.util.concurrent.CancellationException
import org.junit.*
import org.junit.Assert.*
import org.junit.rules.TemporaryFolder

class TransferTest {
    @get:Rule val folder = TemporaryFolder()
    private val enoughSpace = { Long.MAX_VALUE }

    @Test
    fun atomicPublicationAndProgress() {
        val tmp = folder.newFile("partial")
        val audio = folder.newFile("track")
        val payload = ByteArray(150000) { it.toByte() }
        val events = mutableListOf<Long>()
        val count =
            transfer(payload.inputStream(), tmp, payload.size.toLong(), enoughSpace) {
                events.add(it)
            }
        assertEquals(0L, audio.length())
        publishAudio(tmp, audio)
        assertFalse(tmp.exists())
        assertArrayEquals(payload, audio.readBytes())
        assertEquals(count, events.last())
        assertTrue(events.zipWithNext().all { it.first < it.second })
    }

    @Test
    fun rejectsTruncationAndStorageFailure() {
        val tmp = folder.newFile("partial")
        val input = byteArrayOf(11, 12)
        for (size in listOf(0L, 1L, 3L)) assertThrows(ServerFailure::class.java) {
            transfer(input.inputStream(), tmp, size, enoughSpace) {}
        }
        assertThrows(ServerFailure::class.java) { transfer(input.inputStream(), tmp, 2, { 0L }) {} }
        assertThrows(CancellationException::class.java) {
            transfer(input.inputStream(), tmp, 2, enoughSpace) { throw CancellationException() }
        }
        assertEquals(2L, transfer(input.inputStream(), tmp, -1, enoughSpace) {})
    }
}
