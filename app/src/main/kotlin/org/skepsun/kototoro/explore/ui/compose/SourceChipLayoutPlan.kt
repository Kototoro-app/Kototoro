package org.skepsun.kototoro.explore.ui.compose

internal data class SourceChipRowSlice(val groupIndex: Int, val start: Int, val end: Int)

internal data class SourceChipLayoutPlan(
    val rows: List<SourceChipRowSlice>,
    val hiddenCount: Int,
    val canToggle: Boolean,
)

internal fun sourceChipCellWidth(width: Int, spacing: Int, columns: Int): Int =
    (width - (columns - 1) * spacing).coerceAtLeast(0) / columns

internal fun sourceChipColumnCount(width: Int, spacing: Int, minCell: Int): Int =
    (3 downTo 2).firstOrNull { sourceChipCellWidth(width, spacing, it) >= minCell } ?: 1

/** Groups begin on a new line. The header toggle never consumes a source slot. */
internal fun planSourceChipRows(
    groupSizes: List<Int>,
    columns: Int,
    collapsedLines: Int,
    expanded: Boolean,
): SourceChipLayoutPlan {
    require(columns in 1..3 && collapsedLines > 0)
    var visible = 0
    val rows = buildList {
        for ((groupIndex, size) in groupSizes.withIndex()) {
            var start = 0
            while (start < size && (expanded || this.size < collapsedLines)) {
                val end = (start + columns).coerceAtMost(size)
                add(SourceChipRowSlice(groupIndex, start, end))
                visible += end - start
                start = end
            }
            if (!expanded && this.size >= collapsedLines) break
        }
    }
    val hidden = groupSizes.sum() - visible
    return SourceChipLayoutPlan(rows, hidden, canToggle = hidden > 0 || rows.size > collapsedLines)
}
