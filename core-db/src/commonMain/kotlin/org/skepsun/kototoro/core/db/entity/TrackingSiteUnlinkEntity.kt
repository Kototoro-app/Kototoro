package org.skepsun.kototoro.core.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index

/** Explicit local removes must survive old snapshots that still carry the association. */
@Entity(
    tableName = "tracking_site_unlinks",
    primaryKeys = ["service", "manga_id"],
    foreignKeys = [ForeignKey(
        entity = MangaEntity::class,
        parentColumns = ["manga_id"],
        childColumns = ["manga_id"],
        onDelete = ForeignKey.CASCADE,
    )],
    indices = [Index(value = ["manga_id"])],
)
data class TrackingSiteUnlinkEntity(
    @ColumnInfo(name = "service") val service: Int,
    @ColumnInfo(name = "manga_id") val mangaId: Long,
    @ColumnInfo(name = "removed_at") val removedAt: Long,
)
