package org.skepsun.kototoro.core.db.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import org.skepsun.kototoro.core.db.entity.MangaEntity
import org.skepsun.kototoro.core.db.entity.TrackingSiteItemEntity
import org.skepsun.kototoro.core.db.entity.TrackingSiteLinkEntity
import org.skepsun.kototoro.core.db.entity.TrackingSiteUnlinkEntity

@Dao
abstract class TrackingSiteDao {

    @Query("UPDATE OR IGNORE tracking_site_links SET manga_id = :ownerId WHERE manga_id = :downloadId")
    abstract suspend fun moveDownloadLinks(downloadId: Long, ownerId: Long)

    @Query("SELECT * FROM tracking_site_items WHERE service = :service AND remote_id = :remoteId")
    abstract suspend fun findItem(service: Int, remoteId: Long): TrackingSiteItemEntity?

    @Query("SELECT * FROM tracking_site_items WHERE service = :service AND remote_id = :remoteId")
    abstract fun observeItem(service: Int, remoteId: Long): Flow<TrackingSiteItemEntity?>

    @Query("SELECT * FROM tracking_site_items WHERE service = :service ORDER BY updated_at DESC, remote_id DESC")
    abstract fun observeItems(service: Int): Flow<List<TrackingSiteItemEntity>>

    @Query("SELECT * FROM tracking_site_items WHERE service = :service ORDER BY updated_at DESC, remote_id DESC")
    abstract suspend fun findItems(service: Int): List<TrackingSiteItemEntity>

    @Query("SELECT * FROM tracking_site_items WHERE service = :service AND remote_id IN (:remoteIds)")
    protected abstract suspend fun findItemsByRemoteIdsImpl(
        service: Int,
        remoteIds: Collection<Long>,
    ): List<TrackingSiteItemEntity>

    suspend fun findItems(service: Int, remoteIds: Collection<Long>): List<TrackingSiteItemEntity> {
        return remoteIds.flatMapSqliteQueryChunks { chunk ->
            findItemsByRemoteIdsImpl(service, chunk)
        }
    }

    @Upsert
    abstract suspend fun upsertItem(entity: TrackingSiteItemEntity)

    @Upsert
    abstract suspend fun upsertItems(entities: List<TrackingSiteItemEntity>)

    @Query("DELETE FROM tracking_site_items WHERE service = :service")
    abstract suspend fun deleteItemsByService(service: Int)

    @Query("DELETE FROM tracking_site_items WHERE service = :service AND remote_id = :remoteId")
    abstract suspend fun deleteItem(service: Int, remoteId: Long)

    @Query("SELECT * FROM tracking_site_links WHERE service = :service AND remote_id = :remoteId LIMIT 1")
    abstract suspend fun findLink(service: Int, remoteId: Long): TrackingSiteLinkEntity?

    @Query("SELECT * FROM tracking_site_links WHERE service = :service AND manga_id = :mangaId")
    abstract suspend fun findLinksByManga(service: Int, mangaId: Long): List<TrackingSiteLinkEntity>

    @Query("SELECT * FROM tracking_site_links WHERE service = :service AND manga_id IN (:mangaIds)")
    abstract suspend fun findLinksByMangaIds(service: Int, mangaIds: List<Long>): List<TrackingSiteLinkEntity>

    @Query("SELECT * FROM tracking_site_links WHERE manga_id = :mangaId")
    abstract suspend fun findLinksByManga(mangaId: Long): List<TrackingSiteLinkEntity>

    @Query("SELECT * FROM tracking_site_links WHERE manga_id IN (:mangaIds)")
    abstract suspend fun findLinksByMangaIds(mangaIds: List<Long>): List<TrackingSiteLinkEntity>

    @Query(
        """
        SELECT EXISTS(SELECT 1 FROM tracking_site_links WHERE manga_id = :mangaId AND is_manual = 1)
        """,
    )
    abstract suspend fun hasManualTrackingLink(mangaId: Long): Boolean

    @Query("SELECT * FROM tracking_site_links WHERE is_manual = 1")
    abstract suspend fun findManualLinks(): List<TrackingSiteLinkEntity>

    @Query("SELECT * FROM tracking_site_unlinks")
    abstract suspend fun findUnlinks(): List<TrackingSiteUnlinkEntity>

    @Query("SELECT * FROM manga WHERE manga_id = :mangaId")
    protected abstract suspend fun findOwner(mangaId: Long): MangaEntity?

    suspend fun findUnlink(service: Int, mangaId: Long): TrackingSiteUnlinkEntity? =
        findOwner(mangaId)?.let { findUnlink(service, it.source, it.url, it.publicUrl) }

    @Query(
        "SELECT * FROM tracking_site_unlinks WHERE " + MATCHING_UNLINK +
            " ORDER BY removed_at DESC LIMIT 1",
    )
    abstract suspend fun findUnlink(service: Int, source: String, url: String, publicUrl: String): TrackingSiteUnlinkEntity?

    @Upsert
    abstract suspend fun upsertUnlink(entity: TrackingSiteUnlinkEntity)

    suspend fun deleteUnlink(service: Int, mangaId: Long) {
        findOwner(mangaId)?.let { deleteUnlink(service, it.source, it.url, it.publicUrl) }
    }

    @Query("DELETE FROM tracking_site_unlinks WHERE " + MATCHING_UNLINK)
    abstract suspend fun deleteUnlink(service: Int, source: String, url: String, publicUrl: String)

    @Transaction
    open suspend fun forgetBinding(service: Int, mangaId: Long, now: Long) {
        val owner = findOwner(mangaId) ?: return
        val links = findLinksByManga(service, mangaId)
        val latestLink = links.filter(TrackingSiteLinkEntity::isManual).maxOfOrNull(TrackingSiteLinkEntity::updatedAt)
        val lastRemoval = findUnlink(service, owner.source, owner.url, owner.publicUrl)?.removedAt
        val previousEdit = maxOf(latestLink ?: 0L, lastRemoval ?: 0L)
        val removedAt = maxOf(now, previousEdit.coerceAtMost(Long.MAX_VALUE - 2L) + 1L)
        if (owner.url.isNotBlank() || owner.publicUrl.isNotBlank()) {
            upsertUnlink(TrackingSiteUnlinkEntity(service, owner.source, owner.url, owner.publicUrl, removedAt))
        }
        deleteLinksByManga(service, mangaId)
    }

    @Query("SELECT * FROM tracking_site_links")
    abstract suspend fun findAllLinks(): List<TrackingSiteLinkEntity>

    @Query("SELECT * FROM tracking_site_links WHERE service = :service AND remote_id = :remoteId")
    abstract suspend fun findLinksByRemoteId(service: Int, remoteId: Long): List<TrackingSiteLinkEntity>

    @Query("SELECT * FROM tracking_site_links WHERE service = :service AND remote_id = :remoteId")
    abstract fun observeLinks(service: Int, remoteId: Long): Flow<List<TrackingSiteLinkEntity>>

    @Query("SELECT * FROM tracking_site_links WHERE manga_id = :mangaId")
    abstract fun observeLinksByManga(mangaId: Long): Flow<List<TrackingSiteLinkEntity>>

    @Query("SELECT * FROM tracking_site_links WHERE manga_id IN (:mangaIds)")
    abstract fun observeLinksByMangaIds(mangaIds: List<Long>): Flow<List<TrackingSiteLinkEntity>>

    @Upsert
    abstract suspend fun upsertLink(entity: TrackingSiteLinkEntity)

    @Upsert
    abstract suspend fun upsertLinks(entities: List<TrackingSiteLinkEntity>)

    @Query("DELETE FROM tracking_site_links WHERE service = :service AND remote_id = :remoteId AND manga_id = :mangaId")
    abstract suspend fun deleteLink(service: Int, remoteId: Long, mangaId: Long)

    @Query("DELETE FROM tracking_site_links WHERE service = :service AND manga_id = :mangaId")
    abstract suspend fun deleteLinksByManga(service: Int, mangaId: Long)

    @Query("DELETE FROM tracking_site_links")
    abstract suspend fun deleteAllLinks()

    @Query("DELETE FROM tracking_site_links WHERE service = :service AND manga_id IN (:mangaIds)")
    abstract suspend fun deleteLinksByMangaIds(service: Int, mangaIds: List<Long>)

    @Query("DELETE FROM tracking_site_links WHERE service = :service")
    abstract suspend fun deleteLinksByService(service: Int)

    suspend fun findLinksByEntity(service: Int, entityId: Long): List<TrackingSiteLinkEntity> =
        findLinksByManga(service, entityId)

    suspend fun findLinksByEntityIds(service: Int, entityIds: List<Long>): List<TrackingSiteLinkEntity> =
        findLinksByMangaIds(service, entityIds)

    suspend fun findLinksByEntity(entityId: Long): List<TrackingSiteLinkEntity> =
        findLinksByManga(entityId)

    suspend fun findLinksByEntityIds(entityIds: List<Long>): List<TrackingSiteLinkEntity> =
        findLinksByMangaIds(entityIds)

    fun observeLinksByEntity(entityId: Long): Flow<List<TrackingSiteLinkEntity>> =
        observeLinksByManga(entityId)

    fun observeLinksByEntityIds(entityIds: List<Long>): Flow<List<TrackingSiteLinkEntity>> =
        observeLinksByMangaIds(entityIds)

    suspend fun deleteLinksByEntity(service: Int, entityId: Long) =
        deleteLinksByManga(service, entityId)

    suspend fun deleteLinksByEntityIds(service: Int, entityIds: List<Long>) =
        deleteLinksByMangaIds(service, entityIds)
}

private const val MATCHING_UNLINK = "service = :service AND source = :source AND " +
    "((:url != '' AND :url IN (url, public_url)) OR (:publicUrl != '' AND :publicUrl IN (url, public_url)))"
