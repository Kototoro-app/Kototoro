package org.skepsun.kototoro.core.library

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.skepsun.kototoro.tracking.discovery.TrackingAccountApi
import org.skepsun.kototoro.tracking.discovery.TrackingSession
import org.skepsun.kototoro.tracking.domain.TrackingProgressDecision
import org.skepsun.kototoro.tracking.domain.TrackingProgressDirection
import org.skepsun.kototoro.tracking.domain.TrackingProgressHoldReason
import org.skepsun.kototoro.tracking.domain.TrackingProgressPair
import org.skepsun.kototoro.tracking.domain.planTrackingProgress

/** The mapping scope includes the exact source branch and numbering rules. */
data class AniListProgressBinding(val localWorkId: Long, val accountId: Int, val mediaId: Int, val mappingScope: String)
data class AniListProgressBaselineKey(val binding: AniListProgressBinding, val listEntryId: Int)
data class LocalTrackingProgress(val count: Int, val revision: String)

interface AniListLocalProgressStore {
    /** Null for a stale/disabled binding, switched account or unknown mapping. Zero must be explicit. */
    suspend fun observe(binding: AniListProgressBinding): LocalTrackingProgress?
    suspend fun canImport(binding: AniListProgressBinding, target: Int): Boolean

    /** Atomically compare and write completion; don't move the resume cursor or emit a scrobble. */
    suspend fun importCompletion(binding: AniListProgressBinding, expected: LocalTrackingProgress, target: Int): Boolean

    suspend fun readBaseline(key: AniListProgressBaselineKey): Int?
    suspend fun saveBaseline(key: AniListProgressBaselineKey, progress: Int)
}

sealed interface AniListSyncResult {
    data class Held(val reason: TrackingProgressHoldReason, val observed: TrackingProgressPair) : AniListSyncResult
    data class InSync(val progress: Int) : AniListSyncResult
    data class Advanced(val direction: TrackingProgressDirection, val progress: Int) : AniListSyncResult
    data object Stale : AniListSyncResult
}

/** One instance per library. Each platform supplies the active account and bound-work storage. */
class AniListProgressSync(private val api: TrackingAccountApi, private val store: AniListLocalProgressStore) {
    private val mutex = Mutex()

    suspend fun sync(binding: AniListProgressBinding, session: TrackingSession): AniListSyncResult = mutex.withLock {
        require(binding.accountId > 0 && session.userId.toIntOrNull() == binding.accountId && binding.mappingScope.isNotBlank())
        val local = store.observe(binding)
        val remote = if (local == null) null else api.readAniListProgress(session, binding.mediaId)
        val observed = TrackingProgressPair(local?.count, remote?.progress)
        if (local == null || remote == null) return@withLock AniListSyncResult.Held(TrackingProgressHoldReason.UNKNOWN_PROGRESS, observed)
        val key = AniListProgressBaselineKey(binding, remote.entryId)
        val decision = planTrackingProgress(observed, store.readBaseline(key),
            canApplyToLocal = remote.progress > local.count && store.canImport(binding, remote.progress),
            canApplyToTracker = local.count <= 100_000)
        when (decision) {
            is TrackingProgressDecision.Hold -> AniListSyncResult.Held(decision.reason, observed)
            is TrackingProgressDecision.InSync -> {
                if (store.observe(binding) != local) return@withLock AniListSyncResult.Stale
                store.saveBaseline(key, decision.progress)
                AniListSyncResult.InSync(decision.progress)
            }
            is TrackingProgressDecision.Advance -> {
                if (store.observe(binding) != local) return@withLock AniListSyncResult.Stale
                val applied = when (decision.direction) {
                    TrackingProgressDirection.TO_TRACKER ->
                        api.advanceAniListProgress(session, binding.mediaId, remote, decision.target) {
                            store.observe(binding) == local
                        }
                    TrackingProgressDirection.TO_LOCAL -> api.readAniListProgress(session, binding.mediaId) == remote &&
                        store.importCompletion(binding, local, decision.target)
                }
                if (!applied || store.observe(binding)?.count != decision.target) return@withLock AniListSyncResult.Stale
                store.saveBaseline(key, decision.target)
                AniListSyncResult.Advanced(decision.direction, decision.target)
            }
        }
    }
}
