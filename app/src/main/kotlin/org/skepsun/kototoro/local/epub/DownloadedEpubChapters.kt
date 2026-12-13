package org.skepsun.kototoro.local.epub

import org.skepsun.kototoro.core.db.entity.EpubChapterMappingEntity
import org.skepsun.kototoro.core.model.LocalNovelSource
import org.skepsun.kototoro.parsers.model.ContentChapter

/** 详情页和阅读器按相同的卷顺序展开已下载章节，保留未下载的卷。 */
internal fun List<ContentChapter>.expandDownloadedEpubChapters(
    mappings: List<EpubChapterMappingEntity>,
): List<ContentChapter> {
    if (mappings.isEmpty()) return this
    val byParent = mappings.groupBy { it.parentChapterId }
    return flatMap { chapter ->
        val entries = byParent[chapter.id]
        if (entries == null) {
            listOf(chapter.copy(branch = null))
        } else {
            entries.sortedBy { it.chapterIndex }.map { mapping ->
                ContentChapter(
                    id = mapping.internalChapterId,
                    title = mapping.chapterTitle,
                    number = mapping.chapterIndex.toFloat(),
                    volume = chapter.volume,
                    url = buildEpubChapterUrl(mapping.epubFilePath, mapping.chapterIndex),
                    scanlator = mapping.epubFileName,
                    uploadDate = mapping.createdAt,
                    branch = null,
                    source = LocalNovelSource,
                )
            }
        }
    }
}
