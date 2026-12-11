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

private val SourceRowChoices = listOf(1, 2, 3, 4, 6, 8, 12, AppSettings.EXPLORE_SOURCE_ROWS_ALL)

/**
 * Display-options row for the Explore source chips: how many rows show before the rest collapse into "+N".
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ExploreSourceRowsOption(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val settings = remember(context.applicationContext) { AppSettings(context.applicationContext) }
    val rows by settings.observeAsState(AppSettings.KEY_EXPLORE_SOURCE_ROWS) { exploreSourceRows }
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = stringResource(R.string.explore_source_rows),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = stringResource(R.string.explore_source_rows_summary),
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
