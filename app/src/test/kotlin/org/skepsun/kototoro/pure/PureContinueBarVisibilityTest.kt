package org.skepsun.kototoro.pure

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.main.ui.compose.PURE_BOTTOM_CHROME_EXPAND_FLING_MIN_DISTANCE_DP
import org.skepsun.kototoro.main.ui.compose.PURE_BOTTOM_CHROME_EXPAND_FLING_VELOCITY_DP_PER_SEC
import org.skepsun.kototoro.main.ui.compose.PURE_BOTTOM_CHROME_EXPAND_THRESHOLD_DP
import org.skepsun.kototoro.main.ui.compose.PURE_BOTTOM_CHROME_MINIMIZE_FLING_MIN_DISTANCE_DP
import org.skepsun.kototoro.main.ui.compose.PURE_BOTTOM_CHROME_MINIMIZE_FLING_VELOCITY_DP_PER_SEC
import org.skepsun.kototoro.main.ui.compose.PURE_BOTTOM_CHROME_MINIMIZE_THRESHOLD_DP
import org.skepsun.kototoro.main.ui.compose.PURE_CONTINUE_BAR_HIDE_THRESHOLD_DP
import org.skepsun.kototoro.main.ui.compose.PURE_CONTINUE_BAR_SHOW_THRESHOLD_DP
import org.skepsun.kototoro.main.ui.compose.PureBottomChromeCollapsePolicy
import org.skepsun.kototoro.main.ui.compose.PureContinueBarScrollVisibility
import org.skepsun.kototoro.main.ui.compose.PureContinueBarVisibilityController
import org.skepsun.kototoro.main.ui.compose.resolvePureBottomChromeDockGeometry
import org.skepsun.kototoro.main.ui.compose.resolvePureExpandedContinueAlpha
import org.skepsun.kototoro.main.ui.compose.resolvePureExpandedTabsAlpha
import org.skepsun.kototoro.main.ui.compose.resolvePureInlineContinueAlpha
import org.skepsun.kototoro.main.ui.compose.resolvePureMinimizedTabAlpha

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

    @Test
    fun `iOS 26 bottom chrome minimizes on 44dp downward scroll or fast downward fling`() {
        val density = 3f
        val minimizePx = PURE_BOTTOM_CHROME_MINIMIZE_THRESHOLD_DP * density // 132px
        val expandPx = PURE_BOTTOM_CHROME_EXPAND_THRESHOLD_DP * density // 60px
        val minFlingVel = PURE_BOTTOM_CHROME_MINIMIZE_FLING_VELOCITY_DP_PER_SEC * density
        val expFlingVel = PURE_BOTTOM_CHROME_EXPAND_FLING_VELOCITY_DP_PER_SEC * density
        val minFlingDist = PURE_BOTTOM_CHROME_MINIMIZE_FLING_MIN_DISTANCE_DP * density
        val expFlingDist = PURE_BOTTOM_CHROME_EXPAND_FLING_MIN_DISTANCE_DP * density

        var state = PureBottomChromeCollapsePolicy.initial()
        assertFalse(state.isMinimized)

        // Sub-threshold downward drag stays expanded
        state = PureBottomChromeCollapsePolicy.onScroll(state, -minimizePx * 0.5f, minimizePx, expandPx)
        assertFalse(state.isMinimized)

        // Crossing 44dp minimizes
        state = PureBottomChromeCollapsePolicy.onScroll(state, -minimizePx * 0.55f, minimizePx, expandPx)
        assertTrue(state.isMinimized)

        // Fast downward fling after >= 20dp downward drag minimizes cleanly
        var flingState = PureBottomChromeCollapsePolicy.initial()
        flingState = PureBottomChromeCollapsePolicy.onScroll(flingState, -(minFlingDist + 2f), minimizePx, expandPx)
        assertFalse(flingState.isMinimized)
        flingState = PureBottomChromeCollapsePolicy.onFling(
            state = flingState,
            velocityY = -(minFlingVel + 100f),
            minimizeFlingVelocityPxPerSec = minFlingVel,
            expandFlingVelocityPxPerSec = expFlingVel,
            minimizeFlingMinDistancePx = minFlingDist,
            expandFlingMinDistancePx = expFlingDist,
        )
        assertTrue(flingState.isMinimized)
    }

    @Test
    fun `tapping collapsed active-tab circle immediately restores expanded without tab reselection`() {
        val minimizePx = PURE_BOTTOM_CHROME_MINIMIZE_THRESHOLD_DP * 3f
        val expandPx = PURE_BOTTOM_CHROME_EXPAND_THRESHOLD_DP * 3f

        var state = PureBottomChromeCollapsePolicy.onScroll(
            PureBottomChromeCollapsePolicy.initial(),
            -(minimizePx + 4f),
            minimizePx,
            expandPx,
        )
        assertTrue(state.isMinimized)
        assertFalse(PureBottomChromeCollapsePolicy.shouldTriggerTabReselection(state.isMinimized))

        state = PureBottomChromeCollapsePolicy.onTapCollapsedActiveTab(state)
        assertFalse(state.isMinimized)
        assertTrue(PureBottomChromeCollapsePolicy.shouldTriggerTabReselection(state.isMinimized))
    }

    @Test
    fun `minimized bottom chrome restores on 20dp upward scroll anywhere, upward fling, or reaching top`() {
        val density = 3f
        val minimizePx = PURE_BOTTOM_CHROME_MINIMIZE_THRESHOLD_DP * density
        val expandPx = PURE_BOTTOM_CHROME_EXPAND_THRESHOLD_DP * density
        val minFlingVel = PURE_BOTTOM_CHROME_MINIMIZE_FLING_VELOCITY_DP_PER_SEC * density
        val expFlingVel = PURE_BOTTOM_CHROME_EXPAND_FLING_VELOCITY_DP_PER_SEC * density
        val minFlingDist = PURE_BOTTOM_CHROME_MINIMIZE_FLING_MIN_DISTANCE_DP * density
        val expFlingDist = PURE_BOTTOM_CHROME_EXPAND_FLING_MIN_DISTANCE_DP * density

        val minimized = PureBottomChromeCollapsePolicy.onScroll(
            PureBottomChromeCollapsePolicy.initial(),
            -(minimizePx + 10f),
            minimizePx,
            expandPx,
        )
        assertTrue(minimized.isMinimized)

        // Upward scroll < 20dp stays minimized
        var midPage = PureBottomChromeCollapsePolicy.onScroll(minimized, expandPx * 0.5f, minimizePx, expandPx)
        assertTrue(midPage.isMinimized)

        // Upward scroll crossing 20dp expands even with reachedTop = false
        midPage = PureBottomChromeCollapsePolicy.onScroll(midPage, expandPx * 0.6f, minimizePx, expandPx, reachedTop = false)
        assertFalse(midPage.isMinimized)

        // Reaching top restores immediately even with 0 upward delta
        val atTop = PureBottomChromeCollapsePolicy.onScroll(minimized, 0f, minimizePx, expandPx, reachedTop = true)
        assertFalse(atTop.isMinimized)

        // Upward fling restores cleanly
        var flingUp = PureBottomChromeCollapsePolicy.onScroll(minimized, expFlingDist + 2f, minimizePx, expandPx)
        assertTrue(flingUp.isMinimized)
        flingUp = PureBottomChromeCollapsePolicy.onFling(
            state = flingUp,
            velocityY = expFlingVel + 100f,
            minimizeFlingVelocityPxPerSec = minFlingVel,
            expandFlingVelocityPxPerSec = expFlingVel,
            minimizeFlingMinDistancePx = minFlingDist,
            expandFlingMinDistancePx = expFlingDist,
        )
        assertFalse(flingUp.isMinimized)
    }

    @Test
    fun `dock morph geometry handles both with-resume inline row and no-resume two-circle minimize`() {
        val dockWidth = 380f
        val expandedNavH = 64f
        val minimizedH = 56f
        val searchSize = 56f
        val expandedGap = 12f
        val inlineGap = 10f
        val expandedContinueH = 68f
        val continueRowGap = 10f

        // With resume item: Expanded (p = 0f) -> 2-row stack
        val withResumeExpanded = resolvePureBottomChromeDockGeometry(
            progress = 0f,
            dockWidth = dockWidth,
            hasContinueBar = true,
            expandedNavHeight = expandedNavH,
            minimizedRowHeight = minimizedH,
            searchFabSize = searchSize,
            expandedNavSearchGap = expandedGap,
            inlineItemGap = inlineGap,
            expandedContinueHeight = expandedContinueH,
            expandedContinueRowGap = continueRowGap,
        )
        assertEquals(dockWidth, withResumeExpanded.continueWidth, 0.001f)
        assertEquals(0f, withResumeExpanded.continueY, 0.001f)
        assertEquals(dockWidth - expandedGap - searchSize, withResumeExpanded.navWidth, 0.001f)
        assertEquals(expandedNavH, withResumeExpanded.navHeight, 0.001f)
        assertEquals(dockWidth - searchSize, withResumeExpanded.searchX, 0.001f)

        // With resume item: Minimized (p = 1f) -> single aligned 56dp row [tab circle | inline continue | search]
        val withResumeMinimized = resolvePureBottomChromeDockGeometry(
            progress = 1f,
            dockWidth = dockWidth,
            hasContinueBar = true,
            expandedNavHeight = expandedNavH,
            minimizedRowHeight = minimizedH,
            searchFabSize = searchSize,
            expandedNavSearchGap = expandedGap,
            inlineItemGap = inlineGap,
            expandedContinueHeight = expandedContinueH,
            expandedContinueRowGap = continueRowGap,
        )
        assertEquals(minimizedH, withResumeMinimized.navWidth, 0.001f)
        assertEquals(minimizedH, withResumeMinimized.navHeight, 0.001f)
        assertEquals(0f, withResumeMinimized.navX, 0.001f)
        assertEquals(minimizedH + inlineGap, withResumeMinimized.continueX, 0.001f)
        assertEquals(dockWidth - (minimizedH + inlineGap) - (searchSize + inlineGap), withResumeMinimized.continueWidth, 0.001f)
        assertEquals(minimizedH, withResumeMinimized.continueHeight, 0.001f)
        // All three controls align on the exact same bottom centerline; Search FAB does not move!
        assertEquals(withResumeMinimized.navY, withResumeMinimized.continueY, 0.001f)
        assertEquals(withResumeMinimized.navY, withResumeMinimized.searchY, 0.001f)
        assertEquals(withResumeExpanded.searchX, withResumeMinimized.searchX, 0.001f)
        assertEquals(withResumeExpanded.searchY, withResumeMinimized.searchY, 0.001f)

        // Without resume item (e.g. empty history or Settings): left circle & right Search circle at opposite ends
        val noResumeMinimized = resolvePureBottomChromeDockGeometry(
            progress = 1f,
            dockWidth = dockWidth,
            hasContinueBar = false,
            expandedNavHeight = expandedNavH,
            minimizedRowHeight = minimizedH,
            searchFabSize = searchSize,
            expandedNavSearchGap = expandedGap,
            inlineItemGap = inlineGap,
            expandedContinueHeight = expandedContinueH,
            expandedContinueRowGap = continueRowGap,
        )
        assertEquals(expandedNavH, noResumeMinimized.totalHeight, 0.001f)
        assertEquals(0f, noResumeMinimized.navX, 0.001f)
        assertEquals(minimizedH, noResumeMinimized.navWidth, 0.001f)
        assertEquals(dockWidth - searchSize, noResumeMinimized.searchX, 0.001f)
        assertEquals(noResumeMinimized.navY, noResumeMinimized.searchY, 0.001f)

        // Crossfade opacity schedules stay clamped to [0, 1]
        assertEquals(1f, resolvePureExpandedTabsAlpha(0f), 0.001f)
        assertEquals(0f, resolvePureExpandedTabsAlpha(0.35f), 0.001f)
        assertEquals(0f, resolvePureMinimizedTabAlpha(0.18f), 0.001f)
        assertEquals(1f, resolvePureMinimizedTabAlpha(0.60f), 0.001f)
        assertEquals(1f, resolvePureExpandedContinueAlpha(0f), 0.001f)
        assertEquals(0f, resolvePureExpandedContinueAlpha(0.30f), 0.001f)
        assertEquals(0f, resolvePureInlineContinueAlpha(0.35f), 0.001f)
        assertEquals(1f, resolvePureInlineContinueAlpha(0.80f), 0.001f)
    }
}
