package org.skepsun.kototoro.migration.domain

import org.skepsun.kototoro.core.db.entity.ChapterEntity
import org.skepsun.kototoro.history.data.HistoryEntity

/**
 * Keeps a preserved target history pointing into the target's new chapter list after a migration
 * overwrote that list. Only chapter references change: timestamps, progress and page positions stay
 * untouched so a preserved record is not treated as a new reading event.
 */
object HistoryChapterRemap {

    /**
     * Remaps [history] from [oldTargetChapters] to [newTargetChapters]. A chapter reference that
     * already exists in the new list is kept as is, including an EPUB internal chapter whose
     * [HistoryEntity.chapterId] is not listed while its [HistoryEntity.parentChapterId] is. When the
     * reference cannot be found, strict mapping is tried first and the positional fallback second.
     * A reference absent from the old list cannot be identified and is kept unchanged.
     */
    fun remap(
        history: HistoryEntity,
        oldTargetChapters: List<ChapterEntity>,
        newTargetChapters: List<ChapterEntity>,
    ): HistoryEntity {
        val newIds = newTargetChapters.mapTo(HashSet()) { it.chapterId }
        val oldChapters = oldTargetChapters.toMigrationChapters()
        val newChapters = newTargetChapters.toMigrationChapters()
        val oldIds = oldChapters.mapTo(HashSet()) { it.id }
        val strict by lazy { MigrationChapterMapper.map(oldChapters, newChapters, strict = true) }
        val loose by lazy { MigrationChapterMapper.map(oldChapters, newChapters) }
        fun mapped(id: Long): Long? = if (id in oldIds) strict[id] ?: loose[id] else null

        val parent = history.parentChapterId
        val chapterReferenceValid = history.chapterId in newIds || parent?.let { it in newIds } == true
        val chapterId = if (chapterReferenceValid) history.chapterId else mapped(history.chapterId) ?: history.chapterId
        val parentChapterId = when {
            parent == null || chapterReferenceValid -> parent
            else -> mapped(parent) ?: parent
        }
        val furthestChapterId = when {
            history.furthestChapterId == 0L || history.furthestChapterId in newIds -> history.furthestChapterId
            else -> mapped(history.furthestChapterId) ?: history.furthestChapterId
        }
        if (chapterId == history.chapterId && parentChapterId == history.parentChapterId &&
            furthestChapterId == history.furthestChapterId
        ) {
            return history
        }
        return history.copy(
            chapterId = chapterId,
            parentChapterId = parentChapterId,
            furthestChapterId = furthestChapterId,
        )
    }

    private fun List<ChapterEntity>.toMigrationChapters() = map { chapter ->
        MigrationChapter(
            id = chapter.chapterId,
            volume = chapter.volume,
            number = chapter.number,
            branch = chapter.branch,
            uploadDate = chapter.uploadDate,
        )
    }
}
