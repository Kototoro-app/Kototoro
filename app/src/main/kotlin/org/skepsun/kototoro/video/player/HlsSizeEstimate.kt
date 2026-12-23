package org.skepsun.kototoro.video.player

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal data class HlsSegmentInfo(
    val url: String,
    val durationSec: Double,
    /** Declared by `EXT-X-BYTERANGE`; `null` when the segment is a standalone file. */
    val byteLength: Long?,
)

internal data class HlsMediaPlaylist(
    val segments: List<HlsSegmentInfo>,
    /** `false` for live/event playlists that have no `EXT-X-ENDLIST`, whose final size is unknown. */
    val isComplete: Boolean,
    /** Encrypted segments or an init section: the saved bytes differ slightly from the segment lengths. */
    val hasOverhead: Boolean = false,
)

internal data class HlsVariant(
    val url: String,
    /** Declared `AVERAGE-BANDWIDTH` in bits per second; the mandatory `BANDWIDTH` is a peak and overshoots. */
    val averageBandwidth: Long?,
)

private val BANDWIDTH_REGEX = Regex("""[:,]\s*BANDWIDTH=(\d+)""")
private val AVERAGE_BANDWIDTH_REGEX = Regex("""[:,]\s*AVERAGE-BANDWIDTH=(\d+)""")

/** A playlist up to this many segments is measured whole; a longer one is sampled this many times. */
private const val MAX_SAMPLED_SEGMENTS = 8

private const val SAMPLE_CONCURRENCY = 4

/** Picks the variant the downloader would pick: the one with the highest declared `BANDWIDTH`. */
internal fun selectHighestBandwidthVariant(baseUrl: String, master: String): HlsVariant? {
    val lines = master.lineSequence().map { it.trim() }.toList()
    var best: HlsVariant? = null
    var bestBandwidth = -1L
    for (i in lines.indices) {
        if (!lines[i].startsWith("#EXT-X-STREAM-INF")) continue
        val bandwidth = BANDWIDTH_REGEX.find(lines[i])?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        val next = lines.getOrNull(i + 1).orEmpty()
        if (next.isNotEmpty() && !next.startsWith("#") && bandwidth >= bestBandwidth) {
            bestBandwidth = bandwidth
            best = HlsVariant(
                url = resolveHlsUrl(baseUrl, next),
                averageBandwidth = AVERAGE_BANDWIDTH_REGEX.find(lines[i])?.groupValues?.get(1)?.toLongOrNull(),
            )
        }
    }
    return best
}

internal fun parseHlsMediaPlaylist(baseUrl: String, text: String): HlsMediaPlaylist {
    val segments = ArrayList<HlsSegmentInfo>()
    var duration: Double? = null
    var byteLength: Long? = null
    var complete = false
    var overhead = false
    for (raw in text.lineSequence()) {
        val line = raw.trim()
        when {
            line.startsWith("#EXTINF:") ->
                duration = line.removePrefix("#EXTINF:").substringBefore(',').trim().toDoubleOrNull()
            line.startsWith("#EXT-X-BYTERANGE:") ->
                byteLength = line.removePrefix("#EXT-X-BYTERANGE:").substringBefore('@').trim().toLongOrNull()
            line == "#EXT-X-ENDLIST" -> complete = true
            line.startsWith("#EXT-X-MAP") -> overhead = true
            line.startsWith("#EXT-X-KEY") && !line.contains("METHOD=NONE") -> overhead = true
            line.isNotEmpty() && !line.startsWith("#") -> {
                duration?.takeIf { it > 0 }?.let { segments += HlsSegmentInfo(resolveHlsUrl(baseUrl, line), it, byteLength) }
                duration = null
                byteLength = null
            }
        }
    }
    return HlsMediaPlaylist(segments, complete, overhead)
}

/**
 * Sizes a finished playlist.
 *
 * The result is exact when every segment's length is known, either declared by byte ranges or measured
 * through [sampleLength] because the playlist is short. Otherwise segments spread over the playlist are
 * measured and their average bitrate is extrapolated over the whole duration. When no segment can be
 * measured, [averageBandwidth] (bits per second, declared by the master playlist) is used instead.
 */
internal suspend fun estimateHlsBytes(
    playlist: HlsMediaPlaylist,
    averageBandwidth: Long? = null,
    sampleLength: suspend (HlsSegmentInfo) -> Long?,
): MeasuredVideoSize? {
    val segments = playlist.segments
    if (!playlist.isComplete || segments.isEmpty()) return null
    val totalSeconds = segments.sumOf { it.durationSec }
    val ranged = segments.count { it.byteLength != null }
    if (ranged == segments.size) {
        return measuredSize(segments.sumOf { it.byteLength ?: 0L }, isEstimated = playlist.hasOverhead)
    }
    // A ranged segment reports its whole container file when measured, which would wildly overshoot.
    val samples = if (ranged > 0) emptyList() else measureSamples(segments, sampleLength)
    if (samples.size == segments.size) {
        return measuredSize(samples.sumOf { it.second }, isEstimated = playlist.hasOverhead)
    }
    val sampledSeconds = samples.sumOf { it.first.durationSec }
    if (sampledSeconds > 0.0) {
        val bytesPerSecond = samples.sumOf { it.second } / sampledSeconds
        return measuredSize((bytesPerSecond * totalSeconds).toLong(), isEstimated = true)
    }
    return averageBandwidth?.let { measuredSize((it / 8.0 * totalSeconds).toLong(), isEstimated = true) }
}

/** Measures evenly spaced segments, or all of a short playlist; segments of unknown length are left out. */
private suspend fun measureSamples(
    segments: List<HlsSegmentInfo>,
    sampleLength: suspend (HlsSegmentInfo) -> Long?,
): List<Pair<HlsSegmentInfo, Long>> = coroutineScope {
    val picked = if (segments.size <= MAX_SAMPLED_SEGMENTS) {
        segments
    } else {
        // The middle of each equal part, so the short last segment and the intro do not dominate.
        List(MAX_SAMPLED_SEGMENTS) { segments[((it + 0.5) * segments.size / MAX_SAMPLED_SEGMENTS).toInt()] }
    }
    val limit = Semaphore(SAMPLE_CONCURRENCY)
    picked.map { segment ->
        async { limit.withPermit { sampleLength(segment) }?.takeIf { it > 0 }?.let { segment to it } }
    }.awaitAll().filterNotNull()
}

private fun measuredSize(bytes: Long, isEstimated: Boolean): MeasuredVideoSize? {
    return bytes.takeIf { it > 0 }?.let { MeasuredVideoSize(it, isEstimated) }
}

private fun resolveHlsUrl(baseUrl: String, reference: String): String {
    return baseUrl.toHttpUrlOrNull()?.resolve(reference)?.toString() ?: reference
}
