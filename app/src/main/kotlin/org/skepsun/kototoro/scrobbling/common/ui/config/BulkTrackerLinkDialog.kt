package org.skepsun.kototoro.scrobbling.common.ui.config

import org.skepsun.kototoro.tracking.discovery.domain.AndroidTrackerTitles

import androidx.compose.runtime.produceState
import org.skepsun.kototoro.scrobbling.common.ui.catalogLabel
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import androidx.lifecycle.HasDefaultViewModelProviderFactory
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.ui.adaptive.TvTextButton
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService

// Both favourites entry points share this boundary. An Activity can survive while the dialog and
// its selected IDs do not; its normal ViewModelStore would retain the previous search and review.
internal class BulkTrackerDialogSession(parent: HasDefaultViewModelProviderFactory) :
    ViewModelStoreOwner,
    HasDefaultViewModelProviderFactory by parent {
    override val viewModelStore = ViewModelStore()

    fun close() = viewModelStore.clear()
}

@Composable
internal fun BulkTrackerLinkDialog(favouriteIds: Set<Long>, onDismiss: () -> Unit) {
    val parent = requireNotNull(LocalViewModelStoreOwner.current) as HasDefaultViewModelProviderFactory
    key(favouriteIds) {
        val session = remember(parent) { BulkTrackerDialogSession(parent) }
        DisposableEffect(session) {
            onDispose { session.close() }
        }
        BulkTrackerLinkDialogContent(favouriteIds, onDismiss, hiltViewModel(viewModelStoreOwner = session))
    }
}

@Composable
private fun BulkTrackerLinkDialogContent(
    favouriteIds: Set<Long>,
    onDismiss: () -> Unit,
    viewModel: BulkTrackerLinkViewModel,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val personal = state as? BulkTrackerLinkState.Preview
    val finished = state as? BulkTrackerLinkState.Finished
    val catalogue = state as? BulkTrackerLinkState.Catalogue ?: finished?.next
    val wantedSites = viewModel.publicSites().associateBy { it.id }
    val eligibility by produceState<Result<Map<ScrobblerService, Int>>?>(null, viewModel, favouriteIds) {
        value = runCatchingCancellable { viewModel.eligibleCounts(favouriteIds) }
    }
    val counts = eligibility?.getOrNull().orEmpty()
    var personalSelection by remember(personal) {
        mutableStateOf(personal?.matches.orEmpty().filter { it.viaSiteLink }.toSet())
    }
    var publicSelection by remember { mutableStateOf(emptySet<String>()) }
    var chosenSites by remember { mutableStateOf(emptySet<ScrobblerService>()) }
    var choosingPersonalLibrary by rememberSaveable { mutableStateOf(false) }
    val validPublicSelection = catalogue?.review?.selected(publicSelection).orEmpty()
    val searching = state as? BulkTrackerLinkState.Searching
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

    val cancelOrDismiss: () -> Unit = when {
        searching != null -> viewModel::cancelSearch
        choosingPersonalLibrary -> back
        else -> dismiss
    }
    AlertDialog(
        onDismissRequest = cancelOrDismiss,
        title = {
            val title = if (choosingPersonalLibrary) R.string.bulk_tracker_personal_library
                else R.string.bulk_tracker_link_title
            Text(stringResource(title))
        },
        text = {
            when {
                catalogue != null -> LazyColumn(Modifier.heightIn(max = 380.dp)) {
                    if (finished != null) item {
                        Text(stringResource(R.string.bulk_tracker_result, finished.linked, finished.requested))
                    }
                    if (catalogue.failed) item { Text(stringResource(R.string.error_occurred)) }
                    val groups = catalogue.review.matches.groupBy { it.work.id }
                    if (groups.isEmpty() && finished == null) {
                        item { Text(stringResource(R.string.bulk_tracker_empty)) }
                    }
                    if (groups.isNotEmpty()) {
                        item {
                            val keys = catalogue.review.matches.mapTo(hashSetOf()) { it.key }
                            val all = publicSelection.containsAll(keys)
                            TvTextButton(onClick = { publicSelection = if (all) emptySet() else keys }) {
                                Text(stringResource(if (all) R.string.deselect_all else R.string.select_all))
                            }
                        }
                    }
                    groups.forEach { (id, candidates) ->
                        item(key = "work:$id") {
                            Text(candidates.first().work.title, style = MaterialTheme.typography.titleSmall)
                        }
                        items(candidates, key = { it.key }) { match ->
                            val site = wantedSites.getValue(match.item.service)
                            TrackerChoiceRow(checked = match.key in publicSelection, toggle = {
                                publicSelection = if (it) publicSelection + match.key else publicSelection - match.key
                            }) {
                                Text(stringResource(site.titleResId))
                                Text(
                                    "${AndroidTrackerTitles.displayCached(match.item.title, match.item.titleVariantsJson)} (#${match.item.remoteId})",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    }
                    catalogue.review.sites.forEach { (id, page) ->
                        val site = wantedSites.getValue(id)
                        item(key = "site:$id") {
                            Text(stringResource(site.titleResId), style = MaterialTheme.typography.titleSmall)
                            Text(
                                stringResource(R.string.bulk_tracker_stats, page.searched, page.failed, page.remaining.size),
                                style = MaterialTheme.typography.bodySmall,
                            )
                            if (page.remaining.isNotEmpty()) {
                                TvTextButton(onClick = { viewModel.search(setOf(site), favouriteIds, catalogue) }) {
                                    Text(stringResource(R.string.bulk_tracker_next_site, stringResource(site.titleResId)))
                                }
                            }
                        }
                    }
                    if (catalogue.failed && catalogue.review.sites.isEmpty()) item {
                        TvTextButton(onClick = { viewModel.search(chosenSites, favouriteIds) }) {
                            Text(stringResource(R.string.bulk_tracker_search_sites))
                        }
                    }
                }
                state == BulkTrackerLinkState.ChooseService -> {
                    val services = viewModel.services().filter { it in counts }
                    if (eligibility == null) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    } else if (eligibility?.isFailure == true) {
                        Text(stringResource(R.string.error_occurred))
                    } else if (counts.isEmpty()) {
                        Text(stringResource(R.string.tracking_no_eligible_site))
                    } else if (choosingPersonalLibrary) {
                        LazyColumn(Modifier.heightIn(max = 380.dp)) {
                            item { Text(stringResource(R.string.bulk_tracker_choose)) }
                            items(services) { service ->
                                TvTextButton(onClick = { viewModel.preview(service, favouriteIds) }) {
                                    Column(Modifier.fillMaxWidth()) {
                                        TrackerChoiceLabel(service, counts.getValue(service), favouriteIds.size)
                                    }
                                }
                            }
                        }
                    } else {
                        Column {
                            LazyColumn(Modifier.heightIn(max = 300.dp)) {
                                item { Text(stringResource(R.string.bulk_tracker_public)) }
                                items(wantedSites.values.filter { it in counts }) { service ->
                                    TrackerChoiceRow(checked = service in chosenSites, toggle = {
                                        chosenSites = if (it) chosenSites + service else chosenSites - service
                                    }) {
                                        TrackerChoiceLabel(service, counts.getValue(service), favouriteIds.size)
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
                searching != null -> Column(Modifier.fillMaxWidth()) {
                    Text(
                        stringResource(
                            R.string.bulk_tracker_site_progress,
                            stringResource(searching.service.titleResId),
                            searching.siteIndex,
                            searching.siteCount,
                        ),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    val bar = Modifier.fillMaxWidth().padding(vertical = 12.dp)
                    val progress = searching.progress
                    if (progress != null) {
                        if (progress.total > 0) {
                            LinearProgressIndicator(
                                progress = { progress.completed.toFloat() / progress.total },
                                modifier = bar,
                            )
                        }
                        Text(stringResource(
                            R.string.bulk_tracker_search_progress,
                            progress.completed, progress.total, progress.matched, progress.failed,
                        ))
                    } else {
                        LinearProgressIndicator(modifier = bar)
                    }
                }
                state == BulkTrackerLinkState.Finding -> Text(stringResource(R.string.bulk_tracker_finding))
                state == BulkTrackerLinkState.Syncing -> Text(stringResource(R.string.bulk_tracker_syncing))
                applying -> Text(stringResource(R.string.bulk_tracker_applying))
                finished != null -> Text(stringResource(R.string.bulk_tracker_result, finished.linked, finished.requested))
                state == BulkTrackerLinkState.Failed -> Text(stringResource(R.string.error_occurred))
                personal != null -> {
                    val libraryText = pluralStringResource(
                        R.plurals.bulk_tracker_unbound_entries, personal.unboundEntries, personal.unboundEntries,
                    )
                    if (personal.matches.isEmpty()) {
                        Text(libraryText + "\n\n" + stringResource(R.string.bulk_tracker_no_matches))
                    } else {
                        LazyColumn(Modifier.heightIn(max = 380.dp)) {
                            item {
                                Text(stringResource(R.string.bulk_tracker_review, stringResource(personal.service.titleResId)))
                                Text(libraryText, style = MaterialTheme.typography.bodySmall)
                                val all = personalSelection.size == personal.matches.size
                                TvTextButton(onClick = {
                                    personalSelection = if (all) emptySet() else personal.matches.toSet()
                                }) {
                                    Text(stringResource(if (all) R.string.deselect_all else R.string.select_all))
                                }
                            }
                            items(personal.matches, key = { it.localId }) { pair ->
                                TrackerChoiceRow(checked = pair in personalSelection, toggle = {
                                    personalSelection = if (it) personalSelection + pair else personalSelection - pair
                                }) {
                                    Text(pair.localTitle)
                                    Text(
                                        text = stringResource(
                                            R.string.bulk_tracker_pair_detail, pair.source, AndroidTrackerTitles.displayCached(pair.remoteTitle, pair.remoteTitleVariantsJson) ?: pair.remoteTitle, pair.target.targetId,
                                        ),
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                    if (pair.viaSiteLink) Text(
                                        stringResource(R.string.bulk_tracker_via_link),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            when {
                state == BulkTrackerLinkState.ChooseService && !choosingPersonalLibrary -> {
                    TvTextButton(enabled = chosenSites.isNotEmpty(), onClick = { viewModel.search(chosenSites, favouriteIds) }) {
                        Text(stringResource(R.string.bulk_tracker_search_sites))
                    }
                }
                catalogue != null && catalogue.review.matches.isNotEmpty() -> {
                    TvTextButton(enabled = validPublicSelection.isNotEmpty(), onClick = {
                        viewModel.applyCatalogue(catalogue, favouriteIds, validPublicSelection.mapTo(hashSetOf()) { it.key })
                    }) {
                        Text(stringResource(R.string.bulk_tracker_apply, validPublicSelection.size))
                    }
                }
                personal != null && personal.matches.isNotEmpty() -> {
                    TvTextButton(
                        enabled = personalSelection.isNotEmpty(),
                        onClick = { viewModel.apply(personal, favouriteIds, personalSelection) },
                    ) { Text(stringResource(R.string.bulk_tracker_apply, personalSelection.size)) }
                }
            }
        },
        dismissButton = {
            if (!applying) {
                Row {
                    if (personal != null) {
                        TvTextButton(onClick = { viewModel.syncAndPreview(personal.service, favouriteIds) }) {
                            Text(stringResource(R.string.bulk_tracker_sync))
                        }
                    }
                    TvTextButton(onClick = cancelOrDismiss) {
                        Text(stringResource(when {
                            choosingPersonalLibrary -> R.string.back
                            searching != null -> R.string.bulk_tracker_cancel_search
                            else -> R.string.close
                        }))
                    }
                }
            }
        },
    )
}

@Composable
private fun TrackerChoiceLabel(service: ScrobblerService, count: Int, total: Int) {
    Text(stringResource(service.titleResId))
    val suffix = if (count == total) "" else " · " + stringResource(R.string.tracking_eligible_count, count, total)
    Text(
        service.catalogLabel() + suffix,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun TrackerChoiceRow(
    checked: Boolean,
    toggle: (Boolean) -> Unit,
    content: @Composable () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().toggleable(value = checked, role = Role.Checkbox, onValueChange = toggle)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Column(Modifier.padding(start = 12.dp)) { content() }
    }
}
