package org.skepsun.kototoro.core.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity

/** A removal also protects devices that have yet to store the source work. */
@Entity(
    tableName = "tracking_site_unlinks",
    primaryKeys = ["service", "source", "url", "public_url"],
)
data class TrackingSiteUnlinkEntity(
    @ColumnInfo(name = "service") val service: Int,
    @ColumnInfo(name = "source") val source: String,
    @ColumnInfo(name = "url") val url: String,
    @ColumnInfo(name = "public_url") val publicUrl: String,
    @ColumnInfo(name = "removed_at") val removedAt: Long,
)
