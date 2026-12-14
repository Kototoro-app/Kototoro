package org.skepsun.kototoro.explore.ui.compose

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SourceChipFlowPlanTest {
    @Test
    fun `confirmed empty stays visible when three columns leave no room for a label`() {
        val cell = sourceChipCellWidth(width = 337, spacing = 8, columns = 3)
        val remaining = cell - 46 - 32 // icon, spacing and padding, then reserved title width
        assertEquals(EmptySourceMarker.TINT, emptySourceMarker(true, remaining, 44))
        assertEquals(EmptySourceMarker.TINT, emptySourceMarker(true, remaining - 18, 24)) // pinned
        assertEquals(EmptySourceMarker.LABEL, emptySourceMarker(true, remaining, remaining))
        assertEquals(EmptySourceMarker.NONE, emptySourceMarker(false, remaining, 44))
        assertEquals(EmptySourceMarker.NONE, emptySourceMarker(false, remaining, 24))
    }

    @Test
    fun `wide icon rows retain the same collapse and expand rules`() {
        val collapsed = planSourceChipRows(listOf(5, 12), 7, 2, false)
        assertEquals(5, collapsed.hiddenCount)
        assertEquals(listOf(5, 7), collapsed.rows.map { it.end - it.start })
        assertEquals(0, planSourceChipRows(listOf(5, 12), 7, 2, true).hiddenCount)
    }

    @Test
    fun `compact grid has three equal cells even at widths that do not divide evenly`() {
        val width = 337
        val columns = sourceChipColumnCount(width, spacing = 8, minCell = 104)
        assertEquals(3, columns)
        val cell = sourceChipCellWidth(width, spacing = 8, columns)
        assertEquals(107, cell)
        assertTrue(cell * columns + 16 <= width)
    }

    @Test
    fun `narrow widths and scaled text reduce the number of columns`() {
        assertEquals(2, sourceChipColumnCount(320, 8, 104))
        assertEquals(2, sourceChipColumnCount(360, 8, 156))
        assertEquals(1, sourceChipColumnCount(300, 8, 156))
    }

    @Test
    fun `header toggle does not take a slot in either collapsed row`() {
        val plan = planSourceChipRows(listOf(9), columns = 3, collapsedLines = 2, expanded = false)
        assertEquals(listOf(SourceChipRowSlice(0, 0, 3), SourceChipRowSlice(0, 3, 6)), plan.rows)
        assertEquals(3, plan.hiddenCount)
        assertTrue(plan.canToggle)
    }

    @Test
    fun `groups start on separate rows and empty groups do not consume rows`() {
        val groups = listOf(1, 0, 4, 2)
        val collapsed = planSourceChipRows(groups, columns = 3, collapsedLines = 2, expanded = false)
        assertEquals(listOf(SourceChipRowSlice(0, 0, 1), SourceChipRowSlice(2, 0, 3)), collapsed.rows)
        assertEquals(3, collapsed.hiddenCount)
        val full = planSourceChipRows(groups, columns = 3, collapsedLines = 2, expanded = true)
        assertEquals(listOf(0, 2, 2, 3), full.rows.map { it.groupIndex })
        assertTrue(full.canToggle)
        assertEquals(0, full.hiddenCount)
    }

    @Test
    fun `single-column mode keeps the selected collapsed row limit and source order`() {
        val plan = planSourceChipRows(listOf(2, 2), columns = 1, collapsedLines = 3, expanded = false)
        assertEquals(listOf(SourceChipRowSlice(0, 0, 1), SourceChipRowSlice(0, 1, 2), SourceChipRowSlice(1, 0, 1)), plan.rows)
        assertEquals(1, plan.hiddenCount)
    }

    @Test
    fun `nothing to expand or collapse when all sources fit`() {
        for (expanded in listOf(false, true)) {
            assertFalse(planSourceChipRows(listOf(6), 3, 2, expanded).canToggle)
            assertFalse(planSourceChipRows(emptyList(), 3, 2, expanded).canToggle)
        }
    }
}
