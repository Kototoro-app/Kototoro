package org.skepsun.kototoro.video.player

import eu.kanade.tachiyomi.animesource.model.Video

/** The stream (dub / server and quality) a viewer picked by hand for a title, kept to reselect it on the next episode. */
data class RememberedVideoStream(
    val title: String,
    val resolution: Int,
) {
    fun encode(): String = "$resolution\n$title"

    companion object {
        fun of(video: Video): RememberedVideoStream =
            RememberedVideoStream(video.videoTitle.trim(), video.resolution?.takeIf { it > 0 } ?: 0)

        fun decode(raw: String?): RememberedVideoStream? {
            if (raw.isNullOrEmpty()) return null
            val resolution = raw.substringBefore('\n').toIntOrNull() ?: return null
            return RememberedVideoStream(raw.substringAfter('\n', ""), resolution)
        }
    }
}

private val RESOLUTION_TOKEN = Regex("""\b\d{3,4}p\b""", RegexOption.IGNORE_CASE)
private val NON_WORD = Regex("""[^\p{L}\p{N}]+""")

/** A stream title without its resolution token or punctuation, so "OnWave (1080p)" and "onwave - 720p" compare equal. */
internal fun streamKey(title: String): String =
    title.replace(RESOLUTION_TOKEN, " ").replace(NON_WORD, " ").trim().lowercase()

/**
 * Finds the entry of [videos] that best matches [remembered], or null when nothing does (the caller then keeps its
 * own default). A dub / server name match wins; among those the same resolution is preferred. Without a name match
 * (the source renamed its streams) the same resolution alone is used, but only if it is unambiguous.
 */
fun List<Video>.indexOfRemembered(remembered: RememberedVideoStream?): Int? {
    if (remembered == null || isEmpty()) return null
    val key = streamKey(remembered.title)
    fun resolutionOf(video: Video) = video.resolution?.takeIf { it > 0 } ?: 0
    if (key.isNotEmpty()) {
        val named = indices.filter { streamKey(this[it].videoTitle) == key }
        if (named.isNotEmpty()) {
            return named.firstOrNull { resolutionOf(this[it]) == remembered.resolution } ?: named.first()
        }
    }
    if (remembered.resolution > 0) {
        val sameQuality = indices.filter { resolutionOf(this[it]) == remembered.resolution }
        if (sameQuality.size == 1) return sameQuality.first()
    }
    return null
}
