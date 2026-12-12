package org.skepsun.kototoro.details.ui.model

import org.skepsun.kototoro.details.ui.model.ChapterListItem.Companion.FLAG_BOOKMARKED
import org.skepsun.kototoro.details.ui.model.ChapterListItem.Companion.FLAG_CURRENT
import org.skepsun.kototoro.details.ui.model.ChapterListItem.Companion.FLAG_DOWNLOADED
import org.skepsun.kototoro.details.ui.model.ChapterListItem.Companion.FLAG_GRID
import org.skepsun.kototoro.details.ui.model.ChapterListItem.Companion.FLAG_NEW
import org.skepsun.kototoro.details.ui.model.ChapterListItem.Companion.FLAG_UNREAD
import org.skepsun.kototoro.parsers.model.ContentChapter
import kotlin.experimental.or

fun ContentChapter.toListItem(
    isCurrent: Boolean,
    isUnread: Boolean,
    isNew: Boolean,
    isDownloaded: Boolean,
    isBookmarked: Boolean,
    isGrid: Boolean,
    isDimmed: Boolean = !isUnread,
): ChapterListItem {
    var flags: Byte = 0
    if (isCurrent) flags = flags or FLAG_CURRENT
    if (isUnread) flags = flags or FLAG_UNREAD
    if (isNew) flags = flags or FLAG_NEW
    if (isBookmarked) flags = flags or FLAG_BOOKMARKED
    if (isDownloaded) flags = flags or FLAG_DOWNLOADED
    if (isGrid) flags = flags or FLAG_GRID
    return ChapterListItem(
        chapter = this,
        flags = flags,
        isDimmed = isDimmed,
    )
}

internal fun List<ChapterListItem>.withVideoDownloads(
    indexedUris: Map<Long, String>,
    downloadedOnly: Boolean,
): List<ChapterListItem> {
    if (indexedUris.isEmpty()) return this
    return mapNotNull { item ->
        val uri = indexedUris[item.chapter.id]
        when {
            uri != null -> item.copy(flags = item.flags or FLAG_DOWNLOADED, videoStatsUri = uri)
            downloadedOnly && !item.isDownloaded -> null
            else -> item
        }
    }
}
