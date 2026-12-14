package org.skepsun.kototoro.core.ui.continuebar

import androidx.compose.ui.unit.dp
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.nextDown

class ContinueReadingBarPolicyTest {

    @Test
    fun `eligibility applies exclusively to Android iOS Glass floating portrait nav with resumable content`() {
        assertTrue(
            shouldUseIosFloatingContinueBar(
                isIosStyle = true,
                isNavFloating = true,
                isLayeredSurface = false,
                isLandscapeNavigation = false,
                isTvPresentation = false,
                isResumeEnabled = true,
                hasResumeContent = true,
                isLandscapeOrientation = false,
            ),
        )
        assertFalse(
            shouldUseIosFloatingContinueBar(
                isIosStyle = false,
                isNavFloating = true,
                isLayeredSurface = false,
                isLandscapeNavigation = false,
                isTvPresentation = false,
                isResumeEnabled = true,
                hasResumeContent = true,
            ),
        )
        assertFalse(
            shouldUseIosFloatingContinueBar(
                isIosStyle = true,
                isNavFloating = false,
                isLayeredSurface = false,
                isLandscapeNavigation = false,
                isTvPresentation = false,
                isResumeEnabled = true,
                hasResumeContent = true,
            ),
        )
        assertFalse(
            shouldUseIosFloatingContinueBar(
                isIosStyle = true,
                isNavFloating = true,
                isLayeredSurface = true,
                isLandscapeNavigation = false,
                isTvPresentation = false,
                isResumeEnabled = true,
                hasResumeContent = true,
            ),
        )
        assertFalse(
            shouldUseIosFloatingContinueBar(
                isIosStyle = true,
                isNavFloating = true,
                isLayeredSurface = false,
                isLandscapeNavigation = true,
                isTvPresentation = false,
                isResumeEnabled = true,
                hasResumeContent = true,
            ),
        )
        assertFalse(
            shouldUseIosFloatingContinueBar(
                isIosStyle = true,
                isNavFloating = true,
                isLayeredSurface = false,
                isLandscapeNavigation = false,
                isTvPresentation = true,
                isResumeEnabled = true,
                hasResumeContent = true,
            ),
        )
        assertFalse(
            shouldUseIosFloatingContinueBar(
                isIosStyle = true,
                isNavFloating = true,
                isLayeredSurface = false,
                isLandscapeNavigation = false,
                isTvPresentation = false,
                isResumeEnabled = false,
                hasResumeContent = true,
            ),
        )
        assertFalse(
            shouldUseIosFloatingContinueBar(
                isIosStyle = true,
                isNavFloating = true,
                isLayeredSurface = false,
                isLandscapeNavigation = false,
                isTvPresentation = false,
                isResumeEnabled = true,
                hasResumeContent = false,
            ),
        )
        // Landscape phone even with TabletUiMode.DISABLED (`isLandscapeNavigation = false`) is excluded.
        assertFalse(
            shouldUseIosFloatingContinueBar(
                isIosStyle = true,
                isNavFloating = true,
                isLayeredSurface = false,
                isLandscapeNavigation = false,
                isTvPresentation = false,
                isResumeEnabled = true,
                hasResumeContent = true,
                isLandscapeOrientation = true,
            ),
        )
    }

    @Test
    fun `progress formatting matches canonical ReadingProgress boundaries`() {
        assertNull(formatContinueReadingProgress(null, "<1%"))
        assertNull(formatContinueReadingProgress(-1f, "<1%"))
        assertNull(formatContinueReadingProgress(Float.NaN, "<1%"))
        assertNull(formatContinueReadingProgress(0f, "<1%"))
        assertNull(formatContinueReadingProgress(1.1f, "<1%"))

        assertEquals("<1%", formatContinueReadingProgress(0.005f, "<1%"))
        assertEquals("1%", formatContinueReadingProgress(0.01f, "<1%"))
        assertEquals("35%", formatContinueReadingProgress(0.35f, "<1%"))
        assertEquals("53%", formatContinueReadingProgress(0.53f, "<1%"))
        assertEquals("99%", formatContinueReadingProgress(0.99999f.nextDown(), "<1%"))
        assertEquals("100%", formatContinueReadingProgress(0.99999f, "<1%"))
        assertEquals("100%", formatContinueReadingProgress(1f, "<1%"))
    }

    @Test
    fun `subtitle omits unavailable chapter and progress gracefully`() {
        buildContinueReadingSubtitle("Continue reading", "Ch. 12", "35%").let {
            assertEquals("Continue reading · Ch. 12", it.leadingText)
            assertEquals("35%", it.trailingProgressText)
            assertEquals("Continue reading · Ch. 12 · 35%", it.fullText)
        }
        buildContinueReadingSubtitle("Continue playing", null, "42%").let {
            assertEquals("Continue playing", it.leadingText)
            assertEquals("42%", it.trailingProgressText)
            assertEquals("Continue playing · 42%", it.fullText)
        }
        buildContinueReadingSubtitle("Continue reading", "Chapter 3", null).let {
            assertEquals("Continue reading · Chapter 3", it.leadingText)
            assertNull(it.trailingProgressText)
            assertEquals("Continue reading · Chapter 3", it.fullText)
        }
        buildContinueReadingSubtitle("Continue reading", "   ", null).let {
            assertEquals("Continue reading", it.leadingText)
            assertNull(it.trailingProgressText)
            assertEquals("Continue reading", it.fullText)
        }
    }

    @Test
    fun `small scroll movements never toggle collapse or expand state`() {
        var state = ContinueBarScrollState()

        state = advanceContinueBarScrollState(
            current = state,
            deltaY = -45f,
            collapseThresholdPx = 72f,
            expandThresholdPx = 108f,
            topExpandZonePx = 18f,
            minUpwardScrollNearTopPx = 24f,
        )
        assertFalse(state.isCollapsed)

        state = advanceContinueBarScrollState(
            current = state,
            deltaY = 5f,
            collapseThresholdPx = 72f,
            expandThresholdPx = 108f,
            topExpandZonePx = 18f,
            minUpwardScrollNearTopPx = 24f,
        )
        assertEquals(0f, state.accumulatedDeltaPx, 1e-4f)
        state = advanceContinueBarScrollState(
            current = state,
            deltaY = -50f,
            collapseThresholdPx = 72f,
            expandThresholdPx = 108f,
            topExpandZonePx = 18f,
            minUpwardScrollNearTopPx = 24f,
        )
        assertFalse(state.isCollapsed)

        state = advanceContinueBarScrollState(
            current = state,
            deltaY = -30f,
            collapseThresholdPx = 72f,
            expandThresholdPx = 108f,
            topExpandZonePx = 18f,
            minUpwardScrollNearTopPx = 24f,
        )
        assertTrue(state.isCollapsed)

        state = advanceContinueBarScrollState(
            current = state,
            deltaY = -400f,
            collapseThresholdPx = 72f,
            expandThresholdPx = 108f,
            topExpandZonePx = 18f,
            minUpwardScrollNearTopPx = 24f,
        )
        state = advanceContinueBarScrollState(
            current = state,
            deltaY = 60f,
            collapseThresholdPx = 72f,
            expandThresholdPx = 108f,
            topExpandZonePx = 18f,
            minUpwardScrollNearTopPx = 24f,
        )
        assertTrue(state.isCollapsed)

        state = advanceContinueBarScrollState(
            current = state,
            deltaY = 55f,
            collapseThresholdPx = 72f,
            expandThresholdPx = 108f,
            topExpandZonePx = 18f,
            minUpwardScrollNearTopPx = 24f,
        )
        assertFalse(state.isCollapsed)
    }

    @Test
    fun `restored mid-list tab with unknown depth does not expand prematurely after short upward scroll`() {
        var state = ContinueBarScrollState(isCollapsed = false, estimatedScrollFromTopPx = null)

        // Scroll down 75px -> collapses, depth remains unknown.
        state = advanceContinueBarScrollState(
            current = state,
            deltaY = -75f,
            collapseThresholdPx = 72f,
            expandThresholdPx = 108f,
            topExpandZonePx = 18f,
            minUpwardScrollNearTopPx = 24f,
        )
        assertTrue(state.isCollapsed)
        assertNull(state.estimatedScrollFromTopPx)

        // Scroll up 60px -> must stay collapsed because depth is unknown and 60 < 108.
        state = advanceContinueBarScrollState(
            current = state,
            deltaY = 60f,
            collapseThresholdPx = 72f,
            expandThresholdPx = 108f,
            topExpandZonePx = 18f,
            minUpwardScrollNearTopPx = 24f,
        )
        assertTrue(state.isCollapsed)

        // Crossing full expand threshold re-expands cleanly.
        state = advanceContinueBarScrollState(
            current = state,
            deltaY = 52f,
            collapseThresholdPx = 72f,
            expandThresholdPx = 108f,
            topExpandZonePx = 18f,
            minUpwardScrollNearTopPx = 24f,
        )
        assertFalse(state.isCollapsed)
    }

    @Test
    fun `returning near top or pulling top overscroll expands collapsed bar cleanly`() {
        var state = ContinueBarScrollState(isCollapsed = false, estimatedScrollFromTopPx = 0f)
        state = advanceContinueBarScrollState(
            current = state,
            deltaY = -85f,
            collapseThresholdPx = 72f,
            expandThresholdPx = 108f,
            topExpandZonePx = 18f,
            minUpwardScrollNearTopPx = 24f,
        )
        assertTrue(state.isCollapsed)

        state = advanceContinueBarScrollState(
            current = state,
            deltaY = 75f,
            collapseThresholdPx = 72f,
            expandThresholdPx = 108f,
            topExpandZonePx = 18f,
            minUpwardScrollNearTopPx = 24f,
        )
        assertFalse(state.isCollapsed)

        var overscrollState = ContinueBarScrollState(isCollapsed = true, estimatedScrollFromTopPx = null)
        overscrollState = advanceContinueBarTopOverscroll(
            overscrollState,
            availableUpDeltaY = 10f,
            topOverscrollExpandThresholdPx = 22f,
        )
        assertTrue(overscrollState.isCollapsed)
        assertEquals(0f, overscrollState.estimatedScrollFromTopPx)
        overscrollState = advanceContinueBarTopOverscroll(
            overscrollState,
            availableUpDeltaY = 14f,
            topOverscrollExpandThresholdPx = 22f,
        )
        assertFalse(overscrollState.isCollapsed)
    }

    @Test
    fun `fling resolution commits only decisive flings and clears sub-threshold drift`() {
        val smallDown = ContinueBarScrollState(isCollapsed = false, accumulatedDeltaPx = -12f)
        val afterWeakFling = resolveContinueBarFlingState(
            current = smallDown,
            velocityY = -1200f,
            collapseFlingVelocityPxPerSec = 950f,
            expandFlingVelocityPxPerSec = 1150f,
            collapseFlingMinDistancePx = 24f,
            expandFlingMinDistancePx = 32f,
        )
        assertFalse(afterWeakFling.isCollapsed)
        assertEquals(0f, afterWeakFling.accumulatedDeltaPx, 1e-4f)

        val intentionalDown = ContinueBarScrollState(isCollapsed = false, accumulatedDeltaPx = -30f)
        val afterStrongDownFling = resolveContinueBarFlingState(
            current = intentionalDown,
            velocityY = -1100f,
            collapseFlingVelocityPxPerSec = 950f,
            expandFlingVelocityPxPerSec = 1150f,
            collapseFlingMinDistancePx = 24f,
            expandFlingMinDistancePx = 32f,
        )
        assertTrue(afterStrongDownFling.isCollapsed)

        val intentionalUp = ContinueBarScrollState(isCollapsed = true, accumulatedDeltaPx = 40f)
        val afterStrongUpFling = resolveContinueBarFlingState(
            current = intentionalUp,
            velocityY = 1300f,
            collapseFlingVelocityPxPerSec = 950f,
            expandFlingVelocityPxPerSec = 1150f,
            collapseFlingMinDistancePx = 24f,
            expandFlingMinDistancePx = 32f,
        )
        assertFalse(afterStrongUpFling.isCollapsed)
    }

    @Test
    fun `unpinned hide extra offset slides expanded bar fully off-screen after repeated small drags`() {
        val navSlotHeight = 104f
        val expandedBarHeight = 58f
        val barNavGap = 8f

        // Simulate 3 slow 40dp drags with zero-velocity release: bar stays expanded (progress = 0),
        // while unpinned bottomNavOffset accumulates to 40, 80, and full hide 104.
        var scrollState = ContinueBarScrollState()
        var bottomNavOffset = 0f
        repeat(3) {
            scrollState = advanceContinueBarScrollState(
                current = scrollState,
                deltaY = -40f,
                collapseThresholdPx = 72f,
                expandThresholdPx = 108f,
                topExpandZonePx = 18f,
                minUpwardScrollNearTopPx = 24f,
            )
            scrollState = resolveContinueBarFlingState(
                current = scrollState,
                velocityY = 0f,
                collapseFlingVelocityPxPerSec = 950f,
                expandFlingVelocityPxPerSec = 1150f,
                collapseFlingMinDistancePx = 24f,
                expandFlingMinDistancePx = 32f,
            )
            bottomNavOffset = (bottomNavOffset + 40f).coerceAtMost(navSlotHeight)
        }
        assertFalse(scrollState.isCollapsed)
        assertEquals(navSlotHeight, bottomNavOffset, 1e-4f)

        val extraHide = resolveContinueBarHideExtraOffsetPx(
            bottomNavOffsetPx = bottomNavOffset,
            bottomNavHeightPx = navSlotHeight,
            collapseProgress = 0f,
            expandedBarHeightPx = expandedBarHeight,
            barNavGapPx = barNavGap,
        )
        // Total translation covers both nav slot and expanded bar + gap -> 0px remains visible.
        assertEquals(expandedBarHeight + barNavGap, extraHide, 1e-4f)
        // Overlay clearance drops to 0 when chrome is hidden.
        assertEquals(
            0f,
            resolveContinueBarOverlayClearancePx(
                collapseProgress = 0f,
                expandedBarHeightPx = expandedBarHeight,
                barNavGapPx = barNavGap,
                bottomNavOffsetPx = bottomNavOffset,
                bottomNavHeightPx = navSlotHeight,
            ),
            1e-4f,
        )

        // Reverse reveal returns extra offset to 0 cleanly and restores overlay clearance.
        assertEquals(
            0f,
            resolveContinueBarHideExtraOffsetPx(
                bottomNavOffsetPx = 0f,
                bottomNavHeightPx = navSlotHeight,
                collapseProgress = 0f,
                expandedBarHeightPx = expandedBarHeight,
                barNavGapPx = barNavGap,
            ),
            1e-4f,
        )
        assertEquals(
            expandedBarHeight + barNavGap,
            resolveContinueBarOverlayClearancePx(
                collapseProgress = 0f,
                expandedBarHeightPx = expandedBarHeight,
                barNavGapPx = barNavGap,
                bottomNavOffsetPx = 0f,
                bottomNavHeightPx = navSlotHeight,
            ),
            1e-4f,
        )

        // Already collapsed bar adds zero extra hide offset and zero overlay clearance.
        assertEquals(
            0f,
            resolveContinueBarHideExtraOffsetPx(
                bottomNavOffsetPx = navSlotHeight,
                bottomNavHeightPx = navSlotHeight,
                collapseProgress = 1f,
                expandedBarHeightPx = expandedBarHeight,
                barNavGapPx = barNavGap,
            ),
            1e-4f,
        )
        assertEquals(
            0f,
            resolveContinueBarOverlayClearancePx(
                collapseProgress = 1f,
                expandedBarHeightPx = expandedBarHeight,
                barNavGapPx = barNavGap,
            ),
            1e-4f,
        )
    }

    @Test
    fun `every supported floating navigation height from 48 to 84 dp preserves both endpoints without crashing`() {
        for (sliderHeight in 48..84 step 4) {
            val size = sliderHeight + 4f // resolveNavBarHeight adds 4dp glass inset
            for (useFullWidth in listOf(false, true)) {
                for (shadowPad in listOf(0f, 16f)) {
                    fun at(p: Float) = resolveContinueBarOuterGeometry(
                        collapseProgress = p,
                        containerWidth = 360f,
                        outerHorizontalPadding = 8f,
                        topShadowPadding = shadowPad,
                        bottomShadowPadding = shadowPad,
                        barNavGap = 8f,
                        fabGap = 6f,
                        navHeight = size,
                        measuredWrapNavWidth = 0f,
                        expandedBarHeight = 58f,
                        minExpandedBarWidth = 280f,
                        maxExpandedBarWidth = 420f,
                        fabSize = size,
                        useFullWidthNav = useFullWidth,
                    )

                    val expanded = at(0f)
                    val mid = at(0.5f)
                    val collapsed = at(1f)
                    val expandBounce = at(-0.07f)
                    val collapseBounce = at(1.06f)

                    // Exact resting endpoints at every slider height (including 64..84dp where fabSize > 58dp).
                    assertEquals(58f, expanded.barHeight, 0.01f, "expanded height at $sliderHeight")
                    assertEquals(expanded.navX, expanded.barX, 0.01f, "flush X at $sliderHeight")
                    assertEquals(expanded.navWidth, expanded.barWidth, 0.01f, "flush width at $sliderHeight")
                    assertEquals(size, collapsed.barWidth, 0.01f, "collapsed width at $sliderHeight")
                    assertEquals(size, collapsed.barHeight, 0.01f, "collapsed height at $sliderHeight")
                    assertEquals(expanded.navX, collapsed.navX, 0.01f, "pinned navX at $sliderHeight")
                    assertEquals(
                        collapsed.navX + collapsed.navWidth + 6f,
                        collapsed.barX,
                        0.01f,
                        "collapsed fab gap at $sliderHeight",
                    )

                    // Mid-morph and overshoot remain finite, positive, and inside layout height.
                    for (g in listOf(expanded, mid, collapsed, expandBounce, collapseBounce)) {
                        assertTrue(g.barWidth >= 1f && g.barHeight >= 1f)
                        assertTrue(g.barY >= 0f && g.barY + g.barHeight <= g.totalHeight + 0.01f)
                        assertEquals(expanded.totalHeight, g.totalHeight, 1e-4f)
                    }
                    assertTrue(collapseBounce.navX + collapseBounce.navWidth < collapseBounce.barX)
                }
            }
        }
    }

    @Test
    fun `expanded bar height budgets stacked text lines separately for 2x font scaling`() {
        assertEquals(58.dp, resolveExpandedContinueBarHeightDp(titleLineHeightDp = 20.dp, subtitleLineHeightDp = 16.dp))
        // At 2x non-linear font scale (e.g., 35dp + 28dp + 1dp gap + 14dp padding = 78dp).
        assertEquals(78.dp, resolveExpandedContinueBarHeightDp(titleLineHeightDp = 35.dp, subtitleLineHeightDp = 28.dp))
    }

    @Test
    fun `content transform matches shared draw helpers and both resting endpoints`() {
        val expanded = resolveContinueBarContentTransform(
            collapseProgress = 0f,
            barWidth = 340f,
            barHeight = 58f,
            expandedCoverWidth = 28f,
            expandedCoverHeight = 40f,
            expandedCoverStartPadding = 13f,
            expandedCoverCornerRadius = 6f,
            expandedIconEndPadding = 17f,
            iconSize = 23f,
            textShiftMaxPx = 10f,
            hasCover = true,
        )
        assertEquals(13f, expanded.coverX, 1e-3f)
        assertEquals(9f, expanded.coverY, 1e-3f)
        assertEquals(28f, expanded.coverWidth, 1e-3f)
        assertEquals(40f, expanded.coverHeight, 1e-3f)
        assertEquals(6f, expanded.coverCornerRadius, 1e-3f)
        assertEquals(0f, expanded.coverScrimAlpha, 1e-3f)
        assertEquals(1f, expanded.textAlpha, 1e-3f)
        assertEquals(340f - 17f - 23f, expanded.iconX, 1e-3f)
        assertEquals(0f, expanded.iconColorFraction, 1e-3f)

        val collapsed = resolveContinueBarContentTransform(
            collapseProgress = 1f,
            barWidth = 56f,
            barHeight = 56f,
            expandedCoverWidth = 28f,
            expandedCoverHeight = 40f,
            expandedCoverStartPadding = 13f,
            expandedCoverCornerRadius = 6f,
            expandedIconEndPadding = 17f,
            iconSize = 23f,
            textShiftMaxPx = 10f,
            hasCover = true,
        )
        assertEquals(0f, collapsed.coverX, 1e-3f)
        assertEquals(0f, collapsed.coverY, 1e-3f)
        assertEquals(56f, collapsed.coverWidth, 1e-3f)
        assertEquals(56f, collapsed.coverHeight, 1e-3f)
        assertEquals(28f, collapsed.coverCornerRadius, 1e-3f)
        assertEquals(0.42f, collapsed.coverScrimAlpha, 1e-3f)
        assertEquals(0f, collapsed.textAlpha, 1e-3f)
        assertEquals(16.5f, collapsed.iconX, 1e-3f)
        assertEquals(16.5f, collapsed.iconY, 1e-3f)
        assertEquals(1f, collapsed.iconColorFraction, 1e-3f)
        assertEquals(0f, collapsed.coverWashAlpha, 1e-3f)

        // Verify Draw-phase helpers match transform fields at mid-morph progress.
        val midP = 0.25f
        val mid = resolveContinueBarContentTransform(
            collapseProgress = midP,
            barWidth = 220f,
            barHeight = 57f,
            expandedCoverWidth = 28f,
            expandedCoverHeight = 40f,
            expandedCoverStartPadding = 13f,
            expandedCoverCornerRadius = 6f,
            expandedIconEndPadding = 17f,
            iconSize = 23f,
            textShiftMaxPx = 10f,
            hasCover = true,
        )
        assertEquals(resolveContinueBarCoverWashAlpha(midP), mid.coverWashAlpha, 1e-5f)
        assertEquals(resolveContinueBarCoverScrimAlpha(midP, hasCover = true), mid.coverScrimAlpha, 1e-5f)
        assertEquals(resolveContinueBarPlaceholderAlpha(midP, hasCover = true), mid.placeholderAlpha, 1e-5f)
        assertEquals(resolveContinueBarTextAlpha(midP), mid.textAlpha, 1e-5f)
        assertEquals(resolveContinueBarTextTranslationX(midP, 10f), mid.textTranslationX, 1e-5f)
        assertEquals(resolveContinueBarIconColorFraction(midP), mid.iconColorFraction, 1e-5f)
    }
}
