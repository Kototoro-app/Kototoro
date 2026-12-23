package org.skepsun.kototoro.details.ui.pager

import android.net.Uri
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.parsers.model.ContentChapter
import org.skepsun.kototoro.video.domain.PlaybackSubtitle
import org.skepsun.kototoro.video.domain.SubtitleOrigin
import org.skepsun.kototoro.video.domain.VideoCandidate

class VideoDownloadPreviewTest {
    private fun stream(title: String, vararg languages: String) = VideoCandidate(
        url = "https://example.org/stream",
        title = title,
        resolution = null,
        headers = null,
        subtitleTracks = languages.map { language ->
            PlaybackSubtitle(
                id = language,
                uri = if (language == "embedded") null else mockk<Uri>(),
                languageTag = language,
                label = language,
                origin = SubtitleOrigin.CLOUDSTREAM_EXTERNAL,
                mimeType = null,
                headers = emptyMap(),
            )
        },
    )

    @Test
    fun `batch keeps all IDs but shows subtitle options for the sampled stream only`() {
        val ids = linkedSetOf(42L, 4L, 1L)
        val measured = mutableListOf<String>()
        val preview = videoDownloadPreview(
            ids, "E42",
            listOf(stream("A", "fr"), stream(" B ", "en_US", "en-us", "embedded"), stream("B", "it")),
            "B",
        ) { measured += it.title.trim() }
        assertTrue(measured.isEmpty())
        runBlocking {
            preview.measureBatchSample?.invoke(null)
            preview.measureBatchSample?.invoke("A")
        }
        assertEquals(listOf("B", "A"), measured)
        assertEquals(ids, preview.snapshot)
        assertEquals("E42", preview.episodeTitle)
        assertEquals(listOf("A", "B"), preview.qualities)
        assertEquals("B", preview.defaultQuality)
        assertEquals(listOf("language:en-us"), preview.subtitlesByQuality[null]?.map { it.key })
        assertEquals(preview.subtitlesByQuality[null], preview.subtitlesByQuality["B"])
        assertEquals("language:fr", preview.subtitlesByQuality["A"]?.single()?.key)
    }

    @Test
    fun `batch shows every selected episode in chapter order without treating the sample as the whole batch`() {
        fun episode(number: Long) = ContentChapter(
            id = number,
            title = "Episode $number",
            number = number.toFloat(),
            volume = 0,
            url = "https://example.org/episode/$number",
            scanlator = null,
            uploadDate = 0L,
            branch = null,
            source = mockk(),
        )
        val e2 = episode(2L)
        val e10 = episode(10L)
        val e11 = episode(11L)
        val preview = videoDownloadPreview(
            linkedSetOf(10L, 2L), "Episode 10", listOf(stream("A")), "A",
            selectedEpisodes = listOf(e2, e10, e11, e10),
        ) { }
        assertEquals(listOf(2L, 10L), preview.selectedEpisodes.map(ContentChapter::id))
        assertEquals("Episode 10", preview.episodeTitle)
        assertEquals(setOf(2L, 10L), preview.snapshot)
    }

    @Test
    fun `a real unlabeled stream does not invent a quality or lose its subtitles`() {
        val preview = videoDownloadPreview(setOf(1L, 2L), null, listOf(stream("", "ar")), "1080p") { }
        assertTrue(preview.qualities.isEmpty())
        assertEquals("", preview.defaultQuality)
        assertEquals("language:ar", preview.subtitlesByQuality[null]?.single()?.key)
    }

    @Test
    fun `single episode still uses global preference with first available fallback`() {
        val preview = videoDownloadPreview(setOf(3L), "E3", listOf(stream("A"), stream("B")), "C") { }
        assertTrue(preview.measureBatchSample == null)
        assertEquals("A", preview.defaultQuality)
        assertTrue(preview.subtitlesByQuality.getValue(null).isEmpty())
    }

    @Test
    fun `only a single episode can go to another app`() {
        val streams = listOf(stream("A"), stream("B").copy(headers = mapOf("Cookie" to "x")))
        val single = videoDownloadPreview(setOf(3L), "E3", streams, "A", contentTitle = "Show") { }
        assertEquals("Show - E3", single.externalByQuality?.get(null)?.title)
        assertEquals("https://example.org/stream", single.externalByQuality?.get("A")?.url)
        assertEquals(null, single.externalByQuality?.get("B"))
        assertEquals(null, videoDownloadPreview(setOf(3L, 4L), "E3", streams, "A") { }.externalByQuality)
    }
}
