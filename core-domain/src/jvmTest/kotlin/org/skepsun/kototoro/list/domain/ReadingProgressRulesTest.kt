package org.skepsun.kototoro.list.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ReadingProgressRulesTest {

    @Test
    fun `last page of the last chapter is pinned to a hundred percent`() {
        assertEquals(ReadingProgress.PROGRESS_COMPLETED, readingProgressOf(2, 3, 5, 6))
        assertEquals(ReadingProgress.PROGRESS_COMPLETED, readingProgressOf(0, 1, 0, 1))
    }

    @Test
    fun `reading through never lands just below the completion threshold`() {
        for (chaptersCount in 1..40) {
            val percent = readingProgressOf(
                chapterIndex = chaptersCount - 1,
                chaptersCount = chaptersCount,
                pageIndex = 6,
                pagesCount = 7,
            )

            assertEquals(ReadingProgress.PROGRESS_COMPLETED, percent, "chaptersCount=$chaptersCount")
            assertTrue(isReadingCompleted(percent))
        }
    }

    @Test
    fun `jumping past the last page still counts as read through`() {
        assertEquals(ReadingProgress.PROGRESS_COMPLETED, readingProgressOf(3, 4, 99, 10))
    }

    @Test
    fun `progress inside a chapter is proportional`() {
        // 2nd chapter out of 4, half of it read: 1/4 + 1/4 * 0.5
        assertEquals(0.375f, readingProgressOf(1, 4, 0, 2), 0.0001f)
    }

    @Test
    fun `partial read of the last chapter is not a hundred percent`() {
        val percent = readingProgressOf(2, 3, 0, 4)

        assertTrue(percent < ReadingProgress.PROGRESS_COMPLETED)
        assertTrue(!isReadingCompleted(percent))
    }

    @Test
    fun `the reader reports no progress when it cannot tell where it is`() {
        assertEquals(ReadingProgress.PROGRESS_NONE, readingProgressOf(0, 0, 0, 10))
        assertEquals(ReadingProgress.PROGRESS_NONE, readingProgressOf(0, 10, 0, 0))
        assertEquals(ReadingProgress.PROGRESS_NONE, readingProgressOf(-1, 10, 0, 10))
    }

    @Test
    fun `leaving during the ending credits counts the episode as watched`() {
        assertEquals(1f, videoEpisodeProgress(positionMs = 1_080_000, durationMs = 1_200_000))
        assertEquals(1f, videoEpisodeProgress(positionMs = 1_200_000, durationMs = 1_200_000))
        // The last of 181 episodes then completes the title.
        assertTrue(isReadingCompleted(1f / 181 * 180 + 1f / 181 * videoEpisodeProgress(95, 100)))
    }

    @Test
    fun `an episode left earlier keeps its playback position`() {
        assertEquals(0.5f, videoEpisodeProgress(positionMs = 600_000, durationMs = 1_200_000), 0.0001f)
        assertTrue(videoEpisodeProgress(positionMs = 1_079_000, durationMs = 1_200_000) < 0.9f)
        assertEquals(0f, videoEpisodeProgress(positionMs = 5_000, durationMs = 0))
        assertEquals(0f, videoEpisodeProgress(positionMs = -1, durationMs = 100))
    }

    @Test
    fun `the watched threshold is the user's choice within its range`() {
        assertEquals(1f, videoEpisodeProgress(85, 100, thresholdPercent = 85))
        assertEquals(0.99f, videoEpisodeProgress(99, 100, thresholdPercent = 100), 0.0001f)
        assertEquals(1f, videoEpisodeProgress(100, 100, thresholdPercent = 100))
        assertEquals(0.5f, videoEpisodeProgress(50, 100, thresholdPercent = 0), 0.0001f)
    }
}
