package org.skepsun.kototoro.video.domain

import java.net.URI
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
import org.skepsun.kototoro.video.player.PlaybackMediaKind

internal enum class BatchVideoQuality(val token: String, val maxHeight: Int? = null) {
    DEFAULT("kototoro:batch:default"),
    BEST("kototoro:batch:best"),
    UP_TO_1080("kototoro:batch:1080", 1080),
    UP_TO_720("kototoro:batch:720", 720),
    UP_TO_480("kototoro:batch:480", 480),
    UP_TO_360("kototoro:batch:360", 360);

    companion object {
        fun fromToken(token: String?): BatchVideoQuality? = token?.let { value -> entries.firstOrNull { it.token == value } }
    }
}

internal data class VideoDownloadVariant(val url: String, val height: Int?, val bandwidth: Long)
internal data class VideoDownloadManifest(val url: String, val text: String)

internal fun videoDownloadVariants(baseUrl: String, manifest: String): List<VideoDownloadVariant> =
    manifest.lineSequence().map(String::trim).toList().zipWithNext().mapNotNull { (line, next) ->
        if (!line.startsWith("#EXT-X-STREAM-INF:") || next.isEmpty() || next.startsWith('#')) return@mapNotNull null
        val url = runCatching { URI(baseUrl).resolve(next) }.getOrNull()
            ?.takeIf { it.scheme.equals("https", true) || it.scheme.equals("http", true) }
            ?: return@mapNotNull null
        VideoDownloadVariant(
            url.toString(),
            resolutionAttribute.find(line)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 },
            bandwidthAttribute.find(line)?.groupValues?.get(1)?.toLongOrNull() ?: 0,
        )
    }

private val resolutionAttribute = Regex("(?:[:,])\\s*RESOLUTION=[0-9]+x([0-9]+)", RegexOption.IGNORE_CASE)
private val bandwidthAttribute = Regex("(?:[:,])\\s*BANDWIDTH=([0-9]+)")

internal fun selectDownloadVariant(variants: List<VideoDownloadVariant>, maxHeight: Int?): VideoDownloadVariant? =
    variants.filter { maxHeight == null || (it.height != null && it.height <= maxHeight) }
        .maxWithOrNull(compareBy<VideoDownloadVariant> { it.height ?: -1 }.thenBy { it.bandwidth })

/** A cap must never select an unknown or above-cap stream, including a variant of an HLS master. */
internal suspend fun selectBatchDownloadCandidate(
    candidates: List<VideoCandidate>,
    policy: BatchVideoQuality,
    globalPreferences: String,
    readHls: suspend (VideoCandidate) -> VideoDownloadManifest?,
): VideoCandidate? {
    if (policy == BatchVideoQuality.DEFAULT) {
        return resolveDownloadVideoCandidate(candidates, null, globalPreferences)
    }
    val cap = policy.maxHeight
    val options = candidates.mapNotNull { candidate ->
        val url = candidate.url.substringBefore('?').substringBefore('#')
        val inspect = !candidate.isTorrent && (
            candidate.mediaKind == PlaybackMediaKind.HLS ||
                candidate.mediaKind == PlaybackMediaKind.AUTO || url.endsWith(".m3u8", ignoreCase = true)
            )
        val manifest = if (inspect) candidate.runCatchingCancellable { readHls(this) }.getOrNull() else null
        when {
            manifest != null && manifest.text.contains("#EXT-X-STREAM-INF:") -> {
                val variant = selectDownloadVariant(videoDownloadVariants(manifest.url, manifest.text), cap)
                    ?: return@mapNotNull if (cap == null) candidate else null
                candidate.copy(url = variant.url, resolution = variant.height, mediaKind = PlaybackMediaKind.HLS)
            }
            cap == null -> candidate
            (candidate.resolution ?: 0) !in 1..cap -> null
            candidate.isTorrent || candidate.mediaKind == PlaybackMediaKind.DASH -> null
            // An opaque AUTO link or a declared HLS stream could still be an uninspected master playlist.
            inspect && manifest == null -> null
            else -> candidate
        }
    }
    return options.maxByOrNull { it.resolution?.takeIf { height -> height > 0 } ?: -1 }
}
