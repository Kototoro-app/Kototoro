package org.skepsun.kototoro.reader.translate.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.prefs.ReaderOcrQuality

class ReaderOcrQualityTest {
    @Test
    fun `small text enlargement stays bounded and fast mode preserves narrow strips`() {
        assertEquals(2.0, ReaderOcrQuality.DETAILED.pageScale(600, 900))
        assertEquals(1.0, ReaderOcrQuality.DETAILED.pageScale(1200, 16000))
        assertEquals(1.0, ReaderOcrQuality.BALANCED.pageScale(600, 900))
        assertEquals(0.5, ReaderOcrQuality.FAST.pageScale(3000, 2000))
        assertEquals(1.0, ReaderOcrQuality.FAST.pageScale(32, 100000))
        assertEquals(1.0, ReaderOcrQuality.FAST.pageScale(-1, -1))
    }
}
