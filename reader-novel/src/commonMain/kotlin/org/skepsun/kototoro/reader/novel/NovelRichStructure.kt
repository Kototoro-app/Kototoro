package org.skepsun.kototoro.reader.novel

/** Optional decorations over the canonical styled text. Offsets are start-inclusive/end-exclusive. */
data class NovelLayoutCell(val start: Int, val end: Int, val header: Boolean)
data class NovelLayoutTable(val rows: List<List<NovelLayoutCell>>)

internal val TABLE_CELL_ELEMENTS = setOf("td", "th")

/** Reads only simple rectangular tables. The legacy text builder remains the sole writer of chapter text. */
internal class NovelHtmlStructure {
    private companion object {
        const val MAX_TABLES = 32
        const val MAX_ROWS = 24
        const val MAX_COLUMNS = 6
        const val MAX_CELL_LENGTH = 200
        const val MAX_DIVIDERS = 128
    }

    private data class OpenCell(val start: Int, val tag: String)

    private val parsed = mutableListOf<NovelLayoutTable>()
    val dividers = mutableListOf<Int>()
    private var tableDepth = 0
    private var invalid = false
    private var rows = mutableListOf<List<NovelLayoutCell>>()
    private var row: MutableList<NovelLayoutCell>? = null
    private var cell: OpenCell? = null

    fun open(name: String, offset: Int, selfClosing: Boolean, simpleCell: Boolean) {
        when {
            name == "hr" && tableDepth == 0 && dividers.size < MAX_DIVIDERS -> dividers += offset
            name == "table" && !selfClosing -> {
                if (tableDepth++ == 0) {
                    invalid = parsed.size >= MAX_TABLES
                    rows = mutableListOf()
                    row = null
                    cell = null
                } else {
                    invalid = true
                }
            }
            tableDepth != 1 || invalid -> Unit
            name == "tr" -> {
                if (row != null || rows.size >= MAX_ROWS || selfClosing) invalid = true
                else row = mutableListOf()
            }
            name in TABLE_CELL_ELEMENTS -> {
                if (!simpleCell || row == null || row!!.size >= MAX_COLUMNS || cell != null || selfClosing) {
                    invalid = true
                } else {
                    cell = OpenCell(offset, name)
                }
            }
            name == "caption" || name == "hr" -> invalid = true
        }
    }

    fun close(name: String, offset: Int) {
        when {
            name == "table" && tableDepth > 0 -> {
                if (--tableDepth == 0 && !invalid && row == null && cell == null &&
                    rows.isNotEmpty() && rows.all { it.size == rows[0].size }
                ) {
                    parsed += NovelLayoutTable(rows.toList())
                }
            }
            tableDepth != 1 || invalid -> Unit
            name in TABLE_CELL_ELEMENTS -> {
                val open = cell
                val currentRow = row
                if (open?.tag != name || currentRow == null || offset - open.start > MAX_CELL_LENGTH) {
                    invalid = true
                } else {
                    currentRow += NovelLayoutCell(open.start, offset, name == "th")
                    cell = null
                }
            }
            name == "tr" -> {
                val currentRow = row
                if (cell != null || currentRow.isNullOrEmpty()) invalid = true
                else {
                    rows += currentRow.toList()
                    row = null
                }
            }
        }
    }

    fun rejectTable() {
        if (tableDepth > 0) invalid = true
    }

    fun tables(text: String): List<NovelLayoutTable> = parsed.mapNotNull { table ->
        // Whitespace before a cell can be written by the tokenizer on its first glyph. Keep it outside the cell.
        val rows = table.rows.map { row ->
            row.map { cell ->
                val raw = text.substring(cell.start.coerceAtMost(text.length), cell.end.coerceAtMost(text.length))
                val body = raw.trim()
                if (body.isEmpty() || body.contains('\n')) return@mapNotNull null
                val start = cell.start + raw.indexOf(body)
                cell.copy(start = start, end = start + body.length)
            }
        }
        NovelLayoutTable(rows)
    }
}
