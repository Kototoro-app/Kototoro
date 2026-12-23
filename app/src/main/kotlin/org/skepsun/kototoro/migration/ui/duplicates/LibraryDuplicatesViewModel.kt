package org.skepsun.kototoro.migration.ui.duplicates

import androidx.lifecycle.SavedStateHandle
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.update
import org.skepsun.kototoro.core.ui.BaseViewModel
import org.skepsun.kototoro.migration.domain.FindLibraryDuplicateGroupsUseCase
import org.skepsun.kototoro.migration.domain.LibraryDuplicateGroup
import org.skepsun.kototoro.migration.domain.MergeDuplicatesUseCase
import org.skepsun.kototoro.migration.domain.MigrationSettings
import org.skepsun.kototoro.migration.work.MigrationBatchItem
import org.skepsun.kototoro.migration.work.MigrationBatchKind
import org.skepsun.kototoro.migration.work.MigrationBatchRepository
import org.skepsun.kototoro.migration.work.MigrationBatchRepository.Companion.ITEM_FINISHED
import org.skepsun.kototoro.migration.work.MigrationBatchRepository.Companion.KEY_DONE
import org.skepsun.kototoro.migration.work.MigrationBatchRepository.Companion.KEY_FAILED
import org.skepsun.kototoro.migration.work.MigrationBatchRepository.Companion.KEY_TOTAL
import org.skepsun.kototoro.migration.work.MigrationBatchRepository.Companion.isBatch
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
import java.util.UUID
import javax.inject.Inject

data class DuplicateGroupUi(
    val group: LibraryDuplicateGroup,
    val keepId: Long,
    val isMerging: Boolean = false,
    val error: String? = null,
)

data class LibraryDuplicatesState(
    val groups: List<DuplicateGroupUi> = emptyList(),
    val isLoading: Boolean = true,
    val isMergingAll: Boolean = false,
    val batchBlocked: Boolean = false,
    val batchProgress: Pair<Int, Int>? = null,
    val mergedCount: Int = 0,
    /** Completed merges whose tracking or update refresh failed; they still count as merged. */
    val followUpWarnings: Int = 0,
    val confirmMergeAll: Boolean = false,
    val fuzzy: Boolean = false,
    /** Minimum title similarity for fuzzy matching, 0.5…0.95. */
    val threshold: Float = MigrationSettings.DEFAULT_DUPLICATE_THRESHOLD,
)

@HiltViewModel
class LibraryDuplicatesViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val findDuplicates: FindLibraryDuplicateGroupsUseCase,
    private val mergeDuplicates: MergeDuplicatesUseCase,
    private val batches: MigrationBatchRepository,
    private val settings: MigrationSettings,
) : BaseViewModel() {

    /** Set when opened from an import summary: only the groups that import created or grew. */
    private val onlyKeys: Set<String>? =
        savedStateHandle.get<Array<String>>(LibraryDuplicatesActivity.EXTRA_GROUP_KEYS)?.toSet()

    private val _state = MutableStateFlow(
        LibraryDuplicatesState(fuzzy = settings.isDuplicateFuzzy, threshold = settings.duplicateThreshold),
    )
    val state: StateFlow<LibraryDuplicatesState> = _state

    private var queueJob: Job? = null
    private var activeMergeId: UUID? = null
    private var singleMergeJob: Job? = null
    private var searchJob: Job? = null

    init {
        search()
        launchJob {
            batches.activeWork.collectLatest { work ->
                val duplicates = work?.takeIf { it.isBatch(MigrationBatchKind.DUPLICATES) }
                _state.update {
                    it.copy(
                        batchBlocked = work != null,
                        isMergingAll = duplicates != null,
                        batchProgress = duplicates?.progress?.let { data ->
                            (data.getInt(KEY_DONE, 0) + data.getInt(KEY_FAILED, 0)) to data.getInt(KEY_TOTAL, 0)
                        },
                    )
                }
                if (duplicates != null) {
                    activeMergeId = duplicates.id
                } else {
                    val previousId = activeMergeId ?: return@collectLatest
                    val finished = batches.observe(previousId).first()
                    if (finished != null && !finished.state.isFinished) return@collectLatest
                    val outcomes = batches.executionMutex.withLock { batches.outcomes(previousId) }
                    val unfinished = outcomes.filter { it.done.toInt() != ITEM_FINISHED }.map { entry ->
                        (batches.loadItem(entry.id) as MigrationBatchItem.Merge) to entry.error
                    }
                    activeMergeId = null
                    _state.update { state ->
                        state.copy(
                            mergedCount = state.mergedCount + outcomes.count { it.done.toInt() == ITEM_FINISHED },
                            followUpWarnings = state.followUpWarnings + outcomes.count {
                                it.done.toInt() == ITEM_FINISHED && it.error != null
                            },
                        )
                    }
                    search(unfinished)
                }
            }
        }
    }

    fun setFuzzy(enabled: Boolean) {
        if (isBusy() || enabled == _state.value.fuzzy) return
        settings.isDuplicateFuzzy = enabled
        _state.update { it.copy(fuzzy = enabled) }
        search()
    }

    /** Moves the slider; [commit] (on release) saves the value and reruns the search. */
    fun setThreshold(value: Float, commit: Boolean) {
        if (isBusy()) return
        val threshold = value.coerceIn(MigrationSettings.MIN_DUPLICATE_THRESHOLD, MigrationSettings.MAX_DUPLICATE_THRESHOLD)
        _state.update { it.copy(threshold = threshold) }
        if (!commit) return
        settings.duplicateThreshold = threshold
        if (_state.value.fuzzy) search()
    }

    /** A newer search replaces an older one, so a late result of the previous setting never shows. */
    private fun search(unfinished: List<Pair<MigrationBatchItem.Merge, String?>> = emptyList()) {
        searchJob?.cancel()
        _state.update { it.copy(isLoading = true) }
        searchJob = launchJob(Dispatchers.Default) {
            val fuzzy = _state.value.fuzzy
            val threshold = _state.value.threshold.toDouble().takeIf { fuzzy }
            val unfinishedByKeep = unfinished.associateBy { (item, _) -> item.keepId }
            val groups = findDuplicates(threshold).mapNotNull { group ->
                val continuation = group.entries.firstNotNullOfOrNull { entry ->
                    unfinishedByKeep[entry.row.id]?.takeIf { (item, _) ->
                        val originalMembers = item.steps.mapTo(hashSetOf(item.keepId)) { it.duplicateId }
                        group.entries.all { it.row.id in originalMembers }
                    }
                }
                if (onlyKeys != null && group.key !in onlyKeys && continuation?.first?.groupKey !in onlyKeys) {
                    return@mapNotNull null
                }
                DuplicateGroupUi(group, continuation?.first?.keepId ?: group.recommendedId, error = continuation?.second)
            }
            _state.update { it.copy(groups = groups, isLoading = false) }
        }
    }

    fun selectKeep(groupKey: String, id: Long) {
        if (isBusy()) return
        updateGroup(groupKey) { it.copy(keepId = id, error = null) }
    }

    fun ignore(groupKey: String) {
        if (isBusy()) return
        settings.ignoredDuplicateKeys = settings.ignoredDuplicateKeys + groupKey
        _state.update { s -> s.copy(groups = s.groups.filterNot { it.group.key == groupKey }) }
    }

    fun merge(groupKey: String) {
        if (isBusy()) return
        singleMergeJob = launchJob(Dispatchers.Default) { mergeGroup(groupKey) }
    }

    fun requestMergeAll() {
        if (isBusy()) return
        _state.update { it.copy(confirmMergeAll = true) }
    }

    fun dismissMergeAll() = _state.update { it.copy(confirmMergeAll = false) }

    fun mergeAll() {
        if (isBusy()) return
        val groups = _state.value.groups
        _state.update { it.copy(confirmMergeAll = false, followUpWarnings = 0) }
        queueJob = launchJob(Dispatchers.Default) {
            batches.enqueue(MigrationBatchKind.DUPLICATES, groups.map { ui ->
                val entries = ui.group.entries.map { it.row }
                val keep = entries.first { it.id == ui.keepId }
                MigrationBatchItem.Merge(
                    ui.group.key,
                    keep.id,
                    MergeDuplicatesUseCase.plan(keep, entries.filterNot { it.id == keep.id }),
                )
            })
        }
    }

    fun cancelMergeAll() {
        activeMergeId?.let(batches::cancel)
    }

    private fun isBusy() =
        _state.value.batchBlocked || queueJob?.isActive == true || singleMergeJob?.isActive == true

    private suspend fun mergeGroup(groupKey: String) {
        val ui = _state.value.groups.firstOrNull { it.group.key == groupKey } ?: return
        if (ui.isMerging) return
        updateGroup(groupKey) { it.copy(isMerging = true, error = null) }
        val entries = ui.group.entries.map { it.row }
        val keep = entries.first { it.id == ui.keepId }
        runCatchingCancellable {
            mergeDuplicates(keep, entries.filterNot { it.id == keep.id })
        }.onSuccess {
            _state.update { s ->
                s.copy(groups = s.groups.filterNot { it.group.key == groupKey }, mergedCount = s.mergedCount + 1)
            }
        }.onFailure { e ->
            updateGroup(groupKey) { it.copy(isMerging = false, error = e.message ?: e.javaClass.simpleName) }
        }
    }

    private fun updateGroup(groupKey: String, transform: (DuplicateGroupUi) -> DuplicateGroupUi) =
        _state.update { s -> s.copy(groups = s.groups.map { if (it.group.key == groupKey) transform(it) else it }) }
}
