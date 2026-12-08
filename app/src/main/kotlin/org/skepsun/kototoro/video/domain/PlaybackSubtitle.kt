package org.skepsun.kototoro.video.domain

import android.net.Uri
import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.UUID

data class PlaybackSubtitle(
    val id: String,
    val uri: Uri?,
    val label: String,
    val languageTag: String?,
    val origin: SubtitleOrigin,
    val mimeType: String?,
    val headers: Map<String, String>,
) {
    companion object {
        fun external(
            url: String,
            label: String,
            languageTag: String? = null,
            origin: SubtitleOrigin,
            mimeType: String? = null,
            headers: Map<String, String> = emptyMap(),
        ): PlaybackSubtitle {
            require(origin != SubtitleOrigin.EMBEDDED) { "External subtitle cannot use EMBEDDED origin" }
            val normalizedUrl = url.trim()
            return PlaybackSubtitle(
                id = stablePlaybackSubtitleId(origin, normalizedUrl),
                uri = Uri.parse(normalizedUrl),
                label = label,
                languageTag = languageTag,
                origin = origin,
                mimeType = mimeType,
                headers = headers,
            )
        }
    }
}

enum class SubtitleOrigin {
    EMBEDDED,
    ANIYOMI_EXTERNAL,
    CLOUDSTREAM_EXTERNAL,
    LOCAL_FILE,
}

internal fun stablePlaybackSubtitleId(origin: SubtitleOrigin, identity: String): String {
    val value = "$origin\u0000$identity"
    return "subtitle:${UUID.nameUUIDFromBytes(value.toByteArray(StandardCharsets.UTF_8))}"
}

internal fun PlaybackSubtitle.dedupeKey(): String {
    val url = uri?.toString()?.trim()?.takeIf(String::isNotEmpty) ?: return "id:$id"
    val lang = languageTag?.trim()?.lowercase(Locale.ROOT).orEmpty()
    return "url:$url\u0000lang:$lang"
}

/**
 * Formats subtitle track labels for the picker. When distinct tracks share the same display
 * label (for example mirror URLs or multiple tracks labeled "English"), appends a distinguishing
 * hint (host, filename, or numeric suffix) so every option is identifiable.
 */
internal fun buildSubtitleDisplayNames(
    tracks: List<PlaybackSubtitle>,
    embeddedOriginLabel: String,
    externalOriginLabel: String,
): List<String> {
    val baseNames = tracks.map { track ->
        val origin = if (track.origin == SubtitleOrigin.EMBEDDED) embeddedOriginLabel else externalOriginLabel
        listOfNotNull(track.label.takeIf(String::isNotBlank), origin).joinToString(" · ")
    }
    val countsByBase = baseNames.groupingBy { it.lowercase(Locale.ROOT) }.eachCount()
    val withHints = tracks.mapIndexed { index, track ->
        val base = baseNames[index]
        if ((countsByBase[base.lowercase(Locale.ROOT)] ?: 0) <= 1) {
            base
        } else {
            val origin = if (track.origin == SubtitleOrigin.EMBEDDED) embeddedOriginLabel else externalOriginLabel
            val hint = subtitleDisambiguationHint(track, includeFile = false)
            listOfNotNull(track.label.takeIf(String::isNotBlank), hint, origin).joinToString(" · ")
        }
    }
    val countsByHint = withHints.groupingBy { it.lowercase(Locale.ROOT) }.eachCount()
    val withFileHints = tracks.mapIndexed { index, track ->
        val candidate = withHints[index]
        if ((countsByHint[candidate.lowercase(Locale.ROOT)] ?: 0) <= 1) {
            candidate
        } else {
            val origin = if (track.origin == SubtitleOrigin.EMBEDDED) embeddedOriginLabel else externalOriginLabel
            val hint = subtitleDisambiguationHint(track, includeFile = true)
            listOfNotNull(track.label.takeIf(String::isNotBlank), hint, origin).joinToString(" · ")
        }
    }
    val countsByFileHint = withFileHints.groupingBy { it.lowercase(Locale.ROOT) }.eachCount()
    val seen = HashMap<String, Int>()
    return withFileHints.map { candidate ->
        val key = candidate.lowercase(Locale.ROOT)
        if ((countsByFileHint[key] ?: 0) <= 1) {
            candidate
        } else {
            val ordinal = (seen[key] ?: 0) + 1
            seen[key] = ordinal
            "$candidate (#$ordinal)"
        }
    }
}

private fun subtitleDisambiguationHint(track: PlaybackSubtitle, includeFile: Boolean): String? {
    val rawUrl = track.uri?.toString()?.trim()?.takeIf(String::isNotEmpty) ?: return null
    val parsed = runCatching { URI(rawUrl) }.getOrNull()
    val host = parsed?.host?.takeIf(String::isNotBlank)
    if (!includeFile) return host
    val fileName = rawUrl.substringBefore('?').substringBefore('#').substringAfterLast('/').takeIf(String::isNotBlank)
    return listOfNotNull(host, fileName).joinToString("/").takeIf(String::isNotBlank)
}
