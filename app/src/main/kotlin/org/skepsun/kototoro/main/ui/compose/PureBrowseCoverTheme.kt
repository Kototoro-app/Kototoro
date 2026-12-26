package org.skepsun.kototoro.main.ui.compose

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import org.skepsun.kototoro.core.ui.theme.LocalAmoledTheme
import org.skepsun.kototoro.core.ui.theme.buildMaterialKolorScheme
import org.skepsun.kototoro.core.ui.theme.isDarkTheme

internal const val PURE_BROWSE_HERO_THEME_CROSSFADE_MS = 350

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

/**
 * Wraps the Pure shell with a cover-derived MaterialKolor HCT [ColorScheme] while Browse
 * (`ExploreNavKey`) is active and cover adaptive tint is enabled, smoothly crossfading key
 * surface/primary/secondary/outline tokens (~350ms) and crossfading back to the user's global
 * Monet theme when leaving Browse.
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

    val colorSpec = remember { tween<Color>(durationMillis = PURE_BROWSE_HERO_THEME_CROSSFADE_MS) }
    val background by animateColorAsState(targetScheme.background, colorSpec, label = "pure_hero_background")
    val surface by animateColorAsState(targetScheme.surface, colorSpec, label = "pure_hero_surface")
    val surfaceContainerLowest by animateColorAsState(targetScheme.surfaceContainerLowest, colorSpec, label = "pure_hero_sc_lowest")
    val surfaceContainerLow by animateColorAsState(targetScheme.surfaceContainerLow, colorSpec, label = "pure_hero_sc_low")
    val surfaceContainer by animateColorAsState(targetScheme.surfaceContainer, colorSpec, label = "pure_hero_sc")
    val surfaceContainerHigh by animateColorAsState(targetScheme.surfaceContainerHigh, colorSpec, label = "pure_hero_sc_high")
    val surfaceContainerHighest by animateColorAsState(targetScheme.surfaceContainerHighest, colorSpec, label = "pure_hero_sc_highest")
    val primary by animateColorAsState(targetScheme.primary, colorSpec, label = "pure_hero_primary")
    val onPrimary by animateColorAsState(targetScheme.onPrimary, colorSpec, label = "pure_hero_on_primary")
    val primaryContainer by animateColorAsState(targetScheme.primaryContainer, colorSpec, label = "pure_hero_primary_container")
    val onPrimaryContainer by animateColorAsState(targetScheme.onPrimaryContainer, colorSpec, label = "pure_hero_on_primary_container")
    val secondary by animateColorAsState(targetScheme.secondary, colorSpec, label = "pure_hero_secondary")
    val onSecondary by animateColorAsState(targetScheme.onSecondary, colorSpec, label = "pure_hero_on_secondary")
    val secondaryContainer by animateColorAsState(targetScheme.secondaryContainer, colorSpec, label = "pure_hero_secondary_container")
    val onSecondaryContainer by animateColorAsState(targetScheme.onSecondaryContainer, colorSpec, label = "pure_hero_on_secondary_container")
    val tertiary by animateColorAsState(targetScheme.tertiary, colorSpec, label = "pure_hero_tertiary")
    val onTertiary by animateColorAsState(targetScheme.onTertiary, colorSpec, label = "pure_hero_on_tertiary")
    val tertiaryContainer by animateColorAsState(targetScheme.tertiaryContainer, colorSpec, label = "pure_hero_tertiary_container")
    val onTertiaryContainer by animateColorAsState(targetScheme.onTertiaryContainer, colorSpec, label = "pure_hero_on_tertiary_container")
    val onSurface by animateColorAsState(targetScheme.onSurface, colorSpec, label = "pure_hero_on_surface")
    val onSurfaceVariant by animateColorAsState(targetScheme.onSurfaceVariant, colorSpec, label = "pure_hero_on_surface_variant")
    val outline by animateColorAsState(targetScheme.outline, colorSpec, label = "pure_hero_outline")
    val outlineVariant by animateColorAsState(targetScheme.outlineVariant, colorSpec, label = "pure_hero_outline_variant")

    val animatedScheme = targetScheme.copy(
        background = background,
        surface = surface,
        surfaceContainerLowest = surfaceContainerLowest,
        surfaceContainerLow = surfaceContainerLow,
        surfaceContainer = surfaceContainer,
        surfaceContainerHigh = surfaceContainerHigh,
        surfaceContainerHighest = surfaceContainerHighest,
        primary = primary,
        onPrimary = onPrimary,
        primaryContainer = primaryContainer,
        onPrimaryContainer = onPrimaryContainer,
        secondary = secondary,
        onSecondary = onSecondary,
        secondaryContainer = secondaryContainer,
        onSecondaryContainer = onSecondaryContainer,
        tertiary = tertiary,
        onTertiary = onTertiary,
        tertiaryContainer = tertiaryContainer,
        onTertiaryContainer = onTertiaryContainer,
        onSurface = onSurface,
        onSurfaceVariant = onSurfaceVariant,
        outline = outline,
        outlineVariant = outlineVariant,
    )

    CompositionLocalProvider(
        LocalPureBrowseHeroCoverSetter provides onHeroCoverColorChanged,
        LocalPureBaseColorScheme provides baseScheme,
    ) {
        MaterialExpressiveTheme(
            colorScheme = animatedScheme,
            motionScheme = MaterialTheme.motionScheme,
            shapes = MaterialTheme.shapes,
            typography = MaterialTheme.typography,
            content = content,
        )
    }
}
