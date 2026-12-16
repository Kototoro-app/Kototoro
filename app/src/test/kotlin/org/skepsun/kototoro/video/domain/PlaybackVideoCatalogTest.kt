package org.skepsun.kototoro.video.domain

import eu.kanade.tachiyomi.animesource.model.Video
import io.mockk.mockk
import org.skepsun.kototoro.cloudstream.model.CloudstreamSource
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.model.ContentType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PlaybackVideoCatalogTest {
    private val dash = Video(videoUrl = "http://127.0.0.1:43137/543161ad-2757-3cb0-a2eb-df10e9c6c469.mpd")
    private val alternative = Video(videoUrl = "https://example.test/alternative.mp4")
    private val genericSource = object : ContentSource {
        override val name = "WRAPPED_VIDEO_SOURCE"
        override val locale = "en"
        override val contentType = ContentType.VIDEO
    }

    @Test
    fun `resolved catalog carries provenance independently of runtime source wrapper`() {
        // The playback request takes its authority here, not from the generic ContentSource
        // passed through the activity's header/subtitle plumbing.
        val catalog = PlaybackVideoCatalog.fromAniyomi(listOf(alternative, dash))
        assertTrue(catalog.allowsAniyomiLoopbackProbe(genericSource, 1, dash.videoUrl, dash.videoUrl))
        assertTrue(catalog.allowsAniyomiLoopbackProbe(genericSource, 1, dash.videoUrl, dash.videoUrl)) // same-stream retry
        assertFalse(catalog.allowsAniyomiLoopbackProbe(mockk<CloudstreamSource>(), 1, dash.videoUrl, dash.videoUrl))
        assertFalse(catalog.allowsAniyomiLoopbackProbe(genericSource, 0, dash.videoUrl, dash.videoUrl))
        assertFalse(catalog.allowsAniyomiLoopbackProbe(genericSource, 1, dash.videoUrl, alternative.videoUrl))
        val pasted = "http://127.0.0.1:43137/543161ad-2757-3cb0-a2eb-df10e9c6c469.mpd?different=1"
        assertFalse(catalog.allowsAniyomiLoopbackProbe(genericSource, 1, pasted, pasted))
    }

    @Test
    fun `quality switch resolves the current exact mirror and never grants catalog authority to other sources`() {
        val resolved = PlaybackVideoCatalog.fromAniyomi(listOf(alternative, dash))
        val qualityPickerSnapshot = resolved.videos
        val current = resolved.resolveSelection(qualityPickerSnapshot[1])!!
        assertEquals(1, current.index)
        assertTrue(resolved.allowsAniyomiLoopbackProbe(genericSource, current.index, current.value.videoUrl, current.value.videoUrl))

        val nextChapter = PlaybackVideoCatalog.fromAniyomi(listOf(alternative))
        assertNull(nextChapter.resolveSelection(qualityPickerSnapshot[1]))
        assertFalse(nextChapter.allowsAniyomiLoopbackProbe(genericSource, current.index, current.value.videoUrl, current.value.videoUrl))

        // Identical media URL from a plain/pasted/CloudStream catalog must not inherit authority.
        val other = PlaybackVideoCatalog.other(qualityPickerSnapshot)
        assertEquals(1, other.resolveSelection(dash)?.index)
        assertFalse(other.allowsAniyomiLoopbackProbe(genericSource, 1, dash.videoUrl, dash.videoUrl))
        assertFalse(PlaybackVideoCatalog.other().allowsAniyomiLoopbackProbe(genericSource, 1, dash.videoUrl, dash.videoUrl))
    }
}
