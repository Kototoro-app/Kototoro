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
    val sourceLineKey: String? = null,
    val sourceLineLabel: String? = null,
) {
    companion object {
        fun external(
            url: String,
            label: String,
            languageTag: String? = null,
            origin: SubtitleOrigin,
            mimeType: String? = null,
            headers: Map<String, String> = emptyMap(),
            sourceLineKey: String? = null,
            sourceLineLabel: String? = null,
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
                sourceLineKey = sourceLineKey,
                sourceLineLabel = sourceLineLabel,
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

internal fun mergeLocalSubtitleTracks(
    sourceTracks: List<PlaybackSubtitle>,
    localTracks: List<PlaybackSubtitle>,
): List<PlaybackSubtitle> {
    val locals = localTracks
        .filter { it.origin == SubtitleOrigin.LOCAL_FILE }
        .distinctBy { it.dedupeKey() }
    if (locals.isEmpty()) return sourceTracks
    val localIds = locals.mapTo(HashSet()) { it.id }
    val localKeys = locals.mapTo(HashSet()) { it.dedupeKey() }
    return sourceTracks.filterNot { it.id in localIds || it.dedupeKey() in localKeys } + locals
}

internal fun PlaybackSubtitle.dedupeKey(): String {
    val url = uri?.toString()?.trim()?.takeIf(String::isNotEmpty) ?: return "id:$id"
    val lang = languageTag?.trim()?.lowercase(Locale.ROOT).orEmpty()
    return "url:$url\u0000lang:$lang"
}

/**
 * Orders subtitles so embedded tracks stay first, followed by external subtitles belonging to
 * [activeLineKey], followed by external subtitles from other lines (preserving relative order).
 */
internal fun orderSubtitlesForActiveLine(
    tracks: List<PlaybackSubtitle>,
    activeLineKey: String?,
): List<PlaybackSubtitle> {
    val activeKey = activeLineKey?.trim()?.takeIf(String::isNotEmpty) ?: return tracks
    if (tracks.none { it.origin != SubtitleOrigin.EMBEDDED && it.sourceLineKey == activeKey }) {
        return tracks
    }
    return tracks.sortedBy { track ->
        when {
            track.origin == SubtitleOrigin.EMBEDDED -> 0
            track.sourceLineKey == activeKey -> 1
            else -> 2
        }
    }
}

/**
 * Associates external subtitles with a playback line ONLY when a subtitle's URL host uniquely
 * matches a single playback line's URL host. When the mapping cannot be determined reliably
 * (for example, subtitles served from separate CDN domains with no link identifier), leaves
 * [PlaybackSubtitle.sourceLineKey] and [PlaybackSubtitle.sourceLineLabel] untouched.
 */
internal fun resolveSubtitleLineByUniqueHost(
    tracks: List<PlaybackSubtitle>,
    lines: List<Pair<String, String>>,
): List<PlaybackSubtitle> {
    if (tracks.isEmpty() || lines.isEmpty()) return tracks
    val linesByHost = HashMap<String, MutableList<Pair<String, String>>>()
    lines.forEach { line ->
        val host = extractSubtitleHost(line.first)?.lowercase(Locale.ROOT) ?: return@forEach
        linesByHost.getOrPut(host) { mutableListOf() }.add(line)
    }
    if (linesByHost.isEmpty()) return tracks
    return tracks.map { track ->
        if (!track.sourceLineKey.isNullOrBlank() || !track.sourceLineLabel.isNullOrBlank()) {
            return@map track
        }
        val host = extractSubtitleHost(track.uri?.toString())?.lowercase(Locale.ROOT) ?: return@map track
        val uniqueLine = linesByHost[host]?.singleOrNull() ?: return@map track
        val lineLabel = uniqueLine.second.trim().takeIf(String::isNotEmpty) ?: return@map track
        track.copy(sourceLineKey = uniqueLine.first, sourceLineLabel = lineLabel)
    }
}

/**
 * Formats subtitle track labels for the picker. When distinct tracks share the same display
 * label, appends the playback line's name (trimming redundant common suffixes when helpful) if
 * known, otherwise falls back to the URL host, filename, or numeric suffix.
 */
internal fun buildSubtitleDisplayNames(
    tracks: List<PlaybackSubtitle>,
    embeddedOriginLabel: String,
    externalOriginLabel: String,
    localOriginLabel: String = externalOriginLabel,
): List<String> {
    fun originLabel(track: PlaybackSubtitle): String = when (track.origin) {
        SubtitleOrigin.EMBEDDED -> embeddedOriginLabel
        SubtitleOrigin.LOCAL_FILE -> localOriginLabel
        else -> externalOriginLabel
    }
    val baseNames = tracks.map { track ->
        val origin = originLabel(track)
        listOfNotNull(track.label.takeIf(String::isNotBlank), origin).joinToString(" · ")
    }
    val indicesByBase = LinkedHashMap<String, MutableList<Int>>()
    baseNames.forEachIndexed { index, base ->
        indicesByBase.getOrPut(base.lowercase(Locale.ROOT)) { mutableListOf() }.add(index)
    }
    val lineTagsByIndex = HashMap<Int, String>()
    indicesByBase.values.forEach { groupIndices ->
        if (groupIndices.size <= 1) return@forEach
        val rawLabels = groupIndices.map { idx -> tracks[idx].sourceLineLabel?.trim().orEmpty() }
        val nonBlank = rawLabels.filter(String::isNotEmpty)
        if (nonBlank.isEmpty()) return@forEach
        val simplified = simplifyLineLabels(nonBlank)
        var nonBlankCursor = 0
        groupIndices.forEachIndexed { pos, trackIndex ->
            if (rawLabels[pos].isNotEmpty()) {
                lineTagsByIndex[trackIndex] = simplified[nonBlankCursor++]
            }
        }
    }
    val withHints = tracks.mapIndexed { index, track ->
        val base = baseNames[index]
        if ((indicesByBase[base.lowercase(Locale.ROOT)]?.size ?: 0) <= 1) {
            base
        } else {
            val origin = originLabel(track)
            val hint = lineTagsByIndex[index] ?: subtitleDisambiguationHint(track, includeFile = false)
            listOfNotNull(track.label.takeIf(String::isNotBlank), hint, origin).joinToString(" · ")
        }
    }
    val countsByHint = withHints.groupingBy { it.lowercase(Locale.ROOT) }.eachCount()
    val withFileHints = tracks.mapIndexed { index, track ->
        val candidate = withHints[index]
        if ((countsByHint[candidate.lowercase(Locale.ROOT)] ?: 0) <= 1) {
            candidate
        } else {
            val origin = originLabel(track)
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

private fun simplifyLineLabels(labels: List<String>): List<String> {
    if (labels.size <= 1) return labels
    val distinct = labels.distinct()
    if (distinct.size <= 1) return labels
    // Trim an identical trailing bracketed/parenthesized suffix (e.g. " [DUB]") when every
    // distinct label remains non-empty and distinct after trimming.
    val commonSuffix = distinct.reduce { acc, s -> acc.commonSuffixWith(s) }
    val trimmedSuffix = commonSuffix.trimStart()
    val shouldTrimSuffix = trimmedSuffix.length >= 3 &&
        (trimmedSuffix.startsWith("[") || trimmedSuffix.startsWith("(") || trimmedSuffix.startsWith("·") || trimmedSuffix.startsWith("-"))
    if (!shouldTrimSuffix) return labels
    val candidate = labels.map { it.removeSuffix(commonSuffix).trim() }
    return if (candidate.all(String::isNotEmpty) && candidate.distinct().size == distinct.size) {
        candidate
    } else {
        labels
    }
}

private fun extractSubtitleHost(rawUrl: String?): String? {
    val trimmed = rawUrl?.trim()?.takeIf(String::isNotEmpty) ?: return null
    return runCatching { URI(trimmed).host?.takeIf(String::isNotBlank) }.getOrNull()
}

private fun subtitleDisambiguationHint(track: PlaybackSubtitle, includeFile: Boolean): String? {
    val rawUrl = track.uri?.toString()?.trim()?.takeIf(String::isNotEmpty) ?: return null
    val host = extractSubtitleHost(rawUrl)
    if (!includeFile) return host
    val fileName = rawUrl.substringBefore('?').substringBefore('#').substringAfterLast('/').takeIf(String::isNotBlank)
    return listOfNotNull(host, fileName).joinToString("/").takeIf(String::isNotBlank)
}
