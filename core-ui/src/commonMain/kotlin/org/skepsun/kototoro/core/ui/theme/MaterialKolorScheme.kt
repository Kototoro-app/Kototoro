package org.skepsun.kototoro.core.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import com.materialkolor.hct.Hct
import com.materialkolor.ktx.toColor
import com.materialkolor.ktx.toDynamicScheme
import com.materialkolor.ktx.toHct

/**
 * Curated HCT Monet seed palettes for Kototoro Pure, plus the system wallpaper dynamic Monet option.
 */
@Immutable
enum class PureSeedPalette(
    val key: String,
    val seedColor: Color?,
    val fallbackSeedColor: Color = DefaultSeedColor,
) {
    WARM_TERRACOTTA(
        key = "warm_terracotta",
        seedColor = Color(0xFFB04420),
        fallbackSeedColor = Color(0xFFB04420),
    ),
    SUNSET_GOLD(
        key = "sunset_gold",
        seedColor = Color(0xFFC47B1A),
        fallbackSeedColor = Color(0xFFC47B1A),
    ),
    TOTORO_SAGE(
        key = "totoro_sage",
        seedColor = Color(0xFF2E6B4E),
        fallbackSeedColor = Color(0xFF2E6B4E),
    ),
    COBALT_BLUE(
        key = "cobalt_blue",
        seedColor = Color(0xFF2B6AF0),
        fallbackSeedColor = Color(0xFF2B6AF0),
    ),
    PLUM_BERRY(
        key = "plum_berry",
        seedColor = Color(0xFF9B3B6E),
        fallbackSeedColor = Color(0xFF9B3B6E),
    ),
    WALLPAPER_DYNAMIC(
        key = "wallpaper_dynamic",
        seedColor = null,
        fallbackSeedColor = Color(0xFFB04420),
    ),
    ;

    val isDynamicWallpaper: Boolean
        get() = seedColor == null

    /**
     * Returns the fixed seed color for curated presets, or [dynamicWallpaperSeed] (falling back to
     * [fallbackSeedColor]) for [WALLPAPER_DYNAMIC].
     */
    fun resolvedSeedColor(dynamicWallpaperSeed: Color? = null): Color =
        seedColor ?: dynamicWallpaperSeed ?: fallbackSeedColor

    companion object {
        val DefaultSeedColor: Color = Color(0xFFB04420)
        val Default: PureSeedPalette = WARM_TERRACOTTA

        val curatedSeeds: List<PureSeedPalette> = listOf(
            WARM_TERRACOTTA,
            SUNSET_GOLD,
            TOTORO_SAGE,
            COBALT_BLUE,
            PLUM_BERRY,
        )

        fun fromKey(key: String?): PureSeedPalette =
            entries.firstOrNull { it.key == key } ?: Default
    }
}

private object PureAmoledSurfaces {
    val background: Color = Color.Black
    val surface: Color = Color.Black
    val surfaceDim: Color = Color.Black
    val surfaceContainerLowest: Color = Color.Black
    val surfaceContainerLow: Color = Color(0xFF0D0D0D)
    val surfaceContainer: Color = Color(0xFF141414)
    val surfaceContainerHigh: Color = Color(0xFF1C1C1C)
    val surfaceContainerHighest: Color = Color(0xFF242424)
    val surfaceVariant: Color = Color(0xFF202020)
    val surfaceBright: Color = Color(0xFF2B2B2B)
}

/**
 * Generates a full Material 3 Expressive [ColorScheme] in pure KMP from [seedColor] using
 * MaterialKolor HCT (`SPEC_2025`). Secondary roles share the primary hue; tertiary stays the contrasting accent.
 *
 * When [darkTheme] and [isAmoled] are both true, base surfaces are pinned to pure black (`#000000`)
 * with calibrated stepped neutral containers above black so cards and sheets stay legible.
 */
fun buildMaterialKolorScheme(
    seedColor: Color,
    darkTheme: Boolean,
    isAmoled: Boolean = false,
    expressive: Boolean = true,
): ColorScheme {
    val style = if (expressive) PaletteStyle.Expressive else PaletteStyle.TonalSpot
    val scheme = seedColor.toDynamicScheme(
        isDark = darkTheme,
        style = style,
        specVersion = ColorSpec.SpecVersion.SPEC_2025,
    )

    // Expressive turns the secondary palette 90 to 160 degrees away from the seed, which paints tonal buttons and
    // selected chips blue in a terracotta theme. Keep their tone, and with it the contrast, but use the theme's hue.
    val themeHue = scheme.primaryPalette.hue
    fun Int.withThemeHue(): Color = Color(this).toHct().let { Hct.from(themeHue, it.chroma, it.tone).toColor() }

    val useAmoled = darkTheme && isAmoled
    val background = if (useAmoled) PureAmoledSurfaces.background else Color(scheme.background)
    val surface = if (useAmoled) PureAmoledSurfaces.surface else Color(scheme.surface)
    val surfaceVariant = if (useAmoled) PureAmoledSurfaces.surfaceVariant else Color(scheme.surfaceVariant)
    val surfaceBright = if (useAmoled) PureAmoledSurfaces.surfaceBright else Color(scheme.surfaceBright)
    val surfaceDim = if (useAmoled) PureAmoledSurfaces.surfaceDim else Color(scheme.surfaceDim)
    val surfaceContainerLowest = if (useAmoled) {
        PureAmoledSurfaces.surfaceContainerLowest
    } else {
        Color(scheme.surfaceContainerLowest)
    }
    val surfaceContainerLow = if (useAmoled) {
        PureAmoledSurfaces.surfaceContainerLow
    } else {
        Color(scheme.surfaceContainerLow)
    }
    val surfaceContainer = if (useAmoled) {
        PureAmoledSurfaces.surfaceContainer
    } else {
        Color(scheme.surfaceContainer)
    }
    val surfaceContainerHigh = if (useAmoled) {
        PureAmoledSurfaces.surfaceContainerHigh
    } else {
        Color(scheme.surfaceContainerHigh)
    }
    val surfaceContainerHighest = if (useAmoled) {
        PureAmoledSurfaces.surfaceContainerHighest
    } else {
        Color(scheme.surfaceContainerHighest)
    }

    return if (darkTheme) {
        darkColorScheme(
            primary = Color(scheme.primary),
            onPrimary = Color(scheme.onPrimary),
            primaryContainer = Color(scheme.primaryContainer),
            onPrimaryContainer = Color(scheme.onPrimaryContainer),
            inversePrimary = Color(scheme.inversePrimary),
            secondary = scheme.secondary.withThemeHue(),
            onSecondary = scheme.onSecondary.withThemeHue(),
            secondaryContainer = scheme.secondaryContainer.withThemeHue(),
            onSecondaryContainer = scheme.onSecondaryContainer.withThemeHue(),
            tertiary = Color(scheme.tertiary),
            onTertiary = Color(scheme.onTertiary),
            tertiaryContainer = Color(scheme.tertiaryContainer),
            onTertiaryContainer = Color(scheme.onTertiaryContainer),
            background = background,
            onBackground = Color(scheme.onBackground),
            surface = surface,
            onSurface = Color(scheme.onSurface),
            surfaceVariant = surfaceVariant,
            onSurfaceVariant = Color(scheme.onSurfaceVariant),
            surfaceTint = Color(scheme.surfaceTint),
            inverseSurface = Color(scheme.inverseSurface),
            inverseOnSurface = Color(scheme.inverseOnSurface),
            error = Color(scheme.error),
            onError = Color(scheme.onError),
            errorContainer = Color(scheme.errorContainer),
            onErrorContainer = Color(scheme.onErrorContainer),
            outline = Color(scheme.outline),
            outlineVariant = Color(scheme.outlineVariant),
            scrim = Color(scheme.scrim),
            surfaceBright = surfaceBright,
            surfaceDim = surfaceDim,
            surfaceContainerLowest = surfaceContainerLowest,
            surfaceContainerLow = surfaceContainerLow,
            surfaceContainer = surfaceContainer,
            surfaceContainerHigh = surfaceContainerHigh,
            surfaceContainerHighest = surfaceContainerHighest,
            primaryFixed = Color(scheme.primaryFixed),
            primaryFixedDim = Color(scheme.primaryFixedDim),
            onPrimaryFixed = Color(scheme.onPrimaryFixed),
            onPrimaryFixedVariant = Color(scheme.onPrimaryFixedVariant),
            secondaryFixed = scheme.secondaryFixed.withThemeHue(),
            secondaryFixedDim = scheme.secondaryFixedDim.withThemeHue(),
            onSecondaryFixed = scheme.onSecondaryFixed.withThemeHue(),
            onSecondaryFixedVariant = scheme.onSecondaryFixedVariant.withThemeHue(),
            tertiaryFixed = Color(scheme.tertiaryFixed),
            tertiaryFixedDim = Color(scheme.tertiaryFixedDim),
            onTertiaryFixed = Color(scheme.onTertiaryFixed),
            onTertiaryFixedVariant = Color(scheme.onTertiaryFixedVariant),
        )
    } else {
        lightColorScheme(
            primary = Color(scheme.primary),
            onPrimary = Color(scheme.onPrimary),
            primaryContainer = Color(scheme.primaryContainer),
            onPrimaryContainer = Color(scheme.onPrimaryContainer),
            inversePrimary = Color(scheme.inversePrimary),
            secondary = scheme.secondary.withThemeHue(),
            onSecondary = scheme.onSecondary.withThemeHue(),
            secondaryContainer = scheme.secondaryContainer.withThemeHue(),
            onSecondaryContainer = scheme.onSecondaryContainer.withThemeHue(),
            tertiary = Color(scheme.tertiary),
            onTertiary = Color(scheme.onTertiary),
            tertiaryContainer = Color(scheme.tertiaryContainer),
            onTertiaryContainer = Color(scheme.onTertiaryContainer),
            background = background,
            onBackground = Color(scheme.onBackground),
            surface = surface,
            onSurface = Color(scheme.onSurface),
            surfaceVariant = surfaceVariant,
            onSurfaceVariant = Color(scheme.onSurfaceVariant),
            surfaceTint = Color(scheme.surfaceTint),
            inverseSurface = Color(scheme.inverseSurface),
            inverseOnSurface = Color(scheme.inverseOnSurface),
            error = Color(scheme.error),
            onError = Color(scheme.onError),
            errorContainer = Color(scheme.errorContainer),
            onErrorContainer = Color(scheme.onErrorContainer),
            outline = Color(scheme.outline),
            outlineVariant = Color(scheme.outlineVariant),
            scrim = Color(scheme.scrim),
            surfaceBright = surfaceBright,
            surfaceDim = surfaceDim,
            surfaceContainerLowest = surfaceContainerLowest,
            surfaceContainerLow = surfaceContainerLow,
            surfaceContainer = surfaceContainer,
            surfaceContainerHigh = surfaceContainerHigh,
            surfaceContainerHighest = surfaceContainerHighest,
            primaryFixed = Color(scheme.primaryFixed),
            primaryFixedDim = Color(scheme.primaryFixedDim),
            onPrimaryFixed = Color(scheme.onPrimaryFixed),
            onPrimaryFixedVariant = Color(scheme.onPrimaryFixedVariant),
            secondaryFixed = scheme.secondaryFixed.withThemeHue(),
            secondaryFixedDim = scheme.secondaryFixedDim.withThemeHue(),
            onSecondaryFixed = scheme.onSecondaryFixed.withThemeHue(),
            onSecondaryFixedVariant = scheme.onSecondaryFixedVariant.withThemeHue(),
            tertiaryFixed = Color(scheme.tertiaryFixed),
            tertiaryFixedDim = Color(scheme.tertiaryFixedDim),
            onTertiaryFixed = Color(scheme.onTertiaryFixed),
            onTertiaryFixedVariant = Color(scheme.onTertiaryFixedVariant),
        )
    }
}

private const val MIN_COVER_CHROMA = 8.0

/**
 * Derives a top-to-bottom cover-tinted gradient pair in HCT space, clamping chroma and tone so
 * white/light `onSurface` text in dark mode and dark `onSurface` text in light mode always maintain
 * WCAG AA (`>= 4.5:1`) contrast across all hues.
 */
fun buildCoverTintedGradientColors(
    coverColor: Color?,
    fallbackPrimary: Color,
    darkTheme: Boolean,
): Pair<Color, Color> {
    val coverHct = coverColor?.toHct()
    val sourceHct = if (coverHct != null && coverHct.chroma >= MIN_COVER_CHROMA) {
        coverHct
    } else {
        fallbackPrimary.toHct()
    }
    val hue = sourceHct.hue
    val chroma = sourceHct.chroma

    return if (darkTheme) {
        val topColor = Hct.from(
            hue = hue,
            chroma = chroma.coerceIn(18.0, 38.0),
            tone = 20.0,
        ).toColor()
        val bottomColor = Hct.from(
            hue = hue,
            chroma = (chroma * 0.6).coerceIn(10.0, 24.0),
            tone = 10.0,
        ).toColor()
        topColor to bottomColor
    } else {
        val topColor = Hct.from(
            hue = hue,
            chroma = chroma.coerceIn(16.0, 34.0),
            tone = 90.0,
        ).toColor()
        val bottomColor = Hct.from(
            hue = hue,
            chroma = (chroma * 0.5).coerceIn(8.0, 18.0),
            tone = 96.0,
        ).toColor()
        topColor to bottomColor
    }
}
