package org.skepsun.kototoro.scrobbling.common.ui.config

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
import org.skepsun.kototoro.scrobbling.common.domain.Scrobbler
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import org.skepsun.kototoro.core.library.FavouriteCatalogueReview
import org.skepsun.kototoro.core.library.FavouriteSearchProgress
import javax.inject.Inject

internal sealed interface BulkTrackerLinkState {
    data object ChooseService : BulkTrackerLinkState
    data class Searching(
        val service: ScrobblerService,
        val siteIndex: Int,
        val siteCount: Int,
        val returnTo: Catalogue?,
        val progress: FavouriteSearchProgress? = null,
    ) : BulkTrackerLinkState
    data object Finding : BulkTrackerLinkState
    data object Syncing : BulkTrackerLinkState
    data class Preview(
        val service: ScrobblerService,
        val unboundEntries: Int,
        val matches: List<BulkTrackerLink>,
    ) : BulkTrackerLinkState
    data class Catalogue(
        val review: FavouriteCatalogueReview,
        val failed: Boolean = false,
    ) : BulkTrackerLinkState
    data object Applying : BulkTrackerLinkState
    data class Finished(val linked: Int, val requested: Int, val next: Catalogue? = null) : BulkTrackerLinkState
    data object Failed : BulkTrackerLinkState
}

@HiltViewModel
internal class BulkTrackerLinkViewModel @Inject constructor(
    private val catalog: BulkTrackerCatalogLinker,
    private val linker: BulkTrackerLibraryLinker,
    scrobblers: Set<@JvmSuppressWildcards Scrobbler>,
) : ViewModel() {
    private val trackers = scrobblers.associateBy { it.scrobblerService }
    private val mutableState = MutableStateFlow<BulkTrackerLinkState>(BulkTrackerLinkState.ChooseService)
    val state = mutableState.asStateFlow()
    private var job: Job? = null

    fun publicSites() = catalog.services()

    suspend fun eligibleCounts(ids: Set<Long>) = withContext(Dispatchers.IO) { catalog.eligibleCounts(ids) }

    fun search(services: Set<ScrobblerService>, ids: Set<Long>, previous: BulkTrackerLinkState.Catalogue? = null) {
        val current = mutableState.value
        if (job?.isActive == true || services.isEmpty() ||
            (previous != null && current !== previous && (current as? BulkTrackerLinkState.Finished)?.next !== previous)
        ) return
        job = viewModelScope.launch {
            var review = previous?.review ?: FavouriteCatalogueReview()
            var failed = false
            for ((index, service) in services.withIndex()) {
                val stage = BulkTrackerLinkState.Searching(service, index + 1, services.size, previous)
                mutableState.value = stage
                val page = runCatchingCancellable {
                    withContext(Dispatchers.IO) {
                        catalog.preview(service, ids, review.sites[service.id]) { progress ->
                            mutableState.update { current ->
                                if (isActive) stage.copy(progress = progress) else current
                            }
                        }
                    }
                }.getOrNull()
                if (page == null) failed = true else review = review.append(service.id, page)
            }
            mutableState.value = BulkTrackerLinkState.Catalogue(review, failed)
        }
    }

    fun cancelSearch() {
        val searching = mutableState.value as? BulkTrackerLinkState.Searching ?: return
        job?.cancel()
        job = null
        mutableState.value = searching.returnTo ?: BulkTrackerLinkState.ChooseService
    }

    fun applyCatalogue(page: BulkTrackerLinkState.Catalogue, ids: Set<Long>, keys: Set<String>) {
        val current = mutableState.value
        if (job?.isActive == true || keys.isEmpty() ||
            (current != page && (current as? BulkTrackerLinkState.Finished)?.next != page)
        ) return
        val approved = page.review.selected(keys).filter { it.work.id in ids }.mapTo(hashSetOf()) { it.key }
        if (approved.isEmpty()) return
        mutableState.value = BulkTrackerLinkState.Applying
        job = viewModelScope.launch {
            mutableState.value = runCatchingCancellable {
                val linked = withContext(Dispatchers.IO) { catalog.apply(page.review, ids, approved) }
                BulkTrackerLinkState.Finished(linked, approved.size, page.copy(review = page.review.without(approved), failed = false))
            }.getOrElse { page.copy(failed = true) }
        }
    }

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
                val linked = withContext(Dispatchers.IO) {
                    check(trackers[preview.service]?.isEnabled == true)
                    linker.apply(preview.service, ids, approved)
                }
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
