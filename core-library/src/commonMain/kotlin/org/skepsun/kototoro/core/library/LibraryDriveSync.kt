package org.skepsun.kototoro.core.library

import androidx.room.immediateTransaction
import androidx.room.useWriterConnection
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.db.entity.MangaEntity
import org.skepsun.kototoro.core.db.entity.MangaSourceEntity
import org.skepsun.kototoro.parsers.network.CloudFlareProtection
import org.skepsun.kototoro.sync.google.data.applySyncStats
import org.skepsun.kototoro.sync.google.data.dumpSyncStats
import org.skepsun.kototoro.sync.google.data.model.*
import org.skepsun.kototoro.sync.google.domain.GoogleDriveSyncMerger
import org.skepsun.kototoro.sync.google.domain.SyncContentStore
import org.skepsun.kototoro.sync.google.domain.importSyncContent
import org.skepsun.kototoro.tracker.data.mergeRestoredTrack
import org.skepsun.kototoro.tracker.data.mergeRestoredTrackLog
import org.skepsun.kototoro.tracker.data.normalizeRestoredTrackFeedState

/**
 * Applies Android's library protocol atomically. Platform-specific sections remain in the upload unchanged.
 * With [sourceEdits] the host's `sources` table (switches, pins, order) syncs too, newest edit winning as on
 * Android; without it source states pass through untouched.
 */
class LibraryDriveSync(private val database: MangaDatabase, private val sourceEdits: SourceStateEdits? = null) {
    suspend fun merge(remote: GoogleDriveSyncSnapshot?, deviceId: String, now: Long): GoogleDriveSyncSnapshot {
        val applied = mutableListOf<Pair<MangaSourceEntity, Long>>()
        val upload = database.useWriterConnection { connection -> connection.immediateTransaction {
            applied.clear()
            val snapshot = remote?.normalizeToContentV3()
            if (snapshot != null) apply(snapshot)
            database.normalizeRestoredTrackFeedState()
            if (snapshot != null && sourceEdits != null) applySourceStates(snapshot.sourceStates, sourceEdits, applied)
            val history = database.getHistoryDao().findAllEntriesIncludingDeleted()
            val favourites = database.getFavouritesDao().findAllEntriesIncludingDeleted()
            val stats = database.dumpSyncStats()
            val tracks = database.getTracksDao().dump()
            val logs = database.getTrackLogsDao().dump()
            val ids = (history.map { it.mangaId } + favourites.map { it.mangaId } + stats.map { it.mangaId } +
                tracks.map { it.mangaId } + logs.map { it.mangaId }).toSet()
            GoogleDriveSyncSnapshot(
                schemaVersion = snapshot?.schemaVersion ?: GoogleDriveSyncSnapshot.SCHEMA_VERSION,
                deviceId = deviceId,
                syncedAt = now,
                content = ids.chunked(500).flatMap { database.getMangaDao().findEntitiesByIds(it) }.map(::SyncContent),
                categories = database.getFavouriteCategoriesDao().dump().map(::SyncFavouriteCategory),
                history = history.map(::SyncHistory),
                favourites = favourites.map(::SyncFavourite),
                stats = stats,
                feed = SyncFeedState(tracks.map(::SyncTrack), logs.map(::SyncTrackLog)),
                trackingBindings = GoogleDriveSyncMerger
                    .compactTrackingBindings(database.dumpDriveTrackingBindings() + snapshot?.trackingBindings.orEmpty()),
                config = snapshot?.config,
                repositories = snapshot?.repositories.orEmpty(),
                sourceStates = if (sourceEdits == null) snapshot?.sourceStates.orEmpty() else {
                    val sources = database.getSourcesDao().findAll()
                    // Applied states carry the remote edit time; it is recorded only after the commit.
                    val modified = sourceEdits.modifiedAt(sources) + applied.associate { it.first.source to it.second }
                    sources.map { SyncSourceState(it, modified[it.source] ?: 0L) }
                },
                jsonSources = snapshot?.jsonSources.orEmpty(),
                extensions = snapshot?.extensions.orEmpty(),
            )
        } }
        sourceEdits?.record(applied)
        return upload
    }

    /** Android's `restoreSourceStates`: a local state edited after the remote one keeps its switches and order. */
    private suspend fun applySourceStates(
        states: List<SyncSourceState>,
        edits: SourceStateEdits,
        applied: MutableList<Pair<MangaSourceEntity, Long>>,
    ) {
        val dao = database.getSourcesDao()
        for (state in states) {
            val existing = dao.find(state.source)
            if (existing != null && edits.modifiedAt(listOf(existing)).getValue(existing.source) > state.modifiedAt) {
                if (state.usedAt > existing.lastUsedAt) dao.setLastUsed(state.source, state.usedAt)
                continue
            }
            val entity = existing?.copy(
                isEnabled = state.isEnabled,
                isPinned = state.isPinned,
                sortKey = state.sortKey,
                lastUsedAt = maxOf(existing.lastUsedAt, state.usedAt),
            ) ?: MangaSourceEntity(state.source, state.isEnabled, state.sortKey, 0, state.usedAt, state.isPinned,
                CloudFlareProtection.NOT_DETECTED)
            dao.upsert(entity)
            applied += entity to state.modifiedAt
        }
    }

    private suspend fun apply(snapshot: GoogleDriveSyncSnapshot) {
        require(snapshot.categories.all { it.id in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong() }) {
            "云端分类编号超出支持范围，已停止同步"
        }
        // Import before merging state: the same numeric id can identify different works on two devices.
        val store = contentStore()
        val imported = importSyncContent(snapshot.content, store)
        database.applyDriveTrackingBindings(snapshot.trackingBindings, store)
        val categories = database.getFavouriteCategoriesDao()
        for (remote in snapshot.categories) {
            val local = categories.findIncludingDeleted(remote.id)
            if (local == null || remote.deletedAt > local.deletedAt ||
                (remote.deletedAt == local.deletedAt && remote.createdAt > local.createdAt)) {
                categories.upsert(remote.toEntity())
            }
        }
        for (remote in snapshot.history) {
            val id = imported.localIdOf(remote.mangaId) ?: continue
            if (!database.getMangaDao().contains(id)) continue
            val local = database.getHistoryDao().findIncludingDeleted(id)
            if (local == null || remote.updatedAt > local.updatedAt ||
                (remote.updatedAt == local.updatedAt && remote.deletedAt > local.deletedAt)) {
                database.getHistoryDao().upsertSync(remote.toEntity(id))
            }
        }
        for (remote in snapshot.favourites) {
            val id = imported.localIdOf(remote.mangaId) ?: continue
            if (!database.getMangaDao().contains(id)) continue
            require(categories.findIncludingDeleted(remote.categoryId) != null) { "云端收藏缺少对应分类，已停止同步" }
            val local = database.getFavouritesDao().find(id, remote.categoryId)
            if (local == null || remote.updatedAt > local.updatedAt ||
                (remote.updatedAt == local.updatedAt && remote.deletedAt > local.deletedAt)) {
                database.getFavouritesDao().upsert(remote.toEntity(id))
            }
        }
        for (remote in snapshot.stats) {
            val id = imported.localIdOf(remote.mangaId) ?: continue
            if (database.getMangaDao().contains(id)) database.applySyncStats(remote, id)
        }
        for (remote in snapshot.feed.tracks) {
            val id = imported.localIdOf(remote.mangaId) ?: continue
            if (database.getMangaDao().contains(id)) database.mergeRestoredTrack(remote.toEntity(id))
        }
        for (remote in snapshot.feed.logs) {
            val id = imported.localIdOf(remote.mangaId) ?: continue
            if (database.getMangaDao().contains(id)) database.mergeRestoredTrackLog(remote.toEntity(id))
        }
    }

    private fun contentStore() = object : SyncContentStore {
        private val dao = database.getMangaDao()
        override suspend fun findByIdentity(content: SyncContent): MangaEntity? {
            for (url in listOf(content.url, content.publicUrl).filter { it.isNotBlank() }.distinct()) {
                dao.findBySourceAndUrl(content.source, url)?.manga?.let { return it }
                dao.findBySourceAndPublicUrl(content.source, url)?.manga?.let { return it }
            }
            return null
        }
        override suspend fun findById(id: Long) = dao.find(id)?.manga
        override suspend fun contains(id: Long) = dao.contains(id)
        override suspend fun findMinId() = dao.findMinId()
        override suspend fun upsert(entity: MangaEntity) = dao.upsert(entity)
    }
}
