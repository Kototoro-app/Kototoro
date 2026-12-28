package org.skepsun.kototoro.main.ui.compose

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import org.skepsun.kototoro.core.ui.compose.ProvideComposeRipple
import org.skepsun.kototoro.core.ui.theme.LocalAmoledTheme
import org.skepsun.kototoro.core.ui.theme.buildMaterialKolorScheme
import org.skepsun.kototoro.core.ui.theme.isDarkTheme
import org.skepsun.kototoro.details.ui.compose.lerpColorScheme

internal const val PURE_BROWSE_HERO_THEME_CROSSFADE_MS = 240

/**
 * Allows the Pure Browse screen to publish the active hero carousel slide's cover color to the
 * Pure shell so the top bar, gradient scrim, site-switcher pill, Browse content, floating 4-tab
 * bottom pill, and detached Search FAB smoothly adapt together in MaterialKolor HCT.
 */
val LocalPureBrowseHeroCoverSetter = staticCompositionLocalOf<(Color?) -> Unit> { {} }

/**
 * Preserves the user's global (non-Browse-hero) [ColorScheme] inside the Pure shell so components
 * that must stay independent of the Browse hero carousel — such as [PureSplitContinueBar], which
 * always uses its own currently-reading manga's cover color — can anchor to the base theme.
 */
internal val LocalPureBaseColorScheme = staticCompositionLocalOf<ColorScheme?> { null }

internal fun shouldApplyPureBrowseHeroTheme(
    isPureEdition: Boolean,
    isCoverAdaptiveTintEnabled: Boolean,
    isExploreRoute: Boolean,
    hasCoverColor: Boolean,
): Boolean = isPureEdition &&
    isCoverAdaptiveTintEnabled &&
    isExploreRoute &&
    hasCoverColor

private fun ColorScheme.hasSameBrowseKeyColors(other: ColorScheme): Boolean =
    this === other || (
        primary == other.primary &&
            primaryContainer == other.primaryContainer &&
            surface == other.surface &&
            background == other.background &&
            surfaceContainer == other.surfaceContainer &&
            onSurface == other.onSurface
        )

/**
 * Wraps the Pure shell with a cover-derived MaterialKolor HCT [ColorScheme] while Browse
 * (`ExploreNavKey`) is active and cover adaptive tint is enabled, crossfading via a single
 * [Animatable] instead of 23 per-token animators so the shell avoids unnecessary overhead.
 *
 * When [enabled] is false (standard edition), renders [content] directly with zero animation cost.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun PureBrowseAdaptiveChromeTheme(
    enabled: Boolean,
    active: Boolean,
    coverColor: Color?,
    onHeroCoverColorChanged: (Color?) -> Unit,
    content: @Composable () -> Unit,
) {
    if (!enabled) {
        content()
        return
    }

    val baseScheme = MaterialTheme.colorScheme
    val isDark = baseScheme.isDarkTheme()
    val isAmoled = LocalAmoledTheme.current
    val targetScheme = remember(active, coverColor, isDark, isAmoled, baseScheme) {
        if (active && coverColor != null) {
            buildMaterialKolorScheme(
                seedColor = coverColor,
                darkTheme = isDark,
                isAmoled = isAmoled,
                expressive = true,
            )
        } else {
            baseScheme
        }
    }

    var previousScheme by remember { mutableStateOf(targetScheme) }
    var activeTarget by remember { mutableStateOf(targetScheme) }
    val progress = remember { Animatable(1f) }

    LaunchedEffect(targetScheme) {
        if (targetScheme.hasSameBrowseKeyColors(activeTarget)) return@LaunchedEffect
        previousScheme = lerpColorScheme(previousScheme, activeTarget, progress.value)
        activeTarget = targetScheme
        progress.snapTo(0f)
        progress.animateTo(
            targetValue = 1f,
            animationSpec = tween(
                durationMillis = PURE_BROWSE_HERO_THEME_CROSSFADE_MS,
                easing = FastOutSlowInEasing,
            ),
        )
        previousScheme = targetScheme
    }

    val fraction = progress.value
    val animatedScheme = if (fraction >= 0.999f || previousScheme.hasSameBrowseKeyColors(activeTarget)) {
        activeTarget
    } else {
        lerpColorScheme(previousScheme, activeTarget, fraction)
    }

    CompositionLocalProvider(
        LocalPureBrowseHeroCoverSetter provides onHeroCoverColorChanged,
        LocalPureBaseColorScheme provides baseScheme,
    ) {
        MaterialExpressiveTheme(
            colorScheme = animatedScheme,
            motionScheme = MaterialTheme.motionScheme,
            shapes = MaterialTheme.shapes,
            typography = MaterialTheme.typography,
            content = { ProvideComposeRipple(content) },
        )
    }
}
