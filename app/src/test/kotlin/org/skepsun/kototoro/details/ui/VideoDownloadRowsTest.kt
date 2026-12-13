package org.skepsun.kototoro.details.ui

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.details.ui.model.ChapterListItem
import org.skepsun.kototoro.details.ui.model.withVideoDownloads
import org.skepsun.kototoro.parsers.model.ContentChapter

class VideoDownloadRowsTest {

    private fun row(id: Long, flags: Byte = 0) = ChapterListItem(
        chapter = ContentChapter(
            id = id,
            title = null,
            number = 1f,
            volume = 0,
            url = "https://example.org/$id",
            scanlator = null,
            uploadDate = 0L,
            branch = null,
            source = TestContentSource,
        ),
        flags = flags,
    )

    @Test
    fun exactEpisodeOnlyAndNoPlaybackMutation() {
        val first = row(11, ChapterListItem.FLAG_CURRENT)
        val second = row(12)
        val uri = "content://media/video/42"
        val rows = listOf(first, second).withVideoDownloads(mapOf(11L to uri), false)
        assertSame(first.chapter, rows[0].chapter)
        assertEquals("https://example.org/11", rows[0].chapter.url)
        assertEquals(uri, rows[0].videoStatsUri)
        assertTrue(rows[0].isCurrent && rows[0].isDownloaded)
        assertSame(second, rows[1])
        assertNull(rows[1].videoStatsUri)
    }

    @Test
    fun alreadyDownloadedGetsUriAndUnindexedLocalIsKept() {
        val first = row(11, ChapterListItem.FLAG_DOWNLOADED)
        val local = row(13, ChapterListItem.FLAG_DOWNLOADED)
        val rows = listOf(first, row(12), local).withVideoDownloads(mapOf(11L to "file:///movie.mp4"), true)
        assertEquals(2, rows.size)
        assertEquals("file:///movie.mp4", rows.first().videoStatsUri)
        assertSame(local, rows.last())
        assertNull(rows.last().videoStatsUri)
    }
}
