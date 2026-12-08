package org.skepsun.kototoro.video.domain

import eu.kanade.tachiyomi.animesource.model.Track
import eu.kanade.tachiyomi.animesource.model.Video
import org.skepsun.kototoro.parsers.model.ContentExternalTrack

internal fun Track.toPlaybackSubtitle(
    origin: SubtitleOrigin,
    headers: Map<String, String> = emptyMap(),
    sourceLineKey: String? = null,
    sourceLineLabel: String? = null,
): PlaybackSubtitle = PlaybackSubtitle.external(
    url = url,
    label = lang.ifBlank { url.substringAfterLast('/').substringBefore('?').ifBlank { "Subtitle" } },
    languageTag = lang.takeIf(String::isNotBlank),
    origin = origin,
    headers = headers,
    sourceLineKey = sourceLineKey,
    sourceLineLabel = sourceLineLabel,
)

internal fun Video.toPlaybackSubtitles(
    origin: SubtitleOrigin,
    inheritedHeaders: Map<String, String> = emptyMap(),
): List<PlaybackSubtitle> = subtitleTracks.map { track ->
    track.toPlaybackSubtitle(
        origin = origin,
        headers = inheritedHeaders,
        sourceLineKey = videoUrl.takeIf(String::isNotBlank),
        sourceLineLabel = videoTitle.takeIf(String::isNotBlank),
    )
}

internal fun ContentExternalTrack.toCloudstreamPlaybackSubtitle(): PlaybackSubtitle = PlaybackSubtitle.external(
    url = url,
    label = lang,
    languageTag = lang.takeIf(String::isNotBlank),
    origin = SubtitleOrigin.CLOUDSTREAM_EXTERNAL,
    headers = headers.orEmpty(),
)
