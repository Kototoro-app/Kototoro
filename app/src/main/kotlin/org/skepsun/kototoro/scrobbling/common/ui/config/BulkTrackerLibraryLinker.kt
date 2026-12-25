package org.skepsun.kototoro.scrobbling.common.ui.config

import androidx.room.withTransaction
import org.json.JSONArray
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.db.entity.TrackingSiteItemEntity
import org.skepsun.kototoro.core.model.ContentTypeFamily
import org.skepsun.kototoro.core.model.contentFamily
import org.skepsun.kototoro.core.model.getContentType
import org.skepsun.kototoro.core.model.looksLikeLocalNovelContent
import org.skepsun.kototoro.core.model.looksLikeLocalVideoContent
import org.skepsun.kototoro.favourites.domain.FavouritesRepository
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.scrobbling.common.data.ScrobblingEntity
import org.skepsun.kototoro.scrobbling.common.data.ScrobblingTargetKey
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import org.skepsun.kototoro.tracking.domain.confirmManualTrackingLink
import java.util.Locale
import javax.inject.Inject

internal data class BulkTrackerLink(
    val localId: Long,
    val localTitle: String,
    val source: String,
    val target: ScrobblingTargetKey,
    val remoteTitle: String,
    /** Found through a tracking-site link the work already had, not through its title. */
    val viaSiteLink: Boolean,
    val remoteTitleVariantsJson: String? = null,
)

internal data class BulkTrackerPreview(
    /** Synced tracker entries not yet bound to any local work. */
    val unboundEntries: Int,
    val matches: List<BulkTrackerLink>,
)

/**
 * Binds favourites to entries of a tracker library already synced to `scrobblings` (rows with
 * `manga_id = 0`). Purely local: no tracker request, progress, status or reading history changes.
 *
 * A work is suggested when either
 * - its tracking-site link (confirmed on the details page) names an unbound library entry, or
 * - one of its titles/aliases equals one of the entry's names (synced title plus, where the id is
 *   unambiguous, the cached tracking-site item names) and the pairing is unique both ways.
 * A work linked to some other tracking-site entry is never title-matched.
 */
class BulkTrackerLibraryLinker @Inject constructor(
    private val db: MangaDatabase,
    private val favouritesRepository: FavouritesRepository,
) {
    internal suspend fun preview(service: ScrobblerService, favouriteIds: Set<Long>): BulkTrackerPreview {
        val state = findMatches(service, favouriteIds)
        return BulkTrackerPreview(state.unboundEntries, state.matches.map { it.first })
    }

    internal suspend fun apply(
        service: ScrobblerService,
        favouriteIds: Set<Long>,
        selected: Set<BulkTrackerLink>,
    ): Int = db.withTransaction {
        val dao = db.getScrobblingDao()
        val siteDao = db.getTrackingSiteDao()
        val now = System.currentTimeMillis()
        // Recheck both sides in the same transaction as the move. A new manual link, a removed
        // favourite or a re-synced library entry invalidates a stale preview.
        val valid = findMatches(service, favouriteIds).matches.filter { it.first in selected }
        valid.forEach { (match, row) ->
            dao.upsert(row.copy(mangaId = match.localId))
            dao.delete(row)
            // Same bookkeeping as binding one entry from the tracker library screen.
            if (match.target.targetId > 0L && match.source.isNotBlank()) {
                siteDao.confirmManualTrackingLink(service.id, match.target.targetId, match.localId, match.source, now)
            }
        }
        valid.size
    }

    private class MatchState(
        val unboundEntries: Int,
        val matches: List<Pair<BulkTrackerLink, ScrobblingEntity>>,
    )

    private class FreeEntry(val row: ScrobblingEntity, val kind: TrackerTitleKind)

    private class LocalWork(val content: Content, val kind: TrackerTitleKind)

    private suspend fun findMatches(service: ScrobblerService, favouriteIds: Set<Long>): MatchState {
        val rows = db.getScrobblingDao().findAllByScrobbler(service.id)
        val bound = rows.filter { it.mangaId != 0L }
        val boundLocalIds = bound.mapTo(HashSet()) { it.mangaId }
        val boundTargets = bound.mapTo(HashSet()) { it.targetKey() }
        // One unbound row per remote entry; a remote entry already bound to some work is left alone.
        val free = rows.asSequence()
            .filter { it.mangaId == 0L && it.targetId > 0L }
            .groupBy { it.targetKey() }
            .filterKeys { it !in boundTargets }
            .mapNotNull { (_, duplicates) ->
                val row = duplicates.singleOrNull() ?: return@mapNotNull null
                FreeEntry(row, trackerKind(service, row.mediaType) ?: return@mapNotNull null)
            }
        val unboundEntries = free.size
        if (free.isEmpty() || favouriteIds.isEmpty()) return MatchState(unboundEntries, emptyList())

        val local = favouritesRepository.getAllContent().mapNotNull { content ->
            if (content.id == 0L || content.id !in favouriteIds || content.id in boundLocalIds) return@mapNotNull null
            if (service == ScrobblerService.COMICK &&
                (content.looksLikeLocalNovelContent() || content.source.getContentType().contentFamily() == ContentTypeFamily.NOVEL)) return@mapNotNull null
            LocalWork(content, localKind(content) ?: return@mapNotNull null)
        }
        if (local.isEmpty()) return MatchState(unboundEntries, emptyList())

        val localIds = local.mapTo(HashSet()) { it.content.id }
        // Only trust tracking-site links explicitly confirmed by the user (isManual = true).
        // Auto-matched links are not pre-selected or treated as confirmed details-page links.
        val siteLinks = db.getTrackingSiteDao().findAllLinks()
            .filter { it.service == service.id && it.isManual && it.mangaId in localIds }
            .groupBy({ it.mangaId }, { it.remoteId })

        val result = ArrayList<Pair<BulkTrackerLink, ScrobblingEntity>>()
        // 1. Works that already know their tracker id.
        // Skip for TMDB, where TV and movie have separate ID spaces that both map to WATCH.
        val freeById = free.groupBy { it.row.targetId }
        val byLink = if (service == ScrobblerService.TMDB) {
            emptyList()
        } else {
            local.mapNotNull { work ->
                val remoteId = siteLinks[work.content.id]?.distinct()?.singleOrNull() ?: return@mapNotNull null
                val entry = freeById[remoteId]?.filter { it.kind == work.kind }?.singleOrNull() ?: return@mapNotNull null
                work to entry
            }
        }
        val linkClaims = byLink.groupingBy { it.second }.eachCount()
        byLink.filter { linkClaims[it.second] == 1 }.forEach { (work, entry) ->
            result += link(work, entry, entry.row.remoteTitle.orEmpty(), viaSiteLink = true)
        }

        // 2. Titles, for works without any tracking-site link and entries nobody claimed above.
        val claimed = byLink.mapTo(HashSet()) { it.second }
        val remaining = free.filter { it !in claimed }
        val cachedNames = cachedNames(service, remaining)
        val remote = remaining.mapNotNull { entry ->
            val names = buildList {
                entry.row.remoteTitle?.takeIf(String::isNotBlank)?.let(::add)
                addAll(cachedNames[entry.row.targetId].orEmpty())
            }
            if (names.isEmpty()) null else LibraryMatchTitle(entry, names, entry.kind)
        }
        val titled = local.filter { it.content.id !in siteLinks }.map { work ->
            LibraryMatchTitle(work, listOf(work.content.title) + work.content.altTitles, work.kind)
        }
        matchTrackerTitles(titled, remote).forEach { (left, right) ->
            result += link(left.key, right.key, right.titles.first(), viaSiteLink = false)
        }
        return MatchState(unboundEntries, result.sortedBy { it.first.localTitle.lowercase(Locale.ROOT) })
    }

    private fun link(work: LocalWork, entry: FreeEntry, remoteTitle: String, viaSiteLink: Boolean) =
        BulkTrackerLink(
            localId = work.content.id,
            localTitle = work.content.title,
            source = work.content.source.name,
            target = ScrobblingTargetKey(entry.row.targetId, entry.row.mediaType),
            remoteTitle = remoteTitle.ifBlank { "#${entry.row.targetId}" },
            viaSiteLink = viaSiteLink,
            remoteTitleVariantsJson = entry.row.remoteTitleVariantsJson,
        ) to entry.row

    /**
     * Extra names from the tracking-site cache. Its rows are keyed by remote id only, so they are
     * used just for services whose ids are unique across anime and manga.
     */
    private suspend fun cachedNames(service: ScrobblerService, entries: List<FreeEntry>): Map<Long, List<String>> {
        if (service !in SHARED_ID_SPACE_SERVICES || entries.isEmpty()) return emptyMap()
        return db.getTrackingSiteDao().findItems(service.id, entries.map { it.row.targetId }.distinct())
            .associate { it.remoteId to it.names() }
    }
}

private val SHARED_ID_SPACE_SERVICES = setOf(
    ScrobblerService.ANILIST,
    ScrobblerService.BANGUMI,
    ScrobblerService.MANGAUPDATES,
    ScrobblerService.MANGABAKA,
    ScrobblerService.COMICK,
)

private fun ScrobblingEntity.targetKey() = ScrobblingTargetKey(targetId, mediaType.lowercase(Locale.ROOT))

private fun TrackingSiteItemEntity.names(): List<String> = buildList {
    add(title)
    primaryTitle?.let(::add)
    secondaryTitle?.let(::add)
    altTitles?.let { raw ->
        runCatching {
            val array = JSONArray(raw)
            for (index in 0 until array.length()) add(array.optString(index))
        }
    }
}.filter(String::isNotBlank)

private fun localKind(content: Content): TrackerTitleKind? = when {
    content.looksLikeLocalVideoContent() -> TrackerTitleKind.WATCH
    content.looksLikeLocalNovelContent() -> TrackerTitleKind.READ
    content.source.getContentType().contentFamily() == ContentTypeFamily.MANGA -> TrackerTitleKind.READ
    else -> null
}

/** Maps a synced row's media type to its list; unknown types are skipped rather than guessed. */
internal fun trackerKind(service: ScrobblerService, mediaType: String): TrackerTitleKind? {
    val type = mediaType.trim().lowercase(Locale.ROOT)
    return when (service) {
        ScrobblerService.ANILIST, ScrobblerService.MAL, ScrobblerService.KITSU, ScrobblerService.SHIKIMORI, ScrobblerService.COMICK ->
            when (type) {
                "anime", "animes" -> TrackerTitleKind.WATCH
                "manga", "mangas", "ranobe" -> TrackerTitleKind.READ
                else -> null
            }

        // Bangumi subject types: 1 book (manga and novels), 2 anime, 6 live action.
        ScrobblerService.BANGUMI -> when (type) {
            "1" -> TrackerTitleKind.READ
            "2", "6" -> TrackerTitleKind.WATCH
            else -> null
        }

        ScrobblerService.SIMKL, ScrobblerService.TMDB -> when (type) {
            "anime", "tv", "movie", "movies" -> TrackerTitleKind.WATCH
            else -> null
        }

        // Reading-only trackers. MangaUpdates' library sync does not record a type at all.
        ScrobblerService.MANGABAKA, ScrobblerService.MANGAUPDATES -> TrackerTitleKind.READ
    }
}
