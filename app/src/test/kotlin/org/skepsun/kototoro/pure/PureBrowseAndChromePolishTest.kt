package org.skepsun.kototoro.pure

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.explore.ui.model.BrowseGroupTab
import org.skepsun.kototoro.explore.ui.model.SourceTag
import org.skepsun.kototoro.main.ui.compose.shouldHidePureTopBarActions
import org.skepsun.kototoro.main.ui.navigation3.ExploreNavKey
import org.skepsun.kototoro.main.ui.navigation3.FavoritesNavKey
import org.skepsun.kototoro.main.ui.navigation3.RecordsNavKey
import org.skepsun.kototoro.main.ui.navigation3.SettingsNavKey
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import org.skepsun.kototoro.tracking.discovery.domain.TrackingDiscoveryScopeResolver
import org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteItem

class PureBrowseAndChromePolishTest {

    @Test
    fun `Pure hides top bar action pill on Records and Settings tabs only`() {
        assertTrue(shouldHidePureTopBarActions(RecordsNavKey, isPureEdition = true))
        assertTrue(shouldHidePureTopBarActions(SettingsNavKey, isPureEdition = true))
        assertFalse(shouldHidePureTopBarActions(ExploreNavKey, isPureEdition = true))
        assertFalse(shouldHidePureTopBarActions(FavoritesNavKey, isPureEdition = true))
        assertFalse(shouldHidePureTopBarActions(RecordsNavKey, isPureEdition = false))
        assertFalse(shouldHidePureTopBarActions(SettingsNavKey, isPureEdition = false))
    }

    @Test
    fun `Pure source tag quick filters allow only built-in JAR and Mihon`() {
        assertEquals(
            listOf(SourceTag.BUILTIN, SourceTag.MIHON),
            SourceTag.pureQuickFilterEntries,
        )
    }

    @Test
    fun `manga-only Browse discovery excludes anime schedules and anime or novel categories`() {
        assertFalse(
            TrackingDiscoveryScopeResolver.isCategoryVisibleInTab(
                categoryId = "calendar",
                service = ScrobblerService.BANGUMI,
                tab = BrowseGroupTab.Content,
            ),
        )
        assertFalse(
            TrackingDiscoveryScopeResolver.isCategoryVisibleInTab(
                categoryId = "anime",
                service = ScrobblerService.BANGUMI,
                tab = BrowseGroupTab.Content,
            ),
        )
        assertFalse(
            TrackingDiscoveryScopeResolver.isCategoryVisibleInTab(
                categoryId = "seasonal",
                service = ScrobblerService.MAL,
                tab = BrowseGroupTab.Content,
            ),
        )
        assertFalse(
            TrackingDiscoveryScopeResolver.isCategoryVisibleInTab(
                categoryId = "al_anime_airing",
                service = ScrobblerService.ANILIST,
                tab = BrowseGroupTab.Content,
            ),
        )
        assertFalse(
            TrackingDiscoveryScopeResolver.isCategoryVisibleInTab(
                categoryId = "manga_novels",
                service = ScrobblerService.MAL,
                tab = BrowseGroupTab.Content,
            ),
        )
        assertTrue(
            TrackingDiscoveryScopeResolver.isCategoryVisibleInTab(
                categoryId = "book",
                service = ScrobblerService.BANGUMI,
                tab = BrowseGroupTab.Content,
            ),
        )
        assertTrue(
            TrackingDiscoveryScopeResolver.isCategoryVisibleInTab(
                categoryId = "manga_all",
                service = ScrobblerService.MAL,
                tab = BrowseGroupTab.Content,
            ),
        )
        assertTrue(
            TrackingDiscoveryScopeResolver.isCategoryVisibleInTab(
                categoryId = "al_manga_trending",
                service = ScrobblerService.ANILIST,
                tab = BrowseGroupTab.Content,
            ),
        )
    }

    @Test
    fun `manga-only visibleRecommendations filters out anime and novel items`() {
        val manga = TrackingSiteItem(ScrobblerService.MAL, 1L, "Berserk", mediaType = "manga")
        val untypedBook = TrackingSiteItem(ScrobblerService.BANGUMI, 2L, "Monster")
        val anime = TrackingSiteItem(ScrobblerService.BANGUMI, 3L, "Tokyo Revengers", mediaType = "anime")
        val tv = TrackingSiteItem(ScrobblerService.TMDB, 4L, "Show", mediaType = "tv")
        val novel = TrackingSiteItem(ScrobblerService.MAL, 5L, "LN", mediaType = "light_novel")

        val visible = TrackingDiscoveryScopeResolver.visibleRecommendations(
            items = listOf(manga, untypedBook, anime, tv, novel),
            tab = BrowseGroupTab.Content,
        )

        assertEquals(listOf(manga, untypedBook), visible)
    }
}
