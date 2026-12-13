package org.skepsun.kototoro.reader.ui.compose

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SceneCoverFrameTest {
    @Test
    fun `cancelled backward drag pins the current bitmap up to the last subpixel`() {
        val extent = 1080f
        val anchor = 31
        val restingOffset = anchor * extent
        for (offset in listOf(restingOffset - 70f, restingOffset - 0.5f, Math.nextDown(restingOffset))) {
            assertEquals(anchor, sceneCoverPinnedSlot(anchor, offset, extent))
            assertTrue(advancedPagerZIndex(anchor - 1) > advancedPagerZIndex(anchor))
        }
        assertNull(sceneCoverPinnedSlot(anchor, restingOffset, extent))
    }

    @Test
    fun `forward movement cannot put the pinned page above the current one at the first subpixel`() {
        val extent = 1080f
        val anchor = 31
        val restingOffset = anchor * extent
        for (offset in listOf(Math.nextUp(restingOffset), restingOffset + 0.5f, restingOffset + 600f)) {
            assertEquals(anchor + 1, sceneCoverPinnedSlot(anchor, offset, extent))
            assertTrue(advancedPagerZIndex(anchor) > advancedPagerZIndex(anchor + 1))
        }
        // Draw can observe the target offset before the landing updates the anchor.
        assertEquals(anchor + 1, sceneCoverPinnedSlot(anchor, restingOffset + extent, extent))
        assertNull(sceneCoverPinnedSlot(anchor + 1, restingOffset + extent, extent))
    }

    @Test
    fun `a second turn pins the later visible slot even before the first turn settles`() {
        val extent = 1080f
        for (anchor in listOf(0, 5)) {
            assertEquals(3, sceneCoverPinnedSlot(anchor, Math.nextUp(2 * extent), extent))
            assertEquals(3, sceneCoverPinnedSlot(anchor, Math.nextDown(3 * extent), extent))
            assertEquals(3, sceneCoverPinnedSlot(anchor, 2.5f * extent, extent))
        }
    }

    @Test
    fun `unmeasured viewport has no pinned slot`() {
        assertNull(sceneCoverPinnedSlot(anchorSlot = 2, offsetPx = 0f, extentPx = 0f))
    }
}
