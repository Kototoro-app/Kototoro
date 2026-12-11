package org.skepsun.kototoro.scrobbling.common.ui.config

import androidx.room.withTransaction
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.model.ContentTypeFamily
import org.skepsun.kototoro.core.model.contentFamily
import org.skepsun.kototoro.core.model.getContentType
import org.skepsun.kototoro.core.model.looksLikeLocalNovelContent
import org.skepsun.kototoro.core.model.looksLikeLocalVideoContent
import org.skepsun.kototoro.favourites.domain.FavouritesRepository
import org.skepsun.kototoro.scrobbling.common.data.ScrobblingEntity
import org.skepsun.kototoro.scrobbling.common.data.ScrobblingTargetKey
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import java.util.Locale
import javax.inject.Inject

internal data class BulkTrackerLink(
    val localId: Long,
    val localTitle: String,
    val source: String,
    val target: ScrobblingTargetKey,
    val remoteTitle: String,
)

class BulkTrackerLibraryLinker @Inject constructor(
    private val db: MangaDatabase,
    private val favouritesRepository: FavouritesRepository,
) {
    internal suspend fun preview(service: ScrobblerService, favouriteIds: Set<Long>?): List<BulkTrackerLink> =
        findMatches(service, favouriteIds).map { it.first }

    internal suspend fun apply(
        service: ScrobblerService,
        favouriteIds: Set<Long>?,
        selected: Set<BulkTrackerLink>,
    ): Int =
        db.withTransaction {
            val dao = db.getScrobblingDao()
            // Recheck both sides in the same transaction as the move. A new manual link,
            // removed favourite or changed library entry invalidates a stale preview.
            val valid = findMatches(service, favouriteIds).filter { it.first in selected }
            valid.forEach { (match, row) ->
                dao.upsert(row.copy(mangaId = match.localId))
                dao.delete(row)
            }
            valid.size
        }

    private suspend fun findMatches(
        service: ScrobblerService,
        favouriteIds: Set<Long>?,
    ): List<Pair<BulkTrackerLink, ScrobblingEntity>> {
        val dao = db.getScrobblingDao()
        val rows = dao.findAllByScrobbler(service.id)
        val targets = rows.groupBy { ScrobblingTargetKey(it.targetId, it.mediaType.lowercase(Locale.ROOT)) }
        val linkedIds = rows.mapTo(HashSet()) { it.mangaId }
        val favourites = favouritesRepository.getAllContent()
        val local = favourites.mapNotNull { item ->
            val kind = when {
                item.looksLikeLocalVideoContent() -> TrackerTitleKind.ANIME
                item.looksLikeLocalNovelContent() -> return@mapNotNull null
                item.source.getContentType().contentFamily() == ContentTypeFamily.MANGA -> TrackerTitleKind.MANGA
                else -> return@mapNotNull null
            }
            LibraryMatchTitle(item, item.title, kind)
        }
        val remote = targets.mapNotNull { (key, duplicates) ->
            val kind = trackerKind(service, key.mediaType) ?: return@mapNotNull null
            val title = duplicates.firstNotNullOfOrNull { it.remoteTitle?.takeIf(String::isNotBlank) }
                ?: return@mapNotNull null
            LibraryMatchTitle(key, title, kind)
        }
        return matchTrackerTitles(local, remote).mapNotNull { (left, right) ->
            val item = left.key
            if (item.id in linkedIds || (favouriteIds != null && item.id !in favouriteIds)) return@mapNotNull null
            val row = targets.getValue(right.key).singleOrNull() ?: return@mapNotNull null
            if (row.mangaId != 0L) return@mapNotNull null
            BulkTrackerLink(item.id, left.title, item.source.name, right.key, right.title) to row
        }.sortedBy { it.first.localTitle.lowercase(Locale.ROOT) }
    }
}

private fun trackerKind(service: ScrobblerService, type: String): TrackerTitleKind? = when (service) {
    ScrobblerService.ANILIST, ScrobblerService.MAL, ScrobblerService.KITSU, ScrobblerService.SHIKIMORI -> when (type) {
        "anime", "animes" -> TrackerTitleKind.ANIME
        "manga", "mangas" -> TrackerTitleKind.MANGA
        else -> null
    }
    ScrobblerService.BANGUMI -> when (type) {
        "2" -> TrackerTitleKind.ANIME
        // Bangumi's book type mixes manga and novels. Without a subtype, skip it.
        else -> null
    }
    ScrobblerService.SIMKL, ScrobblerService.TMDB -> when (type) {
        "anime", "tv", "movie", "movies" -> TrackerTitleKind.ANIME
        else -> null
    }
    ScrobblerService.MANGABAKA, ScrobblerService.MANGAUPDATES -> when (type) {
        "manga", "manhua", "manhwa", "one shot", "oneshot", "doujinshi" -> TrackerTitleKind.MANGA
        else -> null
    }
}
