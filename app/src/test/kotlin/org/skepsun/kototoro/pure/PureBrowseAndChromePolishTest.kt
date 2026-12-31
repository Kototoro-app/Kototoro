package org.skepsun.kototoro.pure

import androidx.compose.ui.graphics.Color
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.explore.ui.compose.PureQuickSourceGridSlot
import org.skepsun.kototoro.explore.ui.compose.buildPureHeroBottomDissolveColorStops
import org.skepsun.kototoro.explore.ui.compose.buildPureQuickSourceGridRows
import org.skepsun.kototoro.explore.ui.compose.pureQuickSourceCompactCapacity
import org.skepsun.kototoro.explore.ui.compose.resolveExploreSourceOptionsVisibility
import org.skepsun.kototoro.explore.ui.model.BrowseGroupTab
import org.skepsun.kototoro.explore.ui.model.SourceTag
import org.skepsun.kototoro.main.ui.compose.CompactTopBarTabItem
import org.skepsun.kototoro.main.ui.compose.LayeredTopBarOverrideState
import org.skepsun.kototoro.main.ui.compose.TopBarLeadingPickerState
import org.skepsun.kototoro.main.ui.compose.overrideStateEquivalent
import org.skepsun.kototoro.main.ui.compose.resolveTopBarDisplayOptionsCapabilities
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
    fun `Local manga is a built-in slot even with no online sources`() {
        val localOnly = buildPureQuickSourceGridRows(
            sources = emptyList<Int>(),
            isWideScreen = false,
            isExpanded = false,
            includeLocalManga = true,
        )
        assertEquals(
            listOf(listOf(PureQuickSourceGridSlot.LocalManga, PureQuickSourceGridSlot.Empty, PureQuickSourceGridSlot.Empty)),
            localOnly,
        )
    }

    @Test
    fun `Local manga reserves one compact slot without changing the column count`() {
        val phone = buildPureQuickSourceGridRows(
            sources = (1..5).toList(),
            isWideScreen = false,
            isExpanded = false,
            maxRows = 1,
            includeLocalManga = true,
        )
        assertEquals(
            listOf(listOf(PureQuickSourceGridSlot.LocalManga, PureQuickSourceGridSlot.Source(1), PureQuickSourceGridSlot.AllSources)),
            phone,
        )
        val wide = buildPureQuickSourceGridRows(
            sources = (1..7).toList(),
            isWideScreen = true,
            isExpanded = false,
            maxRows = 1,
            includeLocalManga = true,
        )
        assertEquals(
            listOf(listOf(PureQuickSourceGridSlot.LocalManga, PureQuickSourceGridSlot.Source(1), PureQuickSourceGridSlot.Source(2), PureQuickSourceGridSlot.AllSources)),
            wide,
        )
    }

    @Test
    fun `Expanded and unlimited grids keep one local slot and all external sources`() {
        for (maxRows in listOf(1, AppSettings.EXPLORE_SOURCE_ROWS_ALL)) {
            val slots = buildPureQuickSourceGridRows(
                sources = (1..5).toList(),
                isWideScreen = false,
                isExpanded = true,
                maxRows = maxRows,
                includeLocalManga = true,
            ).flatten()
            assertEquals(PureQuickSourceGridSlot.LocalManga, slots.first())
            assertEquals(1, slots.count { it == PureQuickSourceGridSlot.LocalManga })
            assertEquals((1..5).map { PureQuickSourceGridSlot.Source(it) }, slots.filterIsInstance<PureQuickSourceGridSlot.Source<Int>>())
            assertEquals(maxRows != AppSettings.EXPLORE_SOURCE_ROWS_ALL, PureQuickSourceGridSlot.Collapse in slots)
        }
    }

    @Test
    fun `Pure quick source grid honors configured row counts 1, 2, 3, unlimited (0), and wide-screen 4-col`() {
        assertEquals(3, pureQuickSourceCompactCapacity(isWideScreen = false, maxRows = 1))
        assertEquals(6, pureQuickSourceCompactCapacity(isWideScreen = false, maxRows = 2))
        assertEquals(9, pureQuickSourceCompactCapacity(isWideScreen = false, maxRows = 3))
        assertEquals(Int.MAX_VALUE, pureQuickSourceCompactCapacity(isWideScreen = false, maxRows = AppSettings.EXPLORE_SOURCE_ROWS_ALL))
        assertEquals(4, pureQuickSourceCompactCapacity(isWideScreen = true, maxRows = 1))
        assertEquals(12, pureQuickSourceCompactCapacity(isWideScreen = true, maxRows = 3))

        // 1 row on phone (3 cols) with 10 sources -> 1 row: [Source(1), Source(2), AllSources]
        val phoneOneRow = buildPureQuickSourceGridRows(
            sources = (1..10).toList(),
            isWideScreen = false,
            isExpanded = false,
            maxRows = 1,
        )
        assertEquals(1, phoneOneRow.size)
        assertEquals(
            listOf(
                PureQuickSourceGridSlot.Source(1),
                PureQuickSourceGridSlot.Source(2),
                PureQuickSourceGridSlot.AllSources,
            ),
            phoneOneRow[0],
        )

        // 3 rows on phone (3 cols) with 10 sources -> 3 rows: 8 sources + AllSources in slot 9
        val phoneThreeRows = buildPureQuickSourceGridRows(
            sources = (1..10).toList(),
            isWideScreen = false,
            isExpanded = false,
            maxRows = 3,
        )
        assertEquals(3, phoneThreeRows.size)
        assertTrue(phoneThreeRows.all { it.size == 3 })
        assertEquals(PureQuickSourceGridSlot.Source(8), phoneThreeRows[2][1])
        assertEquals(PureQuickSourceGridSlot.AllSources, phoneThreeRows[2][2])

        // 3 rows on phone (3 cols) with 7 sources -> 3 rows: 7 sources + AllSources + Empty
        val phoneThreeRowsPartial = buildPureQuickSourceGridRows(
            sources = (1..7).toList(),
            isWideScreen = false,
            isExpanded = false,
            maxRows = 3,
        )
        assertEquals(3, phoneThreeRowsPartial.size)
        assertEquals(
            listOf(
                PureQuickSourceGridSlot.Source(7),
                PureQuickSourceGridSlot.AllSources,
                PureQuickSourceGridSlot.Empty,
            ),
            phoneThreeRowsPartial[2],
        )

        // Unlimited (0 = EXPLORE_SOURCE_ROWS_ALL) on phone -> all 10 sources, 4 aligned rows, no AllSources/Collapse
        val phoneAll = buildPureQuickSourceGridRows(
            sources = (1..10).toList(),
            isWideScreen = false,
            isExpanded = false,
            maxRows = AppSettings.EXPLORE_SOURCE_ROWS_ALL,
        )
        assertEquals(4, phoneAll.size)
        assertTrue(phoneAll.all { it.size == 3 })
        assertEquals(
            listOf(
                PureQuickSourceGridSlot.Source(10),
                PureQuickSourceGridSlot.Empty,
                PureQuickSourceGridSlot.Empty,
            ),
            phoneAll[3],
        )
        assertFalse(phoneAll.flatten().any { it is PureQuickSourceGridSlot.AllSources || it is PureQuickSourceGridSlot.Collapse })

        // Wide screen (4 cols): 1 row with 10 sources -> [1, 2, 3, AllSources]
        val wideOneRow = buildPureQuickSourceGridRows(
            sources = (1..10).toList(),
            isWideScreen = true,
            isExpanded = false,
            maxRows = 1,
        )
        assertEquals(1, wideOneRow.size)
        assertEquals(
            listOf(
                PureQuickSourceGridSlot.Source(1),
                PureQuickSourceGridSlot.Source(2),
                PureQuickSourceGridSlot.Source(3),
                PureQuickSourceGridSlot.AllSources,
            ),
            wideOneRow[0],
        )

        // Wide screen (4 cols): 3 rows with 15 sources -> 3 rows, 11 sources + AllSources
        val wideThreeRows = buildPureQuickSourceGridRows(
            sources = (1..15).toList(),
            isWideScreen = true,
            isExpanded = false,
            maxRows = 3,
        )
        assertEquals(3, wideThreeRows.size)
        assertTrue(wideThreeRows.all { it.size == 4 })
        assertEquals(PureQuickSourceGridSlot.Source(11), wideThreeRows[2][2])
        assertEquals(PureQuickSourceGridSlot.AllSources, wideThreeRows[2][3])

        // Wide screen (4 cols): unlimited (0) with 10 sources -> 3 aligned rows, no AllSources/Collapse
        val wideAll = buildPureQuickSourceGridRows(
            sources = (1..10).toList(),
            isWideScreen = true,
            isExpanded = true,
            maxRows = AppSettings.EXPLORE_SOURCE_ROWS_ALL,
        )
        assertEquals(3, wideAll.size)
        assertTrue(wideAll.all { it.size == 4 })
        assertEquals(
            listOf(
                PureQuickSourceGridSlot.Source(9),
                PureQuickSourceGridSlot.Source(10),
                PureQuickSourceGridSlot.Empty,
                PureQuickSourceGridSlot.Empty,
            ),
            wideAll[2],
        )
    }

    @Test
    fun `Pure Browse display options prune all locked or no-op controls while keeping Standard and Favorites intact`() {
        val pureBrowse = resolveTopBarDisplayOptionsCapabilities(ExploreNavKey, isPureEdition = true)
        assertFalse(pureBrowse.supportsDisplayModeMenu)
        assertFalse(pureBrowse.supportsGridSizeSlider)
        assertFalse(pureBrowse.supportsExtraInfoToggle)
        assertFalse(pureBrowse.supportsBrowseTrackingToggles)

        val pureSourceOpts = resolveExploreSourceOptionsVisibility(isPureEdition = true, isGridMode = true)
        assertFalse(pureSourceOpts.showSourceLayoutChoice)
        assertFalse(pureSourceOpts.showCategoryLayoutChoice)
        assertTrue(pureSourceOpts.showSourceRowsChoice)

        val pureFavorites = resolveTopBarDisplayOptionsCapabilities(FavoritesNavKey, isPureEdition = true)
        assertTrue(pureFavorites.supportsDisplayModeMenu)
        assertTrue(pureFavorites.supportsGridSizeSlider)
        assertTrue(pureFavorites.supportsExtraInfoToggle)
        assertFalse(pureFavorites.supportsBrowseTrackingToggles)

        val standardBrowse = resolveTopBarDisplayOptionsCapabilities(ExploreNavKey, isPureEdition = false)
        assertTrue(standardBrowse.supportsDisplayModeMenu)
        assertTrue(standardBrowse.supportsGridSizeSlider)
        assertTrue(standardBrowse.supportsExtraInfoToggle)
        assertTrue(standardBrowse.supportsBrowseTrackingToggles)

        val standardSourceOpts = resolveExploreSourceOptionsVisibility(isPureEdition = false, isGridMode = true)
        assertTrue(standardSourceOpts.showSourceLayoutChoice)
        assertTrue(standardSourceOpts.showCategoryLayoutChoice)
        assertTrue(standardSourceOpts.showSourceRowsChoice)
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
