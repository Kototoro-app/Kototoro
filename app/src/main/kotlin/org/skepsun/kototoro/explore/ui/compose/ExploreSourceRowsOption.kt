package org.skepsun.kototoro.explore.ui.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.observeAsState
import org.skepsun.kototoro.core.ui.adaptive.tvFocusable
import org.skepsun.kototoro.core.ui.edition.LocalUiEditionPolicy

private val SourceRowChoices = listOf(1, 2, 3, 4, 6, 8, 12, AppSettings.EXPLORE_SOURCE_ROWS_ALL)

internal data class ExploreSourceOptionsVisibility(
    val showSourceLayoutChoice: Boolean,
    val showCategoryLayoutChoice: Boolean,
    val showSourceRowsChoice: Boolean,
)

internal fun resolveExploreSourceOptionsVisibility(
    isPureEdition: Boolean,
    isGridMode: Boolean,
): ExploreSourceOptionsVisibility = ExploreSourceOptionsVisibility(
    showSourceLayoutChoice = !isPureEdition && isGridMode,
    showCategoryLayoutChoice = !isPureEdition,
    showSourceRowsChoice = true,
)

/** Browse layout choices and the row limit shared by tiles and pills. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ExploreSourceRowsOption(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val isPureEdition = LocalUiEditionPolicy.current.isPureEdition
    val settings = remember(context.applicationContext) { AppSettings(context.applicationContext) }
    val rows by settings.observeAsState(AppSettings.KEY_EXPLORE_SOURCE_ROWS) { exploreSourceRows }
    val grid by settings.observeAsState(AppSettings.KEY_LIST_MODE_BROWSE) { browseListMode.isGrid }
    val pills by settings.observeAsState(AppSettings.KEY_EXPLORE_SOURCE_PILLS) { exploreSourcePills }
    val stacked by settings.observeAsState(AppSettings.KEY_EXPLORE_STACK_CATEGORIES) { exploreStackCategories }
    val visibility = remember(isPureEdition, grid) {
        resolveExploreSourceOptionsVisibility(
            isPureEdition = isPureEdition,
            isGridMode = grid,
        )
    }
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (visibility.showSourceLayoutChoice) {
            LayoutChoice(
                stringResource(R.string.explore_source_layout),
                stringResource(R.string.explore_source_icons),
                stringResource(R.string.explore_source_pills),
                pills,
            ) { settings.exploreSourcePills = it }
        }
        if (visibility.showCategoryLayoutChoice) {
            LayoutChoice(
                stringResource(R.string.explore_category_layout),
                stringResource(R.string.explore_category_tabs),
                stringResource(R.string.explore_category_rows),
                stacked,
            ) { settings.exploreStackCategories = it }
        }
        if (visibility.showSourceRowsChoice) {
            Text(
                text = stringResource(R.string.explore_source_rows),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = stringResource(
                    if (isPureEdition) {
                        R.string.pure_explore_source_rows_summary
                    } else {
                        R.string.explore_source_rows_summary
                    },
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(
                modifier = Modifier.padding(top = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                SourceRowChoices.forEach { choice ->
                    FilterChip(
                        selected = choice == rows,
                        onClick = { settings.exploreSourceRows = choice },
                        label = {
                            Text(
                                if (choice == AppSettings.EXPLORE_SOURCE_ROWS_ALL) {
                                    stringResource(R.string.explore_source_rows_all)
                                } else {
                                    choice.toString()
                                },
                            )
                        },
                        shape = CircleShape,
                        modifier = Modifier.tvFocusable(shape = CircleShape, addFocusTarget = false),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LayoutChoice(
    title: String,
    first: String,
    second: String,
    secondSelected: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Text(title, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(first, second).forEachIndexed { index, label ->
            FilterChip(
                selected = secondSelected == (index == 1),
                onClick = { onChange(index == 1) },
                label = { Text(label) },
                shape = CircleShape,
                modifier = Modifier.tvFocusable(shape = CircleShape, addFocusTarget = false),
            )
        }
    }
}
