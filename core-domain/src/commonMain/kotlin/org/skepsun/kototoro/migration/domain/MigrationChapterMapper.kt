package org.skepsun.kototoro.migration.domain

/**
 * Maps chapters of the old entry to chapters of the new one. A chapter keeps its branch
 * when the new entry has it, otherwise it lands in the new entry's largest branch; inside
 * the branch the same volume and positive number wins, then the same position (clamped).
 * Strict mapping drops the positional/end fallback and only accepts a reliable identity.
 */
object MigrationChapterMapper {

    fun map(old: List<MigrationChapter>, new: List<MigrationChapter>, strict: Boolean = false): Map<Long, Long> {
        if (old.isEmpty() || new.isEmpty()) return emptyMap()
        val newByBranch = new.groupBy { it.branch }
        val fallback = largestBranch(newByBranch)
        val oldByBranch = old.groupBy { it.branch }
        val result = HashMap<Long, Long>(old.size)
        for ((branch, oldChapters) in oldByBranch) {
            val target = newByBranch[branch] ?: fallback
            oldChapters.forEachIndexed { index, chapter ->
                val mapped = if (strict) {
                    strictMatch(oldChapters, target, chapter, index)
                } else {
                    val byNumber = if (chapter.number > 0f) {
                        target.firstOrNull { it.volume == chapter.volume && it.number == chapter.number }
                    } else {
                        null
                    }
                    byNumber ?: target.getOrNull(index) ?: target.last()
                }
                if (mapped != null) result[chapter.id] = mapped.id
            }
        }
        return result
    }

    fun idAtIndex(new: List<MigrationChapter>, index: Int): Long? {
        if (new.isEmpty()) return null
        val branch = largestBranch(new.groupBy { it.branch })
        return (branch.getOrNull(index) ?: branch.last()).id
    }

    private fun largestBranch(byBranch: Map<String?, List<MigrationChapter>>): List<MigrationChapter> =
        byBranch.values.maxBy { it.size }

    private fun strictMatch(
        oldBranch: List<MigrationChapter>,
        target: List<MigrationChapter>,
        chapter: MigrationChapter,
        index: Int,
    ): MigrationChapter? {
        if (chapter.number > 0f) {
            target.firstOrNull { it.volume == chapter.volume && it.number == chapter.number }?.let { return it }
            // Different sources often number volumes differently; a number unique on both sides still identifies one chapter.
            if (oldBranch.count { it.number == chapter.number } == 1 &&
                target.count { it.number == chapter.number } == 1
            ) {
                return target.firstOrNull { it.number == chapter.number }
            }
            return null
        }
        if (oldBranch.size != target.size) return null
        return target.getOrNull(index)
    }
}
