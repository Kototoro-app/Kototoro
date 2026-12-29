package org.skepsun.kototoro.sourcescore.domain

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.skepsun.kototoro.community.domain.CommunityMedium

/** `GET /v1/sources/scores`. Unknown fields are ignored; optional ones the service omits are null. */
@Serializable
data class SourceScoreSnapshot(
    @SerialName("schema") val schema: Int,
    @SerialName("algo") val algo: Int,
    @SerialName("region") val region: String,
    /** Unix seconds. */
    @SerialName("generated_at") val generatedAt: Long,
    @SerialName("window_days") val windowDays: Int,
    /** By medium: what a source nobody measured is assumed to be. */
    @SerialName("priors") val priors: Map<String, SourceScorePrior>,
    @SerialName("sources") val sources: List<SourceScoreEntry>,
) {

    companion object {
        /** The newest response shape this client reads. */
        const val SCHEMA = 1

        private val json = Json { ignoreUnknownKeys = true }

        /** Null for anything but a complete snapshot of a supported schema. */
        fun parse(text: String): SourceScoreSnapshot? = try {
            json.decodeFromString(serializer(), text).takeIf { it.schema == SCHEMA && it.generatedAt > 0 }
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}

@Serializable
data class SourceScorePrior(
    @SerialName("st") val stability: Double,
    @SerialName("p50") val p50Millis: Long? = null,
)

@Serializable
data class SourceScoreEntry(
    @SerialName("id") val id: String,
    /** [SourceMedium.wire]. */
    @SerialName("m") val medium: String,
    @SerialName("st") val stability: Double,
    @SerialName("pop") val popularity: Double,
    /** Effective samples worldwide, and in the snapshot's region. */
    @SerialName("n") val samples: Double,
    @SerialName("nr") val regionSamples: Double,
    @SerialName("p50") val p50Millis: Long? = null,
    @SerialName("ch") val challengeRate: Double,
    /** Scores of [SourceOp] in declaration order; null where nobody measured one. */
    @SerialName("ops") val ops: List<Double?>,
    /** 1 for a source reported as adult. Informative only: this device decides for itself what is adult. */
    @SerialName("a") val adult: Int? = null,
)

/** Null for [CommunityMedium.OTHER], which is not scored. */
fun CommunityMedium.toSourceMedium(): SourceMedium? = when (this) {
    CommunityMedium.COMIC -> SourceMedium.MANGA
    CommunityMedium.NOVEL -> SourceMedium.NOVEL
    CommunityMedium.VIDEO -> SourceMedium.VIDEO
    CommunityMedium.OTHER -> null
}

fun SourceMedium.toCommunityMedium(): CommunityMedium = when (this) {
    SourceMedium.MANGA -> CommunityMedium.COMIC
    SourceMedium.NOVEL -> CommunityMedium.NOVEL
    SourceMedium.VIDEO -> CommunityMedium.VIDEO
}

/** From a content type name such as `HENTAI_MANGA`; null for types that are not scored. */
fun sourceMediumOf(contentType: String?): SourceMedium? = CommunityMedium.of(contentType).toSourceMedium()

/** Response times as counts per bucket, so percentiles survive without keeping any single time. */
data class LatencyHistogram(val counts: List<Int> = List(UPPER_BOUNDS.size) { 0 }) {

    init {
        require(counts.size == UPPER_BOUNDS.size && counts.all { it >= 0 })
    }

    val total: Long get() = counts.sumOf { it.toLong() }
    val p50: Long? get() = quantile(0.50)
    val p90: Long? get() = quantile(0.90)

    fun plus(latencyMillis: Long): LatencyHistogram {
        val bucket = UPPER_BOUNDS.indexOfFirst { latencyMillis <= it }.let { if (it < 0) UPPER_BOUNDS.lastIndex else it }
        return LatencyHistogram(counts.mapIndexed { index, count -> if (index == bucket) count + 1 else count })
    }

    /** Milliseconds, assuming times spread evenly inside a bucket; null without any. */
    private fun quantile(fraction: Double): Long? {
        val rank = total * fraction
        if (rank <= 0.0) return null
        var before = 0L
        for ((index, count) in counts.withIndex()) {
            if (count > 0 && before + count >= rank) {
                val lower = if (index == 0) 0L else UPPER_BOUNDS[index - 1]
                return lower + ((UPPER_BOUNDS[index] - lower) * (rank - before) / count).toLong()
            }
            before += count
        }
        return UPPER_BOUNDS.last()
    }

    fun encode(): String = counts.joinToString(",")

    companion object {
        /** Inclusive bucket limits in milliseconds; anything slower lands in the last bucket. */
        val UPPER_BOUNDS = listOf<Long>(100, 200, 400, 800, 1200, 2000, 3000, 5000, 8000, 15_000, 30_000, 120_000)

        /** An unreadable value is an empty histogram: losing times is better than losing the row's counts. */
        fun decode(text: String): LatencyHistogram {
            val counts = text.split(',').map { it.toIntOrNull() ?: -1 }
            return if (counts.size == UPPER_BOUNDS.size && counts.all { it >= 0 }) LatencyHistogram(counts) else LatencyHistogram()
        }
    }
}
