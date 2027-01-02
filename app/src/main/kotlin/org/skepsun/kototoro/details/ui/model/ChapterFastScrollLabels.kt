package org.skepsun.kototoro.details.ui.model

import org.skepsun.kototoro.list.ui.model.ListModel

/** Index in rendered order (after grouping, filtering and sorting), including the optional leading banner. */
internal class ChapterFastScrollLabels(items: List<ListModel>, private val hasBanner: Boolean) {
    // Headers and gaps announce the chapter that follows them. At the very end keep the last visible
    // chapter; if everything is collapsed there is no chapter to announce. Build once, not on each drag.
    private val targets = arrayOfNulls<ChapterListItem>(items.size).apply {
        var next = items.lastOrNull { it is ChapterListItem } as? ChapterListItem
        for (index in items.indices.reversed()) {
            (items[index] as? ChapterListItem)?.let { next = it }
            this[index] = next
        }
    }

    fun chapterAt(layoutIndex: Int): ChapterListItem? {
        if (targets.isEmpty()) return null
        val first = if (hasBanner) 1 else 0
        return targets[(layoutIndex.coerceAtLeast(first) - first).coerceAtMost(targets.lastIndex)]
    }
}

internal fun ChapterListItem.fastScrollLabel(
    unnamed: String,
    formatVolumeChapter: (String, String) -> String,
): String {
    val number = chapter.number.takeIf { it.isFinite() }?.let { chapter.numberString() }
        ?: return chapter.title?.takeIf { it.isNotBlank() } ?: unnamed
    return chapter.volumeString()?.let { formatVolumeChapter(it, number) } ?: number
}
