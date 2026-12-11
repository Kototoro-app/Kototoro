package org.skepsun.kototoro.reader.novel

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NovelRichStructureTest {
    @Test
    fun extractsSimpleTableAndDividerWithoutChangingChapterText() {
        val html = "<p>Intro</p><blockquote>A quote</blockquote><hr><table>" +
            "<tr><th>Watch</th><th>Depth</th></tr><tr><td>Dawn</td><td><b>2.4</b> m</td></tr></table>"
        val result = novelHtmlToStyledText(html)
        assertEquals("Intro\n\nA quote\n\nWatchDepth\n\nDawn2.4 m", result.text)
        assertTrue(result.paragraphAt(result.text.indexOf("A quote"))?.quote == true)
        assertEquals(result.text.indexOf("Watch"), result.dividers.single())
        val rows = result.tables.single().rows
        assertEquals(listOf(listOf("Watch", "Depth"), listOf("Dawn", "2.4 m")), rows.map { row ->
            row.map { result.text.substring(it.start, it.end) }
        })
        assertTrue(rows.first().all { it.header })
        assertTrue(rows.last().none { it.header })
    }

    @Test
    fun leavesUnsupportedTablesInCanonicalTextButDoesNotExposeRichRows() {
        for (html in listOf(
            "<table><tr><td colspan='2'>Spanning</td></tr></table>",
            "<table><tr><td>Before<table><tr><td>Nested</td></tr></table>After</td></tr></table>",
            "<table><tr><td>First</td><td>Second</td></tr><tr><td>Ragged</td></tr></table>",
            "<table><tr><td>Text<img src='https://example.invalid/a.png'></td></tr></table>",
        )) {
            val result = novelHtmlToStyledText(html, keepImages = false)
            assertTrue(result.text.isNotBlank())
            assertTrue(result.tables.isEmpty(), html)
        }
    }
}
