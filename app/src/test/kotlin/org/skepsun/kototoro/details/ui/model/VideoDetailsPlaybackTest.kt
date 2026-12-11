package org.skepsun.kototoro.details.ui.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.model.ContentHistory
import org.skepsun.kototoro.details.ui.TestContentSource
import org.skepsun.kototoro.parsers.model.ContentChapter
import org.skepsun.kototoro.video.data.parseVideoEpisodeRemainingMs
import java.time.Instant

class VideoDetailsPlaybackTest {
    @Test
    fun `shows the launched episode and its own progress not the series percentage`() {
        val chapters = listOf(episode(1, "A"), episode(2, "A"), episode(3, "A", volume = 2))
        val playback = checkNotNull(resolveVideoDetailsPlayback(chapters, "A", history(2)))

        assertEquals(2L, playback.chapter.id)
        assertEquals(playback.chapter.id, playback.state.chapterId)
        assertEquals(2, playback.episodeCount)
        assertEquals(0.2f, checkNotNull(playback.progress))
    }

    @Test
    fun `branch change switches both label and launch and clears previous progress`() {
        val chapters = listOf(episode(1, "A"), episode(7, "B"), episode(8, "B"))
        val playback = checkNotNull(resolveVideoDetailsPlayback(chapters, "B", history(1)))

        assertEquals(7L, playback.chapter.id)
        assertEquals(playback.chapter.id, playback.state.chapterId)
        assertEquals(0, playback.state.page)
        assertNull(playback.progress)
    }

    @Test
    fun `missing branch falls back exactly as reader launch does`() {
        val chapters = listOf(episode(1, "A"), episode(7, "B"))
        val playback = checkNotNull(resolveVideoDetailsPlayback(chapters, "C", history(7)))

        assertEquals(1L, playback.state.chapterId)
        assertNull(playback.history)
        assertNull(resolveVideoDetailsPlayback(emptyList(), "C", history(7)))
    }

    @Test
    fun `missing history episode does not match a default null branch`() {
        val playback = checkNotNull(resolveVideoDetailsPlayback(listOf(episode(1, null)), null, history(99)))
        assertEquals(1L, playback.state.chapterId)
        assertNull(playback.history)
    }

    @Test
    fun `remaining time requires the exact recorded chapter position and fraction`() {
        val snapshot = "7:120000:2000:600000"
        assertEquals(480_000L, checkNotNull(parseVideoEpisodeRemainingMs(snapshot, 7L, 120_000, 2_000)))
        assertNull(parseVideoEpisodeRemainingMs(snapshot, 8L, 120_000, 2_000))
        assertNull(parseVideoEpisodeRemainingMs(snapshot, 7L, 120_001, 2_000))
        assertNull(parseVideoEpisodeRemainingMs(snapshot, 7L, 120_000, 2_001))
        assertNull(parseVideoEpisodeRemainingMs(null, 7L, 120_000, 2_000))
        assertNull(parseVideoEpisodeRemainingMs("7:120000:2000:120000", 7L, 120_000, 2_000))
        assertNull(parseVideoEpisodeRemainingMs("7:120000:2000:900000", 7L, 120_000, 2_000))
    }

    private fun episode(id: Long, branch: String?, volume: Int = 1) = ContentChapter(
        id = id,
        title = "Episode $id",
        number = id.toFloat(),
        volume = volume,
        url = "/episode/$id",
        scanlator = null,
        uploadDate = 0,
        branch = branch,
        source = TestContentSource,
    )

    private fun history(id: Long) = ContentHistory(
        createdAt = Instant.EPOCH,
        updatedAt = Instant.EPOCH,
        chapterId = id,
        page = 120_000,
        scroll = 2_000,
        percent = 0.61f,
        chaptersCount = 3,
    )
}
