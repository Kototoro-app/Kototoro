package org.skepsun.kototoro.details.ui.compose

import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.unit.Density
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.BackdropQuality
import com.kyant.backdrop.BottomClippedBackdrop
import org.skepsun.kototoro.core.ui.compose.GlassDetailsMotion
import org.skepsun.kototoro.core.ui.glass.GlassSurfaceRoute
import org.skepsun.kototoro.details.ui.compose.state.CompactDetailsPaneAnchor
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DetailsPaneGlassPolicyTest {

    @Test
    fun `chapter glass respects full quality and retains the cheaper presets`() {
        assertEquals(1f, chapterPanelEffectInputScale(BackdropQuality.QUALITY))
        assertEquals(0.5f, chapterPanelEffectInputScale(BackdropQuality.BALANCED))
        assertEquals(0.5f, chapterPanelEffectInputScale(BackdropQuality.PERFORMANCE))
    }

    @Test
    fun `the compact summary needs a visible glass consumer`() {
        for (modern in listOf(true, false)) {
            for (expansion in listOf(0f, 0.5f, 1f)) {
                assertFalse(shouldCacheCompactSummary(false, false, false, modern, expansion, toolbarGlass = false))
                assertTrue(shouldCacheCompactSummary(true, false, false, modern, expansion, toolbarGlass = false))
                assertEquals(expansion < 1f, shouldCacheCompactSummary(false, false, false, modern, expansion, toolbarGlass = true))
            }
        }
    }

    @Test
    fun `modern pills and sheet sample the summary independently`() {
        assertTrue(shouldCacheCompactSummary(false, true, false, true, 0f, toolbarGlass = false))
        assertFalse(shouldCacheCompactSummary(false, false, true, true, 0.05f, toolbarGlass = false))
        assertTrue(shouldCacheCompactSummary(false, false, true, true, 0.5f, toolbarGlass = false))
        assertTrue(shouldCacheCompactSummary(false, false, true, false, 0f, toolbarGlass = false))
        assertFalse(shouldCacheCompactSummary(false, true, false, false, 0f, toolbarGlass = false))
    }

    @Test
    fun `details pane does not apply container press feedback`() {
        assertFalse(DETAILS_PANE_PRESS_FEEDBACK_ENABLED)
    }

    @Test
    fun `summary card backdrop enables auto compositing and follows glass quality scale`() {
        val base = object : Backdrop {
            override val isCoordinatesDependent: Boolean = true
            override fun DrawScope.drawBackdrop(
                density: Density,
                coordinates: LayoutCoordinates?,
                layerBlock: (GraphicsLayerScope.() -> Unit)?,
            ) = Unit
        }
        val wrapped = summaryCardBackdrop(base)
        assertTrue(wrapped.prefersAutoCompositing)
        assertTrue(wrapped.isCoordinatesDependent)

        val previousScale = BackdropQuality.inputScale
        try {
            BackdropQuality.inputScale = BackdropQuality.BALANCED
            assertEquals(0.5f, wrapped.effectInputScale)

            BackdropQuality.inputScale = BackdropQuality.PERFORMANCE
            assertEquals(0.5f, wrapped.effectInputScale)

            BackdropQuality.inputScale = BackdropQuality.QUALITY
            assertEquals(1f, wrapped.effectInputScale)
        } finally {
            BackdropQuality.inputScale = previousScale
        }
    }

    @Test
    fun `compact chapter panel backdrop enables auto compositing and clamps visible height`() {
        val base = object : Backdrop {
            override val isCoordinatesDependent: Boolean = true
            override fun DrawScope.drawBackdrop(
                density: Density,
                coordinates: LayoutCoordinates?,
                layerBlock: (GraphicsLayerScope.() -> Unit)?,
            ) = Unit
        }
        var rawHeight = -12f
        val wrapped = compactChapterPanelBackdrop(base) { rawHeight }
        assertTrue(wrapped.prefersAutoCompositing)
        assertTrue(wrapped is BottomClippedBackdrop)
        assertEquals(0f, (wrapped as BottomClippedBackdrop).visibleHeightPx)
        rawHeight = 840f
        assertEquals(840f, wrapped.visibleHeightPx)
    }

    @Test
    fun `compact panel pre-reveal staging never clips once visible`() {
        assertFalse(shouldPreMeasureCompactChapterPanel(panelExpanding = false, stage = COMPACT_PANEL_STAGE_UNMEASURED))
        assertFalse(shouldPreMeasureCompactChapterPanel(panelExpanding = false, stage = COMPACT_PANEL_STAGE_SHELL))
        assertFalse(shouldPreMeasureCompactChapterPanel(panelExpanding = false, stage = COMPACT_PANEL_STAGE_FULL))
        assertFalse(shouldPreMeasureCompactChapterPanel(panelExpanding = true, stage = COMPACT_PANEL_STAGE_UNMEASURED))
        assertTrue(shouldPreMeasureCompactChapterPanel(panelExpanding = true, stage = COMPACT_PANEL_STAGE_SHELL))
        assertTrue(shouldPreMeasureCompactChapterPanel(panelExpanding = true, stage = COMPACT_PANEL_STAGE_INITIAL_ROWS))
        assertTrue(shouldPreMeasureCompactChapterPanel(panelExpanding = true, stage = COMPACT_PANEL_STAGE_FULL))
        assertEquals(0f, compactChapterPanelMeasureHeightFraction(COMPACT_PANEL_STAGE_UNMEASURED, panelVisible = false))
        assertEquals(0f, compactChapterPanelMeasureHeightFraction(COMPACT_PANEL_STAGE_SHELL, panelVisible = false))
        assertEquals(0.34f, compactChapterPanelMeasureHeightFraction(COMPACT_PANEL_STAGE_INITIAL_ROWS, panelVisible = false))
        assertEquals(1f, compactChapterPanelMeasureHeightFraction(COMPACT_PANEL_STAGE_FULL, panelVisible = false))
        for (stage in COMPACT_PANEL_STAGE_UNMEASURED..COMPACT_PANEL_STAGE_FULL) {
            assertEquals(1f, compactChapterPanelMeasureHeightFraction(stage, panelVisible = true))
        }
    }

    @Test
    fun `wide summary offscreen cache runs only when live-glass summary cards are active`() {
        for (route in GlassSurfaceRoute.entries) {
            assertEquals(route == GlassSurfaceRoute.Live, shouldCacheWideSummary(true, true, route))
            assertFalse(shouldCacheWideSummary(hasContentBackdrop = false, showSummaryCards = true, glassRoute = route))
            assertFalse(shouldCacheWideSummary(hasContentBackdrop = true, showSummaryCards = false, glassRoute = route))
        }
    }

    @Test
    fun `chapter motion yields to reduced effects e-ink television and disabled animations`() {
        fun enabled(reduced: Boolean = false, eInk: Boolean = false, scale: Float = 1f, tv: Boolean = false) =
            chapterPanelMotionEnabled(reducedEffects = reduced, eInk = eInk, animatorScale = scale, isTv = tv)

        assertTrue(enabled())
        assertTrue(enabled(scale = 0.5f))
        assertFalse(enabled(reduced = true))
        assertFalse(enabled(eInk = true))
        assertFalse(enabled(scale = 0f))
        assertFalse(enabled(tv = true))
    }

    @Test
    fun `chapter entrance tracks expandable sheets without replaying always-open panels`() {
        // Always-open side pane never resets regardless of expansion progress.
        for (anchor in CompactDetailsPaneAnchor.entries) {
            assertTrue(chapterPanelMotionOpen(showCollapsedHandle = false, anchor = anchor, expansionProgress = 0f))
            assertTrue(chapterPanelMotionOpen(showCollapsedHandle = false, anchor = anchor, expansionProgress = 1f))
        }
        // Expandable compact sheet stays closed while collapsed, opens once revealed, and stays open when restored.
        assertFalse(chapterPanelMotionOpen(showCollapsedHandle = true, anchor = CompactDetailsPaneAnchor.Collapsed, expansionProgress = 0f))
        assertTrue(chapterPanelMotionOpen(showCollapsedHandle = true, anchor = CompactDetailsPaneAnchor.Collapsed, expansionProgress = 0.5f))
        assertTrue(chapterPanelMotionOpen(showCollapsedHandle = true, anchor = CompactDetailsPaneAnchor.Hovered, expansionProgress = 0f))
        assertTrue(chapterPanelMotionOpen(showCollapsedHandle = true, anchor = CompactDetailsPaneAnchor.Full, expansionProgress = 0f))
    }

    @Test
    fun `side pane plays its chapter entrance once per page`() {
        assertFalse(chapterEntranceIsOver(panelVisible = true, isSidePane = true, sidePaneEntered = false))
        assertTrue(chapterEntranceIsOver(panelVisible = true, isSidePane = true, sidePaneEntered = true))
        // The sheet has no such memory: it is over when restored open, and starts again on every opening.
        assertTrue(chapterEntranceIsOver(panelVisible = true, isSidePane = false, sidePaneEntered = false))
        assertFalse(chapterEntranceIsOver(panelVisible = false, isSidePane = false, sidePaneEntered = true))
    }

    @Test
    fun `side pane chapters wait until the pane can be seen`() {
        assertFalse(sidePaneIsArriving(0f))
        assertFalse(sidePaneIsArriving(RevealGroup.Dock.start.toFloat()))
        assertTrue(sidePaneIsArriving(RevealGroup.Dock.end.toFloat()))
        assertTrue(sidePaneIsArriving(GlassDetailsMotion.OpenMillis.toFloat()))
        // A page that opens without a reveal shows its pane at once.
        assertTrue(sidePaneIsArriving(null))
    }
}
