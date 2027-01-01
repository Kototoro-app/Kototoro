package org.skepsun.kototoro.explore.data

import androidx.annotation.StringRes
import org.skepsun.kototoro.R
import org.skepsun.kototoro.sourcescore.domain.SourceQualityOrder

internal val SourcesSortOrder.qualityOrder: SourceQualityOrder?
    get() = when (this) {
        SourcesSortOrder.RECOMMENDED -> SourceQualityOrder.RECOMMENDED
        SourcesSortOrder.COMMUNITY_POPULARITY -> SourceQualityOrder.COMMUNITY_POPULARITY
        SourcesSortOrder.STABILITY -> SourceQualityOrder.STABILITY
        else -> null
    }

/** UI label of a sort order. The enum itself lives in :core-db and carries no Android resource ids. */
val SourcesSortOrder.titleResId: Int
    @StringRes get() = when (this) {
        SourcesSortOrder.ALPHABETIC -> R.string.by_name
        SourcesSortOrder.POPULARITY -> R.string.source_sort_library_count
        SourcesSortOrder.COMMUNITY_POPULARITY -> R.string.source_sort_community_popularity
        SourcesSortOrder.STABILITY -> R.string.source_sort_stability
        SourcesSortOrder.MANUAL -> R.string.manual
        SourcesSortOrder.LAST_USED -> R.string.last_used
        SourcesSortOrder.RECOMMENDED -> R.string.source_sort_recommended
    }
