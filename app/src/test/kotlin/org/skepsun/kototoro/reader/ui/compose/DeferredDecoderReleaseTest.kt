package org.skepsun.kototoro.reader.ui.compose

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.coroutines.cancellation.CancellationException

class DeferredDecoderReleaseTest {

    @Test
    fun `close without running decodes releases once`() {
        var releases = 0
        val guard = DeferredDecoderRelease { releases++ }

        guard.close()
        guard.close()

        assertEquals(1, releases)
    }

    @Test
    fun `stale tile that arrives after close is cancelled without touching the decoder`() {
        var releases = 0
        var decoded = false
        val guard = DeferredDecoderRelease { releases++ }
        guard.close()

        assertThrows<CancellationException> {
            guard.decode { decoded = true }
        }

        assertFalse(decoded)
        assertEquals(1, releases)
    }

    @Test
    fun `close during a decode on another thread waits for it and cancels later tiles`() {
        val releases = AtomicInteger()
        val guard = DeferredDecoderRelease { releases.incrementAndGet() }
        val decodeStarted = CountDownLatch(1)
        val finishDecode = CountDownLatch(1)
        var result: String? = null

        val worker = thread {
            result = guard.decode {
                decodeStarted.countDown()
                assertTrue(finishDecode.await(5, TimeUnit.SECONDS))
                "tile"
            }
        }
        assertTrue(decodeStarted.await(5, TimeUnit.SECONDS))

        guard.close()
        assertEquals(0, releases.get())
        assertThrows<CancellationException> {
            guard.decode { "stale tile" }
        }
        assertEquals(0, releases.get())

        finishDecode.countDown()
        worker.join(5_000)

        assertFalse(worker.isAlive)
        assertEquals("tile", result)
        assertEquals(1, releases.get())
    }

    @Test
    fun `release runs once when it is triggered from a nested decode on the same thread`() {
        var releases = 0
        val guard = DeferredDecoderRelease { releases++ }

        guard.decode {
            guard.decode {
                guard.close()
            }
            assertEquals(0, releases)
        }

        assertEquals(1, releases)
    }

    @Test
    fun `a failed decode still releases a closed decoder`() {
        var releases = 0
        val guard = DeferredDecoderRelease { releases++ }

        assertThrows<IllegalStateException> {
            guard.decode {
                guard.close()
                error("decode failed")
            }
        }

        assertEquals(1, releases)
    }
}
