package org.skepsun.kototoro.main.ui.compose

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class NavBarScrollOffsetTest {

    @Test
    fun `scrolling back reveals the bar by the raw delta`() {
        assertEquals(130f, revealNavBarOffset(currentOffsetPx = 250f, rawDeltaY = 120f, navBarHeightPx = 250f))
        assertEquals(0f, revealNavBarOffset(currentOffsetPx = 100f, rawDeltaY = 120f, navBarHeightPx = 250f))
    }

    @Test
    fun `reveal ignores scrolling forward`() {
        assertEquals(40f, revealNavBarOffset(currentOffsetPx = 40f, rawDeltaY = -120f, navBarHeightPx = 250f))
        assertEquals(40f, revealNavBarOffset(currentOffsetPx = 40f, rawDeltaY = 0f, navBarHeightPx = 250f))
    }

    @Test
    fun `scrolling forward hides the bar up to its height`() {
        assertEquals(120f, hideNavBarOffset(currentOffsetPx = 0f, leftoverDeltaY = -120f, navBarHeightPx = 250f))
        assertEquals(250f, hideNavBarOffset(currentOffsetPx = 200f, leftoverDeltaY = -120f, navBarHeightPx = 250f))
    }

    @Test
    fun `hide ignores scrolling back so a delta never reveals twice`() {
        assertEquals(40f, hideNavBarOffset(currentOffsetPx = 40f, leftoverDeltaY = 120f, navBarHeightPx = 250f))
        assertEquals(40f, hideNavBarOffset(currentOffsetPx = 40f, leftoverDeltaY = 0f, navBarHeightPx = 250f))
    }

    @Test
    fun `unmeasured bar stays in place`() {
        assertEquals(0f, revealNavBarOffset(currentOffsetPx = 0f, rawDeltaY = 10f, navBarHeightPx = 0f))
        assertEquals(0f, hideNavBarOffset(currentOffsetPx = 0f, leftoverDeltaY = -10f, navBarHeightPx = 0f))
    }

    @Test
    fun collapsedTopChromeLeavesOnlySystemInsetOnPhones() {
        assertEquals(24, resolveMainTopInsetPx(88, 24, -88f, keepExistingFloor = false))
        assertEquals(48, resolveMainTopInsetPx(88, 24, -40f, keepExistingFloor = false))
        assertEquals(88, resolveMainTopInsetPx(88, 24, 0f, keepExistingFloor = false))
        assertEquals(64, resolveMainTopInsetPx(88, 24, -88f, keepExistingFloor = true))
    }

    @Test
    fun topChromePlacementFollowsIntegerLayoutOffset() {
        assertFalse(isMainTopChromeOffscreen(0f, 0))
        assertFalse(isMainTopChromeOffscreen(-87.9f, 88))
        assertTrue(isMainTopChromeOffscreen(-88f, 88))
    }

    @Test
    fun reverseDragReachesListWhileMaterialRevealsToolbar() {
        var toolbarDrag = 0f
        val connection = scrollContentWhileRevealingTopBar(object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                toolbarDrag += available.y
                return available
            }
        })
        val source = NestedScrollSource.UserInput
        assertEquals(Offset(3f, 0f), connection.onPreScroll(Offset(3f, 30f), source))
        assertEquals(30f, toolbarDrag)
        assertEquals(Offset(0f, -25f), connection.onPreScroll(Offset(0f, -25f), source))
        assertEquals(5f, toolbarDrag)
    }
}
