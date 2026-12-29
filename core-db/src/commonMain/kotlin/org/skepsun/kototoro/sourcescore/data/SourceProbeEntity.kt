package org.skepsun.kototoro.sourcescore.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index

/**
 * How one source's operation went on one UTC day, on this device. Counts only: no work, address, query or time of a
 * single request. Device-local; it belongs in no backup and no sync.
 */
@Entity(
    tableName = "source_probe",
    primaryKeys = ["day", "source", "medium", "op"],
    indices = [Index(value = ["source"])],
)
data class SourceProbeEntity(
    /** Days since the Unix epoch, UTC. */
    @ColumnInfo(name = "day") val day: Long,
    @ColumnInfo(name = "source") val source: String,
    /** `manga`, `novel` or `video`. */
    @ColumnInfo(name = "medium") val medium: String,
    /** `search`, `details`, `chapters` or `content`. */
    @ColumnInfo(name = "op") val op: String,
    @ColumnInfo(name = "adult") val isAdult: Boolean,
    /** Usable answers, [empty] ones included. */
    @ColumnInfo(name = "ok") val ok: Int,
    /** The source's own failures, [challenge] excluded. */
    @ColumnInfo(name = "fail") val fail: Int,
    @ColumnInfo(name = "empty") val empty: Int,
    @ColumnInfo(name = "challenge") val challenge: Int,
    /** Answers per latency bucket, comma-separated (core-domain `LatencyHistogram`). */
    @ColumnInfo(name = "latency_hist") val latencyHistogram: String,
) {

    operator fun plus(other: SourceProbeEntity): SourceProbeEntity = copy(
        isAdult = isAdult || other.isAdult,
        ok = ok + other.ok,
        fail = fail + other.fail,
        empty = empty + other.empty,
        challenge = challenge + other.challenge,
        latencyHistogram = addCounts(latencyHistogram, other.latencyHistogram),
    )

    private companion object {
        fun addCounts(first: String, second: String): String {
            val a = first.split(',').map { it.toIntOrNull() ?: 0 }
            val b = second.split(',').map { it.toIntOrNull() ?: 0 }
            return List(maxOf(a.size, b.size)) { (a.getOrNull(it) ?: 0) + (b.getOrNull(it) ?: 0) }.joinToString(",")
        }
    }
}
