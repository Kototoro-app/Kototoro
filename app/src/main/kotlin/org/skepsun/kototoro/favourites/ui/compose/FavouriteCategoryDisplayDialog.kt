package org.skepsun.kototoro.favourites.ui.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.model.FavouriteCategory
import org.skepsun.kototoro.core.ui.adaptive.TvTextButton
import org.skepsun.kototoro.core.ui.chips.ChoiceChip
import org.skepsun.kototoro.core.ui.chips.ChoiceChipFlow
import org.skepsun.kototoro.favourites.domain.orderCategoriesForPicker
import org.skepsun.kototoro.favourites.ui.container.FavouritesContainerViewModel.CategoryVisibilityState

/**
 * "Which categories does this Space show?" — a display filter, not a data change.
 *
 * Every category is a toggle chip (including the ones hidden from the shelf), filled when the
 * Space shows it. Toggling a chip writes the local Space preference only, so the same
 * category can be shown in one Space and hidden in another while the category itself,
 * its members, backups and sync stay exactly as they were.
 *
 * Categories that hold favourites in this Space come first: a Space over manga sources
 * owns none of the anime categories, and burying the six useful rows under twenty empty
 * ones would hide the actual choice.
 */
@Composable
internal fun FavouriteCategoryDisplayDialog(
    state: CategoryVisibilityState,
    onShownChanged: (categoryId: Long, isShown: Boolean) -> Unit,
    onShowAll: () -> Unit,
    onDismissRequest: () -> Unit,
    spaceTitle: String? = null,
) {
    val orderedCategories = remember(state.categories, state.favouriteCounts) {
        orderCategoriesForPicker(state.categories, state.favouriteCounts)
    }
    // Counts are known: split the chips so the useful ones are not buried under empty ones.
    val splitBySections = state.favouriteCounts.isNotEmpty()
    val (inUse, empty) = remember(orderedCategories, state.favouriteCounts, splitBySections) {
        if (splitBySections) {
            orderedCategories.partition { state.favouriteCounts.getOrDefault(it.id, 0) > 0 }
        } else {
            orderedCategories to emptyList()
        }
    }
    val shownCount = state.categories.count { it.id !in state.hiddenCategoryIds }
    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = {
            Column {
                Text(
                    text = stringResource(R.string.favourite_categories_in_space),
                    style = MaterialTheme.typography.titleMedium,
                )
                val subtitle = stringResource(
                    R.string.space_categories_shown_summary,
                    shownCount,
                    state.categories.size,
                )
                Text(
                    text = if (spaceTitle.isNullOrBlank()) subtitle else "$spaceTitle · $subtitle",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CategoryChipSection(
                    titleRes = if (splitBySections) R.string.space_categories_in_use else null,
                    categories = inUse,
                    state = state,
                    onShownChanged = onShownChanged,
                )
                CategoryChipSection(
                    titleRes = if (splitBySections) R.string.space_categories_empty else null,
                    categories = empty,
                    state = state,
                    onShownChanged = onShownChanged,
                )
            }
        },
        confirmButton = {
            TvTextButton(onClick = onDismissRequest) {
                Text(stringResource(R.string.done))
            }
        },
        dismissButton = if (state.hiddenCategoryIds.isEmpty()) {
            null
        } else {
            {
                TvTextButton(onClick = onShowAll) {
                    Text(stringResource(R.string.show_all_categories))
                }
            }
        },
    )
}

@Composable
private fun CategoryChipSection(
    titleRes: Int?,
    categories: List<FavouriteCategory>,
    state: CategoryVisibilityState,
    onShownChanged: (Long, Boolean) -> Unit,
) {
    if (categories.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (titleRes != null) {
            Text(
                text = stringResource(titleRes),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        ChoiceChipFlow {
            categories.forEach { category ->
                val count = state.favouriteCounts.getOrDefault(category.id, 0)
                val isShown = category.id !in state.hiddenCategoryIds
                ChoiceChip(
                    selected = isShown,
                    onClick = { onShownChanged(category.id, !isShown) },
                    trailingIcon = if (category.isVisibleInLibrary) {
                        null
                    } else {
                        {
                            Icon(
                                painter = painterResource(R.drawable.ic_eye_off),
                                contentDescription = stringResource(R.string.category_hidden_from_shelf),
                                modifier = Modifier.padding(start = 2.dp),
                            )
                        }
                    },
                ) {
                    Text(if (count > 0) "${category.title} · $count" else category.title)
                }
            }
        }
    }
}
