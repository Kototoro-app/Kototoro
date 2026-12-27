package org.skepsun.kototoro.reader.translate.domain

/**
 * The reading order of blocks of text on a page, shared by Android and iOS: rows from the top, each read in the
 * direction of [sourceLang] (right to left for Japanese and the right-to-left scripts).
 *
 * Group by a fixed row anchor so a staircase of offset boxes cannot join two rows.
 */
fun <T> orderOcrRows(
    items: List<T>,
    sourceLang: String,
    centerX: (T) -> Int,
    centerY: (T) -> Int,
    height: (T) -> Int,
): List<T> {
    return orderOcrRowsByFloat(
        items = items,
        sourceLang = sourceLang,
        centerX = { centerX(it).toFloat() },
        centerY = { centerY(it).toFloat() },
        height = { height(it).toFloat() },
    )
}

/** The same rule for normalized coordinates, where boxes are fractions of the page instead of whole pixels. */
fun <T> orderOcrRowsByFloat(
    items: List<T>,
    sourceLang: String,
    centerX: (T) -> Float,
    centerY: (T) -> Float,
    height: (T) -> Float,
): List<T> {
    if (items.size < 2) return items
    val rtl = when (sourceLang.substringBefore('-').lowercase()) {
        "ar", "fa", "he", "ur", "ja" -> true
        else -> false
    }
    val byX = if (rtl) compareByDescending(centerX) else compareBy(centerX)
    val rows = items.sortedBy(centerY)
    return buildList {
        var start = 0
        while (start < rows.size) {
            val anchor = rows[start]
            var end = start + 1
            while (end < rows.size) {
                val item = rows[end]
                if (centerY(item) - centerY(anchor) > minOf(height(anchor), height(item)) * 0.4f) break
                end++
            }
            addAll(rows.subList(start, end).sortedWith(byX))
            start = end
        }
    }
}
