package org.skepsun.kototoro.scrobbling.common.ui.config

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
import org.skepsun.kototoro.scrobbling.common.domain.Scrobbler
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import javax.inject.Inject

internal sealed interface BulkTrackerLinkState {
    data object ChooseService : BulkTrackerLinkState
    data object Finding : BulkTrackerLinkState
    data object Syncing : BulkTrackerLinkState
    data class Preview(
        val service: ScrobblerService,
        val unboundEntries: Int,
        val matches: List<BulkTrackerLink>,
    ) : BulkTrackerLinkState
    data object Applying : BulkTrackerLinkState
    data class Finished(val linked: Int, val requested: Int) : BulkTrackerLinkState
    data object Failed : BulkTrackerLinkState
}

@HiltViewModel
internal class BulkTrackerLinkViewModel @Inject constructor(
    private val linker: BulkTrackerLibraryLinker,
    scrobblers: Set<@JvmSuppressWildcards Scrobbler>,
) : ViewModel() {
    private val trackers = scrobblers.associateBy { it.scrobblerService }
    private val mutableState = MutableStateFlow<BulkTrackerLinkState>(BulkTrackerLinkState.ChooseService)
    val state = mutableState.asStateFlow()
    private var job: Job? = null

    fun services() = trackers.values.filter { it.isEnabled }.map { it.scrobblerService }.sortedBy { it.id }

    fun preview(service: ScrobblerService, ids: Set<Long>) {
        if (job?.isActive == true || trackers[service]?.isEnabled != true) return
        mutableState.value = BulkTrackerLinkState.Finding
        job = viewModelScope.launch { mutableState.value = loadPreview(service, ids) }
    }

    /** Re-downloads the tracker library (read only, as on the tracker's settings screen), then previews again. */
    fun syncAndPreview(service: ScrobblerService, ids: Set<Long>) {
        val tracker = trackers[service]?.takeIf { it.isEnabled } ?: return
        if (job?.isActive == true) return
        mutableState.value = BulkTrackerLinkState.Syncing
        job = viewModelScope.launch {
            val synced = runCatchingCancellable {
                withContext(Dispatchers.IO) { tracker.syncLibrary() }
            }
            mutableState.value = if (synced.isFailure) BulkTrackerLinkState.Failed else loadPreview(service, ids)
        }
    }

    private suspend fun loadPreview(service: ScrobblerService, ids: Set<Long>): BulkTrackerLinkState =
        runCatchingCancellable {
            val preview = withContext(Dispatchers.IO) { linker.preview(service, ids) }
            BulkTrackerLinkState.Preview(service, preview.unboundEntries, preview.matches)
        }.getOrElse { BulkTrackerLinkState.Failed }

    fun apply(preview: BulkTrackerLinkState.Preview, ids: Set<Long>, selected: Set<BulkTrackerLink>) {
        if (job?.isActive == true || mutableState.value != preview || selected.isEmpty()) return
        val approved = selected.intersect(preview.matches.toSet())
        if (approved.isEmpty()) return
        mutableState.value = BulkTrackerLinkState.Applying
        job = viewModelScope.launch {
            mutableState.value = runCatchingCancellable {
                check(trackers[preview.service]?.isEnabled == true)
                val linked = withContext(Dispatchers.IO) { linker.apply(preview.service, ids, approved) }
                BulkTrackerLinkState.Finished(linked, approved.size)
            }.getOrElse { BulkTrackerLinkState.Failed }
        }
    }

    fun reset() {
        if (mutableState.value == BulkTrackerLinkState.Applying) return
        job?.cancel()
        job = null
        mutableState.value = BulkTrackerLinkState.ChooseService
    }
}
