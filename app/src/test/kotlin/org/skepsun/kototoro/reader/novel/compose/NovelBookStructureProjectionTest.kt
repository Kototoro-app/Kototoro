package org.skepsun.kototoro.reader.novel.compose

import org.skepsun.kototoro.reader.novel.NovelDocumentBlock
import org.skepsun.kototoro.reader.novel.buildNovelDocument
import org.skepsun.kototoro.reader.novel.novelHtmlToStyledText
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class NovelBookStructureProjectionTest {
    private val styles = novelHtmlToStyledText(
        "<p>Intro</p><blockquote>A quote</blockquote><hr>" +
            "<table><tr><th>Watch</th><th>Depth</th></tr>" +
            "<tr><td>Dawn</td><td><b>2.4</b> m</td></tr></table><p>After</p>",
    )

    @Test
    fun flattenedOnlineTableKeepsCanonicalOffsetsAndInlineStyles() {
        val content = "Intro\n\nA quote\n\nWatchDepthDawn2.4 m\n\nAfter"
        val blocks = buildNovelDocument(content)
        val layout = projectNovelBookStructure(content, blocks, styles)
        assertTrue(layout.getValue("text-1").quote)
        val table = layout.getValue("text-2")
        assertTrue(table.dividerBefore)
        assertEquals(listOf(listOf("Watch", "Depth"), listOf("Dawn", "2.4 m")), table.rows.map { row ->
            row.map { cell ->
                assertEquals(cell.paragraph.text, content.substring(cell.sourceRange))
                cell.paragraph.text
            }
        })
        val bold = table.rows.last().last().paragraph.spans.single()
        assertTrue(bold.style.bold)
        assertEquals(0 to 3, bold.start to bold.end)
    }

    @Test
    fun epubRowsKeepTheirOwnExistingBlockAndSourceRange() {
        val blocks = buildNovelDocument(styles.text)
        val layout = projectNovelBookStructure(styles.text, blocks, styles)
        assertEquals(1, layout.getValue("text-2").rows.size)
        assertEquals(1, layout.getValue("text-3").rows.size)
        assertTrue(layout.getValue("text-2").rows.single().all { it.header })
        assertEquals(blocks, buildNovelDocument(styles.text))
    }

    @Test
    fun mismatchesAndTranslationsDoNotGuessTableOffsets() {
        val changed = styles.text.replace("Dawn", "Morning")
        assertTrue(projectNovelBookStructure(changed, buildNovelDocument(changed), styles).isEmpty())
        val mixed = "Intro\n\nA quote\n\nWatchDepthDawn2.4 mAfter"
        assertTrue(projectNovelBookStructure(mixed, buildNovelDocument(mixed), styles).values.none { it.rows.isNotEmpty() })
        val blocks = buildNovelDocument(styles.text).map { block ->
            if (block is NovelDocumentBlock.Text && block.key == "text-3") block.copy(translation = "Translated") else block
        }
        assertTrue(projectNovelBookStructure(styles.text, blocks, styles).values.none { it.rows.isNotEmpty() })
    }
}
