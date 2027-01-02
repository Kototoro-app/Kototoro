package org.skepsun.kototoro.details.ui.pager.chapters.compose

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.model.TestContentSource
import org.skepsun.kototoro.details.ui.model.ChapterListItem
import org.skepsun.kototoro.parsers.model.ContentChapter

class CommunityChapterGroupTest {
    private val item = ChapterListItem(
        ContentChapter(10L, "A", 10f, 0, "/10", "Group A", 0L, "Group A", TestContentSource), 0,
    )

    @Test fun matchingActiveChipHidesOnlyGroup() {
        val active = chapterRowFilterLabel(listOf("Group A"), false, sequenceOf("A", "A"))
        assertEquals("Group A", active)
        assertEquals(item.description?.substringBefore(" • "), item.descriptionForFilter(active))
        assertEquals("#10 • Group A", item.descriptionForFilter(null))
        assertEquals(item.description, item.descriptionForFilter("Group B"))
    }

    @Test fun distinctScanlatorSurvivesBranchFilter() {
        val other = item.copy(chapter = item.chapter.copy(scanlator = "Translator B"))
        assertEquals("#10 • Translator B", other.descriptionForFilter("Group A"))
    }

    @Test fun ambiguousOrMergedFiltersPreserveGroups() {
        for (checked in listOf(emptyList(), listOf(null), listOf(""), listOf("A", "B"))) {
            assertNull(chapterRowFilterLabel(checked, false, sequenceOf("S")))
        }
        assertNull(chapterRowFilterLabel(listOf("A"), true, sequenceOf("S")))
        assertNull(chapterRowFilterLabel(listOf("A"), false, sequenceOf("S", "S2")))
        assertNull(chapterRowFilterLabel(listOf("A"), false, emptySequence()))
    }
}
