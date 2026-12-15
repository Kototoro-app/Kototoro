package org.skepsun.kototoro.reader.ui

import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.model.LocalMangaSource
import org.skepsun.kototoro.core.model.UnknownContentSource
import org.skepsun.kototoro.parsers.model.ContentChapter

class FinishedChapterResumeTest {

    @Test
    fun `no successor until the next chapter is published`() {
        val saved = ReaderState(chapterId = 342, page = 15, scroll = 0)
        val original = listOf(chapter(341), chapter(342))
        assertNull(nextChapterAfterFinishedPage(original, saved, pageCount = 16))
        // Whole-work history can now be 342/343. The reader still knows 16/16 was reached.
        assertEquals(343L, nextChapterAfterFinishedPage(original + chapter(343), saved, pageCount = 16)?.id)
    }

    @Test
    fun `a partial chapter is not skipped`() {
        val chapters = listOf(chapter(342), chapter(343))
        for (page in listOf(-1, 0, 14, 16)) {
            assertNull(nextChapterAfterFinishedPage(chapters, ReaderState(342, page, 0), pageCount = 16))
        }
        assertNull(nextChapterAfterFinishedPage(chapters, ReaderState(342, 0, 0), pageCount = 0))
    }

    @Test
    fun `newest-first catalog still chooses the nearest newer chapter from the same release`() {
        val chapters = listOf(
            chapter(344),
            chapter(343, id = 123, branch = "other"),
            chapter(343),
            chapter(342, id = 124),
            chapter(342),
            chapter(341),
        )
        assertEquals(343L, nextChapterAfterFinishedPage(chapters, ReaderState(342, 15, 0), 16)?.id)
        assertNull(nextChapterAfterFinishedPage(listOf(chapter(342), chapter(343, branch = "other")), ReaderState(342, 15, 0), 16))
    }

    @Test
    fun `next volume can restart numbering but missing and invalid chapters never advance`() {
        val chapters = listOf(chapter(1, id = 10, volume = 2), chapter(21, volume = 1))
        assertEquals(10L, nextChapterAfterFinishedPage(chapters, ReaderState(21, 0, 0), 1)?.id)
        assertNull(nextChapterAfterFinishedPage(chapters, ReaderState(99, 0, 0), 1))
    }

    @Test
    fun `unnumbered local archives follow the file order but not online duplicates`() {
        val local1 = chapter(0, id = 90).copy(source = LocalMangaSource)
        val local2 = chapter(0, id = 10).copy(source = LocalMangaSource)
        val anotherRelease = local2.copy(id = 30, branch = "other")
        val saved = ReaderState(90, 2, 0)
        assertEquals(10L, nextChapterAfterFinishedPage(listOf(local1, anotherRelease, local2), saved, 3)?.id)
        assertNull(nextChapterAfterFinishedPage(listOf(local1, local2), saved.copy(page = 1), 3))
        assertNull(nextChapterAfterFinishedPage(listOf(local1, local2), saved.copy(chapterId = 10), 3))
        assertNull(nextChapterAfterFinishedPage(listOf(chapter(0, id = 90), chapter(0, id = 10)), saved, 3))
    }

    @Test
    fun `failed successor preserves the saved page and a usable successor starts at page one`() = runTest {
        val chapters = listOf(chapter(342), chapter(343))
        val saved = ReaderState(342, 15, 200)
        val requested = mutableListOf<Long>()

        assertEquals(saved, resumeAfterFinishedChapter(chapters, saved, 16) { requested.add(it); false })
        assertEquals(ReaderState(343, 0, 0), resumeAfterFinishedChapter(chapters, saved, 16) { requested.add(it); true })
        assertEquals(listOf(343L, 343L), requested)

        val unfinished = saved.copy(page = 14)
        assertEquals(unfinished, resumeAfterFinishedChapter(chapters, unfinished, 16) { error("Unexpected request") })
    }

    private fun chapter(number: Int, id: Long = number.toLong(), branch: String? = null, volume: Int = 0): ContentChapter =
        ContentChapter(id, "Chapter $number", number.toFloat(), volume, "/chapter/$id", null, 0, branch, UnknownContentSource)
}
