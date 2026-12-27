package org.skepsun.kototoro.sync.google.domain

import org.skepsun.kototoro.core.edition.PureWorkClassifier
import org.skepsun.kototoro.sync.google.data.model.GoogleDriveSyncSnapshot
import org.skepsun.kototoro.sync.google.data.model.SyncContent
import org.skepsun.kototoro.sync.google.data.model.SyncFavourite
import org.skepsun.kototoro.sync.google.data.model.SyncFavouriteCategory
import org.skepsun.kototoro.sync.google.data.model.SyncFeedState
import org.skepsun.kototoro.sync.google.data.model.SyncHistory
import org.skepsun.kototoro.sync.google.data.model.SyncStats
import org.skepsun.kototoro.sync.google.data.model.SyncTrack
import org.skepsun.kototoro.sync.google.data.model.SyncTrackLog
import org.skepsun.kototoro.sync.google.data.model.SyncTrackingBinding

/**
 * Splits a merged Drive snapshot for Kototoro Pure, which may share its Drive file with the full app.
 *
 * [supported] is what Pure writes into its own library. [retained] is everything Pure cannot open: it never reaches
 * Pure's database, and because the uploaded snapshot is built from that database it has to be put back by
 * [restoreInto], or Pure's upload would silently drop the full app's novels and videos from Drive.
 */
internal class PureDriveSnapshotPartition private constructor(
    val supported: GoogleDriveSyncSnapshot,
    val retained: GoogleDriveSyncSnapshot,
    /** Drive before this sync, null when it holds no library yet. */
    private val remote: GoogleDriveSyncSnapshot?,
) {

    /**
     * Source switches, repositories, JSON sources, extensions and the settings map belong to the full app. They are
     * returned exactly as Drive had them ([PureSourceImport] only reads them); without a file there, the full app adds its own when it first syncs.
     */
    fun restoreInto(upload: GoogleDriveSyncSnapshot): GoogleDriveSyncSnapshot {
        // Pure may have given one of these ids to a work of its own; the retained work moves to a free one.
        val usedIds = upload.content.mapTo(HashSet()) { it.id }
        val retainedIds = retained.content.mapTo(HashSet()) { it.id }
        var nextId = minOf(usedIds.minOrNull() ?: 0L, retainedIds.minOrNull() ?: 0L, 0L)
        val moved = retainedIds.filter { it in usedIds }.associateWith { --nextId }
        fun Long.free() = moved[this] ?: this
        val combined = checkNotNull(
            GoogleDriveSyncMerger.combine(
                listOf(
                    upload.with(
                        content = upload.content + retained.content.map { it.withId(it.id.free()) },
                        history = upload.history + retained.history.map { SyncHistory(it.toEntity(it.mangaId.free())) },
                        favourites = upload.favourites +
                            retained.favourites.map { SyncFavourite(it.toEntity(it.mangaId.free())) },
                        stats = upload.stats + retained.stats.map {
                            SyncStats(it.mangaId.free(), it.startedAt, it.duration, it.pages, it.session)
                        },
                        feed = SyncFeedState(
                            tracks = upload.feed.tracks +
                                retained.feed.tracks.map { SyncTrack(it.toEntity(it.mangaId.free())) },
                            logs = upload.feed.logs +
                                retained.feed.logs.map { it.withMangaId(it.mangaId.free()) },
                        ),
                        trackingBindings = upload.trackingBindings + retained.trackingBindings,
                    ),
                ),
            ),
        )
        val categories = keepUsedCategories(combined).filterNot(::isUnknownDeletion)
        val known = categories.mapTo(HashSet()) { it.id }
        val dropped = combined.categories.mapNotNullTo(HashSet()) { it.id.takeIf { id -> id !in known } }
        return combined.with(
            categories = categories,
            favourites = combined.favourites.filterNot { it.categoryId in dropped },
            source = remote,
        )
    }

    /** A category Drive never held needs no deletion there; under a number the full app picks later it would do harm. */
    private fun isUnknownDeletion(category: SyncFavouriteCategory): Boolean =
        category.deletedAt != 0L && remote?.categories.orEmpty().none {
            it.id == category.id && it.createdAt == category.createdAt
        }

    /**
     * A category Pure deleted may still hold novels or videos Pure never showed, or a manga the full app added after
     * the deletion. Its deletion then stays in Pure: Drive keeps the category as it was. Pure's own tombstone wins
     * again on every later sync, so the category does not come back there, and once nothing is left in it the deletion
     * reaches Drive.
     */
    private fun keepUsedCategories(upload: GoogleDriveSyncSnapshot): List<SyncFavouriteCategory> {
        val used = upload.favourites.mapNotNullTo(HashSet()) { it.categoryId.takeIf { _ -> it.deletedAt == 0L } }
        return upload.categories.map { category ->
            if (category.deletedAt == 0L || category.id !in used) return@map category
            remote?.categories.orEmpty().find { it.id == category.id && it.deletedAt == 0L } ?: category
        }
    }

    companion object {

        /** Splits [snapshot], the merged state; [remote] is what Drive held before the merge. */
        fun of(
            snapshot: GoogleDriveSyncSnapshot,
            classifier: PureWorkClassifier,
            remote: GoogleDriveSyncSnapshot?,
        ): PureDriveSnapshotPartition {
            val norm = snapshot.normalizeToContentV3()
            val (content, otherContent) = norm.content.partition { classifier.isSupported(it.source, it.contentType) }
            val otherIds = otherContent.mapTo(HashSet()) { it.id }
            val (history, otherHistory) = norm.history.partition { it.mangaId !in otherIds }
            val (favourites, otherFavourites) = norm.favourites.partition { it.mangaId !in otherIds }
            val (stats, otherStats) = norm.stats.partition { it.mangaId !in otherIds }
            val (tracks, otherTracks) = norm.feed.tracks.partition { it.mangaId !in otherIds }
            val (logs, otherLogs) = norm.feed.logs.partition { it.mangaId !in otherIds }
            val (bindings, otherBindings) = norm.trackingBindings.partition {
                classifier.isSupported(it.owner.source, it.owner.contentType)
            }
            return PureDriveSnapshotPartition(
                supported = norm.with(
                    content, history, favourites, stats, SyncFeedState(tracks = tracks, logs = logs), bindings,
                    source = null,
                ),
                retained = norm.with(
                    otherContent, otherHistory, otherFavourites, otherStats,
                    SyncFeedState(tracks = otherTracks, logs = otherLogs), otherBindings,
                    source = null,
                ),
                remote = remote?.normalizeToContentV3(),
            )
        }
    }
}

private fun SyncContent.withId(newId: Long) = if (newId == id) this else SyncContent(toEntity(newId))

private fun SyncTrackLog.withMangaId(id: Long) = if (id == mangaId) this else SyncTrackLog(
    mangaId = id,
    chapters = chapters,
    createdAt = createdAt,
    isUnread = isUnread,
    chapterMetadata = chapterMetadata,
)

/** This library with the full app's own parts taken from [source] unchanged. */
internal fun GoogleDriveSyncSnapshot.withSourcePartsOf(source: GoogleDriveSyncSnapshot) = with(source = source)

/** Library parts as given or as they are; the full app's own parts only from [source]. */
private fun GoogleDriveSyncSnapshot.with(
    content: List<SyncContent> = this.content,
    history: List<SyncHistory> = this.history,
    favourites: List<SyncFavourite> = this.favourites,
    stats: List<SyncStats> = this.stats,
    feed: SyncFeedState = this.feed,
    trackingBindings: List<SyncTrackingBinding> = this.trackingBindings,
    categories: List<SyncFavouriteCategory> = this.categories,
    source: GoogleDriveSyncSnapshot? = null,
) = GoogleDriveSyncSnapshot(
    schemaVersion = schemaVersion,
    namespace = namespace,
    semanticSchemaVersion = semanticSchemaVersion,
    deviceId = deviceId,
    syncedAt = syncedAt,
    content = content,
    categories = categories,
    history = history,
    favourites = favourites,
    stats = stats,
    feed = feed,
    trackingBindings = trackingBindings,
    config = source?.config,
    repositories = source?.repositories.orEmpty(),
    sourceStates = source?.sourceStates.orEmpty(),
    jsonSources = source?.jsonSources.orEmpty(),
    extensions = source?.extensions.orEmpty(),
)
