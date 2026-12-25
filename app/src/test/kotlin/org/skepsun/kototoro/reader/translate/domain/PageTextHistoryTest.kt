package org.skepsun.kototoro.reader.translate.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class PageTextHistoryTest {
    private val history = PageTextHistory()

    @Test
    fun `text comes from the pages before in reading order whatever was translated first`() {
        history.setChapterPages(listOf(1L, 2L, 3L, 4L, 5L))
        for (page in 5L downTo 1L) history.record(page, listOf("${page}a", "${page}b"))
        assertEquals(emptyList<String>(), history.before(1L))
        assertEquals(listOf("1a", "1b"), history.before(2L))
        assertEquals(listOf("2a", "2b", "3a", "3b", "4a", "4b"), history.before(5L))
    }

    @Test
    fun `unknown pages and other chapters give nothing`() {
        history.setChapterPages(listOf(1L, 2L, 3L))
        history.setChapterPages(listOf(11L, 12L))
        history.record(3L, listOf("other chapter"))
        history.record(1L, listOf("first"))
        assertEquals(listOf("first"), history.before(3L))
        assertEquals(emptyList<String>(), history.before(11L))
        assertEquals(emptyList<String>(), history.before(99L))
    }

    @Test
    fun `the text of a chapter is what was read of it so far`() {
        val history = PageTextHistory()
        history.record(1, listOf("a"))
        history.record(3, listOf("b", "c"))
        assertEquals(listOf("a", "b", "c"), history.textsOf(listOf(1, 2, 3)))
        history.record(2, emptyList())
        assertEquals(3, history.countOf(listOf(1, 2, 3, 4)))
    }
}
