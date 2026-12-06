package org.skepsun.kototoro.search.ui.compose

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class SearchTopBarCollapsePolicyTest {

    @Test
    fun `pinned navigation keeps top bar expanded on scroll and resets prior collapse`() {
        assertEquals(
            0f,
            updateSearchTopBarCollapseOffset(
                currentOffsetPx = 0f,
                consumedDeltaY = -80f,
                maxCollapsePx = 120f,
                isNavBarPinned = true,
                searchMode = false,
            ),
        )
        assertEquals(
            0f,
            updateSearchTopBarCollapseOffset(
                currentOffsetPx = 90f,
                consumedDeltaY = -40f,
                maxCollapsePx = 120f,
                isNavBarPinned = true,
                searchMode = false,
            ),
        )
        assertEquals(
            0f,
            resolveSearchTopBarCollapseOffset(
                collapseOffsetPx = 90f,
                maxCollapsePx = 120f,
                isNavBarPinned = true,
            ),
        )
    }

    @Test
    fun `unpinned navigation collapses on downward scroll and expands on upward scroll with clamping`() {
        val partiallyCollapsed = updateSearchTopBarCollapseOffset(
            currentOffsetPx = 0f,
            consumedDeltaY = -50f,
            maxCollapsePx = 120f,
            isNavBarPinned = false,
            searchMode = false,
        )
        assertEquals(50f, partiallyCollapsed)

        val fullyCollapsed = updateSearchTopBarCollapseOffset(
            currentOffsetPx = partiallyCollapsed,
            consumedDeltaY = -200f,
            maxCollapsePx = 120f,
            isNavBarPinned = false,
            searchMode = false,
        )
        assertEquals(120f, fullyCollapsed)

        val partiallyExpanded = updateSearchTopBarCollapseOffset(
            currentOffsetPx = fullyCollapsed,
            consumedDeltaY = 45f,
            maxCollapsePx = 120f,
            isNavBarPinned = false,
            searchMode = false,
        )
        assertEquals(75f, partiallyExpanded)

        val fullyExpanded = updateSearchTopBarCollapseOffset(
            currentOffsetPx = partiallyExpanded,
            consumedDeltaY = 200f,
            maxCollapsePx = 120f,
            isNavBarPinned = false,
            searchMode = false,
        )
        assertEquals(0f, fullyExpanded)
    }

    @Test
    fun `search mode and zero scroll delta preserve current clamped offset when unpinned`() {
        assertEquals(
            40f,
            updateSearchTopBarCollapseOffset(
                currentOffsetPx = 40f,
                consumedDeltaY = -60f,
                maxCollapsePx = 120f,
                isNavBarPinned = false,
                searchMode = true,
            ),
        )
        assertEquals(
            40f,
            updateSearchTopBarCollapseOffset(
                currentOffsetPx = 40f,
                consumedDeltaY = 0f,
                maxCollapsePx = 120f,
                isNavBarPinned = false,
                searchMode = false,
            ),
        )
    }

    @Test
    fun `non-positive max collapse height and out-of-range offsets clamp safely`() {
        assertEquals(
            0f,
            resolveSearchTopBarCollapseOffset(
                collapseOffsetPx = 50f,
                maxCollapsePx = 0f,
                isNavBarPinned = false,
            ),
        )
        assertEquals(
            0f,
            resolveSearchTopBarCollapseOffset(
                collapseOffsetPx = 50f,
                maxCollapsePx = -10f,
                isNavBarPinned = false,
            ),
        )
        assertEquals(
            100f,
            resolveSearchTopBarCollapseOffset(
                collapseOffsetPx = 180f,
                maxCollapsePx = 100f,
                isNavBarPinned = false,
            ),
        )
        assertEquals(
            0f,
            resolveSearchTopBarCollapseOffset(
                collapseOffsetPx = -15f,
                maxCollapsePx = 100f,
                isNavBarPinned = false,
            ),
        )
        assertEquals(
            0f,
            updateSearchTopBarCollapseOffset(
                currentOffsetPx = 20f,
                consumedDeltaY = -50f,
                maxCollapsePx = -5f,
                isNavBarPinned = false,
                searchMode = false,
            ),
        )
    }
}
