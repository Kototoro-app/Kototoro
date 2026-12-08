package org.skepsun.kototoro.main.ui.compose

import org.junit.jupiter.api.Assertions.assertEquals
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
}
