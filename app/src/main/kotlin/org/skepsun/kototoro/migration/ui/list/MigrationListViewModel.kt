package org.skepsun.kototoro.migration.ui.list

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.work.WorkInfo
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.skepsun.kototoro.alternatives.domain.MigrateUseCase
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.model.ContentSource
import org.skepsun.kototoro.core.model.chaptersCount
import org.skepsun.kototoro.core.model.contentFamily
import org.skepsun.kototoro.core.model.getContentType
import org.skepsun.kototoro.core.parser.ContentDataRepository
import org.skepsun.kototoro.core.parser.ContentRepository
import org.skepsun.kototoro.core.ui.BaseViewModel
import org.skepsun.kototoro.core.util.ext.MutableEventFlow
import org.skepsun.kototoro.core.util.ext.call
import org.skepsun.kototoro.migration.domain.MatchCandidate
import org.skepsun.kototoro.migration.domain.MigrationMode
import org.skepsun.kototoro.migration.domain.MigrationTargetValidation
import org.skepsun.kototoro.migration.domain.MigrationSettings
import org.skepsun.kototoro.migration.domain.SmartMatchEngine
import org.skepsun.kototoro.migration.domain.assignFamilies
import org.skepsun.kototoro.migration.domain.resolveContentFamily
import org.skepsun.kototoro.core.model.ContentTypeFamily
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
import org.skepsun.kototoro.search.domain.SearchKind
import org.skepsun.kototoro.search.domain.SearchV2Helper
import org.skepsun.kototoro.migration.work.MigrationBatchItem
import org.skepsun.kototoro.migration.work.MigrationBatchKind
import org.skepsun.kototoro.migration.work.MigrationBatchRepository
import org.skepsun.kototoro.migration.work.MigrationBatchRepository.Companion.ITEM_FINISHED
import org.skepsun.kototoro.migration.work.MigrationBatchRepository.Companion.KEY_DONE
import org.skepsun.kototoro.migration.work.MigrationBatchRepository.Companion.KEY_FAILED
import org.skepsun.kototoro.migration.work.MigrationBatchRepository.Companion.KEY_TOTAL
import org.skepsun.kototoro.migration.work.MigrationTarget
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject

@HiltViewModel
class MigrationListViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val database: MangaDatabase,
    private val contentDataRepository: ContentDataRepository,
    private val repositoryFactory: ContentRepository.Factory,
    private val searchHelperFactory: SearchV2Helper.Factory,
    private val migrateUseCase: MigrateUseCase,
    private val batches: MigrationBatchRepository,
    private val settings: MigrationSettings,
) : BaseViewModel() {

    private val ids: LongArray = savedStateHandle.get<LongArray>(MigrationListActivity.EXTRA_IDS) ?: LongArray(0)

    private val _state = MutableStateFlow(MigrationListState())
    val state: StateFlow<MigrationListState> = _state

    val onFinished = MutableEventFlow<Unit>()

    private val itemJobs = ConcurrentHashMap<Long, Job>()
    private val candidateDetailsJobs = ConcurrentHashMap<Pair<String, Long>, Job>()
    private val families = ConcurrentHashMap<Long, ContentTypeFamily>()
    private val sourcePermits = ConcurrentHashMap<String, Semaphore>()
    private val itemPermits = Semaphore(MAX_PARALLEL_ITEMS)
    private var migrateJob: Job? = null
    private var singleMigrationJob: Job? = null
    @Volatile private var hideBatchProgress = false

    private val engine = SmartMatchEngine(
        search = { source, query ->
            searchHelperFactory.create(source)(query, SearchKind.TITLE)?.manga.orEmpty()
        },
        fetchDetails = { content -> loadMatchingDetails(content).also(MigrationTargetValidation::requireTarget) },
        withSourcePermit = { source, block ->
            sourcePermits.getOrPut(source.name) { Semaphore(MAX_PER_SOURCE) }.withPermit { block() }
        },
    )

    init {
        launchJob {
            batches.activeWork.collect { work ->
                _state.update { it.copy(isBatchRunning = work != null) }
            }
        }
        val restoredBatch = batchId()
        launchJob(Dispatchers.Default) {
            val chaptersDao = database.getMigrationDao()
            val items = ids.toList().mapNotNull { id ->
                val content = contentDataRepository.findContentById(id, withChapters = false) ?: return@mapNotNull null
                families[id] = resolveContentFamily(content.source.getContentType(), chaptersDao.findStoredContentType(id))
                val originChapters = maxOf(chaptersDao.countChapters(id), chaptersDao.findHistoryChaptersCount(id))
                MigrationItemState(origin = content, originChapters = originChapters)
            }
            // Same folding as the config sheet, so unknown entries search the sources picked there.
            val assigned = assignFamilies(families.toMap())
            families.putAll(assigned)
            _state.update { it.copy(items = items, isLoading = false) }
            val queuedIds = restoredBatch?.let { workId ->
                batches.outcomes(workId).mapTo(hashSetOf()) { it.id.substringAfterLast('/').toLong() }
            }.orEmpty()
            if (items.isEmpty() && restoredBatch == null) onFinished.call(Unit)
            items.filterNot { it.origin.id in queuedIds }.forEach { startMatching(it.origin) }
            if (restoredBatch != null) launchJob { observeBatch(restoredBatch, queuedIds.size) }
        }
    }

    private suspend fun loadMatchingDetails(content: Content): Content =
        repositoryFactory.create(content.source).getDetails(content).also {
            MigrationTargetValidation.requireSameWork(content, it, allowCanonicalId = true)
        }.copy(id = content.id)

    fun setFilter(filter: MigrationFilter) = _state.update { it.copy(filter = filter) }

    fun skip(originId: Long) {
        if (isMigrationBusy()) return
        itemJobs.remove(originId)?.cancel()
        _state.update { it.removeItem(originId) }
        finishIfEmpty()
    }

    fun selectCandidate(originId: Long, candidate: MatchCandidate) {
        if (isMigrationBusy()) return
        itemJobs.remove(originId)?.cancel()
        _state.update { s -> s.updateItem(originId) { it.copy(status = MigrationItemStatus.SEARCHING) } }
        itemJobs[originId] = launchJob(Dispatchers.Default) {
            val details = runCatchingCancellable {
                val item = _state.value.items.firstOrNull { it.origin.id == originId }
                val current = item?.candidates?.firstOrNull { it.content.id == candidate.content.id } ?: candidate
                val content = item?.candidateWithDetails(current)?.content ?: current.content
                if (content.chapters == null) loadMatchingDetails(content) else content
            }.getOrNull()
            _state.update { s ->
                s.updateItem(originId) {
                    if (details == null) {
                        it.copy(status = MigrationItemStatus.NOT_FOUND, target = null, targetChapters = null)
                    } else {
                        val invalid = runCatchingCancellable {
                            MigrationTargetValidation.requireTarget(details)
                        }.exceptionOrNull()
                        it.copy(
                            status = if (invalid == null) MigrationItemStatus.MATCHED else MigrationItemStatus.FAILED,
                            target = details,
                            targetChapters = details.chaptersCount(),
                            failure = invalid?.message,
                        ).withCandidateDetails(details)
                    }
                }
            }
        }
    }

    /** Only candidates rendered on screen fetch details; previews share the matching concurrency limits. */
    fun loadCandidateDetails(originId: Long, candidateId: Long) {
        val item = _state.value.items.firstOrNull { it.origin.id == originId } ?: return
        val candidate = item.candidates.firstOrNull { it.content.id == candidateId } ?: return
        val content = item.candidateWithDetails(candidate).content
        val identity = content.source.name to candidateId
        if (content.chapters != null || candidateDetailsJobs.containsKey(identity)) return
        val job = launchJob(Dispatchers.Default, start = CoroutineStart.LAZY) {
            try {
                val details = runCatchingCancellable {
                    itemPermits.withPermit {
                        sourcePermits.getOrPut(content.source.name) { Semaphore(MAX_PER_SOURCE) }.withPermit {
                            loadMatchingDetails(content)
                        }
                    }
                }.getOrNull() ?: return@launchJob
                _state.update { state ->
                    state.copy(items = state.items.map { it.withCandidateDetails(details) })
                }
            } finally {
                candidateDetailsJobs.remove(identity)
            }
        }
        if (candidateDetailsJobs.putIfAbsent(identity, job) == null) job.start() else job.cancel()
    }

    /** Manual search across the target sources; replaces the item's candidate list. */
    fun manualSearch(originId: Long, query: String) {
        if (isMigrationBusy()) return
        val item = _state.value.items.firstOrNull { it.origin.id == originId } ?: return
        itemJobs.remove(originId)?.cancel()
        _state.update { s -> s.updateItem(originId) { it.copy(status = MigrationItemStatus.SEARCHING, candidates = emptyList()) } }
        itemJobs[originId] = launchJob(Dispatchers.Default) {
            // Results stream in per source so one slow site does not hold back the rest.
            kotlinx.coroutines.coroutineScope {
                targetSources(item.origin).map { source ->
                    async {
                        val outcome = engine.searchSource(item.origin, source, query, minScore = 0.0)
                        if (outcome.candidates.isNotEmpty()) {
                            _state.update { s ->
                                s.updateItem(originId) {
                                    it.copy(candidates = (it.candidates + outcome.candidates).sortedByDescending { c -> c.score })
                                }
                            }
                        }
                    }
                }.awaitAll()
            }
            _state.update { s ->
                s.updateItem(originId) {
                    it.copy(
                        status = if (it.target != null) MigrationItemStatus.MATCHED else MigrationItemStatus.NOT_FOUND,
                    )
                }
            }
        }
    }

    fun requestMigrate(mode: MigrationMode) {
        if (isMigrationBusy()) return
        val s = _state.value
        _state.update {
            it.copy(
                dialog = MigrationDialog.Confirm(
                    mode = mode,
                    readyCount = s.readyCount,
                    skippedCount = s.items.count { item -> item.status == MigrationItemStatus.NOT_FOUND },
                ),
            )
        }
    }

    fun migrateNow(originId: Long, mode: MigrationMode = MigrationMode.REPLACE) {
        if (isMigrationBusy()) return
        singleMigrationJob = launchJob(Dispatchers.Default) { migrateSingle(originId, mode) }
    }

    fun confirmMigrate(mode: MigrationMode) {
        if (isMigrationBusy()) return
        val ready = _state.value.items.filter { it.status == MigrationItemStatus.MATCHED && it.target != null }
        if (ready.isEmpty()) return
        val flags = settings.dataFlags
        hideBatchProgress = false
        _state.update { it.copy(dialog = MigrationDialog.Progress(0, ready.size, canCancel = false)) }
        migrateJob = launchJob {
            val id = try {
                withContext(Dispatchers.Default) {
                    val pairs = ready.map { item ->
                        item.origin to contentDataRepository.resolveStoredContent(requireNotNull(item.target))
                    }
                    MigrationTargetValidation.requireDistinctBatch(pairs)
                    val items = ready.map { item ->
                        MigrationBatchItem.Migrate(
                            item.origin.id, MigrationTarget(requireNotNull(item.target)),
                            item.origin.source.name, item.origin.url, item.origin.publicUrl,
                        )
                    }
                    batches.enqueue(MigrationBatchKind.MIGRATION, items, mode, flags)
                }
            } catch (error: Exception) {
                _state.update { it.copy(dialog = null) }
                throw error
            }
            if (id == null) {
                _state.update { it.copy(dialog = null) }
                return@launchJob
            }
            savedStateHandle[BATCH_ID] = id.toString()
            observeBatch(id, ready.size)
        }
    }

    private fun batchId() = savedStateHandle.get<String>(BATCH_ID)?.let(UUID::fromString)

    private fun isMigrationBusy() =
        _state.value.isBatchRunning || batchId() != null || migrateJob?.isActive == true || singleMigrationJob?.isActive == true

    fun cancelMigrate() {
        batchId()?.let(batches::cancel)
    }

    fun hideBatchProgress() {
        hideBatchProgress = true
        _state.update { it.copy(dialog = null) }
    }

    private suspend fun observeBatch(id: UUID, total: Int) {
        val finished = batches.observe(id).first { work ->
            if (work == null || work.state.isFinished) {
                true
            } else {
                if (!hideBatchProgress) {
                    val done = work.progress.getInt(KEY_DONE, 0) + work.progress.getInt(KEY_FAILED, 0)
                    _state.update { it.copy(dialog = MigrationDialog.Progress(done, work.progress.getInt(KEY_TOTAL, total))) }
                }
                false
            }
        }
        val outcomes = batches.executionMutex.withLock { batches.outcomes(id) }
        val succeeded = outcomes.filter { it.done.toInt() == ITEM_FINISHED }
            .mapTo(hashSetOf()) { it.id.substringAfterLast('/').toLong() }
        val unfinished = withContext(Dispatchers.Default) {
            outcomes.filter { it.done.toInt() != ITEM_FINISHED }.associate { entry ->
                val item = batches.loadItem(entry.id) as MigrationBatchItem.Migrate
                item.originId to (item.target.toContent() to entry.error)
            }
        }
        _state.update { state ->
            val remaining = state.items.filterNot { it.origin.id in succeeded }.map { item ->
                val (target, error) = unfinished[item.origin.id] ?: return@map item
                item.copy(
                    target = target,
                    targetChapters = target.chaptersCount(),
                    status = if (error == null) MigrationItemStatus.MATCHED else MigrationItemStatus.FAILED,
                    failure = error,
                )
            }
            state.copy(
                items = remaining,
                dialog = if (finished?.state == WorkInfo.State.CANCELLED) null else {
                    MigrationDialog.Result(
                        succeeded.size, unfinished.size,
                        outcomes.count { it.done.toInt() == ITEM_FINISHED && it.error != null },
                    )
                },
            )
        }
        savedStateHandle.remove<String>(BATCH_ID)
    }

    fun requestExit(): Boolean {
        if (isMigrationBusy() || !_state.value.isMatching) return false
        _state.update { it.copy(dialog = MigrationDialog.Exit) }
        return true
    }

    fun dismissDialog() {
        val wasResult = _state.value.dialog is MigrationDialog.Result
        _state.update { it.copy(dialog = null) }
        if (wasResult) finishIfEmpty()
    }

    private suspend fun migrateSingle(originId: Long, mode: MigrationMode) {
        val item = _state.value.items.firstOrNull { it.origin.id == originId } ?: return
        val target = item.target ?: return
        _state.update { s -> s.updateItem(originId) { it.copy(status = MigrationItemStatus.MIGRATING) } }
        var followUpFailed = false
        runCatchingCancellable {
            migrateUseCase(item.origin, target, mode, settings.dataFlags, onPostCommitError = {
                followUpFailed = true
            })
        }.onSuccess {
            _state.update {
                it.removeItem(originId).let { state ->
                    if (followUpFailed) state.copy(dialog = MigrationDialog.Result(1, 0, 1)) else state
                }
            }
            if (!followUpFailed) finishIfEmpty()
        }.onFailure { e ->
            _state.update { s ->
                s.updateItem(originId) {
                    it.copy(status = MigrationItemStatus.FAILED, failure = e.message ?: e.javaClass.simpleName)
                }
            }
        }
    }

    private fun startMatching(origin: Content) {
        itemJobs[origin.id] = viewModelScope.launch(Dispatchers.Default) {
            itemPermits.withPermit {
                _state.update { s -> s.updateItem(origin.id) { it.copy(status = MigrationItemStatus.SEARCHING) } }
                val result = runCatchingCancellable {
                    engine.match(origin, targetSources(origin), settings.matchMode, settings.extraQuery, settings.isDeepSearch)
                }.getOrNull()
                val best = result?.best
                _state.update { s ->
                    s.updateItem(origin.id) {
                        val matched = it.copy(
                            status = if (best != null) MigrationItemStatus.MATCHED else MigrationItemStatus.NOT_FOUND,
                            target = best,
                            targetChapters = best?.chaptersCount(),
                            candidates = result?.candidates.orEmpty(),
                            sourceErrors = result?.errors?.map { (name, e) -> "$name: ${e.message}" }.orEmpty(),
                        )
                        if (best != null) matched.withCandidateDetails(best) else matched
                    }
                }
                applyHideRules(origin.id)
            }
        }
    }

    private fun applyHideRules(originId: Long) {
        val item = _state.value.items.firstOrNull { it.origin.id == originId } ?: return
        val hide = (item.status == MigrationItemStatus.NOT_FOUND && settings.hideUnmatched) ||
            (item.status == MigrationItemStatus.MATCHED && settings.hideWithoutUpdates && (item.chapterDelta ?: 0) <= 0)
        if (hide) {
            _state.update { it.removeItem(originId) }
            finishIfEmpty()
        }
    }

    private fun targetSources(origin: Content): List<ContentSource> {
        val family = families[origin.id] ?: origin.source.getContentType().contentFamily()
        return settings.getTargetSourceNames(family).orEmpty()
            .filter { it != origin.source.name }
            .map { ContentSource(it) }
    }

    private fun finishIfEmpty() {
        if (_state.value.items.isEmpty()) onFinished.call(Unit)
    }

    private companion object {
        const val BATCH_ID = "migration_batch_id"
        const val MAX_PARALLEL_ITEMS = 4
        const val MAX_PER_SOURCE = 2
    }
}
