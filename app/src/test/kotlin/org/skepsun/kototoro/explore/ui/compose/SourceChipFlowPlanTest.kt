package org.skepsun.kototoro.explore.ui.compose

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SourceChipFlowPlanTest {

    private fun plan(
        widths: List<Int>,
        maxWidth: Int = 100,
        maxLines: Int = 2,
        groupStarts: Set<Int> = emptySet(),
        expandWidth: (Int) -> Int = { 20 },
        collapseWidth: Int? = null,
        measured: MutableList<Int>? = null,
    ) = planSourceChipFlow(
        count = widths.size,
        chipWidth = { index ->
            measured?.add(index)
            widths[index]
        },
        startsGroup = { it in groupStarts },
        maxWidth = maxWidth,
        spacing = 10,
        maxLines = maxLines,
        expandToggleWidth = expandWidth,
        collapseToggleWidth = collapseWidth,
    )

    @Test
    fun `everything that fits two lines is shown without a toggle`() {
        // 40+10+40 = 90 per line.
        val result = plan(List(4) { 40 })
        assertEquals(0, result.hiddenCount)
        assertNull(result.toggle)
        assertEquals(listOf(0, 0, 1, 1), result.chips.map { it.line })
    }

    @Test
    fun `toggle fits after making space on the second line`() {
        // Lines: [30 30 30] [30 30 30] + 3 more; "+3" (20 wide) needs 10+20 after the last kept chip.
        val result = plan(List(9) { 30 }, maxWidth = 120)
        // 30+10+30+10+30 = 110; toggle would end at 140 > 120, so one chip on line 2 makes way: kept 5, hidden 4.
        assertEquals(5, result.chips.size)
        assertEquals(4, result.hiddenCount)
        assertEquals(SourceChipSlot(1, 80), result.toggle)
    }

    @Test
    fun `hidden count includes chips dropped to make room for the toggle`() {
        // Each chip fills a whole line, so the toggle replaces the second one entirely.
        val result = plan(List(5) { 100 })
        assertEquals(1, result.chips.size)
        assertEquals(4, result.hiddenCount)
        assertEquals(SourceChipSlot(1, 0), result.toggle)
        assertEquals(5, result.chips.size + result.hiddenCount)
    }

    @Test
    fun `toggle width follows the hidden count`() {
        // A wider "+N" for two-digit counts can push one more chip off the line.
        val widths = List(20) { 25 }
        val narrow = plan(widths, maxWidth = 100, expandWidth = { 20 })
        val wide = plan(widths, maxWidth = 100, expandWidth = { if (it >= 10) 40 else 20 })
        assertEquals(widths.size, narrow.chips.size + narrow.hiddenCount)
        assertEquals(widths.size, wide.chips.size + wide.hiddenCount)
        assertEquals(15, narrow.hiddenCount)
        assertEquals(16, wide.hiddenCount)
        assertTrue(wide.toggle!!.x + 40 <= 100)
    }

    @Test
    fun `collapsed flow measures only up to the first chip past the limit`() {
        val measured = mutableListOf<Int>()
        plan(List(200) { 45 }, measured = measured)
        assertEquals(listOf(0, 1, 2, 3, 4), measured)
    }

    @Test
    fun `group starts break the line and count towards the limit`() {
        val result = plan(List(4) { 20 }, groupStarts = setOf(2))
        assertEquals(listOf(0, 0, 1, 1), result.chips.map { it.line })
        val overflow = plan(List(6) { 20 }, groupStarts = setOf(2, 4))
        assertEquals(6, overflow.chips.size + overflow.hiddenCount)
        assertTrue(overflow.toggle!!.line < 2)
    }

    @Test
    fun `long names are capped at the line width`() {
        val result = plan(listOf(500, 30))
        assertEquals(listOf(0, 1), result.chips.map { it.line })
        assertEquals(0, result.hiddenCount)
    }

    @Test
    fun `expanded flow shows everything and ends with the collapse toggle`() {
        val result = plan(List(9) { 30 }, maxWidth = 120, maxLines = Int.MAX_VALUE, collapseWidth = 40)
        assertEquals(9, result.chips.size)
        assertEquals(0, result.hiddenCount)
        // Last line holds 3 chips ending at 110, so the toggle wraps onto a new line.
        assertEquals(SourceChipSlot(3, 0), result.toggle)
    }

    @Test
    fun `a toggle wider than the line still leaves a valid plan`() {
        val result = plan(List(3) { 100 }, maxLines = 1, expandWidth = { 300 })
        assertEquals(0, result.chips.size)
        assertEquals(3, result.hiddenCount)
        assertEquals(SourceChipSlot(0, 0), result.toggle)
    }
}
