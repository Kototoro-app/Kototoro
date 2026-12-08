package org.skepsun.kototoro.reader.domain

import okio.ByteString.Companion.encodeUtf8
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test

class ReaderSuperResolutionQualityTest {

    @Test
    fun `default output quality remains 92`() {
        assertEquals(92, ReaderSuperResolutionManager.DEFAULT_OUTPUT_QUALITY)
        assertEquals(70, ReaderSuperResolutionManager.MIN_OUTPUT_QUALITY)
        assertEquals(100, ReaderSuperResolutionManager.MAX_OUTPUT_QUALITY)
    }

    @Test
    fun `normalizeOutputQuality clamps values into supported range`() {
        assertEquals(70, ReaderSuperResolutionManager.normalizeOutputQuality(0))
        assertEquals(70, ReaderSuperResolutionManager.normalizeOutputQuality(69))
        assertEquals(70, ReaderSuperResolutionManager.normalizeOutputQuality(70))
        assertEquals(85, ReaderSuperResolutionManager.normalizeOutputQuality(85))
        assertEquals(92, ReaderSuperResolutionManager.normalizeOutputQuality(92))
        assertEquals(100, ReaderSuperResolutionManager.normalizeOutputQuality(100))
        assertEquals(100, ReaderSuperResolutionManager.normalizeOutputQuality(150))
    }

    @Test
    fun `computeCacheHash preserves legacy key for default quality`() {
        val identity = listOf("/data/page.jpg", "12345", "67890")
        val legacyHash = (identity + listOf("SE", "-1"))
            .joinToString("\u0000")
            .encodeUtf8()
            .sha256()
            .hex()

        val defaultHash = ReaderSuperResolutionManager.computeCacheHash(
            sourceIdentity = identity,
            modelId = "SE",
            noiseLevel = -1,
            outputQuality = ReaderSuperResolutionManager.DEFAULT_OUTPUT_QUALITY,
        )

        assertEquals(legacyHash, defaultHash)
    }

    @Test
    fun `computeCacheHash separates non-default qualities and normalizes bounds`() {
        val identity = listOf("/data/page.jpg", "12345", "67890")
        val hash92 = ReaderSuperResolutionManager.computeCacheHash(identity, "SE", -1, 92)
        val hash85 = ReaderSuperResolutionManager.computeCacheHash(identity, "SE", -1, 85)
        val hash70 = ReaderSuperResolutionManager.computeCacheHash(identity, "SE", -1, 70)
        val hashClampedLow = ReaderSuperResolutionManager.computeCacheHash(identity, "SE", -1, 10)
        val hash100 = ReaderSuperResolutionManager.computeCacheHash(identity, "SE", -1, 100)
        val hashClampedHigh = ReaderSuperResolutionManager.computeCacheHash(identity, "SE", -1, 200)

        assertNotEquals(hash92, hash85)
        assertNotEquals(hash85, hash70)
        assertEquals(hash70, hashClampedLow)
        assertEquals(hash100, hashClampedHigh)
    }
}
