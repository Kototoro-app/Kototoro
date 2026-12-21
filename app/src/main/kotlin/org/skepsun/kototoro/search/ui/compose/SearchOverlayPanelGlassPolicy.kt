package org.skepsun.kototoro.search.ui.compose

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.BackdropQuality
import com.kyant.backdrop.BottomClippedBackdrop
import com.kyant.backdrop.CachedGlassShape
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.vibrancy
import com.kyant.shapes.RoundedRectangle
import org.skepsun.kototoro.core.prefs.InterfaceStyle
import org.skepsun.kototoro.core.ui.compose.LocalLiquidGlassBackdrop
import org.skepsun.kototoro.core.ui.compose.LocalStableSheetDismiss
import org.skepsun.kototoro.core.ui.compose.StableSheetMaxScrimAlpha
import org.skepsun.kototoro.core.ui.glass.GlassPrefs
import org.skepsun.kototoro.core.ui.glass.GlassTuningParam
import org.skepsun.kototoro.core.ui.glass.GlassTuningScope
import org.skepsun.kototoro.core.ui.glass.GlassTuningState
import org.skepsun.kototoro.core.ui.glass.LocalGlassTuning
import org.skepsun.kototoro.core.ui.glass.emptyGlassTuningState
import org.skepsun.kototoro.core.ui.glass.rememberGlassPrefsOrFallback
import org.skepsun.kototoro.core.ui.theme.LocalInterfaceStyle
import org.skepsun.kototoro.core.ui.theme.isDarkTheme
import org.skepsun.kototoro.main.ui.compose.FilterPanelGlassBaseAlpha
import org.skepsun.kototoro.main.ui.compose.FilterPanelGlassBlurRadius
import org.skepsun.kototoro.main.ui.compose.FilterPanelGlassSurfaceAlpha

/**
 * Large floating browse overlays are scroll/interaction hosts rather than pressable buttons, so
 * whole-container touch scaling is disabled.
 */
internal const val SEARCH_OVERLAY_PANEL_PRESS_FEEDBACK_ENABLED = false

/** Matches the Favourites filter popup (`SourceTagDropdown` -> `RootGlassMenuOverlay`). */
internal val FILTER_DRAWER_BLUR_RADIUS = FilterPanelGlassBlurRadius
internal const val FILTER_DRAWER_BASE_ALPHA = FilterPanelGlassBaseAlpha
internal const val FILTER_DRAWER_SURFACE_ALPHA = FilterPanelGlassSurfaceAlpha
internal const val FILTER_DRAWER_BORDER_ALPHA_DARK = 0.22f
internal const val FILTER_DRAWER_BORDER_ALPHA_LIGHT = 0.32f
internal const val FILTER_SHEET_FROSTED_SCRIM_ALPHA = 0.32f
internal const val FILTER_SHEET_SOLID_SCRIM_ALPHA = StableSheetMaxScrimAlpha

internal fun resolveFilterSheetScrimAlpha(useFrosted: Boolean): Float =
    if (useFrosted) FILTER_SHEET_FROSTED_SCRIM_ALPHA else FILTER_SHEET_SOLID_SCRIM_ALPHA

/**
 * Artwork blur themes set `colorScheme.background` to `Color.Transparent`. Filling the backdrop
 * recording buffer with an opaque base before compositing the backdrop guarantees `alpha == 1f`
 * input to `blur(16.dp)` so unblurred grid text and cover edges can never bleed through.
 */
internal fun resolveOpaqueFilterBackdropBaseColor(
    background: Color,
    surface: Color,
): Color = if (background.alpha >= 1f) background else surface.copy(alpha = 1f)

/** Matches `chapterPanelEffectInputScale` in `DetailsPane.kt`: half-res input on Performance/Balanced, full-res on Quality. */
internal fun filterPanelEffectInputScale(qualityScale: Float): Float =
    if (qualityScale == BackdropQuality.QUALITY) 1f else 0.5f

/**
 * Wraps the route backdrop so large filter overlays use `CompositingStrategy.Auto`, half-resolution
 * blur input on Performance/Balanced, and (for compact bottom sheets) 128-texel height clipping.
 */
internal fun filterPanelBackdrop(
    base: Backdrop,
    visibleHeightPxProvider: (() -> Float)? = null,
): Backdrop = if (visibleHeightPxProvider != null) {
    object : Backdrop by base, BottomClippedBackdrop {
        override val visibleHeightPx: Float
            get() = visibleHeightPxProvider().coerceAtLeast(0f)
        override val effectInputScale: Float
            get() = filterPanelEffectInputScale(BackdropQuality.inputScale)
        override val prefersAutoCompositing: Boolean
            get() = true
    }
} else {
    object : Backdrop by base {
        override val effectInputScale: Float
            get() = filterPanelEffectInputScale(BackdropQuality.inputScale)
        override val prefersAutoCompositing: Boolean
            get() = true
    }
}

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

private val SearchFilterSheetShape = CachedGlassShape(RoundedRectangle(28.dp))
private val SearchFilterDrawerShape = CachedGlassShape(RoundedRectangle(24.dp))
private val SearchFilterCustomShapes = mutableMapOf<Dp, CachedGlassShape>()

internal fun searchFilterGlassShape(cornerRadius: Dp): CachedGlassShape = when (cornerRadius) {
    28.dp -> SearchFilterSheetShape
    24.dp -> SearchFilterDrawerShape
    else -> SearchFilterCustomShapes.getOrPut(cornerRadius) { CachedGlassShape(RoundedRectangle(cornerRadius)) }
}

/**
 * Search filter drawer / sheet surface: renders the same frosted 16dp-blur plate as the Favourites
 * filter popup when frosted glass is enabled, and an opaque solid Material surface otherwise.
 */
@Composable
internal fun SearchFilterDrawerGlassSurface(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 24.dp,
    visibleHeightPxProvider: (() -> Float)? = null,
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
        val cachedShape = searchFilterGlassShape(cornerRadius)
        val surfaceColor = MaterialTheme.colorScheme.surfaceContainer
        val opaqueBaseColor = resolveOpaqueFilterBackdropBaseColor(
            background = MaterialTheme.colorScheme.background,
            surface = MaterialTheme.colorScheme.surface,
        )
        val panelBackdrop = remember(backdrop, visibleHeightPxProvider) {
            filterPanelBackdrop(backdrop, visibleHeightPxProvider)
        }
        val isDark = MaterialTheme.colorScheme.isDarkTheme()
        val borderColor = if (isDark) {
            Color.White.copy(alpha = FILTER_DRAWER_BORDER_ALPHA_DARK)
        } else {
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = FILTER_DRAWER_BORDER_ALPHA_LIGHT)
        }
        val dismissSheet = LocalStableSheetDismiss.current
        Box(
            modifier = modifier
                .then(cachedShape.clip(visibleHeightPxProvider))
                .pointerInput(cachedShape, dismissSheet, visibleHeightPxProvider) {
                    if (dismissSheet == null) return@pointerInput
                    awaitEachGesture {
                        val down = awaitFirstDown(
                            requireUnconsumed = false,
                            pass = PointerEventPass.Initial,
                        )
                        val inside = cachedShape.contains(
                            point = down.position,
                            size = size.toSize(),
                            density = this,
                            visibleHeightPx = visibleHeightPxProvider?.invoke(),
                        )
                        if (!inside) {
                            down.consume()
                            val up = waitForUpOrCancellation(pass = PointerEventPass.Initial)
                            if (up != null) {
                                up.consume()
                                dismissSheet()
                            }
                        }
                    }
                }
                .pointerInput(Unit) { detectTapGestures {} }
                .then(cachedShape.foreground(borderColor)),
        ) {
            // Childless sibling RenderNode: scrolling foreground content() never invalidates
            // DrawBackdropNode or forces the GPU to re-blur the stationary backdrop.
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .drawBackdrop(
                        backdrop = panelBackdrop,
                        shape = { cachedShape },
                        effects = {
                            vibrancy()
                            blur(FILTER_DRAWER_BLUR_RADIUS.toPx())
                        },
                        highlight = null,
                        onDrawBackdrop = { drawBackdrop ->
                            drawRect(opaqueBaseColor)
                            drawBackdrop()
                        },
                        onDrawSurface = {
                            drawRect(surfaceColor.copy(alpha = FILTER_DRAWER_SURFACE_ALPHA))
                        },
                    ),
            )
            Box(modifier = Modifier.fillMaxSize()) {
                CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
                    content()
                }
            }
        }
    } else {
        Surface(
            modifier = modifier.pointerInput(Unit) { detectTapGestures {} },
            shape = RoundedCornerShape(cornerRadius),
            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 1f),
            shadowElevation = 8.dp,
            content = content,
        )
    }
}
