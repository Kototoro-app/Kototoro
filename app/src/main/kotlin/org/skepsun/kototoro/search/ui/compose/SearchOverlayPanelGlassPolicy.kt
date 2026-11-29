package org.skepsun.kototoro.search.ui.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.vibrancy
import com.kyant.shapes.RoundedRectangle
import org.skepsun.kototoro.core.prefs.InterfaceStyle
import org.skepsun.kototoro.core.ui.compose.LocalLiquidGlassBackdrop
import org.skepsun.kototoro.core.ui.glass.GlassPrefs
import org.skepsun.kototoro.core.ui.glass.GlassTuningParam
import org.skepsun.kototoro.core.ui.glass.GlassTuningScope
import org.skepsun.kototoro.core.ui.glass.GlassTuningState
import org.skepsun.kototoro.core.ui.glass.LocalGlassTuning
import org.skepsun.kototoro.core.ui.glass.emptyGlassTuningState
import org.skepsun.kototoro.core.ui.glass.rememberGlassPrefsOrFallback
import org.skepsun.kototoro.core.ui.theme.LocalInterfaceStyle
import org.skepsun.kototoro.core.ui.theme.isDarkTheme

/**
 * Large floating browse overlays are scroll/interaction hosts rather than pressable buttons, so
 * whole-container touch scaling is disabled.
 */
internal const val SEARCH_OVERLAY_PANEL_PRESS_FEEDBACK_ENABLED = false

/** Matches `RootGlassMenuOverlay`'s frosted plate in `GlassDropdownMenu.kt`. */
internal val FILTER_DRAWER_BLUR_RADIUS = 16.dp
internal const val FILTER_DRAWER_BASE_ALPHA = 0.48f
internal const val FILTER_DRAWER_SURFACE_ALPHA = 0.62f
internal const val FILTER_DRAWER_BORDER_ALPHA_DARK = 0.22f
internal const val FILTER_DRAWER_BORDER_ALPHA_LIGHT = 0.32f

/**
 * Uses the same frosted backdrop plate as the Favourites filter popup (`RootGlassMenuOverlay`)
 * without lens refraction or AMOLED gating, while still respecting Material style, global glass
 * off, Reduce visual effects, and Menu glass tuning.
 */
internal fun shouldUseFrostedFilterDrawerBackdrop(
    interfaceStyle: InterfaceStyle,
    prefs: GlassPrefs,
    hasBackdrop: Boolean,
    tuning: GlassTuningState,
): Boolean = interfaceStyle == InterfaceStyle.IOS &&
    prefs.isGlassEffectEnabled &&
    !prefs.isReducedVisualEffectsEnabled &&
    hasBackdrop &&
    tuning.isOn(GlassTuningScope.MENU, GlassTuningParam.GLASS_ENABLED)

/**
 * Tablet filter drawer surface: renders the same frosted 16dp-blur plate as the Favourites
 * filter popup when frosted glass is enabled, and a solid Material surface otherwise.
 */
@Composable
internal fun SearchFilterDrawerGlassSurface(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val backdrop = LocalLiquidGlassBackdrop.current
    val prefs = rememberGlassPrefsOrFallback()
    val tuning = LocalGlassTuning.current ?: remember { emptyGlassTuningState() }
    val useFrosted = shouldUseFrostedFilterDrawerBackdrop(
        interfaceStyle = LocalInterfaceStyle.current,
        prefs = prefs,
        hasBackdrop = backdrop != null,
        tuning = tuning,
    )
    if (useFrosted && backdrop != null) {
        val shape = RoundedRectangle(24.dp)
        val surfaceColor = MaterialTheme.colorScheme.surfaceContainer
        val isDark = MaterialTheme.colorScheme.isDarkTheme()
        val borderColor = if (isDark) {
            Color.White.copy(alpha = FILTER_DRAWER_BORDER_ALPHA_DARK)
        } else {
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = FILTER_DRAWER_BORDER_ALPHA_LIGHT)
        }
        Box(
            modifier = modifier
                .clip(shape)
                .background(surfaceColor.copy(alpha = FILTER_DRAWER_BASE_ALPHA), shape)
                .drawBackdrop(
                    backdrop = backdrop,
                    shape = { shape },
                    effects = {
                        vibrancy()
                        blur(FILTER_DRAWER_BLUR_RADIUS.toPx())
                    },
                    highlight = null,
                    onDrawSurface = {
                        drawRect(surfaceColor.copy(alpha = FILTER_DRAWER_SURFACE_ALPHA))
                    },
                )
                .border(1.dp, borderColor, shape),
        ) {
            CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
                content()
            }
        }
    } else {
        Surface(
            modifier = modifier,
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shadowElevation = 8.dp,
            content = content,
        )
    }
}
