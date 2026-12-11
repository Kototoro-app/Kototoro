package org.skepsun.kototoro.reader.ui.compose

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AdvancedPagerFrameTest {

    @Test
    fun `canceled backward turn never displaces the underlying page including the final pixel`() {
        // The same logical frames cover LTR and vertical. RTL mirrors both placement and pinning.
        for (isReversed in listOf(false, true)) {
            val sign = if (isReversed) -1f else 1f
            val settled = 3
            val previous = settled - 1
            for (fraction in listOf(-0.18f, -0.02f, -0.0008f, 0f)) {
                val nativeSettledOffset = -fraction * sign
                val settledPin = advancedPagerPinOffset(settled, settled, settled, fraction, true, isReversed)
                assertEquals(0f, nativeSettledOffset + settledPin, 0.000001f)
                // Only the earlier slot moves, and is in front in both physical directions.
                val previousPin = advancedPagerPinOffset(previous, settled, settled, fraction, true, isReversed)
                assertEquals(0f, previousPin)
                assertTrue(advancedPagerZIndex(previous) > advancedPagerZIndex(settled))
            }
            // Model the flash: if the layer reused a stale composed pin, the final native
            // placement would be at zero but the displayed page would still be shifted.
            val released = advancedPagerPinOffset(settled, settled, settled, -0.18f, true, isReversed)
            assertTrue(kotlin.math.abs(released) > 0.1f)
            assertEquals(0f, advancedPagerPinOffset(settled, settled, settled, 0f, false, isReversed))
        }
    }

    @Test
    fun `cover keeps its direction when the pager current page crosses the midpoint`() {
        val settled = 3
        val previous = 2
        val next = 4
        // Just past halfway backwards: the offset is now positive relative to the previous page.
        assertEquals(-0.55f, advancedPagerPinOffset(settled, settled, previous, 0.45f, true, false), 0.000001f)
        assertEquals(0f, advancedPagerPinOffset(previous, settled, previous, 0.45f, true, false))
        // Going forwards still lets the earlier page move over the pinned next page.
        assertEquals(-0.45f, advancedPagerPinOffset(next, settled, next, -0.45f, true, false))
        assertEquals(0f, advancedPagerPinOffset(settled, settled, next, -0.45f, true, false))
        assertTrue(advancedPagerZIndex(settled) > advancedPagerZIndex(next))
    }

    @Test
    fun `a quick second drag rebases onto the completed spread before the effect catches up`() {
        assertEquals(-0.12f, advancedPagerPinOffset(2, 3, 2, -0.12f, true, false), 0.000001f)
        assertEquals(0f, advancedPagerPinOffset(3, 3, 2, -0.12f, true, false))
    }
}
