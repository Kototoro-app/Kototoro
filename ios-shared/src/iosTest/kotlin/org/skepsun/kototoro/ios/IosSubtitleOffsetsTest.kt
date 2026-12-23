package org.skepsun.kototoro.ios

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class IosSubtitleOffsetsTest {
    @Test
    fun identityIsExactAndOnlyDigestIsStored() {
        val parts = listOf("source", "titleID", "episode1", "https://stream.invalid/token", "subtitlehash")
        val key = assertNotNull(IosSubtitleOffsets.key(parts))
        assertNotEquals(key, IosSubtitleOffsets.key(parts.toMutableList().apply { this[2] = "episode2" }))
        assertNotEquals(key, IosSubtitleOffsets.key(parts.toMutableList().apply { this[3] += "2" }))
        assertNotEquals(key, IosSubtitleOffsets.key(parts.toMutableList().apply { this[4] += "2" }))
        assertNotEquals(IosSubtitleOffsets.key(listOf("ab", "c")), IosSubtitleOffsets.key(listOf("a", "bc")))
        assertNull(IosSubtitleOffsets.key(listOf("source", "")))
        val offsets = IosSubtitleOffsets.decode("")
        offsets.remember(key, 500)
        assertFalse(offsets.encode().contains("stream.invalid"))
        val restored = IosSubtitleOffsets.decode(offsets.encode())
        assertEquals(500L, restored.offset(key))
        restored.remember(key, 0)
        assertEquals("", restored.encode())
    }

    @Test
    fun malformedAndExcessEntriesAreBounded() {
        val offsets = IosSubtitleOffsets.decode("not-a-key\t500\n")
        for (index in 0..128) {
            offsets.remember(assertNotNull(IosSubtitleOffsets.key(listOf(index.toString()))), -100)
        }
        assertEquals(128, offsets.encode().lines().size)
        assertEquals(0L, offsets.offset(assertNotNull(IosSubtitleOffsets.key(listOf("0")))))
        assertEquals(-100L, offsets.offset(assertNotNull(IosSubtitleOffsets.key(listOf("128")))))
        offsets.remember(assertNotNull(IosSubtitleOffsets.key(listOf("oversized"))), 600_001)
        assertEquals(128, offsets.encode().lines().size)
        assertEquals("", IosSubtitleOffsets.decode("x".repeat(16_385)).encode())
    }
}
