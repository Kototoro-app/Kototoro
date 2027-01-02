package org.skepsun.kototoro.details.ui.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.details.ui.TestContentSource
import org.skepsun.kototoro.list.ui.model.CollapsibleListHeader
import org.skepsun.kototoro.list.ui.model.ListHeader
import org.skepsun.kototoro.parsers.model.ContentChapter

class ChapterFastScrollLabelsTest {
    private fun chapter(
        id: Long, number: Float, volume: Int = 0, title: String? = null, flags: Byte = 0, branch: String? = null,
    ) = ChapterListItem(
        ContentChapter(
            id = id, number = number, volume = volume, title = title, url = "/$id",
            scanlator = null, uploadDate = 0L, branch = branch, source = TestContentSource,
        ),
        flags,
    )

    private fun label(item: ChapterListItem?) =
        item?.fastScrollLabel("Unnamed") { volume, number -> "V$volume C$number" }

    @Test
    fun `reverse and filtered render order uses the actual chapter rather than the list ordinal`() {
        for (flags in listOf(0.toByte(), ChapterListItem.FLAG_GRID)) {
            val first = chapter(10, 30f, flags = flags, branch = "A")
            val special = chapter(20, 22.5f, flags = flags, branch = "A")
            val otherBranch = chapter(30, 22.5f, flags = flags, branch = "B")
            for (rows in listOf(listOf(first, special, otherBranch), listOf(special, first), listOf(otherBranch))) {
                val labels = ChapterFastScrollLabels(rows, hasBanner = false)
                rows.forEachIndexed { index, row ->
                    assertEquals(row.chapter.id, labels.chapterAt(index)?.chapter?.id)
                    assertEquals(if (row == first) "30" else "22.5", label(labels.chapterAt(index)))
                }
            }
        }
    }

    @Test
    fun `banner and headers announce next chapter with a stable last chapter at trailing headers`() {
        val header = CollapsibleListHeader("Volume", isCollapsible = true, groupId = "v")
        val first = chapter(1, 15f, volume = 2)
        val last = chapter(2, 3f, volume = 1)
        val labels = ChapterFastScrollLabels(
            listOf(header, first, ChapterGapItem(11, 2L), ListHeader("Other"), last, header), hasBanner = true,
        )
        assertEquals(listOf("V2 C15", "V2 C15", "V2 C15", "V1 C3", "V1 C3", "V1 C3", "V1 C3"),
            (0..6).map { label(labels.chapterAt(it)) })
        assertNull(ChapterFastScrollLabels(listOf(header), true).chapterAt(0))
        assertNull(ChapterFastScrollLabels(emptyList(), false).chapterAt(0))
    }

    @Test
    fun `sentinel zero or invalid numbers keep a real title rather than guessing from position`() {
        assertEquals("Chapter 0", label(chapter(1, 0f, title = "Chapter 0")))
        assertEquals("Extra", label(chapter(2, -1f, title = "Extra")))
        assertEquals("Afterword", label(chapter(3, Float.NaN, title = "Afterword")))
        assertEquals("Unnamed", label(chapter(4, Float.POSITIVE_INFINITY)))
        assertEquals("Unnamed", label(chapter(5, 0f, volume = 1, title = " ")))
    }
}
