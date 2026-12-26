package org.skepsun.kototoro.pure

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.main.ui.compose.PURE_CONTINUE_BAR_HIDE_THRESHOLD_DP
import org.skepsun.kototoro.main.ui.compose.PURE_CONTINUE_BAR_SHOW_THRESHOLD_DP
import org.skepsun.kototoro.main.ui.compose.PureContinueBarScrollVisibility
import org.skepsun.kototoro.main.ui.compose.PureContinueBarVisibilityController

class PureContinueBarVisibilityTest {

    private val hideThresholdPx = PURE_CONTINUE_BAR_HIDE_THRESHOLD_DP * 3f // 108px @ xxhdpi
    private val showThresholdPx = PURE_CONTINUE_BAR_SHOW_THRESHOLD_DP * 3f // 54px @ xxhdpi

    @Test
    fun `default state on open or tab switch is visible and respects route and overlay gates`() {
        val initial = PureContinueBarScrollVisibility.initial()
        assertTrue(initial.isVisible)
        assertEquals(0f, initial.accumulatedDownPx)
        assertEquals(0f, initial.accumulatedUpPx)

        // Visible on Browse / Favorites / Records when resume content exists
        assertTrue(
            PureContinueBarScrollVisibility.shouldShow(
                useSplitButtonContinueBar = true,
                isLandscapeNavigation = false,
                isTvPresentation = false,
                isResumeEnabled = true,
                hasResumeContent = true,
                isSettingsRoute = false,
                isSearchOverlayMounted = false,
                scrollState = initial,
            ),
        )

        // Hidden on Settings route
        assertFalse(
            PureContinueBarScrollVisibility.shouldShow(
                useSplitButtonContinueBar = true,
                isLandscapeNavigation = false,
                isTvPresentation = false,
                isResumeEnabled = true,
                hasResumeContent = true,
                isSettingsRoute = true,
                isSearchOverlayMounted = false,
                scrollState = initial,
            ),
        )

        // Hidden when no resume content or search overlay is mounted
        assertFalse(
            PureContinueBarScrollVisibility.shouldShow(
                useSplitButtonContinueBar = true,
                isLandscapeNavigation = false,
                isTvPresentation = false,
                isResumeEnabled = true,
                hasResumeContent = false,
                isSettingsRoute = false,
                isSearchOverlayMounted = false,
                scrollState = initial,
            ),
        )
        assertFalse(
            PureContinueBarScrollVisibility.shouldShow(
                useSplitButtonContinueBar = true,
                isLandscapeNavigation = false,
                isTvPresentation = false,
                isResumeEnabled = true,
                hasResumeContent = true,
                isSettingsRoute = false,
                isSearchOverlayMounted = true,
                scrollState = initial,
            ),
        )
    }

    @Test
    fun `scrolling down hides only after crossing 36dp threshold`() {
        var state = PureContinueBarScrollVisibility.initial()

        // Small downward scroll below threshold keeps bar visible
        state = PureContinueBarScrollVisibility.onScroll(
            state = state,
            deltaY = -(hideThresholdPx * 0.5f),
            hideThresholdPx = hideThresholdPx,
            showThresholdPx = showThresholdPx,
        )
        assertTrue(state.isVisible)
        assertEquals(hideThresholdPx * 0.5f, state.accumulatedDownPx, 0.001f)

        // Additional downward scroll crossing threshold hides the bar
        state = PureContinueBarScrollVisibility.onScroll(
            state = state,
            deltaY = -(hideThresholdPx * 0.55f),
            hideThresholdPx = hideThresholdPx,
            showThresholdPx = showThresholdPx,
        )
        assertFalse(state.isVisible)
        assertEquals(0f, state.accumulatedDownPx)
    }

    @Test
    fun `scrolling up anywhere on the page immediately re-shows after 18dp without reaching top`() {
        var state = PureContinueBarScrollVisibility.initial()

        // Scroll far down (simulating middle of a long Browse/Favorites/Records list)
        repeat(5) {
            state = PureContinueBarScrollVisibility.onScroll(
                state = state,
                deltaY = -hideThresholdPx,
                hideThresholdPx = hideThresholdPx,
                showThresholdPx = showThresholdPx,
            )
        }
        assertFalse(state.isVisible)

        // Small upward nudge below 18dp keeps bar hidden
        state = PureContinueBarScrollVisibility.onScroll(
            state = state,
            deltaY = showThresholdPx * 0.5f,
            hideThresholdPx = hideThresholdPx,
            showThresholdPx = showThresholdPx,
            reachedTop = false,
        )
        assertFalse(state.isVisible)

        // Crossing 18dp upward anywhere on the page immediately shows the bar (reachedTop = false!)
        state = PureContinueBarScrollVisibility.onScroll(
            state = state,
            deltaY = showThresholdPx * 0.55f,
            hideThresholdPx = hideThresholdPx,
            showThresholdPx = showThresholdPx,
            reachedTop = false,
        )
        assertTrue(state.isVisible)
        assertEquals(0f, state.accumulatedUpPx)
    }

    @Test
    fun `reaching top immediately re-shows a hidden bar even below upward drag threshold`() {
        var state = PureContinueBarScrollVisibility.onScroll(
            state = PureContinueBarScrollVisibility.initial(),
            deltaY = -(hideThresholdPx + 10f),
            hideThresholdPx = hideThresholdPx,
            showThresholdPx = showThresholdPx,
        )
        assertFalse(state.isVisible)

        state = PureContinueBarScrollVisibility.onScroll(
            state = state,
            deltaY = 2f,
            hideThresholdPx = hideThresholdPx,
            showThresholdPx = showThresholdPx,
            reachedTop = true,
        )
        assertTrue(state.isVisible)
    }

    @Test
    fun `direction reversal resets opposite accumulator to prevent micro-jitter flicker`() {
        var state = PureContinueBarScrollVisibility.initial()

        // Drag down 30dp (below 36dp hide threshold)
        state = PureContinueBarScrollVisibility.onScroll(
            state = state,
            deltaY = -(hideThresholdPx * 0.85f),
            hideThresholdPx = hideThresholdPx,
            showThresholdPx = showThresholdPx,
        )
        assertTrue(state.isVisible)

        // Reverse direction upward slightly -> resets accumulatedDownPx to 0
        state = PureContinueBarScrollVisibility.onScroll(
            state = state,
            deltaY = 6f,
            hideThresholdPx = hideThresholdPx,
            showThresholdPx = showThresholdPx,
        )
        assertTrue(state.isVisible)
        assertEquals(0f, state.accumulatedDownPx)

        // Drag down 20dp again -> should STILL stay visible because accumulator reset
        state = PureContinueBarScrollVisibility.onScroll(
            state = state,
            deltaY = -(hideThresholdPx * 0.55f),
            hideThresholdPx = hideThresholdPx,
            showThresholdPx = showThresholdPx,
        )
        assertTrue(state.isVisible)

        // Hide bar cleanly, then test reverse jitter while hidden
        state = PureContinueBarScrollVisibility.onScroll(
            state = state,
            deltaY = -hideThresholdPx,
            hideThresholdPx = hideThresholdPx,
            showThresholdPx = showThresholdPx,
        )
        assertFalse(state.isVisible)

        // Upward jitter (12dp < 18dp), then small downward nudge -> resets accumulatedUpPx
        state = PureContinueBarScrollVisibility.onScroll(
            state = state,
            deltaY = showThresholdPx * 0.7f,
            hideThresholdPx = hideThresholdPx,
            showThresholdPx = showThresholdPx,
        )
        assertFalse(state.isVisible)
        state = PureContinueBarScrollVisibility.onScroll(
            state = state,
            deltaY = -4f,
            hideThresholdPx = hideThresholdPx,
            showThresholdPx = showThresholdPx,
        )
        assertFalse(state.isVisible)
        assertEquals(0f, state.accumulatedUpPx)

        // Another 12dp upward -> still hidden because opposite drag reset the up accumulator
        state = PureContinueBarScrollVisibility.onScroll(
            state = state,
            deltaY = showThresholdPx * 0.7f,
            hideThresholdPx = hideThresholdPx,
            showThresholdPx = showThresholdPx,
        )
        assertFalse(state.isVisible)
    }

    @Test
    fun `controller updates observable visibility and resets on tab switch`() {
        val controller = PureContinueBarVisibilityController(
            hideThresholdPx = hideThresholdPx,
            showThresholdPx = showThresholdPx,
        )
        assertTrue(controller.isVisible)

        controller.onScrollDelta(-(hideThresholdPx + 5f))
        assertFalse(controller.isVisible)

        // Tab switch resets immediately to visible
        controller.resetVisible()
        assertTrue(controller.isVisible)

        // Hide again, then re-show via upward scroll mid-page
        controller.onScrollDelta(-(hideThresholdPx + 5f))
        assertFalse(controller.isVisible)
        controller.onScrollDelta(showThresholdPx + 2f)
        assertTrue(controller.isVisible)

        // Hide again, then re-show on reaching top
        controller.onScrollDelta(-(hideThresholdPx + 5f))
        assertFalse(controller.isVisible)
        controller.onReachedTop()
        assertTrue(controller.isVisible)
    }
}
