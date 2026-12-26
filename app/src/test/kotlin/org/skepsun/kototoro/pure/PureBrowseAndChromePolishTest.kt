package org.skepsun.kototoro.pure

import androidx.compose.ui.graphics.Color
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.explore.ui.compose.PureQuickSourceGridSlot
import org.skepsun.kototoro.explore.ui.compose.buildPureHeroBottomDissolveColorStops
import org.skepsun.kototoro.explore.ui.compose.buildPureQuickSourceGridRows
import org.skepsun.kototoro.explore.ui.model.BrowseGroupTab
import org.skepsun.kototoro.explore.ui.model.SourceTag
import org.skepsun.kototoro.main.ui.compose.CompactTopBarTabItem
import org.skepsun.kototoro.main.ui.compose.LayeredTopBarOverrideState
import org.skepsun.kototoro.main.ui.compose.TopBarLeadingPickerState
import org.skepsun.kototoro.main.ui.compose.overrideStateEquivalent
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

    @Test
    fun `Pure quick source grid aligns every row to equal column count and caps compact mode at 2 rows`() {
        // Phone (3 columns): 10 sources collapsed -> 2 full rows (5 sources + AllSources in slot 6)
        val phoneOverflow = buildPureQuickSourceGridRows(
            sources = (1..10).toList(),
            isWideScreen = false,
            isExpanded = false,
        )
        assertEquals(2, phoneOverflow.size)
        assertTrue(phoneOverflow.all { it.size == 3 })
        assertEquals(PureQuickSourceGridSlot.Source(5), phoneOverflow[1][1])
        assertEquals(PureQuickSourceGridSlot.AllSources, phoneOverflow[1][2])

        // Phone (3 columns): exact 6 sources -> 2 full rows of 6 sources, no trailing row
        val phoneExact = buildPureQuickSourceGridRows(
            sources = (1..6).toList(),
            isWideScreen = false,
            isExpanded = false,
        )
        assertEquals(2, phoneExact.size)
        assertTrue(phoneExact.all { it.size == 3 })
        assertEquals(PureQuickSourceGridSlot.Source(6), phoneExact[1][2])

        // Phone (3 columns): 4 sources -> row 1 full, row 2 has Source(4), AllSources, Empty spacer
        val phonePartial = buildPureQuickSourceGridRows(
            sources = (1..4).toList(),
            isWideScreen = false,
            isExpanded = false,
        )
        assertEquals(2, phonePartial.size)
        assertEquals(
            listOf(
                PureQuickSourceGridSlot.Source(4),
                PureQuickSourceGridSlot.AllSources,
                PureQuickSourceGridSlot.Empty,
            ),
            phonePartial[1],
        )

        // Phone expanded: all 10 sources + Collapse + Empty spacer (4 aligned rows of 3)
        val phoneExpanded = buildPureQuickSourceGridRows(
            sources = (1..10).toList(),
            isWideScreen = false,
            isExpanded = true,
        )
        assertEquals(4, phoneExpanded.size)
        assertTrue(phoneExpanded.all { it.size == 3 })
        assertEquals(
            listOf(
                PureQuickSourceGridSlot.Source(10),
                PureQuickSourceGridSlot.Collapse,
                PureQuickSourceGridSlot.Empty,
            ),
            phoneExpanded[3],
        )

        // Wide screen (4 columns): 10 sources collapsed -> 2 full rows (7 sources + AllSources in slot 8)
        val wideOverflow = buildPureQuickSourceGridRows(
            sources = (1..10).toList(),
            isWideScreen = true,
            isExpanded = false,
        )
        assertEquals(2, wideOverflow.size)
        assertTrue(wideOverflow.all { it.size == 4 })
        assertEquals(PureQuickSourceGridSlot.Source(7), wideOverflow[1][2])
        assertEquals(PureQuickSourceGridSlot.AllSources, wideOverflow[1][3])
    }

    @Test
    fun `Pure hero bottom dissolve ramps smoothly from transparent to exact background color`() {
        val lightBg = Color(0xFFFCF8F8)
        val darkBg = Color(0xFF141218)

        listOf(lightBg, darkBg).forEach { bg ->
            val stops = buildPureHeroBottomDissolveColorStops(bg)
            assertTrue(stops.size >= 7)
            assertEquals(0.0f, stops.first().first, 0.001f)
            assertEquals(0.0f, stops.first().second.alpha, 0.001f)
            assertEquals(1.0f, stops.last().first, 0.001f)
            assertEquals(bg, stops.last().second)

            // Stops and alphas must be monotonically non-decreasing with no mismatched dark/light hue
            for (index in 1 until stops.size) {
                assertTrue(stops[index].first > stops[index - 1].first)
                assertTrue(stops[index].second.alpha >= stops[index - 1].second.alpha)
                if (stops[index].second.alpha > 0f) {
                    assertEquals(bg.red, stops[index].second.red, 0.001f)
                    assertEquals(bg.green, stops[index].second.green, 0.001f)
                    assertEquals(bg.blue, stops[index].second.blue, 0.001f)
                }
            }
        }
    }

    @Test
    fun `Pure favorites top bar leading picker equivalence ignores callback identity and detects selection changes`() {
        val items = listOf(
            CompactTopBarTabItem(id = 0L, title = "所有收藏"),
            CompactTopBarTabItem(id = 1L, title = "稍后"),
        )
        val first = LayeredTopBarOverrideState(
            leadingPickerState = TopBarLeadingPickerState(
                items = items,
                selectedItemId = 0L,
                onItemSelected = {},
                manageActionTitleRes = 123,
                onManageActionClick = {},
            ),
        )
        val sameWithFreshCallbacks = LayeredTopBarOverrideState(
            leadingPickerState = TopBarLeadingPickerState(
                items = items,
                selectedItemId = 0L,
                onItemSelected = {},
                manageActionTitleRes = 123,
                onManageActionClick = {},
            ),
        )
        val differentSelection = LayeredTopBarOverrideState(
            leadingPickerState = TopBarLeadingPickerState(
                items = items,
                selectedItemId = 1L,
                onItemSelected = {},
                manageActionTitleRes = 123,
                onManageActionClick = {},
            ),
        )

        assertTrue(overrideStateEquivalent(first, sameWithFreshCallbacks))
        assertFalse(overrideStateEquivalent(first, differentSelection))
    }
}
