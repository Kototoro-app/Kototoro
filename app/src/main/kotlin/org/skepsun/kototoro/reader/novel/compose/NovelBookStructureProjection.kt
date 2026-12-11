package org.skepsun.kototoro.reader.novel.compose

import org.skepsun.kototoro.reader.novel.NovelDocumentBlock
import org.skepsun.kototoro.reader.novel.NovelLayoutCell
import org.skepsun.kototoro.reader.novel.NovelStyledParagraph
import org.skepsun.kototoro.reader.novel.NovelStyledText

internal data class NovelRichCell(
    val paragraph: NovelStyledParagraph,
    val sourceRange: IntRange,
    val header: Boolean,
)

internal data class NovelRichBlock(
    val quote: Boolean = false,
    val dividerBefore: Boolean = false,
    val rows: List<List<NovelRichCell>> = emptyList(),
    val sections: List<NovelRichSection> = emptyList(),
    val dividerAfter: Boolean = false,
)

internal data class NovelRichSection(
    val paragraph: NovelStyledParagraph,
    val sourceRange: IntRange,
    val quote: Boolean,
    val dividerBefore: Boolean,
)

/**
 * Align the two existing chapter projections in one forward pass. Only whitespace may differ.
 * If a source, replacement or inline image makes the text ambiguous, preserve the old layout rather
 * than guessing offsets. A table must occupy one or more complete, independently verifiable blocks.
 * A flattened online table can occupy one block; EPUB often has one block per row.
 */
internal fun projectNovelBookStructure(
    content: String,
    blocks: List<NovelDocumentBlock>,
    styles: NovelStyledText?,
): Map<String, NovelRichBlock> {
    if (styles == null || (styles.tables.isEmpty() && styles.dividers.isEmpty() && styles.paragraphs.none { it.quote })) {
        return emptyMap()
    }
    val styleOffsets = nonWhitespaceOffsets(styles.text)
    val aligned = mutableListOf<AlignedNovelBlock>()
    var cursor = 0
    for (block in blocks) {
        if (block !is NovelDocumentBlock.Text) continue
        val blockOffsets = nonWhitespaceOffsets(block.original)
        if (blockOffsets.isEmpty()) continue
        if (cursor + blockOffsets.size > styleOffsets.size || blockOffsets.indices.any { index ->
                block.original[blockOffsets[index]] != styles.text[styleOffsets[cursor + index]]
            }
        ) {
            return emptyMap()
        }
        aligned += AlignedNovelBlock(block, cursor, cursor + blockOffsets.size, blockOffsets)
        cursor += blockOffsets.size
    }
    if (cursor != styleOffsets.size) return emptyMap()

    val result = mutableMapOf<String, NovelRichBlock>()
    val blockStarts = aligned.associateBy { it.start }
    val dividerAnchors = styles.dividers.mapTo(sortedSetOf()) { styleOffsets.countBefore(it) }
    val quoteBoundaries = sortedSetOf<Int>()
    for (paragraph in styles.paragraphs) {
        if (!paragraph.quote) continue
        // Adjacent quoted paragraphs share a boundary and render as one continuous quote.
        for (boundary in listOf(paragraph.start, paragraph.end)) {
            val offset = styleOffsets.countBefore(boundary)
            if (!quoteBoundaries.add(offset)) quoteBoundaries.remove(offset)
        }
    }
    for (item in aligned) {
        val sourceStart = item.block.sourceRange?.first ?: continue
        if (!item.block.canRenderStructure(content)) continue
        val quote = styles.paragraphAt(styleOffsets[item.start])?.quote == true
        val divider = item.start in dividerAnchors
        val dividerAfter = item.end == styleOffsets.size && item.end in dividerAnchors
        val innerBoundaries = quoteBoundaries.subSet(item.start + 1, item.end)
            .union(dividerAnchors.subSet(item.start + 1, item.end))
            .sorted()
        val sections = if (innerBoundaries.isEmpty()) emptyList() else {
            (listOf(item.start) + innerBoundaries + item.end).zipWithNext { start, end ->
                val localStart = item.offsets[start - item.start]
                val localEnd = item.offsets[end - 1 - item.start] + 1
                val styleStart = styleOffsets[start]
                val styleEnd = styleOffsets[end - 1] + 1
                NovelRichSection(
                    paragraph = item.projectParagraph(start, end, styleStart, styleEnd, styles, styleOffsets),
                    sourceRange = sourceStart + localStart until sourceStart + localEnd,
                    quote = styles.paragraphAt(styleStart)?.quote == true,
                    dividerBefore = start != item.start && start in dividerAnchors,
                )
            }
        }
        if (quote || divider || dividerAfter || sections.isNotEmpty()) {
            result[item.block.key] = NovelRichBlock(
                quote = quote,
                dividerBefore = divider,
                sections = sections,
                dividerAfter = dividerAfter,
            )
        }
    }

    for (table in styles.tables) {
        val rows = table.rows
        if (rows.isEmpty() || rows.any { it.isEmpty() }) continue
        val batches = mutableListOf<Pair<AlignedNovelBlock, List<List<NovelRichCell>>>>()
        var rowIndex = 0
        while (rowIndex < rows.size) {
            val blockStart = styleOffsets.countBefore(rows[rowIndex].first().start)
            val item = blockStarts[blockStart] ?: break
            if (!item.block.canRenderStructure(content)) break
            val startRow = rowIndex
            while (rowIndex < rows.size && styleOffsets.countBefore(rows[rowIndex].last().end) < item.end) rowIndex++
            if (rowIndex == rows.size || styleOffsets.countBefore(rows[rowIndex].last().end) != item.end) break
            val batch = rows.subList(startRow, rowIndex + 1)
            // Refuse malformed or non-cell text within a table block rather than dropping it.
            var cellCursor = item.start
            val cells = batch.map { row ->
                row.map cellMap@{ cell ->
                    if (styleOffsets.countBefore(cell.start) != cellCursor) return@cellMap null
                    cellCursor = styleOffsets.countBefore(cell.end)
                    item.toRichCell(cell, styles, styleOffsets)
                }
            }
            if (cellCursor != item.end || cells.any { row -> row.any { it == null } }) break
            batches += item to cells.map { it.filterNotNull() }
            rowIndex++
        }
        if (rowIndex != rows.size || batches.isEmpty()) continue
        for ((item, batch) in batches) {
            val existing = result[item.block.key] ?: NovelRichBlock()
            result[item.block.key] = existing.copy(rows = batch)
        }
    }
    return result
}

private data class AlignedNovelBlock(
    val block: NovelDocumentBlock.Text,
    val start: Int,
    val end: Int,
    val offsets: IntArray,
) {
    fun toRichCell(cell: NovelLayoutCell, styles: NovelStyledText, styleOffsets: IntArray): NovelRichCell? {
        val cellStart = styleOffsets.countBefore(cell.start)
        val cellEnd = styleOffsets.countBefore(cell.end)
        val startIndex = cellStart - start
        val stopIndex = cellEnd - start
        if (startIndex < 0 || stopIndex > offsets.size || startIndex >= stopIndex) return null
        val localStart = offsets[startIndex]
        val localEnd = offsets[stopIndex - 1] + 1
        val sourceStart = block.sourceRange?.first ?: return null
        return NovelRichCell(
            paragraph = projectParagraph(cellStart, cellEnd, cell.start, cell.end, styles, styleOffsets),
            sourceRange = sourceStart + localStart until sourceStart + localEnd,
            header = cell.header,
        )
    }

    fun projectParagraph(
        from: Int,
        until: Int,
        styleStart: Int,
        styleEnd: Int,
        styles: NovelStyledText,
        styleOffsets: IntArray,
    ): NovelStyledParagraph {
        val startIndex = from - start
        val stopIndex = until - start
        val localStart = offsets[startIndex]
        val localEnd = offsets[stopIndex - 1] + 1
        val spans = styles.spansIn(styleStart, styleEnd).mapNotNull { span ->
            val spanStart = (styleOffsets.countBefore(span.start) - start).coerceIn(startIndex, stopIndex)
            val spanEnd = (styleOffsets.countBefore(span.end) - start).coerceIn(startIndex, stopIndex)
            if (spanStart == spanEnd) null else span.copy(
                start = offsets[spanStart] - localStart,
                end = offsets[spanEnd - 1] + 1 - localStart,
            )
        }
        return NovelStyledParagraph(block.original.substring(localStart, localEnd), spans, emptyList())
    }
}

private fun NovelDocumentBlock.Text.canRenderStructure(content: String): Boolean {
    val range = sourceRange ?: return false
    return translation == null && inlineImages.isEmpty() && range.first >= 0 &&
        range.last < content.length && range.last - range.first + 1 == original.length &&
        content.regionMatches(range.first, original, 0, original.length)
}

private fun nonWhitespaceOffsets(value: String): IntArray {
    val positions = IntArray(value.length)
    var count = 0
    value.forEachIndexed { index, char -> if (!char.isWhitespace()) positions[count++] = index }
    return positions.copyOf(count)
}

private fun IntArray.countBefore(offset: Int): Int = binarySearch(offset).let { if (it >= 0) it else -it - 1 }
