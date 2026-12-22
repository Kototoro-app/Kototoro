package org.skepsun.kototoro.bookmarks.ui.compose

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test

class BookmarkGridCellsTest {

    @Test
    fun `bookmark grid cells compute column counts and distribute exact pixel widths`() {
        val density = Density(2.625f)
        val spacingPx = with(density) { 6.dp.roundToPx() }
        val availableSize = 1048
        val cells = BookmarkGridCells(itemWidth = 104.dp)

        val sizes = with(cells) {
            density.calculateCrossAxisCellSizes(availableSize, spacingPx)
        }
        val expectedColumns = bookmarkGridColumns(
            availableWidth = with(density) { availableSize.toDp() },
            itemWidth = 104.dp,
            spacing = with(density) { spacingPx.toDp() },
        )
        assertEquals(expectedColumns, sizes.size)
        assertEquals(3, sizes.size)
        assertEquals(availableSize - spacingPx * (sizes.size - 1), sizes.sum())
    }

    @Test
    fun `bookmark grid cells clamp narrow viewports to a single column and implement value equality`() {
        val density = Density(2f)
        val sizes = with(BookmarkGridCells(itemWidth = 120.dp)) {
            density.calculateCrossAxisCellSizes(availableSize = 180, spacing = 12)
        }
        assertEquals(listOf(180), sizes)
        assertEquals(BookmarkGridCells(104.dp), BookmarkGridCells(104.dp))
        assertNotEquals(BookmarkGridCells(104.dp), BookmarkGridCells(120.dp))
    }
}
