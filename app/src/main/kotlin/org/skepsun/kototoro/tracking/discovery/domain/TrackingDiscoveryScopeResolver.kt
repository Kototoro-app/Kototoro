package org.skepsun.kototoro.tracking.discovery.domain

import org.skepsun.kototoro.explore.ui.model.BrowseGroupTab
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import org.skepsun.kototoro.search.domain.SearchContentKind
import org.skepsun.kototoro.space.ui.toPrimaryContentType

/**
 * Canonical space-to-tracking-service rules shared across Explore discovery, live search
 * suggestions, and full metadata search results so every surface resolves the exact same active
 * metadata site and media type for the current Space.
 */
object TrackingDiscoveryScopeResolver {

    // Mixed reading charts may still contain novels. Keep untyped works rather than guessing
    // from the title, and never prune the raw response shared by multiple tabs.
    fun visibleRecommendations(items: List<TrackingSiteItem>, tab: BrowseGroupTab?): List<TrackingSiteItem> =
        if (tab == BrowseGroupTab.Content) items.filterNot { it.resolveCardContentType() == ContentType.NOVEL }
        else items

    fun isCategoryVisibleInTab(
        categoryId: String,
        service: ScrobblerService,
        tab: BrowseGroupTab,
    ): Boolean {
        if (tab == BrowseGroupTab.All) return true

        // MAL and AniList expose novels through the manga endpoint, not a manga-only shelf.
        if (categoryId.contains("novel")) return tab == BrowseGroupTab.Novel

        val isVideo = categoryId.contains("anime") || categoryId.contains("movie") || categoryId.contains("ova") ||
            categoryId.contains("tv") ||
            (categoryId.contains("calendar") && service != ScrobblerService.MANGAUPDATES) ||
            categoryId.contains("real") ||
            categoryId.contains("seasonal") || categoryId.startsWith("tmdb_") ||
            (service == ScrobblerService.KITSU && !categoryId.contains("manga"))

        val isNovel = service == ScrobblerService.BANGUMI && categoryId == "book"

        val isManga = categoryId.contains("manga") || categoryId.contains("doujin") ||
            categoryId.contains("oneshots") || categoryId.contains("manhwa") ||
            categoryId.contains("manhua") || categoryId.contains("mu_") ||
            categoryId.contains("al_manga") || categoryId.contains("shiki_manga") ||
            (service == ScrobblerService.BANGUMI && categoryId == "book")

        return when (tab) {
            BrowseGroupTab.Video -> isVideo
            BrowseGroupTab.Novel -> isNovel
            BrowseGroupTab.Content -> isManga
            BrowseGroupTab.All -> true
        }
    }

    /**
     * Whether [service] has discovery lists for [tab]. For example, TMDB serves only films/shows
     * and must not be selected in a Manga or Novel space.
     */
    fun servesTab(
        service: ScrobblerService,
        capabilities: TrackingSiteCapabilities,
        tab: BrowseGroupTab,
    ): Boolean {
        if (tab == BrowseGroupTab.All) return true
        val categories = capabilities.discoveryCategories
        if (categories.isNotEmpty()) {
            return categories.any { isCategoryVisibleInTab(it.id, service, tab) }
        }
        return when (service) {
            ScrobblerService.TMDB,
            ScrobblerService.SIMKL -> tab == BrowseGroupTab.Video
            ScrobblerService.MANGAUPDATES,
            ScrobblerService.MANGABAKA -> tab == BrowseGroupTab.Content || tab == BrowseGroupTab.Novel
            else -> true
        }
    }

    fun resolveAvailableServices(
        preferred: ScrobblerService,
        tab: BrowseGroupTab,
        capabilitiesOf: (ScrobblerService) -> TrackingSiteCapabilities,
    ): List<ScrobblerService> = buildList {
        for (service in ScrobblerService.entries) {
            val caps = capabilitiesOf(service)
            if (caps.supportsTrending && servesTab(service, caps, tab)) {
                add(service)
            }
        }
        val preferredCaps = capabilitiesOf(preferred)
        if (preferred !in this && preferredCaps.supportsSearch && servesTab(preferred, preferredCaps, tab)) {
            add(preferred)
        }
    }

    /**
     * Explicit search-media capabilities declared per service, independent of which browse
     * categories a provider happens to expose. For example, MangaUpdates has a release calendar
     * category but only searches reading works, while Kitsu has a Novel search adapter without a
     * dedicated novel browse category.
     */
    fun supportsSearchTab(
        service: ScrobblerService,
        tab: BrowseGroupTab,
    ): Boolean {
        if (tab == BrowseGroupTab.All) return true
        return when (service) {
            ScrobblerService.ANILIST,
            ScrobblerService.SHIKIMORI,
            ScrobblerService.KITSU,
            ScrobblerService.BANGUMI,
            ScrobblerService.MAL,
            -> tab == BrowseGroupTab.Content || tab == BrowseGroupTab.Novel || tab == BrowseGroupTab.Video

            ScrobblerService.MANGAUPDATES,
            ScrobblerService.MANGABAKA,
            -> tab == BrowseGroupTab.Content || tab == BrowseGroupTab.Novel

            ScrobblerService.TMDB,
            ScrobblerService.SIMKL,
            -> tab == BrowseGroupTab.Video
        }
    }

    fun resolveSearchableServices(
        tab: BrowseGroupTab,
        capabilitiesOf: (ScrobblerService) -> TrackingSiteCapabilities,
    ): List<ScrobblerService> = ScrobblerService.entries.filter { service ->
        val caps = capabilitiesOf(service)
        caps.supportsSearch && supportsSearchTab(service, tab)
    }

    fun resolveActiveService(
        preferred: ScrobblerService,
        availableServices: List<ScrobblerService>,
        selected: ScrobblerService?,
        query: String,
        tab: BrowseGroupTab,
        capabilitiesOf: (ScrobblerService) -> TrackingSiteCapabilities,
    ): ScrobblerService {
        fun canUse(service: ScrobblerService): Boolean {
            val caps = capabilitiesOf(service)
            return if (query.isBlank()) {
                caps.supportsTrending && servesTab(service, caps, tab)
            } else {
                caps.supportsSearch && supportsSearchTab(service, tab)
            }
        }
        if (selected != null && selected in availableServices && canUse(selected)) {
            return selected
        }
        if (canUse(preferred)) return preferred
        return availableServices.firstOrNull(::canUse)
            ?: ScrobblerService.entries.firstOrNull(::canUse)
            ?: ScrobblerService.BANGUMI
    }

    fun resolveContentTypeForSearch(
        spaceTab: BrowseGroupTab?,
        selectedContentKinds: Set<SearchContentKind>,
    ): ContentType? {
        val fromSpace = spaceTab?.takeIf { it != BrowseGroupTab.All }?.toPrimaryContentType()
        if (fromSpace != null) {
            return fromSpace
        }
        return when (selectedContentKinds.singleOrNull()) {
            SearchContentKind.MANGA -> ContentType.MANGA
            SearchContentKind.NOVEL -> ContentType.NOVEL
            SearchContentKind.VIDEO -> ContentType.VIDEO
            null -> null
        }
    }

    /**
     * Alternates elements from [first] and [second] while deduplicating by [keySelector] so an
     * unfiltered "All" query never fills the first page/slice exclusively with one media type.
     */
    fun <T, K> interleaveDistinct(
        first: List<T>,
        second: List<T>,
        keySelector: (T) -> K,
    ): List<T> {
        if (first.isEmpty()) return second.distinctBy(keySelector)
        if (second.isEmpty()) return first.distinctBy(keySelector)
        val seen = HashSet<K>(first.size + second.size)
        val result = ArrayList<T>(first.size + second.size)
        val maxSize = maxOf(first.size, second.size)
        for (i in 0 until maxSize) {
            if (i < first.size) {
                val item = first[i]
                if (seen.add(keySelector(item))) result.add(item)
            }
            if (i < second.size) {
                val item = second[i]
                if (seen.add(keySelector(item))) result.add(item)
            }
        }
        return result
    }
}
