package org.skepsun.kototoro.local.epub

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.db.entity.EpubChapterMappingEntity
import org.skepsun.kototoro.core.model.LocalNovelSource
import org.skepsun.kototoro.parsers.model.ContentChapter

class DownloadedEpubChaptersTest {
    @Test
    fun expandsOnlyMappedVolumesInReadingOrderWithoutUrlHints() {
        val volume = ContentChapter(10L, "Volume", 1f, 1, "/book/10", null, 0L, null, LocalNovelSource)
        val next = volume.copy(id = 20L, volume = 2, url = "/book/20")
        val first = EpubChapterMappingEntity(11L, 10L, "/books/a.epub", "a.epub", 0, "First", 1L)
        val second = first.copy(internalChapterId = 12L, chapterIndex = 1, chapterTitle = "Second")
        val chapters = listOf(volume, next).expandDownloadedEpubChapters(listOf(second, first))

        assertEquals(listOf(11L, 12L, 20L), chapters.map { it.id })
        assertEquals(buildEpubChapterUrl(first.epubFilePath, 1), chapters[1].url)
        assertEquals(next, chapters.last())
    }
}
