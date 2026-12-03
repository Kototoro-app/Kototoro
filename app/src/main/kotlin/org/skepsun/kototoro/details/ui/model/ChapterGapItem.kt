package org.skepsun.kototoro.details.ui.model

import org.skepsun.kototoro.list.ui.model.ListModel

/** A divider between two chapters whose numbers skip [missingCount] chapters. */
data class ChapterGapItem(
    val missingCount: Int,
    /** The chapter the gap precedes; keeps the row key stable. */
    val beforeChapterId: Long,
) : ListModel {

    override fun areItemsTheSame(other: ListModel): Boolean =
        other is ChapterGapItem && other.beforeChapterId == beforeChapterId
}
