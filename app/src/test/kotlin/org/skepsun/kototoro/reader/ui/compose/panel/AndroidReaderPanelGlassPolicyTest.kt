package org.skepsun.kototoro.reader.ui.compose.panel

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.ui.glass.GlassComponentRole
import org.skepsun.kototoro.core.ui.glass.resolveGlassPressProgress
import org.skepsun.kototoro.core.ui.glass.shouldTrackGlassPress

class AndroidReaderPanelGlassPolicyTest {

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
}
