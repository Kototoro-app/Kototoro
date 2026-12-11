package org.skepsun.kototoro.main.ui.compose

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.BackdropEffectScope
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.drawPlainBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.isRenderEffectSupported
import org.skepsun.kototoro.core.prefs.InterfaceStyle
import org.skepsun.kototoro.core.ui.compose.LocalArtworkBackdrop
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
import org.skepsun.kototoro.search.ui.compose.filterPanelBackdrop
import org.skepsun.kototoro.search.ui.compose.resolveOpaqueFilterBackdropBaseColor

internal val SEARCH_OVERLAY_MAX_BLUR_RADIUS = 24.dp
private const val SEARCH_OVERLAY_WAVE_FEATHER = 0.34f
private const val SEARCH_OVERLAY_SETTLED_PROGRESS = 0.995f

internal fun shouldUseSearchOverlayBackdropBlur(
    interfaceStyle: InterfaceStyle,
    prefs: GlassPrefs,
    hasBackdrop: Boolean,
    isRenderEffectSupported: Boolean,
    tuning: GlassTuningState,
): Boolean = interfaceStyle == InterfaceStyle.IOS &&
    prefs.isGlassEffectEnabled &&
    !prefs.isReducedVisualEffectsEnabled &&
    hasBackdrop &&
    isRenderEffectSupported &&
    tuning.isOn(GlassTuningScope.MENU, GlassTuningParam.GLASS_ENABLED)

internal fun resolveSearchOverlayBlurRadius(
    progress: Float,
    maxRadius: Dp = SEARCH_OVERLAY_MAX_BLUR_RADIUS,
): Dp {
    val p = progress.coerceIn(0f, 1f)
    if (p <= 0f || maxRadius <= 0.dp) return 0.dp
    return maxRadius * p
}

/**
 * Matching soft-feathered top-down color stops for the frosted veil or tonal scrim fallback.
 */
internal fun searchOverlayTopDownScrimStops(
    progress: Float,
    topColor: Color,
    bottomColor: Color,
): Array<Pair<Float, Color>> {
    val p = progress.coerceIn(0f, 1f)
    if (p <= 0f) {
        return arrayOf(0f to Color.Transparent, 1f to Color.Transparent)
    }
    if (p >= SEARCH_OVERLAY_SETTLED_PROGRESS) {
        return arrayOf(0f to topColor, 1f to bottomColor)
    }
    val topAlphaFactor = (p / 0.24f).coerceIn(0f, 1f)
    val effectiveTop = topColor.copy(alpha = topColor.alpha * topAlphaFactor)
    val frontEnd = p * (1f + SEARCH_OVERLAY_WAVE_FEATHER)
    val fullEnd = (frontEnd - SEARCH_OVERLAY_WAVE_FEATHER).coerceIn(0f, 1f)
    val clampedFront = frontEnd.coerceIn(0f, 1f)
    val bottomFactor = if (frontEnd <= 1f) {
        0f
    } else {
        ((frontEnd - 1f) / SEARCH_OVERLAY_WAVE_FEATHER).coerceIn(0f, 1f)
    }
    val effectiveBottom = bottomColor.copy(alpha = bottomColor.alpha * bottomFactor)
    return buildList(4) {
        add(0f to effectiveTop)
        if (fullEnd in 0.01f..0.99f) {
            val midColor = androidx.compose.ui.graphics.lerp(effectiveTop, bottomColor, fullEnd)
            add(fullEnd to midColor)
        }
        if (clampedFront > (last().first + 0.01f) && clampedFront < 0.99f) {
            add(clampedFront to Color.Transparent)
        }
        add(1f to effectiveBottom)
    }.toTypedArray()
}

/**
 * Full-screen childless sibling RenderNode behind [KototoroSearchOverlay]'s content.
 *
 * Uses a single persistent half-resolution [drawPlainBackdrop] layer (never swapped on settle)
 * reading [progressProvider] inside the effect and draw phases so the spring animation causes
 * zero recompositions. Applies [blur] with [TileMode.Clamp] *before* [vibrancy] so
 * `DrawBackdropNode` keeps `padding == 0f` and all four screen corners stay uniformly blurred.
 * Degrades cleanly to a soft top-down tonal veil in Material style, Glass OFF, Reduced Visual
 * Effects ON, or API < 31.
 */
@Composable
internal fun SearchOverlayBlurCurtain(
    progressProvider: () -> Float,
    modifier: Modifier = Modifier,
) {
    val routeBackdrop = LocalLiquidGlassBackdrop.current
    val artworkBackdrop = LocalArtworkBackdrop.current
    val prefs = rememberGlassPrefsOrFallback()
    val tuning = LocalGlassTuning.current ?: remember { emptyGlassTuningState() }
    val useLiveBlur = shouldUseSearchOverlayBackdropBlur(
        interfaceStyle = LocalInterfaceStyle.current,
        prefs = prefs,
        hasBackdrop = routeBackdrop != null,
        isRenderEffectSupported = isRenderEffectSupported(),
        tuning = tuning,
    )
    val colorScheme = MaterialTheme.colorScheme
    val isDark = colorScheme.isDarkTheme()
    val opaqueBaseColor = resolveOpaqueFilterBackdropBaseColor(
        background = colorScheme.background,
        surface = colorScheme.surface,
    )
    val veilTopColor = when {
        useLiveBlur && isDark -> colorScheme.surfaceContainerLowest.copy(alpha = 0.54f)
        useLiveBlur -> colorScheme.surface.copy(alpha = 0.62f)
        else -> colorScheme.surfaceContainerLowest.copy(alpha = 0.97f)
    }
    val veilBottomColor = when {
        useLiveBlur && isDark -> colorScheme.surfaceContainerLowest.copy(alpha = 0.68f)
        useLiveBlur -> colorScheme.surface.copy(alpha = 0.74f)
        else -> colorScheme.surfaceContainerLowest.copy(alpha = 0.95f)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            // Consume pointer events on empty overlay areas so taps/drags never leak through.
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent().changes.forEach { it.consume() }
                    }
                }
            },
    ) {
        if (useLiveBlur && routeBackdrop != null) {
            // This overlay is a sibling of the route. The host exposes the raw route layer,
            // which is transparent wherever the app's artwork shows through.
            val sceneBackdrop = if (artworkBackdrop != null) {
                rememberCombinedBackdrop(artworkBackdrop, routeBackdrop)
            } else {
                routeBackdrop
            }
            val panelBackdrop = remember(sceneBackdrop) { filterPanelBackdrop(sceneBackdrop) }
            val effects: BackdropEffectScope.() -> Unit = remember(progressProvider) {
                {
                    val radiusPx = resolveSearchOverlayBlurRadius(
                        progress = progressProvider(),
                        maxRadius = SEARCH_OVERLAY_MAX_BLUR_RADIUS,
                    ).toPx()
                    if (radiusPx > 0.5f) {
                        // Blur FIRST with TileMode.Clamp while renderEffect is null so
                        // DrawBackdropNode keeps padding == 0f (uniform blur all the way into
                        // all four screen corners with no transparent edge halo).
                        blur(radiusPx, edgeTreatment = TileMode.Clamp)
                        vibrancy()
                    }
                }
            }
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .drawPlainBackdrop(
                        backdrop = panelBackdrop,
                        shape = { RectangleShape },
                        effects = effects,
                        // The blur buffer is downsampled. Fill the full-size destination
                        // so transparent pixels cannot reveal sharp content under the curtain.
                        onDrawBehind = { drawRect(opaqueBaseColor) },
                    ),
            )
        }
        Box(
            modifier = Modifier
                .matchParentSize()
                .drawBehind {
                    val progress = progressProvider()
                    if (progress <= 0.001f) return@drawBehind
                    val stops = searchOverlayTopDownScrimStops(
                        progress = progress,
                        topColor = veilTopColor,
                        bottomColor = veilBottomColor,
                    )
                    drawRect(
                        brush = Brush.verticalGradient(
                            colorStops = stops,
                            startY = 0f,
                            endY = size.height,
                        ),
                    )
                },
        )
    }
}
