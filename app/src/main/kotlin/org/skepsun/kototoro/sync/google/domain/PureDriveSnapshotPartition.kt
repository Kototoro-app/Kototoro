package org.skepsun.kototoro.sync.google.domain

import org.skepsun.kototoro.core.edition.PureContentPolicy
import org.skepsun.kototoro.core.edition.PureWorkClassifier
import org.skepsun.kototoro.sync.google.data.model.GoogleDriveSyncSnapshot
import org.skepsun.kototoro.sync.google.data.model.SyncContent
import org.skepsun.kototoro.sync.google.data.model.SyncExtensionPackage
import org.skepsun.kototoro.sync.google.data.model.SyncExtensionRepo
import org.skepsun.kototoro.sync.google.data.model.SyncFavourite
import org.skepsun.kototoro.sync.google.data.model.SyncFavouriteCategory
import org.skepsun.kototoro.sync.google.data.model.SyncFeedState
import org.skepsun.kototoro.sync.google.data.model.SyncHistory
import org.skepsun.kototoro.sync.google.data.model.SyncJsonSource
import org.skepsun.kototoro.sync.google.data.model.SyncSourceState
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
    /** Categories that are not deleted on Drive, which [supported] and the upload may already show as deleted. */
    private val liveRemoteCategories: Map<Long, SyncFavouriteCategory>,
) {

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
                        repositories = upload.repositories + retained.repositories,
                        sourceStates = upload.sourceStates + retained.sourceStates,
                        jsonSources = upload.jsonSources + retained.jsonSources,
                        extensions = upload.extensions + retained.extensions,
                    ),
                ),
            ),
        )
        return combined.withCategories(keepUsedCategories(combined))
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
            if (category.deletedAt != 0L && category.id in used) liveRemoteCategories[category.id] ?: category else category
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
            val (repositories, otherRepositories) = norm.repositories.partition {
                it.type in PureContentPolicy.EXTENSION_TYPES
            }
            val (sourceStates, otherSourceStates) = norm.sourceStates.partition { classifier.isSupported(it.source) }
            val (extensions, otherExtensions) = norm.extensions.partition {
                it.kind.lowercase() in PureContentPolicy.EXTENSION_PACKAGE_KINDS
            }
            return PureDriveSnapshotPartition(
                supported = norm.with(
                    content, history, favourites, stats, SyncFeedState(tracks = tracks, logs = logs),
                    bindings, repositories, sourceStates, emptyList(), extensions,
                ),
                retained = norm.with(
                    otherContent, otherHistory, otherFavourites, otherStats,
                    SyncFeedState(tracks = otherTracks, logs = otherLogs),
                    otherBindings, otherRepositories, otherSourceStates, norm.jsonSources, otherExtensions,
                ),
                liveRemoteCategories = remote?.categories.orEmpty().filter { it.deletedAt == 0L }.associateBy { it.id },
            )
        }
    }
}

private fun GoogleDriveSyncSnapshot.withCategories(categories: List<SyncFavouriteCategory>) = with(
    content, history, favourites, stats, feed, trackingBindings, repositories, sourceStates, jsonSources, extensions,
    categories,
)

private fun SyncContent.withId(newId: Long) = if (newId == id) this else SyncContent(toEntity(newId))

private fun SyncTrackLog.withMangaId(id: Long) = if (id == mangaId) this else SyncTrackLog(
    mangaId = id,
    chapters = chapters,
    createdAt = createdAt,
    isUnread = isUnread,
    chapterMetadata = chapterMetadata,
)

private fun GoogleDriveSyncSnapshot.with(
    content: List<SyncContent>,
    history: List<SyncHistory>,
    favourites: List<SyncFavourite>,
    stats: List<SyncStats>,
    feed: SyncFeedState,
    trackingBindings: List<SyncTrackingBinding>,
    repositories: List<SyncExtensionRepo>,
    sourceStates: List<SyncSourceState>,
    jsonSources: List<SyncJsonSource>,
    extensions: List<SyncExtensionPackage>,
    categories: List<SyncFavouriteCategory> = this.categories,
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
    config = config,
    repositories = repositories,
    sourceStates = sourceStates,
    jsonSources = jsonSources,
    extensions = extensions,
)
