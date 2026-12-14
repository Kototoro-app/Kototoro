package org.skepsun.kototoro.tracking.discovery.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.explore.ui.model.BrowseGroupTab
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import org.skepsun.kototoro.search.domain.LibrarySearchScope
import org.skepsun.kototoro.search.domain.SearchContentKind
import org.skepsun.kototoro.search.domain.SearchOverlayScope
import org.skepsun.kototoro.search.domain.resolveInitialSearchOverlayScope

class TrackingDiscoveryScopeResolverTest {

    private fun caps(vararg categoryIds: String, trending: Boolean = true, search: Boolean = true) =
        TrackingSiteCapabilities(
            supportsDiscovery = trending,
            supportsTrending = trending,
            supportsSearch = search,
            supportsDetails = true,
            supportsStatusSync = true,
            supportsManualBinding = true,
            discoveryCategories = categoryIds.map { TrackingSiteCategory(it, 0) },
        )

    private val capabilitiesMap: Map<ScrobblerService, TrackingSiteCapabilities> = mapOf(
        ScrobblerService.ANILIST to caps("al_anime_trending", "al_manga_trending", "al_manga_novels"),
        ScrobblerService.TMDB to caps("tmdb_trending_movies", "tmdb_anime_tv"),
        ScrobblerService.BANGUMI to caps("anime", "book"),
        ScrobblerService.MANGAUPDATES to caps("mu_trending"),
    )

    private fun capabilitiesOf(service: ScrobblerService): TrackingSiteCapabilities =
        capabilitiesMap[service] ?: caps(trending = false, search = false)

    @Test
    fun `novel shelves use novel scope despite their manga API prefix`() {
        for ((service, prefix) in listOf(ScrobblerService.MAL to "manga_", ScrobblerService.ANILIST to "al_manga_")) {
            val novel = prefix + "novels"
            val categories = caps(novel)
            for (tab in BrowseGroupTab.getAllTabs()) {
                val expected = tab == BrowseGroupTab.Novel || tab == BrowseGroupTab.All
                assertEquals(expected, TrackingDiscoveryScopeResolver.isCategoryVisibleInTab(novel, service, tab))
                assertEquals(expected, TrackingDiscoveryScopeResolver.servesTab(service, categories, tab))
            }
            assertTrue(TrackingDiscoveryScopeResolver.isCategoryVisibleInTab(prefix + "manhwa", service, BrowseGroupTab.Content))
        }
    }

    @Test
    fun `mixed book categories remain shared while manga shelves filter explicitly typed novels`() {
        val service = ScrobblerService.BANGUMI
        for (tab in listOf(BrowseGroupTab.Content, BrowseGroupTab.Novel)) {
            assertTrue(TrackingDiscoveryScopeResolver.isCategoryVisibleInTab("book", service, tab))
        }
        val manga = TrackingSiteItem(ScrobblerService.MAL, 1L, "Novel title", mediaType = "manga")
        val unknown = TrackingSiteItem(service, 2L, "Book")
        val source = listOf(
            manga, unknown,
            TrackingSiteItem(ScrobblerService.MAL, 3L, "LN", url = "/manga/3", mediaType = "light_novel"),
            TrackingSiteItem(ScrobblerService.ANILIST, 4L, "LN", mediaType = "NOVEL"),
        )
        assertEquals(listOf(manga, unknown), TrackingDiscoveryScopeResolver.visibleRecommendations(source, BrowseGroupTab.Content))
        assertEquals(4, TrackingDiscoveryScopeResolver.visibleRecommendations(source, BrowseGroupTab.All).size)
        assertEquals(4, TrackingDiscoveryScopeResolver.visibleRecommendations(source, null).size)
    }

    @Test
    fun `tmdb is excluded in manga and novel spaces and included in video space`() {
        val tmdbCaps = capabilitiesOf(ScrobblerService.TMDB)
        assertFalse(TrackingDiscoveryScopeResolver.servesTab(ScrobblerService.TMDB, tmdbCaps, BrowseGroupTab.Content))
        assertFalse(TrackingDiscoveryScopeResolver.servesTab(ScrobblerService.TMDB, tmdbCaps, BrowseGroupTab.Novel))
        assertTrue(TrackingDiscoveryScopeResolver.servesTab(ScrobblerService.TMDB, tmdbCaps, BrowseGroupTab.Video))
        assertTrue(TrackingDiscoveryScopeResolver.servesTab(ScrobblerService.TMDB, tmdbCaps, BrowseGroupTab.All))
    }

    @Test
    fun `incompatible preferred site falls back to a site supporting the active space`() {
        val available = TrackingDiscoveryScopeResolver.resolveAvailableServices(
            preferred = ScrobblerService.TMDB,
            tab = BrowseGroupTab.Content,
            capabilitiesOf = ::capabilitiesOf,
        )
        assertFalse(ScrobblerService.TMDB in available)
        val active = TrackingDiscoveryScopeResolver.resolveActiveService(
            preferred = ScrobblerService.TMDB,
            availableServices = available,
            selected = null,
            query = "",
            tab = BrowseGroupTab.Content,
            capabilitiesOf = ::capabilitiesOf,
        )
        assertTrue(active in available)
        assertFalse(active == ScrobblerService.TMDB)
    }

    @Test
    fun `content type for search follows active space before filter fallback`() {
        assertEquals(
            ContentType.MANGA,
            TrackingDiscoveryScopeResolver.resolveContentTypeForSearch(
                spaceTab = BrowseGroupTab.Content,
                selectedContentKinds = setOf(SearchContentKind.VIDEO),
            ),
        )
        assertEquals(
            ContentType.NOVEL,
            TrackingDiscoveryScopeResolver.resolveContentTypeForSearch(
                spaceTab = BrowseGroupTab.Novel,
                selectedContentKinds = setOf(SearchContentKind.MANGA),
            ),
        )
        assertEquals(
            ContentType.VIDEO,
            TrackingDiscoveryScopeResolver.resolveContentTypeForSearch(
                spaceTab = BrowseGroupTab.All,
                selectedContentKinds = setOf(SearchContentKind.VIDEO),
            ),
        )
        assertEquals(
            null,
            TrackingDiscoveryScopeResolver.resolveContentTypeForSearch(
                spaceTab = BrowseGroupTab.All,
                selectedContentKinds = setOf(SearchContentKind.MANGA, SearchContentKind.VIDEO),
            ),
        )
    }

    @Test
    fun `interleaveDistinct alternates media types fairly and removes duplicate ids`() {
        val anime = listOf("A1" to 1L, "A2" to 2L, "A3" to 3L)
        val manga = listOf("M1" to 10L, "M2" to 2L, "M3" to 30L)

        val interleaved = TrackingDiscoveryScopeResolver.interleaveDistinct(anime, manga) { it.second }

        assertEquals(listOf("A1", "M1", "A2", "A3", "M3"), interleaved.map { it.first })
    }

    @Test
    fun `initial search overlay scope respects tab context and tracking recommendation toggle`() {
        assertEquals(
            SearchOverlayScope.Metadata(ScrobblerService.ANILIST),
            resolveInitialSearchOverlayScope(
                libraryScope = null,
                prefersLibraryScope = false,
                isExploreRoute = true,
                trackingRecommendationsEnabled = true,
                activeMetadataService = ScrobblerService.ANILIST,
            ),
        )
        assertEquals(
            SearchOverlayScope.Extensions,
            resolveInitialSearchOverlayScope(
                libraryScope = null,
                prefersLibraryScope = false,
                isExploreRoute = true,
                trackingRecommendationsEnabled = false,
                activeMetadataService = ScrobblerService.ANILIST,
            ),
        )
        assertEquals(
            SearchOverlayScope.Extensions,
            resolveInitialSearchOverlayScope(
                libraryScope = null,
                prefersLibraryScope = false,
                isExploreRoute = false,
                trackingRecommendationsEnabled = true,
                activeMetadataService = ScrobblerService.ANILIST,
            ),
        )
        assertEquals(
            SearchOverlayScope.Library(LibrarySearchScope.FAVOURITES),
            resolveInitialSearchOverlayScope(
                libraryScope = LibrarySearchScope.FAVOURITES,
                prefersLibraryScope = true,
                isExploreRoute = false,
                trackingRecommendationsEnabled = true,
                activeMetadataService = ScrobblerService.ANILIST,
            ),
        )
        assertEquals(
            SearchOverlayScope.Extensions,
            resolveInitialSearchOverlayScope(
                libraryScope = LibrarySearchScope.FAVOURITES,
                prefersLibraryScope = false,
                isExploreRoute = false,
                trackingRecommendationsEnabled = true,
                activeMetadataService = ScrobblerService.ANILIST,
            ),
        )
    }
}
