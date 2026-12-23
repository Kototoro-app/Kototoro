package org.skepsun.kototoro.video.ui

import org.skepsun.kototoro.core.net.subtitle.SubtitleAsset
import org.skepsun.kototoro.core.net.subtitle.shiftSubtitleAsset

/** One immutable normalized baseline for the selected local track in the current stream. */
internal data class LocalSubtitleTiming(
    val original: SubtitleAsset,
    val offsetMillis: Long = 0,
) {
    fun at(offset: Long): LocalSubtitleTiming = copy(offsetMillis = offset.coerceIn(-MAX_OFFSET_MS, MAX_OFFSET_MS))

    fun playbackAsset(): SubtitleAsset =
        if (offsetMillis == 0L) original else shiftSubtitleAsset(original, offsetMillis)

    fun exportAsset(adjusted: Boolean): SubtitleAsset {
        if (!adjusted) return original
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
