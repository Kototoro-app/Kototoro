package org.skepsun.kototoro.details.ui.compose

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import org.skepsun.kototoro.core.ui.theme.CoverDominantColor
import org.skepsun.kototoro.core.ui.theme.buildMaterialKolorScheme

private const val DETAILS_COVER_MONET_TRANSITION_MS = 320

internal fun resolveDetailsColorSchemeAnimationEnabled(
    useCoverAdaptiveAccent: Boolean,
    isPureEdition: Boolean,
    reducedVisualEffects: Boolean,
): Boolean = useCoverAdaptiveAccent && !isPureEdition && !reducedVisualEffects

internal fun resolvePanoramaDownsampleBlur(
    isWideAdaptiveLayout: Boolean,
    isIosStyle: Boolean,
    isPureEdition: Boolean,
): Boolean = isWideAdaptiveLayout || isIosStyle || isPureEdition

/**
 * Resolves the Details screen's [ColorScheme]:
 * - In Pure edition (`useCoverAdaptiveAccent = true`), builds a complete MaterialKolor HCT
 *   expressive [ColorScheme] from [dominantCoverColor] when cover adaptive tinting is enabled,
 *   preserving Light / Dark / AMOLED surface calibration; otherwise keeps [baseColorScheme].
 * - In Standard edition (`useCoverAdaptiveAccent = false`), preserves the existing high-contrast
 *   white text override on dark themes.
 */
internal fun resolveDetailsCoverColorScheme(
    baseColorScheme: ColorScheme,
    dominantCoverColor: Color?,
    useCoverAdaptiveAccent: Boolean,
    isCoverAdaptiveTintEnabled: Boolean,
    isDarkTheme: Boolean,
    isAmoledTheme: Boolean,
): ColorScheme {
    if (useCoverAdaptiveAccent) {
        if (isCoverAdaptiveTintEnabled && dominantCoverColor != null) {
            return buildMaterialKolorScheme(
                seedColor = dominantCoverColor,
                darkTheme = isDarkTheme,
                isAmoled = isAmoledTheme,
                expressive = true,
            )
        }
        return baseColorScheme
    }
    return if (isDarkTheme) {
        baseColorScheme.copy(
            onBackground = Color.White,
            onSurface = Color.White,
            onSurfaceVariant = Color.White,
        )
    } else {
        baseColorScheme
    }
}

/**
 * Resolves the Details page canvas color beneath the half-screen panorama cover:
 * - When cover-adaptive tinting is disabled in Pure edition, returns [baseSurfaceColor] cleanly.
 * - When enabled (or in Standard edition), blends [dominantCoverColor] smoothly into
 *   [baseSurfaceColor] so the half-screen panorama fades seamlessly into the cover-tinted canvas.
 * - In AMOLED dark mode (`isDarkTheme && isAmoledTheme`), keeps [baseSurfaceColor] (`#000000`)
 *   true black when Pure cover adaptive tinting is active while all elevated controls/surfaces adopt
 *   the cover Monet palette.
 */
internal fun resolveDetailsPageBackgroundColor(
    baseSurfaceColor: Color,
    dominantCoverColor: Color?,
    useCoverAdaptiveAccent: Boolean,
    isCoverAdaptiveTintEnabled: Boolean,
    isDarkTheme: Boolean,
    isAmoledTheme: Boolean,
    reducedVisualEffects: Boolean,
    dominantBackgroundStrength: Float,
): Color {
    if (useCoverAdaptiveAccent && !isCoverAdaptiveTintEnabled) {
        return baseSurfaceColor
    }
    if (useCoverAdaptiveAccent && isDarkTheme && isAmoledTheme) {
        return baseSurfaceColor
    }
    return CoverDominantColor.resolvePageBackground(
        baseColor = baseSurfaceColor,
        dominantColor = dominantCoverColor,
        isDarkTheme = isDarkTheme,
        increasedContrast = reducedVisualEffects,
        strength = dominantBackgroundStrength,
    )
}

/**
 * Smoothly cross-fades [ColorScheme] transitions when the cover's dominant color finishes decoding
 * asynchronously, using a single [Animatable] instead of per-token animators and performing zero
 * HCT math per frame. When already settled (or when cached on frame 1), returns [target] directly.
 */
@Composable
internal fun rememberAnimatedDetailsColorScheme(
    target: ColorScheme,
    animate: Boolean,
): ColorScheme {
    if (!animate) return target
    var previousScheme by remember { mutableStateOf(target) }
    var activeTarget by remember { mutableStateOf(target) }
    val progress = remember { Animatable(1f) }

    LaunchedEffect(target) {
        if (target.hasSameKeyColors(activeTarget)) return@LaunchedEffect
        previousScheme = lerpColorScheme(previousScheme, activeTarget, progress.value)
        activeTarget = target
        progress.snapTo(0f)
        progress.animateTo(
            targetValue = 1f,
            animationSpec = tween(
                durationMillis = DETAILS_COVER_MONET_TRANSITION_MS,
                easing = FastOutSlowInEasing,
            ),
        )
        previousScheme = target
    }

    val fraction = progress.value
    return if (fraction >= 0.999f || previousScheme.hasSameKeyColors(activeTarget)) {
        activeTarget
    } else {
        lerpColorScheme(previousScheme, activeTarget, fraction)
    }
}

private fun ColorScheme.hasSameKeyColors(other: ColorScheme): Boolean =
    this === other || (
        primary == other.primary &&
            primaryContainer == other.primaryContainer &&
            surface == other.surface &&
            background == other.background &&
            surfaceContainer == other.surfaceContainer &&
            onSurface == other.onSurface
        )

internal fun lerpColorScheme(
    start: ColorScheme,
    stop: ColorScheme,
    fraction: Float,
): ColorScheme {
    val t = fraction.coerceIn(0f, 1f)
    return stop.copy(
        primary = lerp(start.primary, stop.primary, t),
        onPrimary = lerp(start.onPrimary, stop.onPrimary, t),
        primaryContainer = lerp(start.primaryContainer, stop.primaryContainer, t),
        onPrimaryContainer = lerp(start.onPrimaryContainer, stop.onPrimaryContainer, t),
        inversePrimary = lerp(start.inversePrimary, stop.inversePrimary, t),
        secondary = lerp(start.secondary, stop.secondary, t),
        onSecondary = lerp(start.onSecondary, stop.onSecondary, t),
        secondaryContainer = lerp(start.secondaryContainer, stop.secondaryContainer, t),
        onSecondaryContainer = lerp(start.onSecondaryContainer, stop.onSecondaryContainer, t),
        tertiary = lerp(start.tertiary, stop.tertiary, t),
        onTertiary = lerp(start.onTertiary, stop.onTertiary, t),
        tertiaryContainer = lerp(start.tertiaryContainer, stop.tertiaryContainer, t),
        onTertiaryContainer = lerp(start.onTertiaryContainer, stop.onTertiaryContainer, t),
        background = lerp(start.background, stop.background, t),
        onBackground = lerp(start.onBackground, stop.onBackground, t),
        surface = lerp(start.surface, stop.surface, t),
        onSurface = lerp(start.onSurface, stop.onSurface, t),
        surfaceVariant = lerp(start.surfaceVariant, stop.surfaceVariant, t),
        onSurfaceVariant = lerp(start.onSurfaceVariant, stop.onSurfaceVariant, t),
        surfaceTint = lerp(start.surfaceTint, stop.surfaceTint, t),
        inverseSurface = lerp(start.inverseSurface, stop.inverseSurface, t),
        inverseOnSurface = lerp(start.inverseOnSurface, stop.inverseOnSurface, t),
        outline = lerp(start.outline, stop.outline, t),
        outlineVariant = lerp(start.outlineVariant, stop.outlineVariant, t),
        surfaceBright = lerp(start.surfaceBright, stop.surfaceBright, t),
        surfaceDim = lerp(start.surfaceDim, stop.surfaceDim, t),
        surfaceContainerLowest = lerp(start.surfaceContainerLowest, stop.surfaceContainerLowest, t),
        surfaceContainerLow = lerp(start.surfaceContainerLow, stop.surfaceContainerLow, t),
        surfaceContainer = lerp(start.surfaceContainer, stop.surfaceContainer, t),
        surfaceContainerHigh = lerp(start.surfaceContainerHigh, stop.surfaceContainerHigh, t),
        surfaceContainerHighest = lerp(start.surfaceContainerHighest, stop.surfaceContainerHighest, t),
        primaryFixed = lerp(start.primaryFixed, stop.primaryFixed, t),
        primaryFixedDim = lerp(start.primaryFixedDim, stop.primaryFixedDim, t),
        onPrimaryFixed = lerp(start.onPrimaryFixed, stop.onPrimaryFixed, t),
        onPrimaryFixedVariant = lerp(start.onPrimaryFixedVariant, stop.onPrimaryFixedVariant, t),
        secondaryFixed = lerp(start.secondaryFixed, stop.secondaryFixed, t),
        secondaryFixedDim = lerp(start.secondaryFixedDim, stop.secondaryFixedDim, t),
        onSecondaryFixed = lerp(start.onSecondaryFixed, stop.onSecondaryFixed, t),
        onSecondaryFixedVariant = lerp(start.onSecondaryFixedVariant, stop.onSecondaryFixedVariant, t),
        tertiaryFixed = lerp(start.tertiaryFixed, stop.tertiaryFixed, t),
        tertiaryFixedDim = lerp(start.tertiaryFixedDim, stop.tertiaryFixedDim, t),
        onTertiaryFixed = lerp(start.onTertiaryFixed, stop.onTertiaryFixed, t),
        onTertiaryFixedVariant = lerp(start.onTertiaryFixedVariant, stop.onTertiaryFixedVariant, t),
    )
}
