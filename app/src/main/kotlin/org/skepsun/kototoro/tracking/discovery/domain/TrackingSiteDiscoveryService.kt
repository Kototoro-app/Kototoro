package org.skepsun.kototoro.tracking.discovery.domain

import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import org.skepsun.kototoro.tracking.discovery.domain.EntityType

data class TrackingSitePage(val items: List<TrackingSiteItem>, val hasMore: Boolean, val page: Int)

private const val MAX_SKIPPED_PAGES = 5

// Bound automatic requests across filtered pages and duplicates restored from cache.
internal suspend fun TrackingSiteDiscoveryService.nextTrendingPage(
    catalog: TrackingSiteCatalog,
    existing: List<TrackingSiteItem> = emptyList(),
    visible: (List<TrackingSiteItem>) -> List<TrackingSiteItem> = { it },
): TrackingSitePage {
    val seen = existing.mapTo(HashSet()) { it.remoteId }
    val lastPage = catalog.page + MAX_SKIPPED_PAGES
    var request = catalog
    while (true) {
        val raw = getTrendingPage(request)
        val items = visible(raw.items).filter { seen.add(it.remoteId) }
        if (items.isNotEmpty() || !raw.hasMore || request.page >= lastPage) {
            return raw.copy(items = items)
        }
        request = request.copy(page = request.page + 1)
    }
}

interface TrackingSiteDiscoveryService {

    fun getCapabilities(service: ScrobblerService): TrackingSiteCapabilities

    fun getFilterCapabilities(
        service: ScrobblerService,
        contentType: ContentType? = null,
        hasQuery: Boolean = false,
    ): MetadataFilterCapabilities = MetadataFilterCapabilities.None

    suspend fun getFilterCatalog(service: ScrobblerService): MetadataFilterCatalog = MetadataFilterCatalog()

    suspend fun getTrending(catalog: TrackingSiteCatalog): List<TrackingSiteItem>

    suspend fun getTrendingPage(catalog: TrackingSiteCatalog): TrackingSitePage {
        val items = getTrending(catalog)
        return TrackingSitePage(items, hasMore = items.isNotEmpty(), page = catalog.page)
    }

    suspend fun search(catalog: TrackingSiteCatalog): List<TrackingSiteItem>

    suspend fun searchEntities(
        service: ScrobblerService,
        entityType: EntityType,
        query: String,
        page: Int = 0,
    ): List<TrackingEntitySearchResult>

    suspend fun getDetails(service: ScrobblerService, remoteId: Long, urlHint: String? = null): TrackingSiteItemDetails

    /** The title drawn as artwork (a logo) in [language] or a fallback, null when the site has none. */
    suspend fun getTitleLogoUrl(service: ScrobblerService, remoteId: Long, language: String): String? = null

    suspend fun getEntityDetails(
        service: ScrobblerService,
        entityType: EntityType,
        remoteId: Long,
        urlHint: String? = null,
    ): TrackingSiteItemDetails?
}
