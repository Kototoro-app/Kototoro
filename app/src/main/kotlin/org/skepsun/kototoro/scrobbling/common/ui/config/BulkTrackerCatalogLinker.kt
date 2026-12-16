package org.skepsun.kototoro.scrobbling.common.ui.config

import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.library.CatalogueFavourite
import org.skepsun.kototoro.core.library.FavouriteCatalogueReview
import org.skepsun.kototoro.core.library.FavouriteCatalogBatch
import org.skepsun.kototoro.core.library.FavouritePreview
import org.skepsun.kototoro.core.library.FavouriteSearchProgress
import org.skepsun.kototoro.core.model.ContentTypeFamily
import org.skepsun.kototoro.core.model.contentFamily
import org.skepsun.kototoro.core.model.getContentType
import org.skepsun.kototoro.core.model.looksLikeLocalNovelContent
import org.skepsun.kototoro.core.model.looksLikeLocalVideoContent
import org.skepsun.kototoro.favourites.domain.FavouritesRepository
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import org.skepsun.kototoro.tracking.discovery.data.TrackingSiteCacheRepository
import org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteCatalog
import org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteDiscoveryService
import org.skepsun.kototoro.tracking.discovery.domain.resolveCardContentType
import javax.inject.Inject

class BulkTrackerCatalogLinker @Inject constructor(
    db: MangaDatabase,
    private val favourites: FavouritesRepository,
    private val discovery: TrackingSiteDiscoveryService,
    private val cache: TrackingSiteCacheRepository,
) {
    private val batch = FavouriteCatalogBatch(db)

    fun services() = ScrobblerService.entries.filter { discovery.getCapabilities(it).supportsSearch }

    suspend fun preview(
        service: ScrobblerService,
        ids: Set<Long>,
        previous: FavouritePreview?,
        onProgress: (FavouriteSearchProgress) -> Unit,
    ): FavouritePreview {
        val works = previous?.remaining ?: favourites.getAllContent().filter { it.id in ids }.mapNotNull { work ->
            val type = when {
                work.looksLikeLocalVideoContent() -> ContentType.VIDEO
                work.looksLikeLocalNovelContent() -> ContentType.NOVEL
                work.source.getContentType().contentFamily() == ContentTypeFamily.MANGA -> ContentType.MANGA
                else -> return@mapNotNull null
            }
            when (service) {
                ScrobblerService.TMDB, ScrobblerService.SIMKL -> if (type != ContentType.VIDEO) return@mapNotNull null
                ScrobblerService.MANGABAKA, ScrobblerService.MANGAUPDATES -> if (type == ContentType.VIDEO) return@mapNotNull null
                else -> Unit
            }
            CatalogueFavourite(work.id, work.source.name, work.url, work.title, work.altTitles, type.name)
        }
        return batch.preview(service.id, works, onProgress) { work ->
            val type = ContentType.valueOf(work.kind)
            discovery.search(TrackingSiteCatalog(service, work.title.trim(), type)).filter { item ->
                val kind = item.resolveCardContentType()
                kind == null || kind == type ||
                    // A reading catalogue may call its novels "manga" (including the URL).
                    (type == ContentType.NOVEL && kind == ContentType.MANGA && item.mediaType.isNullOrBlank() &&
                        service in setOf(ScrobblerService.KITSU, ScrobblerService.SHIKIMORI, ScrobblerService.ANILIST))
            }.map(cache::catalogueSummary)
        }
    }

    suspend fun apply(review: FavouriteCatalogueReview, ids: Set<Long>, keys: Set<String>) =
        batch.apply(review.selected(keys).filter { it.work.id in ids })
}
