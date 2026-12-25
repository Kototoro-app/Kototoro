package org.skepsun.kototoro.core.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import kotlin.math.max
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MaterialKolorSchemeTest {

    private fun wcagContrastRatio(a: Color, b: Color): Double {
        val l1 = a.luminance().toDouble()
        val l2 = b.luminance().toDouble()
        val lighter = max(l1, l2)
        val darker = min(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }

    @Test
    fun lightSchemeProducesBrightSurfacesAndAccessibleContrast() {
        for (palette in PureSeedPalette.curatedSeeds) {
            val seed = palette.resolvedSeedColor()
            val scheme = buildMaterialKolorScheme(
                seedColor = seed,
                darkTheme = false,
                isAmoled = false,
                expressive = true,
            )

            assertTrue(scheme.background.luminance() > 0.75f, "Light background should be bright for ${palette.key}")
            assertTrue(scheme.surface.luminance() > 0.75f, "Light surface should be bright for ${palette.key}")
            assertTrue(
                scheme.surfaceContainerLowest.luminance() >= scheme.surfaceContainerHighest.luminance(),
                "Light surface containers should darken as elevation increases for ${palette.key}",
            )
            assertTrue(
                wcagContrastRatio(scheme.primary, scheme.onPrimary) >= 4.5,
                "Primary/onPrimary contrast must pass WCAG AA for ${palette.key}",
            )
            assertTrue(
                wcagContrastRatio(scheme.surface, scheme.onSurface) >= 4.5,
                "Surface/onSurface contrast must pass WCAG AA for ${palette.key}",
            )
            assertTrue(
                wcagContrastRatio(scheme.primaryContainer, scheme.onPrimaryContainer) >= 4.5,
                "PrimaryContainer/onPrimaryContainer contrast must pass WCAG AA for ${palette.key}",
            )
        }
    }

    @Test
    fun darkSchemeProducesDarkSurfacesAndAccessibleContrast() {
        for (palette in PureSeedPalette.curatedSeeds) {
            val seed = palette.resolvedSeedColor()
            val scheme = buildMaterialKolorScheme(
                seedColor = seed,
                darkTheme = true,
                isAmoled = false,
                expressive = true,
            )

            assertTrue(scheme.background.luminance() < 0.15f, "Dark background should be dark for ${palette.key}")
            assertTrue(scheme.surface.luminance() < 0.15f, "Dark surface should be dark for ${palette.key}")
            assertNotEquals(Color.Black, scheme.background, "Non-AMOLED dark background should be tonal dark")
            assertTrue(
                scheme.surfaceContainerLowest.luminance() <= scheme.surfaceContainerHighest.luminance(),
                "Dark surface containers should lighten as elevation increases for ${palette.key}",
            )
            assertTrue(
                wcagContrastRatio(scheme.primary, scheme.onPrimary) >= 4.5,
                "Dark primary/onPrimary contrast must pass WCAG AA for ${palette.key}",
            )
            assertTrue(
                wcagContrastRatio(scheme.surface, scheme.onSurface) >= 4.5,
                "Dark surface/onSurface contrast must pass WCAG AA for ${palette.key}",
            )
        }
    }

    @Test
    fun amoledOverridesPureBlackInDarkModeOnly() {
        val seed = PureSeedPalette.WARM_TERRACOTTA.resolvedSeedColor()
        val amoledDark = buildMaterialKolorScheme(
            seedColor = seed,
            darkTheme = true,
            isAmoled = true,
            expressive = true,
        )
        assertEquals(Color.Black, amoledDark.background)
        assertEquals(Color.Black, amoledDark.surface)
        assertEquals(Color.Black, amoledDark.surfaceDim)
        assertEquals(Color.Black, amoledDark.surfaceContainerLowest)
        assertTrue(amoledDark.surfaceContainerLow.luminance() > 0f)
        assertTrue(amoledDark.surfaceContainerHighest.luminance() > amoledDark.surfaceContainerLow.luminance())
        assertTrue(wcagContrastRatio(amoledDark.background, amoledDark.onBackground) >= 7.0)
        assertTrue(wcagContrastRatio(amoledDark.surfaceContainerHighest, amoledDark.onSurface) >= 4.5)

        // isAmoled=true must NOT darken light mode.
        val lightWithAmoledFlag = buildMaterialKolorScheme(
            seedColor = seed,
            darkTheme = false,
            isAmoled = true,
            expressive = true,
        )
        assertTrue(lightWithAmoledFlag.background.luminance() > 0.75f)
        assertNotEquals(Color.Black, lightWithAmoledFlag.background)
    }

    @Test
    fun expressiveAndTonalSpotProduceValidDistinctSchemes() {
        val seed = PureSeedPalette.COBALT_BLUE.resolvedSeedColor()
        val expressive = buildMaterialKolorScheme(seed, darkTheme = false, expressive = true)
        val tonalSpot = buildMaterialKolorScheme(seed, darkTheme = false, expressive = false)
        assertNotEquals(expressive.tertiary, tonalSpot.tertiary)
        assertTrue(wcagContrastRatio(tonalSpot.primary, tonalSpot.onPrimary) >= 4.5)
        assertTrue(wcagContrastRatio(tonalSpot.surface, tonalSpot.onSurface) >= 4.5)
    }

    @Test
    fun coverTintedGradientPreservesWcagAaContrastAcrossAllHuesAndFallbacks() {
        val fallback = PureSeedPalette.WARM_TERRACOTTA.resolvedSeedColor()
        val darkOnSurface = buildMaterialKolorScheme(fallback, darkTheme = true).onSurface
        val lightOnSurface = buildMaterialKolorScheme(fallback, darkTheme = false).onSurface

        val testCovers = listOf(
            null,
            Color.Black,
            Color.White,
            Color(0xFF808080),
            Color(0xFFFFFF00), // bright neon yellow
            Color(0xFF00FFFF), // bright cyan
            Color(0xFFFF00FF), // bright magenta
            Color(0xFF0B1F66), // deep navy
            Color(0xFF2E6B4E), // sage
            Color(0xFFB04420), // terracotta
        )

        for (cover in testCovers) {
            val (darkTop, darkBottom) = buildCoverTintedGradientColors(
                coverColor = cover,
                fallbackPrimary = fallback,
                darkTheme = true,
            )
            assertTrue(
                wcagContrastRatio(darkTop, Color.White) >= 4.5,
                "Dark gradient top must pass WCAG AA against white for cover=$cover",
            )
            assertTrue(
                wcagContrastRatio(darkBottom, Color.White) >= 4.5,
                "Dark gradient bottom must pass WCAG AA against white for cover=$cover",
            )
            assertTrue(
                wcagContrastRatio(darkTop, darkOnSurface) >= 4.5,
                "Dark gradient top must pass WCAG AA against dark onSurface for cover=$cover",
            )
            assertTrue(darkTop.luminance() > darkBottom.luminance())

            val (lightTop, lightBottom) = buildCoverTintedGradientColors(
                coverColor = cover,
                fallbackPrimary = fallback,
                darkTheme = false,
            )
            assertTrue(
                wcagContrastRatio(lightTop, lightOnSurface) >= 4.5,
                "Light gradient top must pass WCAG AA against light onSurface for cover=$cover",
            )
            assertTrue(
                wcagContrastRatio(lightBottom, lightOnSurface) >= 4.5,
                "Light gradient bottom must pass WCAG AA against light onSurface for cover=$cover",
            )
            assertTrue(lightBottom.luminance() > lightTop.luminance())
        }
    }

    @Test
    fun pureSeedPaletteMetadataAndLookupAreComplete() {
        assertEquals(5, PureSeedPalette.curatedSeeds.size)
        assertEquals(Color(0xFFB04420), PureSeedPalette.WARM_TERRACOTTA.seedColor)
        assertEquals(Color(0xFFC47B1A), PureSeedPalette.SUNSET_GOLD.seedColor)
        assertEquals(Color(0xFF2E6B4E), PureSeedPalette.TOTORO_SAGE.seedColor)
        assertEquals(Color(0xFF2B6AF0), PureSeedPalette.COBALT_BLUE.seedColor)
        assertEquals(Color(0xFF9B3B6E), PureSeedPalette.PLUM_BERRY.seedColor)
        assertNull(PureSeedPalette.WALLPAPER_DYNAMIC.seedColor)
        assertTrue(PureSeedPalette.WALLPAPER_DYNAMIC.isDynamicWallpaper)
        assertFalse(PureSeedPalette.WARM_TERRACOTTA.isDynamicWallpaper)

        assertEquals(PureSeedPalette.TOTORO_SAGE, PureSeedPalette.fromKey("totoro_sage"))
        assertEquals(PureSeedPalette.Default, PureSeedPalette.fromKey("unknown_key"))
        assertEquals(PureSeedPalette.Default, PureSeedPalette.fromKey(null))
        assertEquals(
            Color(0xFF123456),
            PureSeedPalette.WALLPAPER_DYNAMIC.resolvedSeedColor(Color(0xFF123456)),
        )
        assertEquals(
            PureSeedPalette.DefaultSeedColor,
            PureSeedPalette.WALLPAPER_DYNAMIC.resolvedSeedColor(null),
        )
    }
}
