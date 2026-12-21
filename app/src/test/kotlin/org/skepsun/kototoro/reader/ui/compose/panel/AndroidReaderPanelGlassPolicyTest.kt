package org.skepsun.kototoro.reader.ui.compose.panel

import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.unit.Density
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.BackdropQuality
import com.kyant.backdrop.BottomClippedBackdrop
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.ui.glass.GlassComponentRole
import org.skepsun.kototoro.core.ui.glass.autoCompositingBackdrop
import org.skepsun.kototoro.core.ui.glass.resolveGlassPressProgress
import org.skepsun.kototoro.core.ui.glass.shouldTrackGlassPress

class AndroidReaderPanelGlassPolicyTest {

    private fun fakeBackdrop(): Backdrop = object : Backdrop {
        override val isCoordinatesDependent: Boolean = true
        override fun DrawScope.drawBackdrop(
            density: Density,
            coordinates: LayoutCoordinates?,
            layerBlock: (GraphicsLayerScope.() -> Unit)?,
        ) = Unit
    }

    @Test
    fun `passive reader sheet disables full-sheet glass press feedback`() {
        assertFalse(READER_PANEL_SHEET_PRESS_FEEDBACK_ENABLED)
        assertFalse(
            shouldTrackGlassPress(
                componentRole = GlassComponentRole.Sheet,
                pressFeedbackEnabled = READER_PANEL_SHEET_PRESS_FEEDBACK_ENABLED,
            ),
        )
        assertEquals(
            0f,
            resolveGlassPressProgress(
                enabled = READER_PANEL_SHEET_PRESS_FEEDBACK_ENABLED,
                progress = 1f,
            ),
        )
    }

    @Test
    fun `interactive chrome controls retain their own press tracking`() {
        assertTrue(shouldTrackGlassPress(GlassComponentRole.PillControl, pressFeedbackEnabled = true))
        assertTrue(shouldTrackGlassPress(GlassComponentRole.BottomBar, pressFeedbackEnabled = true))
    }

    @Test
    fun `auto compositing wrapper sets prefersAutoCompositing once and avoids double wrapping`() {
        val base = fakeBackdrop()
        assertFalse(base.prefersAutoCompositing)
        val wrapped = autoCompositingBackdrop(base)
        assertTrue(wrapped.prefersAutoCompositing)
        assertTrue(wrapped.isCoordinatesDependent)
        assertSame(wrapped, autoCompositingBackdrop(wrapped))
    }

    @Test
    fun `reader panel sheet backdrop enables auto compositing, quality scale, and clamped bottom clipping`() {
        val base = fakeBackdrop()
        val unclipped = readerPanelSheetBackdrop(base)
        assertTrue(unclipped.prefersAutoCompositing)
        assertFalse(unclipped is BottomClippedBackdrop)

        var rawVisibleHeight = -24f
        val clipped = readerPanelSheetBackdrop(base) { rawVisibleHeight }
        assertTrue(clipped.prefersAutoCompositing)
        assertTrue(clipped is BottomClippedBackdrop)
        assertEquals(0f, (clipped as BottomClippedBackdrop).visibleHeightPx)
        rawVisibleHeight = 1420f
        assertEquals(1420f, clipped.visibleHeightPx)

        val previousScale = BackdropQuality.inputScale
        try {
            BackdropQuality.inputScale = BackdropQuality.BALANCED
            assertEquals(0.5f, unclipped.effectInputScale)
            assertEquals(0.5f, clipped.effectInputScale)

            BackdropQuality.inputScale = BackdropQuality.PERFORMANCE
            assertEquals(0.5f, unclipped.effectInputScale)
            assertEquals(0.5f, clipped.effectInputScale)

            BackdropQuality.inputScale = BackdropQuality.QUALITY
            assertEquals(1f, unclipped.effectInputScale)
            assertEquals(1f, clipped.effectInputScale)
        } finally {
            BackdropQuality.inputScale = previousScale
        }
    }
}
