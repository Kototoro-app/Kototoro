package org.skepsun.kototoro.core.library

import androidx.room.immediateTransaction
import androidx.room.useWriterConnection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.db.entity.TrackingSiteItemEntity
import org.skepsun.kototoro.tracking.domain.TitleKeys
import org.skepsun.kototoro.tracking.domain.confirmManualTrackingLink

data class CatalogueFavourite(
    val id: Long, val source: String, val url: String, val title: String, val aliases: Collection<String>, val kind: String,
)

data class FavouriteCandidate(val work: CatalogueFavourite, val item: TrackingSiteItemEntity) {
    val key: String get() = "${work.id}:${item.service}:${item.remoteId}"
}

/** Counts attempts in the current site and batch, after filtering out ineligible works. */
data class FavouriteSearchProgress(val completed: Int, val total: Int, val matched: Int, val failed: Int)

class FavouritePreview(
    val matches: List<FavouriteCandidate>,
    val remaining: List<CatalogueFavourite>,
    val searched: Int,
    val failed: Int,
)

/** A review keeps independently selectable links for each work/site, even across more than one query batch. */
class FavouriteCatalogueReview private constructor(val sites: Map<Int, FavouritePreview>) {
    constructor() : this(emptyMap())

    val matches: List<FavouriteCandidate> = sites.values.flatMap { it.matches }

    fun append(service: Int, page: FavouritePreview): FavouriteCatalogueReview {
        val prior = sites[service]
        val combined = FavouritePreview(
            matches = (prior?.matches.orEmpty() + page.matches.filter { it.item.service == service })
                .distinctBy { it.work.id },
            remaining = page.remaining,
            searched = (prior?.searched ?: 0) + page.searched,
            failed = (prior?.failed ?: 0) + page.failed,
        )
        return FavouriteCatalogueReview(sites + (service to combined))
    }

    fun selected(keys: Set<String>): List<FavouriteCandidate> = matches.filter { it.key in keys }

    fun without(keys: Set<String>): FavouriteCatalogueReview = FavouriteCatalogueReview(sites.mapValues { (_, page) ->
        FavouritePreview(page.matches.filterNot { it.key in keys }, page.remaining, page.searched, page.failed)
    })
}

/** Public catalogue only: never reads an account library, changes display authority, or starts progress sync. */
class FavouriteCatalogBatch(private val db: MangaDatabase) {
    /** One first-page query per eligible title. Further batches require an explicit user action. */
    suspend fun preview(
        service: Int,
        works: List<CatalogueFavourite>,
        onProgress: (FavouriteSearchProgress) -> Unit = {},
        search: suspend (CatalogueFavourite) -> List<TrackingSiteItemEntity>,
    ): FavouritePreview {
        val eligible = works.distinctBy { it.id }.filter { it.id != 0L && it.title.isNotBlank() && it.source.isNotBlank() }
        val ids = eligible.map { it.id }.chunked(400)
        val linked = ids.flatMap { db.getTrackingSiteDao().findLinksByMangaIds(service, it) }.mapTo(hashSetOf()) { it.mangaId }
        val active = ids.flatMap { db.getFavouritesDao().findAllActiveByMangaIds(it) }.mapTo(hashSetOf()) { it.mangaId }
        val pending = eligible.filter { it.id in active && it.id !in linked }
        val batch = pending.take(PAGE_SIZE)
        var failed = 0
        val matches = mutableListOf<FavouriteCandidate>()
        currentCoroutineContext().ensureActive()
        onProgress(FavouriteSearchProgress(0, batch.size, 0, 0))
        batch.forEachIndexed { index, work ->
            if (index > 0) delay(500)
            currentCoroutineContext().ensureActive()
            val results = try {
                search(work)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed++
                emptyList()
            }
            currentCoroutineContext().ensureActive()
            candidate(service, work, results)?.let(matches::add)
            onProgress(FavouriteSearchProgress(index + 1, batch.size, matches.size, failed))
        }
        return FavouritePreview(matches, pending.drop(batch.size), batch.size, failed)
    }

    suspend fun apply(selected: List<FavouriteCandidate>): Int = db.useWriterConnection { writer ->
        writer.immediateTransaction {
            val dao = db.getTrackingSiteDao()
            val now = kotlin.time.Clock.System.now().toEpochMilliseconds()
            selected.count { (work, item) ->
                val stored = db.getMangaDao().find(work.id)?.manga ?: return@count false
                if (stored.source != work.source || stored.url != work.url ||
                    db.getFavouritesDao().countCategories(work.id) == 0 ||
                    dao.findLinksByManga(item.service, work.id).isNotEmpty()
                ) return@count false
                val cached = dao.findItem(item.service, item.remoteId)
                // Some sites reuse IDs across catalogues. Keep existing details intact.
                try {
                    requireTrackingCatalogIdentity(cached, item)
                } catch (_: IllegalArgumentException) {
                    return@count false
                }
                if (cached == null) dao.upsertItem(item)
                dao.confirmManualTrackingLink(item.service, item.remoteId, work.id, stored.source, now)
                true
            }
        }
    }

    companion object {
        const val PAGE_SIZE = 12

        internal fun candidate(service: Int, work: CatalogueFavourite, results: List<TrackingSiteItemEntity>): FavouriteCandidate? {
            val names = (work.aliases + work.title).map { TitleKeys.normalize(it) }.filter { it.isNotBlank() }.toSet()
            val match = results.filter { item ->
                item.service == service && item.remoteId > 0 && item.title.isNotBlank() &&
                    (listOfNotNull(item.title, item.primaryTitle, item.secondaryTitle) + decodeTrackingStrings(item.altTitles))
                        .any { TitleKeys.normalize(it) in names }
            }.distinctBy { it.remoteId to it.siteUrl }.singleOrNull() ?: return null
            return FavouriteCandidate(work, match)
        }
    }
}
