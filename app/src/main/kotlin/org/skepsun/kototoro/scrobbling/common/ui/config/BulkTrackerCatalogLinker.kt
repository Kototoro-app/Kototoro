package org.skepsun.kototoro.scrobbling.common.ui.config

import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.library.CatalogueFavourite
import org.skepsun.kototoro.core.library.FavouriteCatalogueReview
import org.skepsun.kototoro.core.library.FavouriteCatalogBatch
import org.skepsun.kototoro.core.library.FavouritePreview
import org.skepsun.kototoro.core.library.FavouriteSearchProgress
import org.skepsun.kototoro.favourites.domain.FavouritesRepository
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import org.skepsun.kototoro.tracking.discovery.data.TrackingSiteCacheRepository
import org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteCatalog
import org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteDiscoveryService
import org.skepsun.kototoro.tracking.discovery.domain.eligibleBindingCounts
import org.skepsun.kototoro.tracking.discovery.domain.matchesBindingType
import org.skepsun.kototoro.tracking.discovery.domain.trackingFamily
import javax.inject.Inject

class BulkTrackerCatalogLinker @Inject constructor(
    db: MangaDatabase,
    private val favourites: FavouritesRepository,
    private val discovery: TrackingSiteDiscoveryService,
    private val cache: TrackingSiteCacheRepository,
) {
    private val batch = FavouriteCatalogBatch(db)

    fun services() = ScrobblerService.entries.filter { service ->
        val capabilities = discovery.getCapabilities(service)
        capabilities.supportsSearch && capabilities.supportsManualBinding
    }

    suspend fun eligibleCounts(ids: Set<Long>) = eligibleBindingCounts(
        favourites.getAllContent().filter { it.id in ids }.map { it.trackingFamily() },
    )

    suspend fun preview(
        service: ScrobblerService,
        ids: Set<Long>,
        previous: FavouritePreview?,
        onProgress: (FavouriteSearchProgress) -> Unit,
    ): FavouritePreview {
        val works = previous?.remaining ?: favourites.getAllContent().filter { it.id in ids }.mapNotNull { work ->
            val family = work.trackingFamily()
            if (!service.publicSite.supports(family.name)) return@mapNotNull null
            CatalogueFavourite(work.id, work.source.name, work.url, work.title, work.altTitles, family.name)
        }
        return batch.preview(service.id, works, onProgress) { work ->
            val type = ContentType.valueOf(work.kind)
            discovery.search(TrackingSiteCatalog(service, work.title.trim(), type)).filter { item ->
                item.matchesBindingType(type)
            }.map(cache::catalogueSummary)
        }
    }

    suspend fun apply(review: FavouriteCatalogueReview, ids: Set<Long>, keys: Set<String>) =
        batch.apply(review.selected(keys).filter { it.work.id in ids })
}
