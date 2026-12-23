package org.skepsun.kototoro.video.ui

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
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
    fun exactKeyVariesByWorkEpisodeStreamAndSubtitleAndNoRawIdentityIsStored() {
        val key = localSubtitleTimingKey("source-a", 3, 4, "https://example.invalid/stream?secret=123", original)
        assertEquals(64, key?.length)
        assertNotEquals(key, localSubtitleTimingKey("source-b", 3, 4, "https://example.invalid/stream?secret=123", original))
        assertNull(localSubtitleTimingKey(null, 3, 4, "https://example.invalid/stream?secret=123", original))
        assertEquals(key, localSubtitleTimingKey("source-a", 3, 4, "https://example.invalid/stream?secret=123", original))
        assertNotEquals(key, localSubtitleTimingKey("source-a", 3, 5, "https://example.invalid/stream?secret=123", original))
        assertNotEquals(key, localSubtitleTimingKey("source-a", 3, 4, "https://example.invalid/other", original))
        assertNotEquals(key, localSubtitleTimingKey("source-a", 9, 4, "https://example.invalid/stream?secret=123", original))
        assertNotEquals(key, localSubtitleTimingKey("source-a", 3, 4, "https://example.invalid/stream?secret=123", original.copy(bytes = byteArrayOf(1))))
        assertNull(localSubtitleTimingKey("source-a", null, 4, "https://example.invalid/stream", original))
        assertNull(localSubtitleTimingKey("source-a", 3, null, "https://example.invalid/stream", original))
        assertNull(localSubtitleTimingKey("source-a", 3, 4, null, original))
    }

    @Test
    fun equalUrlDifferentQualityOrHeadersNeverReuseOffsetScope() {
        val url = "https://example.invalid/stream"
        val first = subtitleStreamIdentity("source", url, 0, mapOf("Referer" to "a", "Cookie" to "b"), false, false)
        assertEquals(first, subtitleStreamIdentity("source", url, 0, mapOf("Cookie" to "b", "referer" to "a"), false, false))
        assertNotEquals(first, subtitleStreamIdentity("source", url, 1, mapOf("Referer" to "a", "Cookie" to "b"), false, false))
        assertNotEquals(first, subtitleStreamIdentity("source", url, 0, mapOf("Referer" to "a", "Cookie" to "c"), false, false))
        assertNotEquals(first, subtitleStreamIdentity("source", url, 0, mapOf("Referer" to "a", "Cookie" to "b"), false, true))
        assertEquals(64, first.length)
    }

    @Test
    fun originalExportRetainsValidatedSourceBytesWithoutChangingPlaybackBaseline() {
        val raw = original.copy(bytes = "legacy source bytes".encodeToByteArray())
        val timing = LocalSubtitleTiming(original, originalExport = raw).at(500)
        assertArrayEquals(raw.bytes, timing.exportAsset(adjusted = false).bytes)
        assertArrayEquals(original.bytes, timing.at(0).playbackAsset().bytes)
        assertNotEquals(raw.bytes.decodeToString(), timing.exportAsset(adjusted = true).bytes.decodeToString())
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
