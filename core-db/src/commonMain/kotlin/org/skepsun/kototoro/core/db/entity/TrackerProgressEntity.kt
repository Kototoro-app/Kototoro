package org.skepsun.kototoro.core.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey

/** Device-local progress provenance, deliberately outside reading history and its backup/sync payloads. */
@Entity(
    tableName = "tracker_progress",
    primaryKeys = ["manga_id", "scope"],
    foreignKeys = [ForeignKey(entity = MangaEntity::class, parentColumns = ["manga_id"], childColumns = ["manga_id"], onDelete = ForeignKey.CASCADE)],
)
data class TrackerProgressEntity(
    @ColumnInfo(name = "manga_id") val mangaId: Long,
    @ColumnInfo(name = "scope") val scope: String,
    @ColumnInfo(name = "imported_count") val importedCount: Int = 0,
    @ColumnInfo(name = "imported_chapter_id") val importedChapterId: Long? = null,
    @ColumnInfo(name = "list_entry_id") val listEntryId: Int? = null,
    @ColumnInfo(name = "agreed_count") val agreedCount: Int? = null,
)
