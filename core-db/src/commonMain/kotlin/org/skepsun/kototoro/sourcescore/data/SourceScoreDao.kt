package org.skepsun.kototoro.sourcescore.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction

@Dao
interface SourceScoreDao {

    @Query("SELECT * FROM source_score")
    suspend fun findAll(): List<SourceScoreEntity>

    @Query("SELECT COUNT(*) FROM source_score")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(rows: List<SourceScoreEntity>)

    /** A snapshot is whole: sources it no longer lists go away with the old one. */
    @Transaction
    suspend fun replaceAll(rows: List<SourceScoreEntity>) {
        clear()
        insertAll(rows)
    }

    @Query("DELETE FROM source_score")
    suspend fun clear()
}
