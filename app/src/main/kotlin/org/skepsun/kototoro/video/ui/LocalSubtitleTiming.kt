package org.skepsun.kototoro.video.ui

import org.skepsun.kototoro.core.net.subtitle.SubtitleAsset
import org.skepsun.kototoro.core.net.subtitle.shiftSubtitleAsset
import java.security.MessageDigest

/** One immutable normalized baseline for the selected local track in the current stream. */
internal data class LocalSubtitleTiming(
    val original: SubtitleAsset,
    val offsetMillis: Long = 0,
    val originalExport: SubtitleAsset = original,
    val persistenceKey: String? = null,
) {
    fun at(offset: Long): LocalSubtitleTiming = copy(offsetMillis = offset.coerceIn(-MAX_OFFSET_MS, MAX_OFFSET_MS))

    fun playbackAsset(): SubtitleAsset =
        if (offsetMillis == 0L) original else shiftSubtitleAsset(original, offsetMillis)

    fun exportAsset(adjusted: Boolean): SubtitleAsset {
        if (!adjusted) return originalExport
        val shifted = playbackAsset()
        val suffix = if (offsetMillis >= 0L) "+$offsetMillis" else offsetMillis.toString()
        return shifted.copy(
            fileName = shifted.fileName.substringBeforeLast('.') + "-offset-" + suffix + "ms." + shifted.fileName.substringAfterLast('.'),
        )
    }

    companion object {
        const val MAX_OFFSET_MS = 600_000L
        fun target(current: Long, pending: Long?, delta: Long?): Long =
            if (delta == null) 0 else ((pending ?: current) + delta).coerceIn(-MAX_OFFSET_MS, MAX_OFFSET_MS)
    }
}

/** Exact-match hashed identity only. A missing work/episode/stream is deliberately session-only. */
internal fun localSubtitleTimingKey(
    sourceName: String?,
    contentId: Long?,
    chapterId: Long?,
    streamUrl: String?,
    asset: SubtitleAsset,
): String? {
    if (sourceName.isNullOrBlank() || contentId == null || chapterId == null || streamUrl.isNullOrBlank()) return null
    val identity = sourceName + "\u0000" + contentId.toString() + "\u0000" + chapterId + "\u0000" + streamUrl + "\u0000" +
        asset.fileName.substringAfterLast('.') + "\u0000" + timingSha256(asset.bytes)
    return timingSha256(identity.encodeToByteArray())
}

private fun timingSha256(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }
