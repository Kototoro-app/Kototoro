package org.skepsun.kototoro.scrobbling.common.ui.config

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.ui.adaptive.TvTextButton

@Composable
internal fun BulkTrackerLinkDialog(
    favouriteIds: Set<Long>,
    onDismiss: () -> Unit,
    viewModel: BulkTrackerLinkViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val preview = state as? BulkTrackerLinkState.Preview
    // Pairs found through a link the user already confirmed start ticked; title matches do not.
    var selected by remember(preview) {
        mutableStateOf(preview?.matches.orEmpty().filter { it.viaSiteLink }.toSet())
    }
    var choosingPersonalLibrary by rememberSaveable { mutableStateOf(false) }
    val applying = state == BulkTrackerLinkState.Applying
    val dismiss: () -> Unit = {
        if (!applying) {
            viewModel.reset()
            onDismiss()
        }
    }

    val back: () -> Unit = {
        if (!applying) {
            if (state == BulkTrackerLinkState.ChooseService) choosingPersonalLibrary = false
            viewModel.reset()
        }
    }

    AlertDialog(
        onDismissRequest = if (choosingPersonalLibrary) back else dismiss,
        title = {
            val title = if (choosingPersonalLibrary) {
                R.string.bulk_tracker_personal_library
            } else {
                R.string.bulk_tracker_link_title
            }
            Text(stringResource(title))
        },
        text = {
            when (val page = state) {
                BulkTrackerLinkState.ChooseService -> {
                    val services = viewModel.services()
                    if (choosingPersonalLibrary) {
                        LazyColumn(Modifier.heightIn(max = 380.dp)) {
                            item { Text(stringResource(R.string.bulk_tracker_choose)) }
                            items(services) { service ->
                                TvTextButton(onClick = { viewModel.preview(service, favouriteIds) }) {
                                    Text(stringResource(service.titleResId))
                                }
                            }
                        }
                    } else {
                        Column {
                            LazyColumn(Modifier.heightIn(max = 300.dp)) {
                                item { Text(stringResource(R.string.bulk_tracker_public)) }
                                items(viewModel.publicSites()) { service ->
                                    TvTextButton(onClick = { viewModel.search(service, favouriteIds) }) {
                                        Text(stringResource(service.titleResId))
                                    }
                                }
                            }
                            if (services.isNotEmpty()) {
                                TvTextButton(onClick = { choosingPersonalLibrary = true }) {
                                    Text(stringResource(R.string.bulk_tracker_personal_library))
                                }
                            }
                        }
                    }
                }
                BulkTrackerLinkState.Finding -> Text(stringResource(R.string.bulk_tracker_finding))
                BulkTrackerLinkState.Syncing -> Text(stringResource(R.string.bulk_tracker_syncing))
                BulkTrackerLinkState.Applying -> Text(stringResource(R.string.bulk_tracker_applying))
                is BulkTrackerLinkState.Finished -> Text(
                    stringResource(R.string.bulk_tracker_result, page.linked, page.requested),
                )
                BulkTrackerLinkState.Failed -> Text(stringResource(R.string.error_occurred))
                is BulkTrackerLinkState.Preview -> {
                    val libraryText = if (page.catalog != null) {
                        stringResource(R.string.bulk_tracker_stats, page.catalog.searched, page.catalog.failed, page.catalog.remaining.size)
                    } else pluralStringResource(
                        R.plurals.bulk_tracker_unbound_entries, page.unboundEntries, page.unboundEntries,
                    )
                    if (page.matches.isEmpty()) {
                        Text(libraryText + "\n\n" + stringResource(if (page.catalog == null) R.string.bulk_tracker_no_matches else R.string.bulk_tracker_empty))
                    } else {
                        LazyColumn(Modifier.heightIn(max = 380.dp)) {
                            item {
                                Text(stringResource(R.string.bulk_tracker_review, stringResource(page.service.titleResId)))
                                Text(libraryText, style = MaterialTheme.typography.bodySmall)
                                val allSelected = selected.size == page.matches.size
                                TvTextButton(onClick = {
                                    selected = if (allSelected) emptySet() else page.matches.toSet()
                                }) {
                                    Text(stringResource(if (allSelected) R.string.deselect_all else R.string.select_all))
                                }
                            }
                            items(page.matches, key = { it.localId }) { pair ->
                                val checked = pair in selected
                                Row(
                                    modifier = Modifier.fillMaxWidth().toggleable(
                                        value = checked,
                                        role = Role.Checkbox,
                                        onValueChange = { selected = if (it) selected + pair else selected - pair },
                                    ).padding(vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Checkbox(checked = checked, onCheckedChange = null)
                                    Column(Modifier.padding(start = 12.dp)) {
                                        Text(pair.localTitle)
                                        Text(
                                            text = stringResource(
                                                R.string.bulk_tracker_pair_detail, pair.source, pair.remoteTitle, pair.target.targetId,
                                            ),
                                            style = MaterialTheme.typography.bodySmall,
                                        )
                                        if (pair.viaSiteLink) {
                                            Text(
                                                text = stringResource(R.string.bulk_tracker_via_link),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.primary,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (preview != null && preview.matches.isNotEmpty()) {
                TvTextButton(
                    enabled = selected.isNotEmpty(),
                    onClick = { viewModel.apply(preview, favouriteIds, selected) },
                ) {
                    Text(stringResource(R.string.bulk_tracker_apply, selected.size))
                }
            }
        },
        dismissButton = {
            if (!applying) {
                Row {
                    val current = preview ?: (state as? BulkTrackerLinkState.Finished)?.next
                    val batch = current?.catalog
                    if (current != null && batch != null && batch.remaining.isNotEmpty() && selected.isEmpty()) {
                        TvTextButton(onClick = { viewModel.search(current.service, favouriteIds, batch) }) {
                            Text(stringResource(R.string.bulk_tracker_next))
                        }
                    } else if (preview != null && preview.catalog == null) {
                        TvTextButton(onClick = { viewModel.syncAndPreview(preview.service, favouriteIds) }) {
                            Text(stringResource(R.string.bulk_tracker_sync))
                        }
                    }
                    TvTextButton(onClick = if (choosingPersonalLibrary) back else dismiss) {
                        Text(stringResource(if (choosingPersonalLibrary) R.string.back else R.string.close))
                    }
                }
            }
        },
    )
}
