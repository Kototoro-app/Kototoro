package org.skepsun.kototoro.backups.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.skepsun.kototoro.core.db.entity.MangaWithTags
import org.skepsun.kototoro.favourites.data.FavouriteEntity
import org.skepsun.kototoro.favourites.data.FavouriteContent

@Serializable
class FavouriteBackup(
    @SerialName("manga_id") val mangaId: Long,
    @SerialName("category_id") val categoryId: Long,
    @SerialName("sort_key") val sortKey: Int = 0,
    @SerialName("pinned") val isPinned: Boolean = false,
    @SerialName("created_at") val createdAt: Long,
    @SerialName("deleted_at") val deletedAt: Long = 0L,
    @SerialName("updated_at") val updatedAt: Long = 0L,
    @SerialName("manga") val manga: ContentBackup,
    /** The folder within the category (since database v92); older writers leave it out. */
    @SerialName("folder") val folder: String? = null,
) {
    // A favourite is owned by the manga itself.
    // Legacy backups may still carry separate work/entity sections; they are
    // translated into this shape on restore by [BackupRepository].

    constructor(entity: FavouriteContent) : this(
        mangaId = entity.manga.id,
        categoryId = entity.favourite.categoryId,
        sortKey = entity.favourite.sortKey,
        isPinned = entity.favourite.isPinned,
        createdAt = entity.favourite.createdAt,
        deletedAt = entity.favourite.deletedAt,
        updatedAt = entity.favourite.updatedAt,
        manga = ContentBackup(MangaWithTags(entity.manga, entity.tags)),
        folder = entity.favourite.folder,
    )

    fun toEntity() = FavouriteEntity(
        mangaId = mangaId,
        categoryId = categoryId,
        sortKey = sortKey,
        isPinned = isPinned,
        createdAt = createdAt,
        deletedAt = deletedAt,
        updatedAt = maxOf(updatedAt, createdAt),
        folder = folder?.takeIf { it.isNotBlank() },
    )
}
