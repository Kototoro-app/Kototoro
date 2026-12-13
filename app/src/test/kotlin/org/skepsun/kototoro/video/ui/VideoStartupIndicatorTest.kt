package org.skepsun.kototoro.video.ui

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class VideoStartupIndicatorTest {
    private var visible = false
    private val indicator = VideoStartupIndicator { visible = it }

    @Test
    fun `resolver hands off to engine without hiding during initial buffering`() = runBlocking {
        indicator.launchResolution(this) {
            assertTrue(visible)
            indicator.load { assertTrue(visible) }
        }.join()
        assertTrue(visible)
        indicator.finishLoad(ready = true)
        assertFalse(visible)
        // Subsequent reloads (e.g. external subtitles) are not startup.
        indicator.launchResolution(this) {
            indicator.load { assertFalse(visible) }
        }.join()
    }

    @Test
    fun `first playable mirror can be ready while other links are still resolving`() = runBlocking {
        val handedOff = CompletableDeferred<Unit>()
        val mirrors = indicator.launchResolution(this) {
            indicator.load { handedOff.complete(Unit) }
            awaitCancellation()
        }
        handedOff.await()
        indicator.finishLoad(ready = true)
        assertFalse(visible)
        mirrors.cancelAndJoin()
        assertFalse(visible)
    }

    @Test
    fun `cancelled resolver cannot clear its successor and missing links leave no spinner`() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val old = indicator.launchResolution(this) {
            started.complete(Unit)
            awaitCancellation()
        }
        started.await()
        indicator.launchResolution(this) {
            old.cancelAndJoin()
            assertTrue(visible)
        }.join()
        assertFalse(visible)
    }

    @Test
    fun `failure clears indicator but a retry can start it again`() = runBlocking {
        indicator.load { assertTrue(visible) }
        indicator.finishLoad()
        assertFalse(visible)
        indicator.launchResolution(this) {
            assertTrue(visible)
            indicator.load {}
        }.join()
        assertTrue(visible)
        indicator.finishLoad()
        assertFalse(visible)
    }

    @Test
    fun `synchronous load failure does not leave a stale indicator`() {
        assertThrows(IllegalStateException::class.java) {
            indicator.load { error("invalid source") }
        }
        assertFalse(visible)
    }

    @Test
    fun `rebuffering after startup is visible until the engine leaves buffering`() {
        indicator.load {}
        indicator.setBuffering(true)
        indicator.finishLoad(ready = true)
        assertTrue(visible)
        indicator.setBuffering(false)
        assertFalse(visible)
        indicator.setBuffering(true)
        assertTrue(visible)
        indicator.setBuffering(false)
        assertFalse(visible)
    }
}
