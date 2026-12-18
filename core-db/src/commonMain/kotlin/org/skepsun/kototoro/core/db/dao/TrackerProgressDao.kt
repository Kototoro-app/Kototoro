package org.skepsun.kototoro.core.db.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import org.skepsun.kototoro.core.db.entity.TrackerProgressEntity

@Dao
interface TrackerProgressDao {
    @Query("SELECT * FROM tracker_progress WHERE manga_id = :mangaId AND scope = :scope")
    suspend fun find(mangaId: Long, scope: String): TrackerProgressEntity?

    @Upsert
    suspend fun upsert(row: TrackerProgressEntity)
}
