package org.skepsun.kototoro.video.domain

import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import org.skepsun.kototoro.cloudstream.model.CloudstreamSource
import org.skepsun.kototoro.parsers.model.ContentSource

/** Provenance belongs to the currently resolved catalog, not a possibly wrapped content source. */
internal class PlaybackVideoCatalog private constructor(
    val videos: List<Video>,
    private val isAniyomiResolution: Boolean,
    val hostedSource: AnimeHttpSource? = null,
) {
    fun resolveSelection(selection: Video): IndexedValue<Video>? =
        videos.resolveCloudstreamVideo(selection)

    fun allowsAniyomiLoopbackProbe(
        source: ContentSource?,
        selectedIndex: Int,
        suppliedUrl: String,
        playbackUrl: String,
    ): Boolean = isAniyomiResolution && source !is CloudstreamSource &&
        suppliedUrl == playbackUrl && videos.getOrNull(selectedIndex)?.videoUrl == suppliedUrl

    companion object {
        fun fromAniyomi(
            videos: List<Video>,
            hostedSource: AnimeHttpSource? = null,
        ): PlaybackVideoCatalog = PlaybackVideoCatalog(videos.toList(), true, hostedSource)

        fun other(videos: List<Video> = emptyList()): PlaybackVideoCatalog = PlaybackVideoCatalog(videos, false)
    }
}
