package org.skepsun.kototoro.core.library

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.skepsun.kototoro.tracking.discovery.TrackingAccountApi
import org.skepsun.kototoro.tracking.discovery.TrackingAccountApi.TrackerProgressSnapshot
import org.skepsun.kototoro.tracking.discovery.TrackingSession
import org.skepsun.kototoro.tracking.domain.TrackingProgressDecision
import org.skepsun.kototoro.tracking.domain.TrackingProgressDirection
import org.skepsun.kototoro.tracking.domain.TrackingProgressHoldReason
import org.skepsun.kototoro.tracking.domain.TrackingProgressPair
import org.skepsun.kototoro.tracking.domain.planTrackingProgress

/** The mapping scope includes the exact source branch and numbering rules. */
data class AniListProgressBinding(
    val localWorkId: Long, val accountId: Int, val mediaId: Int, val mappingScope: String,
    val service: Int = 2, val mediaKind: String = "MANGA",
)
data class AniListProgressBaselineKey(val binding: AniListProgressBinding, val listEntryId: Int)
data class LocalTrackingProgress(val count: Int, val revision: String, val episodeCount: Int? = null)

interface AniListLocalProgressStore {
    /** Null for a stale/disabled binding, switched account or unknown mapping. Zero must be explicit. */
    suspend fun observe(binding: AniListProgressBinding): LocalTrackingProgress?
    suspend fun canImport(binding: AniListProgressBinding, target: Int): Boolean

    /** Atomically compare and write completion; don't move the resume cursor or emit a scrobble. */
    suspend fun importCompletion(binding: AniListProgressBinding, expected: LocalTrackingProgress, target: Int): Boolean

    suspend fun readBaseline(key: AniListProgressBaselineKey): Int?
    suspend fun saveBaseline(key: AniListProgressBaselineKey, progress: Int)
}

/** A foreground user's one-time consent applies only to the exact pair they reviewed. */
class AniListAdvanceProposal internal constructor(
    internal val binding: AniListProgressBinding,
    internal val local: LocalTrackingProgress,
    internal val remote: TrackerProgressSnapshot,
    internal val baseline: Int?,
    val direction: TrackingProgressDirection,
    val target: Int,
)

sealed interface AniListSyncResult {
    data class Held(
        val reason: TrackingProgressHoldReason,
        val observed: TrackingProgressPair,
        val proposal: AniListAdvanceProposal? = null,
    ) : AniListSyncResult
    data class InSync(val progress: Int) : AniListSyncResult
    data class Advanced(val direction: TrackingProgressDirection, val progress: Int) : AniListSyncResult
    data object Stale : AniListSyncResult
}

/** One instance per library. Each platform supplies the active account and bound-work storage. */
class AniListProgressSync(private val api: TrackingAccountApi, private val store: AniListLocalProgressStore) {
    private val mutex = Mutex()

    suspend fun sync(binding: AniListProgressBinding, session: TrackingSession): AniListSyncResult =
        reconcile(binding, session, requireConfirmation = false)

    /** Compare both sides without applying an advance until the user confirms the exact proposal. */
    suspend fun preview(binding: AniListProgressBinding, session: TrackingSession): AniListSyncResult =
        reconcile(binding, session, requireConfirmation = true)

    private suspend fun reconcile(
        binding: AniListProgressBinding,
        session: TrackingSession,
        requireConfirmation: Boolean,
    ): AniListSyncResult = mutex.withLock {
        require(binding.service == session.service && binding.accountId > 0 && session.userId.toIntOrNull() == binding.accountId && binding.mappingScope.isNotBlank())
        val local = store.observe(binding)
        val remote = if (local == null) null else api.readTrackerProgress(session, binding.mediaId, binding.kind(local.episodeCount))
        val observed = TrackingProgressPair(local?.count, remote?.progress)
        if (local == null || remote == null) {
            return@withLock AniListSyncResult.Held(TrackingProgressHoldReason.UNKNOWN_PROGRESS, observed)
        }
        if (local.episodeCount != remote.completedSeriesEpisodes) {
            return@withLock AniListSyncResult.Held(TrackingProgressHoldReason.UNVERIFIED_MAPPING, observed)
        }
        val key = AniListProgressBaselineKey(binding, remote.entryId)
        val baseline = store.readBaseline(key)
        val canImport = remote.progress > local.count && store.canImport(binding, remote.progress)
        val canUpload = local.count > remote.progress && local.count <= 100_000
        val decision = planTrackingProgress(observed, baseline, canApplyToLocal = canImport, canApplyToTracker = canUpload)
        when (decision) {
            is TrackingProgressDecision.Hold -> {
                val proposal = if (decision.reason == TrackingProgressHoldReason.FIRST_SYNC_MISMATCH ||
                    decision.reason == TrackingProgressHoldReason.CHANGED_ON_BOTH_SIDES
                ) when {
                    canImport -> AniListAdvanceProposal(binding, local, remote, baseline, TrackingProgressDirection.TO_LOCAL, remote.progress)
                    canUpload -> AniListAdvanceProposal(binding, local, remote, baseline, TrackingProgressDirection.TO_TRACKER, local.count)
                    else -> null
                } else null
                AniListSyncResult.Held(decision.reason, observed, proposal)
            }
            is TrackingProgressDecision.InSync -> {
                if (store.observe(binding) != local) return@withLock AniListSyncResult.Stale
                store.saveBaseline(key, decision.progress)
                AniListSyncResult.InSync(decision.progress)
            }
            is TrackingProgressDecision.Advance -> if (requireConfirmation || binding.service != 2 || local.episodeCount != null) {
                AniListSyncResult.Held(
                    TrackingProgressHoldReason.CONFIRMATION_REQUIRED,
                    observed,
                    AniListAdvanceProposal(binding, local, remote, baseline, decision.direction, decision.target),
                )
            } else {
                advance(binding, session, local, remote, decision.direction, decision.target)
            }
        }
    }

    /** Only an explicit action should call this; declining leaves both sides untouched. */
    suspend fun confirmAdvance(proposal: AniListAdvanceProposal, session: TrackingSession): AniListSyncResult = mutex.withLock {
        val binding = proposal.binding
        if (session.service != binding.service || session.userId.toIntOrNull() != binding.accountId || store.observe(binding) != proposal.local ||
            store.readBaseline(AniListProgressBaselineKey(binding, proposal.remote.entryId)) != proposal.baseline ||
            proposal.direction == TrackingProgressDirection.TO_LOCAL && !store.canImport(binding, proposal.target)
        ) return@withLock AniListSyncResult.Stale
        advance(binding, session, proposal.local, proposal.remote, proposal.direction, proposal.target)
    }

    private fun AniListProgressBinding.kind(episodes: Int?) = if (episodes != null) "VIDEO" else mediaKind

    private suspend fun advance(
        binding: AniListProgressBinding,
        session: TrackingSession,
        local: LocalTrackingProgress,
        remote: TrackerProgressSnapshot,
        direction: TrackingProgressDirection,
        target: Int,
    ): AniListSyncResult {
        if (store.observe(binding) != local) return AniListSyncResult.Stale
        val applied = when (direction) {
            TrackingProgressDirection.TO_TRACKER -> api.advanceTrackerProgress(session, binding.mediaId, binding.kind(local.episodeCount), remote, target) {
                store.observe(binding) == local
            }
            TrackingProgressDirection.TO_LOCAL ->
                api.readTrackerProgress(session, binding.mediaId, binding.kind(local.episodeCount)) == remote &&
                    store.importCompletion(binding, local, target)
        }
        if (!applied || store.observe(binding)?.count != target) return AniListSyncResult.Stale
        store.saveBaseline(AniListProgressBaselineKey(binding, remote.entryId), target)
        return AniListSyncResult.Advanced(direction, target)
    }
}
