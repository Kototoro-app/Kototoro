package org.skepsun.kototoro.list.ui.compose

import androidx.annotation.StringRes
import org.skepsun.kototoro.R
import org.skepsun.kototoro.list.domain.ListSortOrder
import org.skepsun.kototoro.list.domain.titleResId

/** Presentation-only grouping; stored sort orders and their comparator semantics stay intact. */
internal data class ListSortOption(
    @param:StringRes val titleResId: Int,
    val ascending: ListSortOrder? = null,
    val descending: ListSortOrder? = null,
) {
    fun contains(order: ListSortOrder?) = order != null && (order == ascending || order == descending)

    fun orderFor(isDescending: Boolean): ListSortOrder = checkNotNull(
        if (isDescending) descending ?: ascending else ascending ?: descending,
    )
}

internal fun listSortOptions(
    orders: List<ListSortOrder>,
    videoSortLabels: Boolean = false,
): List<ListSortOption> = orders.map { order ->
    when (order) {
        ListSortOrder.NEWEST, ListSortOrder.OLDEST -> ListSortOption(
            R.string.sort_by_added_date, ListSortOrder.OLDEST, ListSortOrder.NEWEST,
        )
        ListSortOrder.ALPHABETIC, ListSortOrder.ALPHABETIC_REVERSE -> ListSortOption(
            R.string.sort_by_title, ListSortOrder.ALPHABETIC, ListSortOrder.ALPHABETIC_REVERSE,
        )
        ListSortOrder.PROGRESS, ListSortOrder.UNREAD -> ListSortOption(
            R.string.progress, ListSortOrder.UNREAD, ListSortOrder.PROGRESS,
        )
        ListSortOrder.UNREAD_CHAPTERS, ListSortOrder.UNREAD_CHAPTERS_ASC -> ListSortOption(
            order.sortTitleResId(videoSortLabels),
            ListSortOrder.UNREAD_CHAPTERS_ASC, ListSortOrder.UNREAD_CHAPTERS,
        )
        ListSortOrder.LAST_READ, ListSortOrder.LONG_AGO_READ -> ListSortOption(
            if (videoSortLabels) R.string.favourites_last_watched else R.string.sort_by_last_read,
            ListSortOrder.LONG_AGO_READ, ListSortOrder.LAST_READ,
        )
        ListSortOrder.RATING -> ListSortOption(R.string.sort_by_rating, descending = order)
        else -> ListSortOption(order.sortTitleResId(videoSortLabels), descending = order)
    }.let { option ->
        option.copy(
            ascending = option.ascending?.takeIf { it in orders },
            descending = option.descending?.takeIf { it in orders },
        )
    }
}.distinct()

@StringRes
internal fun ListSortOrder.sortTitleResId(videoSortLabels: Boolean): Int {
    if (!videoSortLabels) return titleResId
    return when (this) {
        ListSortOrder.UNREAD -> R.string.favourites_unwatched
        ListSortOrder.NEW_CHAPTERS -> R.string.favourites_new_episodes
        ListSortOrder.LAST_READ -> R.string.favourites_last_watched
        ListSortOrder.LONG_AGO_READ -> R.string.favourites_previously_watched
        ListSortOrder.UNREAD_CHAPTERS, ListSortOrder.UNREAD_CHAPTERS_ASC -> R.string.favourites_episodes_left
        else -> titleResId
    }
}
