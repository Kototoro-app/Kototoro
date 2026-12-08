package org.skepsun.kototoro.history.ui

import org.skepsun.kototoro.list.ui.model.CollapsibleListHeader
import org.skepsun.kototoro.list.ui.model.ContentListModel
import org.skepsun.kototoro.list.ui.model.ListModel

/**
 * The history list before folding: [leading] rows (filters, banners, empty state), then the groups. Folding only
 * affects what is drawn; [cards] stays the whole filtered result, which selection actions work on.
 */
internal data class HistoryListing(
    val leading: List<ListModel>,
    val sections: List<HistorySection> = emptyList(),
) {
    val cards: List<ContentListModel>
        get() = sections.flatMap { it.cards }
}

internal data class HistorySection(
    /** A fixed header, a [CollapsibleListHeader] for a foldable period, or null without grouping. */
    val header: ListModel?,
    val cards: List<ContentListModel>,
)

internal fun HistoryListing.toListModels(collapsedIds: Set<String>): List<ListModel> = buildList {
    addAll(leading)
    for (section in sections) {
        val header = section.header
        if (header is CollapsibleListHeader) {
            val isExpanded = !header.isCollapsible || header.groupId !in collapsedIds
            add(header.copy(isExpanded = isExpanded))
            if (isExpanded) addAll(section.cards)
        } else {
            header?.let(::add)
            addAll(section.cards)
        }
    }
}
