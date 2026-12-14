package org.skepsun.kototoro.favourites.domain

import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.ui.widgets.ChipModel
import org.skepsun.kototoro.explore.ui.model.BrowseGroupTab
import org.skepsun.kototoro.favourites.domain.library.FavouriteCardRow
import org.skepsun.kototoro.favourites.domain.library.FavouriteLibraryAllCategoryId
import org.skepsun.kototoro.favourites.domain.library.FavouriteMembership
import org.skepsun.kototoro.list.domain.ListFilterOption
import org.skepsun.kototoro.list.ui.model.QuickFilter
import org.skepsun.kototoro.list.ui.model.QuickFilterGroup
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblingStatus

internal fun buildFavoritesQuickFilter(chips: List<ChipModel>): QuickFilter {
    val groupedChips = LinkedHashMap<FavoritesMetaFilterGroup, MutableList<ChipModel>>()
    FavoritesMetaFilterGroup.entries.forEach { groupedChips[it] = mutableListOf() }
    val autoFilters = ArrayList<ChipModel>()
    chips.forEach { chip ->
        val group = (chip.data as? ListFilterOption)?.favoritesMetaFilterGroup()
        if (group == null) {
            autoFilters += chip
        } else {
            groupedChips.getValue(group) += chip
        }
    }
    return QuickFilter(
        items = autoFilters,
        groups = FavoritesMetaFilterGroup.entries.mapNotNull { group ->
            groupedChips.getValue(group).takeIf(List<*>::isNotEmpty)?.let { items ->
                QuickFilterGroup(
                    key = group.name,
                    titleResId = group.titleResId,
                    iconResId = group.iconResId,
                    items = items,
                )
            }
        },
    )
}

/**
 * Whether every work of this category is a video, so the page reads "watching" even outside the
 * anime space and the video group tab (#868). Counts the unfiltered memberships, like the chips do.
 */
internal fun isVideoOnlyCategory(
    categoryId: Long,
    membershipsByCategory: Map<Long, List<FavouriteMembership>>,
    allEntityIds: List<Long>,
    rows: Map<Long, FavouriteCardRow>,
): Boolean {
    val entityIds = if (categoryId == FavouriteLibraryAllCategoryId) {
        allEntityIds
    } else {
        membershipsByCategory[categoryId]?.map(FavouriteMembership::entityId).orEmpty()
    }
    return entityIds.isNotEmpty() && entityIds.all { id ->
        rows[id]?.contentType?.let(BrowseGroupTab.Video::matchesContentType) == true
    }
}

/** Apply chapter wording only in the explicit manga and novel tabs. */
internal fun QuickFilter.forReadingContent(tab: BrowseGroupTab): QuickFilter {
    if (tab != BrowseGroupTab.Content && tab != BrowseGroupTab.Novel) return this
    return copy(items = items.map { chip ->
        if (chip.data == ListFilterOption.Macro.NEW_CHAPTERS) {
            chip.copy(titleResId = R.string.favourites_new_reading_chapters)
        } else chip
    })
}

/** Only relabel chips, preserving the option identity and checked state shared between tabs. */
internal fun QuickFilter.forVideoContent(isVideo: Boolean): QuickFilter {
    if (!isVideo) return this
    return copy(
        items = items.map { chip ->
            if (chip.data == ListFilterOption.Macro.NEW_CHAPTERS) chip.copy(titleResId = R.string.favourites_new_episodes)
            else chip
        },
        groups = groups.map { group ->
            if (group.key == FavoritesMetaFilterGroup.READING_STATUS.name) {
                group.copy(
                    titleResId = R.string.filter_group_watching_status,
                    items = group.items.map { chip ->
                        when ((chip.data as? ListFilterOption.ReadingStatus)?.status) {
                            ScrobblingStatus.READING -> chip.copy(titleResId = R.string.favourites_watching)
                            ScrobblingStatus.RE_READING -> chip.copy(titleResId = R.string.favourites_rewatching)
                            else -> chip
                        }
                    },
                )
            } else {
                group
            }
        },
    )
}

private fun ListFilterOption.favoritesMetaFilterGroup(): FavoritesMetaFilterGroup? = when (this) {
    ListFilterOption.Downloaded,
    ListFilterOption.Macro.NEW_CHAPTERS,
    -> null

    ListFilterOption.Macro.COMPLETED -> FavoritesMetaFilterGroup.READING_STATUS
    ListFilterOption.Macro.NSFW -> FavoritesMetaFilterGroup.CONTENT_RATING
    is ListFilterOption.Tag -> FavoritesMetaFilterGroup.TAGS
    is ListFilterOption.Source -> FavoritesMetaFilterGroup.SOURCES

    is ListFilterOption.PublicationState -> FavoritesMetaFilterGroup.PUBLICATION_STATUS
    is ListFilterOption.ReadingStatus -> FavoritesMetaFilterGroup.READING_STATUS
    is ListFilterOption.Inverted -> if (option == ListFilterOption.Macro.NSFW) {
        FavoritesMetaFilterGroup.CONTENT_RATING
    } else {
        null
    }
    is ListFilterOption.Branch,
    is ListFilterOption.Favorite,
    ListFilterOption.Macro.FAVORITE,
    -> null
}

private enum class FavoritesMetaFilterGroup(
    val titleResId: Int,
    val iconResId: Int,
) {
    READING_STATUS(R.string.filter_group_reading_status, R.drawable.ic_state_finished),
    PUBLICATION_STATUS(R.string.filter_group_publication_status, R.drawable.ic_state_ongoing),
    CONTENT_RATING(R.string.filter_group_content_rating, R.drawable.ic_nsfw),
    TAGS(R.string.tags, R.drawable.ic_tag),
    SOURCES(R.string.source, R.drawable.ic_web),
}
