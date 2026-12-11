package org.skepsun.kototoro.explore.ui.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.skepsun.kototoro.core.ui.adaptive.tvFocusable

/** One tab of [ExploreCategoryTabs]: a tracking-site list such as Popular or Top Rated. */
internal data class ExploreCategoryTab(
    val id: String,
    val title: String,
)

/**
 * A single row of chips that switches which tracking-site list the Explore page shows below it, instead of
 * stacking one titled rail per list.
 */
@Composable
internal fun ExploreCategoryTabs(
    tabs: List<ExploreCategoryTab>,
    selectedId: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(horizontal = 2.dp),
    ) {
        items(tabs, key = { it.id }) { tab ->
            FilterChip(
                selected = tab.id == selectedId,
                onClick = { onSelect(tab.id) },
                label = {
                    Text(
                        text = tab.title,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                    )
                },
                shape = CircleShape,
                modifier = Modifier.tvFocusable(shape = CircleShape, addFocusTarget = false),
            )
        }
    }
}
