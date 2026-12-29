package org.skepsun.kototoro.sourcescore.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction

@Dao
interface SourceProbeDao {

    @Query("SELECT * FROM source_probe WHERE day >= :fromDay ORDER BY day, source, medium, op")
    suspend fun findSince(fromDay: Long): List<SourceProbeEntity>

    @Query("SELECT * FROM source_probe WHERE day = :day AND source = :source AND medium = :medium AND op = :op")
    suspend fun find(day: Long, source: String, medium: String, op: String): SourceProbeEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(row: SourceProbeEntity)

    /** Adds the counts of [rows] to their day buckets; all of them or, on failure, none. */
    @Transaction
    suspend fun accumulate(rows: List<SourceProbeEntity>) {
        for (row in rows) {
            val stored = find(row.day, row.source, row.medium, row.op)
            upsert(if (stored == null) row else stored + row)
        }
    }

    @Query("DELETE FROM source_probe WHERE day < :day")
    suspend fun deleteBefore(day: Long)

    @Query("DELETE FROM source_probe")
    suspend fun clear()
}
