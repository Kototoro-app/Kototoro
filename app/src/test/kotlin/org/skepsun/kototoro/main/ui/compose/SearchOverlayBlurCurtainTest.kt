package org.skepsun.kototoro.main.ui.compose

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.prefs.InterfaceStyle
import org.skepsun.kototoro.core.ui.glass.GlassPrefs
import org.skepsun.kototoro.core.ui.glass.GlassTuningParam
import org.skepsun.kototoro.core.ui.glass.GlassTuningScope
import org.skepsun.kototoro.core.ui.glass.emptyGlassTuningState

class SearchOverlayBlurCurtainTest {

    private val defaultGlassPrefs = GlassPrefs(
        isGlassEffectEnabled = true,
        isReducedVisualEffectsEnabled = false,
        immersiveStrengthPercent = 100,
        edgeBlurRadiusDp = 12,
        isTopImmersiveEdgeEnabled = true,
        isBottomImmersiveEdgeEnabled = true,
    )

    @Test
    fun `backdrop blur is enabled only when iOS style, glass, RenderEffect, backdrop, and panel tuning are active`() {
        assertTrue(
            shouldUseSearchOverlayBackdropBlur(
                interfaceStyle = InterfaceStyle.IOS,
                prefs = defaultGlassPrefs,
                hasBackdrop = true,
                isRenderEffectSupported = true,
                tuning = emptyGlassTuningState(),
            ),
        )
        assertFalse(
            shouldUseSearchOverlayBackdropBlur(
                interfaceStyle = InterfaceStyle.MATERIAL_3_EXPRESSIVE,
                prefs = defaultGlassPrefs,
                hasBackdrop = true,
                isRenderEffectSupported = true,
                tuning = emptyGlassTuningState(),
            ),
        )
        assertFalse(
            shouldUseSearchOverlayBackdropBlur(
                interfaceStyle = InterfaceStyle.IOS,
                prefs = defaultGlassPrefs.copy(isGlassEffectEnabled = false),
                hasBackdrop = true,
                isRenderEffectSupported = true,
                tuning = emptyGlassTuningState(),
            ),
        )
        assertFalse(
            shouldUseSearchOverlayBackdropBlur(
                interfaceStyle = InterfaceStyle.IOS,
                prefs = defaultGlassPrefs.copy(isReducedVisualEffectsEnabled = true),
                hasBackdrop = true,
                isRenderEffectSupported = true,
                tuning = emptyGlassTuningState(),
            ),
        )
        assertFalse(
            shouldUseSearchOverlayBackdropBlur(
                interfaceStyle = InterfaceStyle.IOS,
                prefs = defaultGlassPrefs,
                hasBackdrop = false,
                isRenderEffectSupported = true,
                tuning = emptyGlassTuningState(),
            ),
        )
        assertFalse(
            shouldUseSearchOverlayBackdropBlur(
                interfaceStyle = InterfaceStyle.IOS,
                prefs = defaultGlassPrefs,
                hasBackdrop = true,
                isRenderEffectSupported = false,
                tuning = emptyGlassTuningState(),
            ),
        )
        val panelOff = emptyGlassTuningState().withValues(
            mapOf((GlassTuningScope.MENU to GlassTuningParam.GLASS_ENABLED) to 0f),
        )
        assertFalse(
            shouldUseSearchOverlayBackdropBlur(
                interfaceStyle = InterfaceStyle.IOS,
                prefs = defaultGlassPrefs,
                hasBackdrop = true,
                isRenderEffectSupported = true,
                tuning = panelOff,
            ),
        )
    }

    @Test
    fun `resolveSearchOverlayBlurRadius scales monotonically and clamps spring overshoot`() {
        assertEquals(0.dp, resolveSearchOverlayBlurRadius(0f, 24.dp))
        assertEquals(0.dp, resolveSearchOverlayBlurRadius(-0.05f, 24.dp))
        assertEquals(12.dp, resolveSearchOverlayBlurRadius(0.5f, 24.dp))
        assertEquals(24.dp, resolveSearchOverlayBlurRadius(1f, 24.dp))
        assertEquals(24.dp, resolveSearchOverlayBlurRadius(1.06f, 24.dp))
    }

    @Test
    fun `top-down scrim stops sweep cleanly from transparent to full veil`() {
        val top = Color.Black.copy(alpha = 0.6f)
        val bottom = Color.Black.copy(alpha = 0.45f)

        val start = searchOverlayTopDownScrimStops(0f, top, bottom)
        assertEquals(0f, start.first().second.alpha)
        assertEquals(0f, start.last().second.alpha)

        val mid = searchOverlayTopDownScrimStops(0.5f, top, bottom)
        assertTrue(mid.first().second.alpha > 0.5f)
        assertEquals(0f, mid.last().second.alpha)
        mid.toList().zipWithNext().forEach { (a, b) -> assertTrue(b.first > a.first) }

        val end = searchOverlayTopDownScrimStops(1f, top, bottom)
        assertEquals(top.alpha, end.first().second.alpha, 0.001f)
        assertEquals(bottom.alpha, end.last().second.alpha, 0.001f)
    }
}
