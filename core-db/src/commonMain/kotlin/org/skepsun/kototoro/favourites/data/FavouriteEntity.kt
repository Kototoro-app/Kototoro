package org.skepsun.kototoro.favourites.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import org.skepsun.kototoro.core.db.TABLE_FAVOURITES
import org.skepsun.kototoro.core.db.entity.MangaEntity

@Entity(
    tableName = TABLE_FAVOURITES,
    primaryKeys = ["manga_id", "category_id"],
    foreignKeys = [
        ForeignKey(
            entity = MangaEntity::class,
            parentColumns = ["manga_id"],
            childColumns = ["manga_id"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = FavouriteCategoryEntity::class,
            parentColumns = ["category_id"],
            childColumns = ["category_id"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class FavouriteEntity(
    @ColumnInfo(name = "manga_id", index = true) val mangaId: Long,
    @ColumnInfo(name = "category_id", index = true) val categoryId: Long,
    @ColumnInfo(name = "sort_key") val sortKey: Int,
    @ColumnInfo(name = "pinned") val isPinned: Boolean,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "deleted_at") val deletedAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    /** The folder this work sits in within the category; null outside any folder. */
    @ColumnInfo(name = "folder", defaultValue = "NULL") val folder: String? = null,
)
