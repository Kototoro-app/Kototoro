package org.skepsun.kototoro.video.player

import eu.kanade.tachiyomi.animesource.model.Video

/** Choices for the app-wide streaming quality; 0 keeps the source's own default. */
internal val STREAMING_QUALITY_CHOICES = listOf(0, 1080, 720, 480, 360)

private val QUALITY_LABEL = Regex("""(?<!\d)(\d{3,4})[pP](?![\p{L}\d])""")

private fun Video.height(): Int? =
    resolution?.takeIf { it > 0 } ?: QUALITY_LABEL.find(videoTitle)?.groupValues?.get(1)?.toIntOrNull()

/**
 * The stream to start with for a [preferred] height: the best one not above it, or the smallest above it when all are
 * larger. The default stream's dub / server is kept when it has a quality within the limit. Null when there is no
 * preference or no stream states its quality, so the caller keeps its own default.
 */
internal fun List<Video>.indexOfPreferredQuality(preferred: Int): Int? {
    if (preferred <= 0) return null
    val heights = map { it.height() }
    val known = indices.filter { heights[it] != null }
    if (known.isEmpty()) return null
    val default = indexOfFirst { it.preferred }.coerceAtLeast(0)
    val line = streamKey(this[default].videoTitle)
    val sameLine = known.filter { streamKey(this[it].videoTitle) == line && heights[it]!! <= preferred }
    val pool = sameLine.ifEmpty { known }
    val target = pool.map { heights[it]!! }.let { found ->
        found.filter { it <= preferred }.maxOrNull() ?: found.min()
    }
    val matches = pool.filter { heights[it] == target }
    return matches.firstOrNull { it == default } ?: matches.first()
}

/** Whether starting with this stream respects [preferred]; an unlabelled adaptive stream is limited by the player. */
internal fun Video.fitsStreamingQuality(preferred: Int, adaptive: Boolean): Boolean =
    height()?.let { it <= preferred } ?: adaptive

/**
 * The height adaptive streams are limited to, or 0 for no limit. A stream picked by hand above the preference for this
 * title lifts the limit, so that pick is not scaled back down.
 */
internal fun streamingHeightLimit(preferred: Int, remembered: RememberedVideoStream?): Int =
    if (preferred <= 0 || (remembered != null && remembered.resolution > preferred)) 0 else preferred
