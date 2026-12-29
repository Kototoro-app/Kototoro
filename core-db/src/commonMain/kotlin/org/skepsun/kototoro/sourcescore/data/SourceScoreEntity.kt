package org.skepsun.kototoro.sourcescore.data

import androidx.room.ColumnInfo
import androidx.room.Entity

/** One source of the last downloaded score snapshot. A cache: it belongs in no backup and no sync. */
@Entity(tableName = "source_score", primaryKeys = ["source", "medium"])
data class SourceScoreEntity(
    @ColumnInfo(name = "source") val source: String,
    @ColumnInfo(name = "medium") val medium: String,
    @ColumnInfo(name = "region") val region: String,
    @ColumnInfo(name = "stability") val stability: Double,
    @ColumnInfo(name = "popularity") val popularity: Double,
    @ColumnInfo(name = "samples") val samples: Double,
    @ColumnInfo(name = "p50_ms") val p50Millis: Long?,
    @ColumnInfo(name = "challenge_rate") val challengeRate: Double,
    /** Unix seconds, when the service computed the snapshot. */
    @ColumnInfo(name = "generated_at") val generatedAt: Long,
)
