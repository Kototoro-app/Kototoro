package org.skepsun.kototoro.core.ui.glass

import androidx.compose.ui.graphics.Color
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class GlassPressIndicationTest {

    @Test
    fun `glass press alpha clamps to unit interval`() {
        assertEquals(0f, clampGlassPressAlpha(-0.5f))
        assertEquals(0f, clampGlassPressAlpha(0f))
        assertEquals(GlassPressOverlayAlpha, clampGlassPressAlpha(GlassPressOverlayAlpha))
        assertEquals(1f, clampGlassPressAlpha(1f))
        assertEquals(1f, clampGlassPressAlpha(1.8f))
    }

    @Test
    fun `glass press indication implements value equality with clamped alpha`() {
        val base = GlassPressIndication(Color.White, 0.14f)
        assertEquals(base, GlassPressIndication(Color.White, 0.14f))
        assertEquals(base.hashCode(), GlassPressIndication(Color.White, 0.14f).hashCode())
        assertEquals(GlassPressIndication(Color.White, 0f), GlassPressIndication(Color.White, -1f))
        assertEquals(GlassPressIndication(Color.White, 1f), GlassPressIndication(Color.White, 2f))
        assertNotEquals(base, GlassPressIndication(Color.Black, 0.14f))
        assertNotEquals(base, GlassPressIndication(Color.White, 0.2f))
    }

    @Test
    fun `live glass press deferral matches pressable roles and enabled toggles`() {
        val pressable = setOf(
            GlassComponentRole.BottomBar,
            GlassComponentRole.PillControl,
            GlassComponentRole.BottomPanel,
        )
        for (role in GlassComponentRole.entries) {
            val expected = role in pressable
            assertEquals(
                expected,
                shouldDeferPressFeedbackToLiveGlass(
                    isLiveGlass = true,
                    componentRole = role,
                    pressFeedbackEnabled = true,
                ),
                "Role $role with live glass and press feedback enabled",
            )
            assertFalse(
                shouldDeferPressFeedbackToLiveGlass(
                    isLiveGlass = false,
                    componentRole = role,
                    pressFeedbackEnabled = true,
                ),
                "Role $role without live glass should not defer press feedback",
            )
            assertFalse(
                shouldDeferPressFeedbackToLiveGlass(
                    isLiveGlass = true,
                    componentRole = role,
                    pressFeedbackEnabled = false,
                ),
                "Role $role with press feedback disabled should not defer press feedback",
            )
        }
        assertTrue(
            shouldDeferPressFeedbackToLiveGlass(
                isLiveGlass = true,
                componentRole = GlassComponentRole.PillControl,
                pressFeedbackEnabled = true,
            ),
        )
    }
}
