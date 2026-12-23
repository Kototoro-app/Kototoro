package org.skepsun.kototoro.download.ui.worker

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class OrderedDownloadWindowTest {

    private val limits = DownloadWindowLimits(concurrency = 3, maxPending = 6, readAheadBytes = 1_000)

    @Test
    fun `pieces finishing out of order are consumed in order within the concurrency limit`() = runTest {
        var running = 0
        var peak = 0
        val consumed = mutableListOf<Int>()

        loadInOrder(
            0..19, { limits },
            load = { index ->
                peak = maxOf(peak, ++running)
                delay(if (index % 3 == 0) 90 else 10)
                running--
                byteArrayOf(index.toByte())
            },
        ) { index, bytes ->
            assertEquals(index.toByte(), bytes.single())
            consumed += index
        }

        assertEquals((0..19).toList(), consumed)
        assertEquals(3, peak)
    }

    @Test
    fun `a slow piece does not idle the other slots`() = runTest {
        // In batches of three this takes 100 + 10 + 10 + 10.
        loadInOrder(
            0..11, { limits },
            load = { index -> ByteArray(1).also { delay(if (index == 0) 100 else 10) } },
        ) { _, _ -> }

        assertEquals(120, currentTime)
    }

    @Test
    fun `read ahead stops at the pending limit`() = runTest {
        assertEquals(6, startedWhileFirstIsStuck(limits, pieceSize = 1))
    }

    @Test
    fun `read ahead stops at the byte limit`() = runTest {
        // Pieces 1 and 2 already hold 1200 bytes.
        assertEquals(3, startedWhileFirstIsStuck(limits, pieceSize = 600))
        // They hold 800, so both free slots are filled once more.
        assertEquals(5, startedWhileFirstIsStuck(limits, pieceSize = 400))
    }

    @Test
    fun `without read ahead only the next three pieces are requested`() = runTest {
        assertEquals(3, startedWhileFirstIsStuck(limits.withoutReadAhead(), pieceSize = 1))
    }

    private suspend fun kotlinx.coroutines.test.TestScope.startedWhileFirstIsStuck(
        limits: DownloadWindowLimits,
        pieceSize: Int,
    ): Int {
        var started = 0
        val gate = CompletableDeferred<Unit>()
        val job = launch {
            loadInOrder(
                0..19, { limits },
                load = { index ->
                    started++
                    if (index == 0) gate.await()
                    ByteArray(pieceSize)
                },
            ) { _, _ -> }
        }
        advanceUntilIdle()
        val result = started
        gate.complete(Unit)
        job.join()
        assertEquals(20, started)
        return result
    }

    @Test
    fun `pieces before a failed one are kept and nothing new is started`() = runTest {
        val started = mutableListOf<Int>()
        val consumed = mutableListOf<Int>()

        val error = runCatching {
            loadInOrder(
                0..19, { limits },
                load = { index ->
                    started += index
                    if (index == 2) throw IOException("broken")
                    delay(50)
                    ByteArray(1)
                },
            ) { index, _ -> consumed += index }
        }.exceptionOrNull()

        assertEquals("broken", error?.message)
        assertEquals(listOf(0, 1), consumed)
        assertEquals(listOf(0, 1, 2), started)
    }

    @Test
    fun `cancelling stops every running piece`() = runTest {
        var stopped = 0
        val job = launch {
            loadInOrder(
                0..9, { limits },
                load = { try { awaitCancellation() } finally { stopped++ } },
            ) { _, _ -> }
        }
        advanceUntilIdle()
        job.cancel()
        job.join()

        assertTrue(job.isCancelled)
        assertEquals(3, stopped)
    }

    @Test
    fun `lowered limits apply to a running download`() = runTest {
        var current = limits
        var running = 0
        val runningPerPiece = mutableListOf<Int>()
        loadInOrder(
            0..11, { current },
            load = {
                runningPerPiece += ++running
                delay(10)
                running--
                ByteArray(1)
            },
        ) { index, _ -> if (index == 2) current = DownloadWindowLimits(1, 1, 0) }

        assertEquals(3, runningPerPiece.max())
        assertEquals(listOf(1, 1, 1), runningPerPiece.takeLast(3))
    }

    @Test
    fun `many downloads share the connections and give up reading ahead`() = runTest {
        val load = VideoDownloadLoad()
        suspend fun sharedBy(downloads: Int): DownloadWindowLimits =
            if (downloads == 0) load.share(limits) else load.track { sharedBy(downloads - 1) }

        assertEquals(limits, sharedBy(1))
        assertEquals(limits, sharedBy(2))
        assertEquals(limits.withoutReadAhead(), sharedBy(4))
        assertEquals(2, sharedBy(5).concurrency)
        assertEquals(1, sharedBy(7).concurrency)
        assertEquals(1, sharedBy(20).concurrency)
        for (downloads in 1..12) assertTrue(downloads * sharedBy(downloads).concurrency <= 12, "$downloads")
        runCatching { load.track { error("failed") } }
        assertEquals(limits, load.share(limits))
    }

    @Test
    fun `nothing is loaded for an empty range`() = runTest {
        loadInOrder(5 until 5, { limits }, load = { error("unexpected") }) { _, _ -> error("unexpected") }
    }
}
