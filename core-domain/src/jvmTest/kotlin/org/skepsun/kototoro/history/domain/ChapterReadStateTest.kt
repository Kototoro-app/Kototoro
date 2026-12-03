package org.skepsun.kototoro.history.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ChapterReadStateTest {

    private val chapters = (1..20).map { ChapterOrder(id = 100L + it, number = it.toFloat(), volume = 0) }

    @Test
    fun `first read records the opened chapter`() {
        assertEquals(110L, furthestReadChapterId(0L, 110L, chapters))
    }

    @Test
    fun `reading further moves the furthest chapter`() {
        assertEquals(120L, furthestReadChapterId(110L, 120L, chapters))
    }

    @Test
    fun `reopening an earlier chapter keeps the furthest one`() {
        assertEquals(120L, furthestReadChapterId(120L, 110L, chapters))
    }

    @Test
    fun `a furthest chapter missing from the list falls back to the opened one`() {
        assertEquals(105L, furthestReadChapterId(999L, 105L, chapters))
        assertEquals(105L, furthestReadChapterId(999L, 105L, null))
    }

    @Test
    fun `an opened chapter missing from the list keeps the furthest one`() {
        assertEquals(120L, furthestReadChapterId(120L, 999L, chapters))
    }

    @Test
    fun `volume decides before chapter number when both are known`() {
        val volumes = listOf(ChapterOrder(1, 5f, 1), ChapterOrder(2, 1f, 2))
        assertEquals(2L, furthestReadChapterId(1L, 2L, volumes))
        assertEquals(2L, furthestReadChapterId(2L, 1L, volumes))
    }

    @Test
    fun `read through is the later of current and furthest`() {
        val tenth = chapters[9]
        val twentieth = chapters[19]
        assertEquals(twentieth, chapterReadThrough(tenth, twentieth))
        assertEquals(twentieth, chapterReadThrough(twentieth, tenth))
        assertEquals(tenth, chapterReadThrough(tenth, null))
        assertEquals(twentieth, chapterReadThrough(null, twentieth))
        assertNull(chapterReadThrough(null, null))
    }

    @Test
    fun `chapters after the read through chapter stay unread`() {
        val through = chapterReadThrough(chapters[9], chapters[19])!!
        val unread = chapters.filter { chapterIsAfter(it.number, it.volume, through.number, through.volume) }
        assertTrue(unread.isEmpty(), "episodes 11-20 must stay read after revisiting episode 10")
    }
}

class ChapterReadProgressTest {

    @Test
    fun `just opened the last chapter counts the earlier ones as finished`() {
        // 299 chapters, first page of the 299th: (298 + 1/20) / 299
        val progress = chapterReadProgress(currentIndex = 298, percent = (298f + 0.05f) / 299f, chaptersCount = 299)
        assertEquals(298, progress.finished)
        assertTrue(progress.inProgress)
    }

    @Test
    fun `reaching the end of a chapter finishes it`() {
        val progress = chapterReadProgress(currentIndex = 4, percent = 5f / 20f, chaptersCount = 20)
        assertEquals(5, progress.finished)
        assertTrue(!progress.inProgress)
    }

    @Test
    fun `the last page of a chapter finishes it despite float rounding`() {
        // The reader stores perChapter * index + perChapter * pagePercent, which is not exactly (index + 1) / count.
        for (count in listOf(7, 299, 1234)) {
            for (index in listOf(0, count / 2, count - 1)) {
                val perChapter = 1f / count
                val percent = perChapter * index + perChapter * (20 / 20f)
                val progress = chapterReadProgress(currentIndex = index, percent = percent, chaptersCount = count)
                assertEquals(index + 1, progress.finished, "count=$count index=$index")
                assertTrue(!progress.inProgress, "count=$count index=$index")
            }
        }
    }

    @Test
    fun `the page before the last one does not finish the chapter`() {
        val perChapter = 1f / 299
        val percent = perChapter * 297 + perChapter * (19 / 20f)
        val progress = chapterReadProgress(currentIndex = 297, percent = percent, chaptersCount = 299)
        assertEquals(297, progress.finished)
        assertTrue(progress.inProgress)
    }

    @Test
    fun `an unknown percent only credits the chapters before the current one`() {
        val progress = chapterReadProgress(currentIndex = 4, percent = -1f, chaptersCount = 20)
        assertEquals(4, progress.finished)
        assertTrue(progress.inProgress)
    }

    @Test
    fun `no current chapter means nothing is read`() {
        val progress = chapterReadProgress(currentIndex = -1, percent = 0.5f, chaptersCount = 20)
        assertEquals(0, progress.finished)
        assertTrue(!progress.inProgress)
    }
}
