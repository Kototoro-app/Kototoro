package org.skepsun.kototoro.core.library

import androidx.room.immediateTransaction
import androidx.room.useWriterConnection
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.db.entity.TrackingSiteItemEntity
import org.skepsun.kototoro.scrobbling.common.data.ScrobblingEntity
import org.skepsun.kototoro.tracking.domain.confirmManualTrackingLink

/** A read-only snapshot entry; only explicitly selected pairs are written to the local database. */
data class PersonalLibraryEntry(
    val item: TrackingSiteItemEntity,
    val accountRow: ScrobblingEntity,
    val kind: TrackerTitleKind,
)

data class PersonalFavouriteMatch(
    val candidate: FavouriteCandidate,
    val entry: PersonalLibraryEntry,
    val viaSiteLink: Boolean,
)

class FavouritePersonalLibrary(private val db: MangaDatabase) {
    suspend fun preview(
        service: Int,
        works: List<CatalogueFavourite>,
        entries: List<PersonalLibraryEntry>,
        titleKey: (String) -> String,
    ): List<PersonalFavouriteMatch> {
        val dao = db.getTrackingSiteDao()
        val accountRows = db.getScrobblingDao().findAllByScrobbler(service).filter { it.mangaId != 0L }
        val active = works.map { it.id }.distinct().chunked(400).flatMap {
            db.getFavouritesDao().findAllActiveByMangaIds(it)
        }.mapTo(hashSetOf()) { it.mangaId }
        val boundWorks = accountRows.mapTo(hashSetOf()) { it.mangaId }
        val candidates = works.distinctBy { it.id }.filter { it.id in active && it.id !in boundWorks }
        // The shared catalog cache keys targets by service + ID. Refuse an already-used ID,
        // including rows synced from Android that spell their media type differently.
        val targets = accountRows.mapTo(hashSetOf()) { it.targetId }
        val available = entries.filter {
            it.item.service == service && it.item.remoteId > 0 && it.item.title.isNotBlank() &&
                it.accountRow.scrobbler == service && it.accountRow.targetId == it.item.remoteId &&
                it.accountRow.targetId !in targets
        }
        val manuals = candidates.map { it.id }.chunked(400).flatMap { dao.findLinksByMangaIds(service, it) }
            .filter { it.isManual }.groupBy { it.mangaId }
        fun CatalogueFavourite.family() = if (kind == "VIDEO") TrackerTitleKind.WATCH else TrackerTitleKind.READ
        val byId = available.groupBy { it.item.remoteId }
        val forced = candidates.mapNotNull { work ->
            val id = manuals[work.id].orEmpty().map { it.remoteId }.distinct().singleOrNull() ?: return@mapNotNull null
            val item = byId[id].orEmpty().filter { it.kind == work.family() }.singleOrNull() ?: return@mapNotNull null
            work to item
        }
        val forcedClaims = forced.groupingBy { it.second }.eachCount()
        val titled = matchTrackerTitles(
            candidates.filter { it.id !in manuals }.map { LibraryMatchTitle(it, it.aliases + it.title, it.family()) },
            available.filter { it !in forcedClaims }.map { entry ->
                val item = entry.item
                LibraryMatchTitle(entry,
                    listOfNotNull(item.title, item.primaryTitle, item.secondaryTitle) + decodeTrackingStrings(item.altTitles), entry.kind)
            },
            titleKey,
        )
        return (forced.filter { forcedClaims[it.second] == 1 }.map { (work, entry) ->
            PersonalFavouriteMatch(FavouriteCandidate(work, entry.item), entry, true)
        } + titled.map { (work, entry) ->
            PersonalFavouriteMatch(FavouriteCandidate(work.key, entry.key.item), entry.key, false)
        }).sortedBy { it.candidate.work.title.lowercase() }
    }

    suspend fun apply(matches: List<PersonalFavouriteMatch>): Int = db.useWriterConnection { writer ->
        writer.immediateTransaction {
            val site = db.getTrackingSiteDao()
            val tracks = db.getScrobblingDao()
            val now = kotlin.time.Clock.System.now().toEpochMilliseconds()
            matches.count { match ->
                val (work, item) = match.candidate
                val row = match.entry.accountRow
                val stored = db.getMangaDao().find(work.id)?.manga ?: return@count false
                val links = site.findLinksByManga(item.service, work.id).filter { it.isManual }
                if (stored.source != work.source || stored.url != work.url ||
                    db.getFavouritesDao().countCategories(work.id) == 0 ||
                    (if (match.viaSiteLink) links.map { it.remoteId }.distinct() != listOf(item.remoteId) else links.isNotEmpty()) ||
                    tracks.findByLocalManga(item.service, work.id) != null ||
                    tracks.findAllByTargetId(item.service, item.remoteId).any { it.mangaId != 0L }
                ) return@count false
                val cached = site.findItem(item.service, item.remoteId)
                try {
                    requireTrackingCatalogIdentity(cached, item)
                } catch (_: IllegalArgumentException) {
                    return@count false
                }
                if (cached == null) site.upsertItem(item)
                site.confirmManualTrackingLink(item.service, item.remoteId, work.id, stored.source, now)
                tracks.upsert(row.copy(mangaId = work.id))
                true
            }
        }
    }
}
