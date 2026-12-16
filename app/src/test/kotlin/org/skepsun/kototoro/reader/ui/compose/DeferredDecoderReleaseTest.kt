package org.skepsun.kototoro.reader.ui.compose

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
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
    fun `close during a decode waits for that decode to finish`() {
        var releases = 0
        val guard = DeferredDecoderRelease { releases++ }

        val result = guard.decode {
            guard.close()
            assertEquals(0, releases)
            "tile"
        }

        assertEquals("tile", result)
        assertEquals(1, releases)
    }

    @Test
    fun `release happens once after the last of several decodes`() {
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
    fun `decode after close is a cancellation and never touches the decoder`() {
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
