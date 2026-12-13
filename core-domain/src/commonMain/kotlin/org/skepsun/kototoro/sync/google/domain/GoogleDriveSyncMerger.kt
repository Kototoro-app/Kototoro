package org.skepsun.kototoro.sync.google.domain

import org.skepsun.kototoro.core.model.ContentIdentityKeys
import org.skepsun.kototoro.sync.google.data.model.GoogleDriveSyncSnapshot
import org.skepsun.kototoro.sync.google.data.model.SyncConfig
import org.skepsun.kototoro.sync.google.data.model.SyncExtensionPackage
import org.skepsun.kototoro.sync.google.data.model.SyncExtensionRepo
import org.skepsun.kototoro.sync.google.data.model.SyncJsonSource
import org.skepsun.kototoro.sync.google.data.model.SyncSourceState
import org.skepsun.kototoro.sync.google.data.model.SyncFeedState
import org.skepsun.kototoro.tracker.domain.decodeUpdateChapters
import org.skepsun.kototoro.tracker.domain.encodeUpdateChapters
import org.skepsun.kototoro.tracker.domain.mergeUpdateChapters
import org.skepsun.kototoro.sync.google.data.model.SyncTrackLog
import org.skepsun.kototoro.sync.google.data.model.SyncTrack
import org.skepsun.kototoro.sync.google.data.model.SyncStats
import org.skepsun.kototoro.sync.google.data.model.SyncFavourite
import org.skepsun.kototoro.history.domain.HistorySyncReconciler
import org.skepsun.kototoro.sync.google.data.model.SyncHistory
import org.skepsun.kototoro.sync.google.data.model.SyncTrackingBinding
import org.skepsun.kototoro.tracker.data.isNewerThan

object GoogleDriveSyncMerger {

    fun buildUploadSnapshot(
        applied: GoogleDriveSyncSnapshot,
        merged: GoogleDriveSyncSnapshot,
    ): GoogleDriveSyncSnapshot = compactSnapshot(applied.normalizeToContentV3(), merged.extensions, merged.trackingBindings)

    fun combine(snapshots: List<GoogleDriveSyncSnapshot>): GoogleDriveSyncSnapshot? = when {
        snapshots.isEmpty() -> null
        snapshots.size == 1 -> compactSnapshot(snapshots.single().normalizeToContentV3())
        else -> snapshots.map { it.normalizeToContentV3() }.reduce(::mergeSnapshots)
    }

    fun mergeSnapshots(
        local: GoogleDriveSyncSnapshot,
        remote: GoogleDriveSyncSnapshot?,
    ): GoogleDriveSyncSnapshot {
        if (remote == null) {
            return compactSnapshot(local.normalizeToContentV3())
        }
        val normLocal = local.normalizeToContentV3()
        val normRemote = remote.normalizeToContentV3()
        val config = mergeConfig(normLocal.config, normRemote.config)
        return compactSnapshot(
            GoogleDriveSyncSnapshot(
                schemaVersion = GoogleDriveSyncSnapshot.SCHEMA_VERSION,
                namespace = GoogleDriveSyncSnapshot.NAMESPACE_CONTENT_V3,
                semanticSchemaVersion = GoogleDriveSyncSnapshot.SEMANTIC_SCHEMA_VERSION,
                deviceId = normLocal.deviceId,
                syncedAt = maxOf(normLocal.syncedAt, normRemote.syncedAt),
                content = normLocal.content + normRemote.content,
                categories = normLocal.categories + normRemote.categories,
                history = normLocal.history + normRemote.history,
                favourites = normLocal.favourites + normRemote.favourites,
                stats = normLocal.stats + normRemote.stats,
                feed = SyncFeedState(
                    tracks = normLocal.feed.tracks + normRemote.feed.tracks,
                    logs = normLocal.feed.logs + normRemote.feed.logs,
                ),
                trackingBindings = normLocal.trackingBindings + normRemote.trackingBindings,
                config = config,
                repositories = normLocal.repositories + normRemote.repositories,
                sourceStates = normLocal.sourceStates + normRemote.sourceStates,
                jsonSources = normLocal.jsonSources + normRemote.jsonSources,
                extensions = normLocal.extensions + normRemote.extensions,
            ),
        )
    }

    private fun mergeConfig(local: SyncConfig?, remote: SyncConfig?): SyncConfig? = when {
        local == null -> remote
        remote == null -> local
        remote.revision > local.revision -> remote
        else -> local
    }

    private fun compactSnapshot(
        snapshot: GoogleDriveSyncSnapshot,
        retainedExtensions: List<SyncExtensionPackage> = emptyList(),
        retainedBindings: List<SyncTrackingBinding> = emptyList(),
    ): GoogleDriveSyncSnapshot {
        val norm = snapshot.normalizeToContentV3()
        // 1. Content: rows sharing a content identity (same source + url/publicUrl) are one
        // manga, even when older snapshots carry them under different ids. Keep the lowest id
        // and re-point every piece of state at it, so the LWW passes below see one owner.
        val survivorIdById = HashMap<Long, Long>()
        val compactContent = norm.content
            .groupBy { ContentIdentityKeys.contentCompactKey(it.source, it.id, it.url, it.publicUrl) }
            .values
            .map { items ->
                val survivor = items.minBy { it.id }
                items.forEach { survivorIdById[it.id] = survivor.id }
                survivor
            }
            .distinctBy { it.id }
            .sortedBy { it.id }
        fun Long.toSurvivorId(): Long = survivorIdById[this] ?: this

        // 2. Categories: deduplicate by id, LWW
        val compactCategories = norm.categories
            .groupBy { it.id }
            .values
            .map { items ->
                items.maxWithOrNull(compareBy({ it.deletedAt }, { it.createdAt })) ?: items.first()
            }
            .sortedBy { it.id }

        // 3. History: deduplicate by mangaId, LWW
        val compactHistory = norm.history
            .map { it.withMangaId(it.mangaId.toSurvivorId()) }
            .groupBy { it.mangaId }
            .values
            .map { items ->
                items.maxWith(HistorySyncReconciler.chronology)
            }
            .sortedByDescending { it.updatedAt }

        // 4. Favourites: deduplicate by (mangaId, categoryId), LWW
        val compactFavourites = norm.favourites
            .map { it.withMangaId(it.mangaId.toSurvivorId()) }
            .groupBy { it.mangaId to it.categoryId }
            .values
            .map { items ->
                items.maxWithOrNull(compareBy({ it.updatedAt }, { it.deletedAt })) ?: items.first()
            }
            .sortedByDescending { it.updatedAt }

        // 5. Stats: deduplicate by (mangaId, startedAt). A session is checkpointed while it runs, so the copy
        // that ended later is the more complete one; a copy without a session never removes one.
        val compactStats = norm.stats
            .map { it.withMangaId(it.mangaId.toSurvivorId()) }
            .groupBy { it.mangaId to it.startedAt }
            .values
            .map { copies ->
                val first = copies.first()
                if (copies.size == 1) first else SyncStats(
                    mangaId = first.mangaId,
                    startedAt = first.startedAt,
                    duration = copies.maxOf { it.duration },
                    pages = copies.maxOf { it.pages },
                    session = copies.mapNotNull { it.session }.maxByOrNull { it.endAt },
                )
            }
            .sortedBy { it.startedAt }

        // 6. Tracks: merge tracks by mangaId
        val compactTracks = norm.feed.tracks
            .map { it.withMangaId(it.mangaId.toSurvivorId()) }
            .groupBy { it.mangaId }
            .values
            .map { items ->
                items.reduce { acc, track ->
                    if (track.toEntity().isNewerThan(acc.toEntity())) track else acc
                }
            }

        // 7. Track logs: deduplicate by (mangaId, chapters, createdAt)
        val compactLogs = norm.feed.logs
            .map { it.withMangaId(it.mangaId.toSurvivorId()) }
            .groupBy { Triple(it.mangaId, it.chapters, it.createdAt) }
            .values
            .map { copies ->
                val first = copies.first()
                SyncTrackLog(mangaId = first.mangaId, chapters = first.chapters, createdAt = first.createdAt,
                    isUnread = copies.all { it.isUnread },
                    chapterMetadata = if (copies.all { it.chapterMetadata.isBlank() }) "" else
                        encodeUpdateChapters(mergeUpdateChapters(copies.map { decodeUpdateChapters(it.chapterMetadata) })))
            }
            .sortedByDescending { it.createdAt }

        // 8. Extension repos, source states, json sources, extension packages
        val compactRepos = norm.repositories
            .groupBy { it.type to it.baseUrl }
            .values
            .map(::mergeExtensionRepos)

        val compactSources = norm.sourceStates
            .groupBy { it.source }
            .values
            .map(::mergeSourceStates)

        val compactJsonSources = norm.jsonSources
            .groupBy { it.id.ifBlank { it.name } }
            .values
            .map(::mergeJsonSources)

        // Missing local files may mean an incomplete restore, not an explicit uninstall.
        val compactPackages = (norm.extensions + retainedExtensions)
            .groupBy { it.packageId }
            .values
            .map(::mergeExtensionPackages)

        return GoogleDriveSyncSnapshot(
            schemaVersion = GoogleDriveSyncSnapshot.SCHEMA_VERSION,
            namespace = GoogleDriveSyncSnapshot.NAMESPACE_CONTENT_V3,
            semanticSchemaVersion = GoogleDriveSyncSnapshot.SEMANTIC_SCHEMA_VERSION,
            deviceId = norm.deviceId,
            syncedAt = norm.syncedAt,
            content = compactContent,
            categories = compactCategories,
            history = compactHistory,
            favourites = compactFavourites,
            stats = compactStats,
            feed = SyncFeedState(
                tracks = compactTracks,
                logs = compactLogs,
            ),
            trackingBindings = compactTrackingBindings(norm.trackingBindings + retainedBindings),
            config = norm.config,
            repositories = compactRepos,
            sourceStates = compactSources,
            jsonSources = compactJsonSources,
            extensions = compactPackages,
        )
    }

    /** For a tied edit, an explicit removal wins; differing ids are never conflated across source identities. */
    fun compactTrackingBindings(bindings: List<SyncTrackingBinding>): List<SyncTrackingBinding> =
        bindings.asSequence()
            .filter { it.service > 0 && it.updatedAt in 1 until Long.MAX_VALUE }
            .filter { it.owner.source.isNotBlank() && (it.owner.url.isNotBlank() || it.owner.publicUrl.isNotBlank()) }
            .filter { it.remoteId == null || it.remoteId > 0 }
            .groupBy(SyncTrackingBinding::identity)
            .map { (_, entries) ->
                val newest = entries.maxWith(compareBy<SyncTrackingBinding>({ it.updatedAt }, { it.remoteId == null },
                    { it.remoteId }, { it.item?.updatedAt }, { it.useMetadata }))
                // A cache-cleared device still holds the association; keep metadata supplied by the matching target.
                val metadata = if (newest.remoteId == null) null else entries.asSequence()
                    .filter { it.remoteId == newest.remoteId }
                    .mapNotNull(SyncTrackingBinding::item)
                    .maxByOrNull { it.updatedAt }
                newest.copy(item = metadata)
            }
            .sortedWith(compareBy({ it.identity.first }, { it.service }))

    private fun SyncHistory.withMangaId(id: Long) = if (id == mangaId) this else SyncHistory(
        mangaId = id,
        createdAt = createdAt,
        updatedAt = updatedAt,
        chapterId = chapterId,
        page = page,
        scroll = scroll,
        percent = percent,
        chaptersCount = chaptersCount,
        parentChapterId = parentChapterId,
        deletedAt = deletedAt,
        furthestChapterId = furthestChapterId,
    )

    private fun SyncFavourite.withMangaId(id: Long) = if (id == mangaId) this else SyncFavourite(
        mangaId = id,
        categoryId = categoryId,
        sortKey = sortKey,
        isPinned = isPinned,
        createdAt = createdAt,
        updatedAt = updatedAt,
        deletedAt = deletedAt,
    )

    private fun SyncStats.withMangaId(id: Long) = if (id == mangaId) this else SyncStats(
        mangaId = id,
        startedAt = startedAt,
        duration = duration,
        pages = pages,
        session = session,
    )

    private fun SyncTrack.withMangaId(id: Long) = if (id == mangaId) this else SyncTrack(
        mangaId = id,
        lastChapterId = lastChapterId,
        newChapters = newChapters,
        lastCheckTime = lastCheckTime,
        lastChapterDate = lastChapterDate,
        lastResult = lastResult,
        lastError = lastError,
    )

    private fun SyncTrackLog.withMangaId(id: Long) = if (id == mangaId) this else SyncTrackLog(
        mangaId = id,
        chapters = chapters,
        createdAt = createdAt,
        isUnread = isUnread,
        chapterMetadata = chapterMetadata,
    )

    private fun mergeExtensionRepos(items: List<SyncExtensionRepo>): SyncExtensionRepo {
        if (items.size == 1) return items.single()
        return items.maxByOrNull { it.updatedAt } ?: items.first()
    }

    private fun mergeSourceStates(items: List<SyncSourceState>): SyncSourceState {
        if (items.size == 1) return items.single()
        // The state (enabled/pinned/sort) of the most recently modified record wins; usage time is not a
        // modification time. Equal or missing modification times fall back to usedAt, then to the later record.
        val latest = items.reduce { acc, item ->
            when {
                item.modifiedAt != acc.modifiedAt -> if (item.modifiedAt > acc.modifiedAt) item else acc
                item.usedAt >= acc.usedAt -> item
                else -> acc
            }
        }
        return SyncSourceState(
            source = latest.source,
            isEnabled = latest.isEnabled,
            isPinned = latest.isPinned,
            sortKey = latest.sortKey,
            usedAt = items.maxOf { it.usedAt },
            modifiedAt = latest.modifiedAt,
        )
    }

    private fun mergeJsonSources(items: List<SyncJsonSource>): SyncJsonSource {
        if (items.size == 1) return items.single()
        return items.maxByOrNull { it.lastUsedAt } ?: items.first()
    }

    private fun mergeExtensionPackages(items: List<SyncExtensionPackage>): SyncExtensionPackage {
        if (items.size == 1) return items.single()
        // A removal wins over every copy installed no later than it, including copies other devices
        // restored from an older snapshot; only a reinstall after the removal brings the package back.
        val tombstone = items.filter { it.isDeleted }.maxByOrNull { it.deletedAt }
        val live = items.filterNot { it.isDeleted }
            .filter { tombstone == null || it.installedAt > tombstone.deletedAt }
        if (live.isEmpty()) return checkNotNull(tombstone)
        val newestVersion = live.maxOf { it.versionCode ?: 0L }
        val newest = live.filter { (it.versionCode ?: 0L) == newestVersion }
        return newest.firstOrNull { it.isPayloadIncluded && !it.payloadBase64.isNullOrBlank() } ?: newest.first()
    }
}
