package org.skepsun.kototoro.favourites.ui.compose

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.model.FavouriteCategory
import org.skepsun.kototoro.core.ui.adaptive.TvTextButton
import org.skepsun.kototoro.favourites.domain.orderCategoriesForPicker
import org.skepsun.kototoro.favourites.ui.container.FavouritesContainerViewModel.CategoryVisibilityState

/**
 * "Which categories does this Space show?" — a display filter, not a data change.
 *
 * Every category is listed (including the ones hidden from the shelf), checked when the
 * Space shows it. Toggling a box writes the local Space preference only, so the same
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
    // Counts are known: split the list so the useful rows are not buried under empty ones.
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
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(stringResource(R.string.favourite_categories_in_space))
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
            LazyColumn(modifier = Modifier.heightIn(max = 440.dp)) {
                item {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.favourite_categories_in_space_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        )
                    }
                }
                categorySection(
                    titleRes = if (splitBySections) R.string.space_categories_in_use else null,
                    categories = inUse,
                    state = state,
                    onShownChanged = onShownChanged,
                )
                categorySection(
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

private fun androidx.compose.foundation.lazy.LazyListScope.categorySection(
    titleRes: Int?,
    categories: List<FavouriteCategory>,
    state: CategoryVisibilityState,
    onShownChanged: (Long, Boolean) -> Unit,
) {
    if (categories.isEmpty()) return
    if (titleRes != null) {
        item(key = "section-$titleRes") {
            Text(
                text = stringResource(titleRes),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = 8.dp, bottom = 2.dp),
            )
        }
    }
    items(categories, key = { it.id }) { category ->
        CategoryShownRow(
            category = category,
            favouriteCount = state.favouriteCounts.getOrDefault(category.id, 0),
            isShown = category.id !in state.hiddenCategoryIds,
            onShownChanged = { onShownChanged(category.id, it) },
        )
    }
}

@Composable
private fun CategoryShownRow(
    category: FavouriteCategory,
    favouriteCount: Int,
    isShown: Boolean,
    onShownChanged: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onShownChanged(!isShown) }
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = category.title,
            style = MaterialTheme.typography.bodyLarge,
            color = if (isShown) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.weight(1f, fill = false),
        )
        if (!category.isVisibleInLibrary) {
            Spacer(modifier = Modifier.width(6.dp))
            Icon(
                painter = painterResource(R.drawable.ic_eye_off),
                contentDescription = stringResource(R.string.category_hidden_from_shelf),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(modifier = Modifier.weight(1f))
        if (favouriteCount > 0) {
            Surface(
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
            ) {
                Text(
                    text = favouriteCount.toString(),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
        }
        Switch(checked = isShown, onCheckedChange = onShownChanged)
    }
}
