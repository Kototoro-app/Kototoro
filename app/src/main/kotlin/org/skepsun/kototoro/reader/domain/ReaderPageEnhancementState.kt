package org.skepsun.kototoro.reader.domain

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.skepsun.kototoro.reader.ui.ReaderViewModel

data class TranslationLayerStateEvent(
    val pageId: Long,
    val state: TranslationLayerState,
    /**
     * True when this event reports a translated image that was just produced, so a page that is already on screen has
     * to be reloaded to show it. False for a report about a translation that already existed (a page found its cached
     * result while loading): the page is being loaded with that result anyway, and reloading it again only makes it
     * flash a second time.
     */
    val producedNewImage: Boolean = false,
)

/** Whether the reader has to rebuild the page the event is about. */
fun TranslationLayerStateEvent.needsPageReload(): Boolean =
    state == TranslationLayerState.READY && producedNewImage

/**
 * Authoritative, conflated snapshot of all page translation states owned by [ReaderPageEnhancementController].
 *
 * Unlike a bounded `MutableSharedFlow`, slow consumers always receive the latest snapshot without dropping
 * `IDLE` transitions or accumulating an unbounded backlog.
 */
data class TranslationLayerStateSnapshot(
    val states: Map<Long, TranslationLayerStateEvent> = emptyMap(),
    /** Monotonic sequence value per page, assigned from a global counter whenever a new image is rendered. */
    val reloadVersions: Map<Long, Long> = emptyMap(),
    /** Last update timestamp (ms) per page for the task panel. */
    val updatedAtMs: Map<Long, Long> = emptyMap(),
    val version: Long = 0L,
)

data class TranslationSnapshotReconciliation(
    val statesByPageId: Map<Long, TranslationLayerState>,
    val updatedAtByPageId: Map<Long, Long>,
    val reloadedPageIds: List<Long>,
)

/**
 * Reconciles an authoritative [TranslationLayerStateSnapshot] against the consumer's last applied
 * [lastReloadVersions].
 *
 * Reloads are driven by `reloadVersions[pageId] > lastReloadVersions[pageId]` once the page's authoritative
 * state reaches [TranslationLayerState.READY], NOT by whether the latest coalesced event still carries
 * `producedNewImage = true`. While a page is [TranslationLayerState.GENERATING], consumption is deferred.
 * On [TranslationLayerState.FAILED], [TranslationLayerState.IDLE], or absence, the marker advances without
 * triggering a reload so an abandoned render cannot fire later.
 */
internal fun reconcileTranslationSnapshot(
    snapshot: TranslationLayerStateSnapshot,
    lastReloadVersions: MutableMap<Long, Long>,
): TranslationSnapshotReconciliation {
    val statesByPageId = HashMap<Long, TranslationLayerState>(snapshot.states.size)
    for ((pageId, event) in snapshot.states) {
        statesByPageId[pageId] = event.state
    }
    val reloadedPageIds = ArrayList<Long>()
    for ((pageId, newVersion) in snapshot.reloadVersions) {
        val previous = lastReloadVersions[pageId] ?: 0L
        if (newVersion <= previous) continue
        when (snapshot.states[pageId]?.state) {
            TranslationLayerState.READY -> {
                lastReloadVersions[pageId] = newVersion
                reloadedPageIds += pageId
            }
            TranslationLayerState.GENERATING -> Unit
            TranslationLayerState.FAILED,
            TranslationLayerState.IDLE,
            null -> {
                lastReloadVersions[pageId] = newVersion
            }
        }
    }
    return TranslationSnapshotReconciliation(
        statesByPageId = statesByPageId,
        updatedAtByPageId = snapshot.updatedAtMs,
        reloadedPageIds = reloadedPageIds,
    )
}

internal data class ReaderTranslationDerivedState(
    val chapterId: Long? = null,
    val currentPageId: Long? = null,
    val snapshotVersion: Long = -1L,
    val contextVersion: Long = 0L,
    val statesByPageId: Map<Long, TranslationLayerState> = emptyMap(),
    val updatedAtByPageId: Map<Long, Long> = emptyMap(),
    val currentPageState: TranslationLayerState = TranslationLayerState.IDLE,
    val chapterProgress: ReaderViewModel.ChapterTranslationProgress? = null,
)

/**
 * Single-writer store for all translation state derived by [ReaderViewModel].
 *
 * Updates are serialized under a non-suspending lock and guarded by monotonic [snapshotVersion] and
 * [contextVersion] so a stale `Dispatchers.Default` computation can never write back `runningCount = 1` or
 * `GENERATING` after a newer cancel or page switch.
 *
 * Session translation states are intentionally retained across chapter switches (no window pruning) because
 * completed `PageTaskRecord` entries reuse their rendered/original URI without re-running `preparePage`.
 * Memory grows with distinct pages visited in the reader session and is bounded by cache invalidation or
 * reader teardown.
 */
internal data class TranslationContextSnapshot(
    val chapterId: Long?,
    val currentPageId: Long?,
    val contextVersion: Long,
)

internal class ReaderTranslationStateStore(
    private val chapterPages: (Long) -> List<Long>,
) {
    private val lock = Any()
    private val _state = MutableStateFlow(ReaderTranslationDerivedState())
    val state: StateFlow<ReaderTranslationDerivedState> = _state.asStateFlow()

    private var contextVersionSeq = 0L
    private val lastReloadVersions = HashMap<Long, Long>()
    private val reloadNonces = HashMap<Long, Long>()

    fun applySnapshot(
        snapshot: TranslationLayerStateSnapshot,
        chapterId: Long?,
        currentPageId: Long?,
        contextVersion: Long? = null,
    ): Pair<ReaderTranslationDerivedState, List<Long>> = synchronized(lock) {
        val current = _state.value
        val effectiveContextVersion = contextVersion ?: current.contextVersion
        if (snapshot.version < current.snapshotVersion || effectiveContextVersion < current.contextVersion) {
            return@synchronized current to emptyList()
        }
        if (contextVersion != null && contextVersion > contextVersionSeq) {
            contextVersionSeq = contextVersion
        }
        val reconciled = reconcileTranslationSnapshot(snapshot, lastReloadVersions)
        for (pageId in reconciled.reloadedPageIds) {
            reloadNonces[pageId] = (reloadNonces[pageId] ?: 0L) + 1L
        }
        val resolvedChapterId = if (contextVersion != null && contextVersion > current.contextVersion) {
            chapterId
        } else {
            current.chapterId ?: chapterId
        }
        val fallbackPageId = if (chapterId == resolvedChapterId) currentPageId else null
        val resolvedPageId = if (contextVersion != null && contextVersion > current.contextVersion) {
            currentPageId
        } else {
            current.currentPageId ?: fallbackPageId
        }
        val next = buildDerived(
            chapterId = resolvedChapterId,
            currentPageId = resolvedPageId,
            snapshotVersion = snapshot.version,
            contextVersion = effectiveContextVersion,
            statesByPageId = reconciled.statesByPageId,
            updatedAtByPageId = reconciled.updatedAtByPageId,
        )
        _state.value = next
        next to reconciled.reloadedPageIds
    }

    /**
     * Allocates the next monotonic context version BEFORE invoking [readContext] under the same lock so
     * concurrent threads cannot invert `(contextVersion, ReaderState)` ordering.
     */
    fun captureContext(
        readContext: () -> Pair<Long?, Long?>,
    ): TranslationContextSnapshot = synchronized(lock) {
        val version = ++contextVersionSeq
        val (chapterId, currentPageId) = readContext()
        TranslationContextSnapshot(
            chapterId = chapterId,
            currentPageId = currentPageId,
            contextVersion = version,
        )
    }

    fun applyContext(
        context: TranslationContextSnapshot,
    ): ReaderTranslationDerivedState = updateContext(
        chapterId = context.chapterId,
        currentPageId = context.currentPageId,
        contextVersion = context.contextVersion,
    )

    fun syncContext(
        readContext: () -> Pair<Long?, Long?>,
    ): ReaderTranslationDerivedState = applyContext(captureContext(readContext))

    /**
     * Updates the active chapter/page context against the store's latest [statesByPageId], never a caller's
     * stale copy. Any call carrying a [contextVersion] older than the latest applied context is ignored.
     */
    fun updateContext(
        chapterId: Long?,
        currentPageId: Long?,
        contextVersion: Long,
    ): ReaderTranslationDerivedState = synchronized(lock) {
        val current = _state.value
        if (contextVersion > contextVersionSeq) {
            contextVersionSeq = contextVersion
        }
        if (contextVersion < current.contextVersion) return@synchronized current
        val next = buildDerived(
            chapterId = chapterId,
            currentPageId = currentPageId,
            snapshotVersion = current.snapshotVersion,
            contextVersion = contextVersion,
            statesByPageId = current.statesByPageId,
            updatedAtByPageId = current.updatedAtByPageId,
        )
        _state.value = next
        next
    }

    fun markPageForReload(pageId: Long): Long = synchronized(lock) {
        val next = (reloadNonces[pageId] ?: 0L) + 1L
        reloadNonces[pageId] = next
        next
    }

    fun reloadNonce(pageId: Long): Long = synchronized(lock) {
        reloadNonces[pageId] ?: 0L
    }

    private fun buildDerived(
        chapterId: Long?,
        currentPageId: Long?,
        snapshotVersion: Long,
        contextVersion: Long,
        statesByPageId: Map<Long, TranslationLayerState>,
        updatedAtByPageId: Map<Long, Long>,
    ): ReaderTranslationDerivedState {
        val pageIds = chapterId?.let(chapterPages).orEmpty()
        val progress = if (chapterId == null || pageIds.isEmpty()) {
            null
        } else {
            var ready = 0
            var running = 0
            var failed = 0
            for (id in pageIds) {
                when (statesByPageId[id] ?: TranslationLayerState.IDLE) {
                    TranslationLayerState.READY -> ready++
                    TranslationLayerState.GENERATING -> running++
                    TranslationLayerState.FAILED -> failed++
                    TranslationLayerState.IDLE -> Unit
                }
            }
            ReaderViewModel.ChapterTranslationProgress(
                chapterId = chapterId,
                readyCount = ready,
                runningCount = running,
                failedCount = failed,
                totalCount = pageIds.size,
            ).takeIf { it.hasStarted }
        }
        return ReaderTranslationDerivedState(
            chapterId = chapterId,
            currentPageId = currentPageId,
            snapshotVersion = snapshotVersion,
            contextVersion = contextVersion,
            statesByPageId = statesByPageId,
            updatedAtByPageId = updatedAtByPageId,
            currentPageState = currentPageId?.let { statesByPageId[it] } ?: TranslationLayerState.IDLE,
            chapterProgress = progress,
        )
    }
}

enum class TranslationLayerState {
    IDLE,
    GENERATING,
    READY,
    FAILED,
}
