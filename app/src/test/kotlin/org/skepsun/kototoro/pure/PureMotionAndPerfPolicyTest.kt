package org.skepsun.kototoro.pure

import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.types.shouldBeSameInstanceAs
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.prefs.InterfaceStyle
import org.skepsun.kototoro.core.prefs.ListToDetailsTransition
import org.skepsun.kototoro.core.ui.compose.GlassDetailsMotion
import org.skepsun.kototoro.details.ui.compose.resolveDetailsColorSchemeAnimationEnabled
import org.skepsun.kototoro.details.ui.compose.resolvePanoramaDownsampleBlur
import org.skepsun.kototoro.main.ui.navigation3.ContentListNavKey
import org.skepsun.kototoro.main.ui.navigation3.DetailsNavKey
import org.skepsun.kototoro.main.ui.navigation3.ExploreNavKey
import org.skepsun.kototoro.main.ui.navigation3.FavoritesNavKey
import org.skepsun.kototoro.main.ui.navigation3.KototoroMotionCatalog
import org.skepsun.kototoro.main.ui.navigation3.RecordsNavKey
import org.skepsun.kototoro.main.ui.navigation3.SearchNavKey
import org.skepsun.kototoro.main.ui.navigation3.SettingsNavKey
import org.skepsun.kototoro.main.ui.navigation3.resolveNavigationTransitionPreset

class PureMotionAndPerfPolicyTest {

    @Test
    fun `Pure edition retains Navigation 3 built-in transitions outside Details`() {
        val glassMotion = GlassDetailsMotion.create(
            style = InterfaceStyle.IOS,
            preference = ListToDetailsTransition.HERO_EXPAND,
            reduced = false,
        )
        val keys = listOf(
            ExploreNavKey,
            FavoritesNavKey,
            RecordsNavKey,
            SettingsNavKey,
            ContentListNavKey("LOCAL"),
            SearchNavKey(query = "frieren"),
        )
        for (key in keys) {
            resolveNavigationTransitionPreset(
                key = key,
                prev = ExploreNavKey,
                detailsTransitionStyle = ListToDetailsTransition.HERO_EXPAND,
                glassMotion = glassMotion,
                isPureEdition = true,
            ).shouldBeNull()

            resolveNavigationTransitionPreset(
                key = key,
                prev = ExploreNavKey,
                detailsTransitionStyle = ListToDetailsTransition.LEGACY_SLIDE,
                glassMotion = null,
                isPureEdition = true,
            ).shouldBeNull()
        }
    }

    @Test
    fun `Pure restores the same Details motion presets as Standard`() {
        val key = DetailsNavKey(mangaId = 42L)
        val glassMotion = GlassDetailsMotion.create(
            InterfaceStyle.IOS, ListToDetailsTransition.HERO_EXPAND, reduced = false,
        )
        for (origin in listOf(ExploreNavKey, FavoritesNavKey, RecordsNavKey,
            ContentListNavKey("LOCAL"), SearchNavKey(query = "frieren"), DetailsNavKey(mangaId = 41L))) {
            for (style in ListToDetailsTransition.entries) {
                for (motion in listOf(null, glassMotion,
                    GlassDetailsMotion.create(InterfaceStyle.IOS, ListToDetailsTransition.HERO_EXPAND, reduced = true))) {
                    val standard = resolveNavigationTransitionPreset(key, origin, style, motion, false)
                    standard.shouldNotBeNull()
                    resolveNavigationTransitionPreset(key, origin, style, motion, true) shouldBeSameInstanceAs standard
                }
            }
        }
        resolveNavigationTransitionPreset(key, ExploreNavKey, ListToDetailsTransition.LEGACY_SLIDE, null, true) shouldBeSameInstanceAs
            KototoroMotionCatalog.legacySlide
    }

    @Test
    fun `Standard edition preserves custom navigation presets`() {
        resolveNavigationTransitionPreset(
            key = DetailsNavKey(mangaId = 42L),
            prev = ExploreNavKey,
            detailsTransitionStyle = ListToDetailsTransition.HERO_EXPAND,
            glassMotion = null,
            isPureEdition = false,
        ).shouldNotBeNull()

        resolveNavigationTransitionPreset(
            key = DetailsNavKey(mangaId = 42L),
            prev = ExploreNavKey,
            detailsTransitionStyle = ListToDetailsTransition.LEGACY_SLIDE,
            glassMotion = null,
            isPureEdition = false,
        ) shouldBeSameInstanceAs KototoroMotionCatalog.legacySlide

        resolveNavigationTransitionPreset(
            key = SearchNavKey(query = "manga"),
            prev = ExploreNavKey,
            detailsTransitionStyle = ListToDetailsTransition.HERO_EXPAND,
            glassMotion = null,
            isPureEdition = false,
        ).shouldNotBeNull()
    }

    @Test
    fun `Pure disables Details color scheme crossfade and enables panorama blur downsampling`() {
        resolveDetailsColorSchemeAnimationEnabled(
            useCoverAdaptiveAccent = true,
            isPureEdition = true,
            reducedVisualEffects = false,
        ).shouldBeFalse()

        resolveDetailsColorSchemeAnimationEnabled(
            useCoverAdaptiveAccent = true,
            isPureEdition = false,
            reducedVisualEffects = false,
        ).shouldBeTrue()

        resolveDetailsColorSchemeAnimationEnabled(
            useCoverAdaptiveAccent = true,
            isPureEdition = false,
            reducedVisualEffects = true,
        ).shouldBeFalse()

        resolvePanoramaDownsampleBlur(
            isWideAdaptiveLayout = false,
            isIosStyle = false,
            isPureEdition = true,
        ).shouldBeTrue()

        resolvePanoramaDownsampleBlur(
            isWideAdaptiveLayout = false,
            isIosStyle = false,
            isPureEdition = false,
        ).shouldBeFalse()

        resolvePanoramaDownsampleBlur(
            isWideAdaptiveLayout = true,
            isIosStyle = false,
            isPureEdition = false,
        ).shouldBeTrue()
    }
}
