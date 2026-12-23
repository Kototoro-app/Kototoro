package org.skepsun.kototoro.video.ui

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.net.subtitle.SubtitleAsset
import org.skepsun.kototoro.core.net.subtitle.normalizeSubtitleAsset

class LocalSubtitleTimingTest {
    private val original = normalizeSubtitleAsset(SubtitleAsset(
        "test.srt",
        "1\n00:00:01,000 --> 00:00:02,000\nText\n".encodeToByteArray(),
    ))

    @Test
    fun rapidTargetUsesPendingValueRatherThanCommittedOffsetAndClamps() {
        val first = LocalSubtitleTiming.target(0, null, 100)
        val second = LocalSubtitleTiming.target(0, first, 500)
        assertEquals(600L, second)
        assertEquals(500L, LocalSubtitleTiming.target(0, second, -100))
        assertEquals(0L, LocalSubtitleTiming.target(300, second, null))
        assertEquals(600_000L, LocalSubtitleTiming.target(599_900, null, 500))
        assertEquals(-600_000L, LocalSubtitleTiming.target(-599_900, null, -500))
    }

    @Test
    fun adjustmentsAlwaysRegenerateFromImmutableBaselineAndResetRestoresIt() {
        val baseline = LocalSubtitleTiming(original)
        val delayed = baseline.at(500)
        assertTrue(delayed.playbackAsset().bytes.decodeToString().contains("00:00:01,500 --> 00:00:02,500"))
        val earlier = delayed.at(-100)
        assertTrue(earlier.playbackAsset().bytes.decodeToString().contains("00:00:00,900 --> 00:00:01,900"))
        assertArrayEquals(original.bytes, earlier.at(0).playbackAsset().bytes)
        assertArrayEquals(original.bytes, delayed.exportAsset(adjusted = false).bytes)
        assertEquals("test.srt", delayed.exportAsset(adjusted = false).fileName)
        val adjusted = delayed.exportAsset(adjusted = true)
        assertNotEquals(original.fileName, adjusted.fileName)
        assertArrayEquals(delayed.playbackAsset().bytes, adjusted.bytes)
    }
}
