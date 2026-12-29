package org.skepsun.kototoro.sourcescore

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import org.skepsun.kototoro.core.library.sourcescore.SourceProbeRecorder
import org.skepsun.kototoro.core.library.sourcescore.SourceScoreService
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
import org.skepsun.kototoro.sourcescore.domain.SourceScoreRegion

/**
 * Changes the score switches and carries out what follows from them. That work belongs to the process, not to the
 * settings page: turning the download off and leaving at once must still remove what was downloaded.
 */
@Singleton
class SourceScoreControl internal constructor(
    private val settings: AppSettings,
    private val service: SourceScoreService,
    private val ranker: SourceScoreRanker,
    private val recorder: SourceProbeRecorder,
    private val scheduler: SourceScoreWorker.Scheduler,
    private val scope: CoroutineScope,
) {

    @Inject
    constructor(
        settings: AppSettings,
        service: SourceScoreService,
        ranker: SourceScoreRanker,
        recorder: SourceProbeRecorder,
        scheduler: SourceScoreWorker.Scheduler,
    ) : this(settings, service, ranker, recorder, scheduler, CoroutineScope(SupervisorJob() + Dispatchers.IO))

    /** Entering a page that shows scores: refresh the board and ask for a background check. */
    fun onPageOpened(): Job {
        scheduler.enqueue()
        return scope.launch { runCatchingCancellable { ranker.refresh() } }
    }

    fun setDownloadEnabled(enabled: Boolean): Job {
        settings.isSourceScoreDownloadEnabled = enabled
        if (!enabled) {
            // Written down first: if the process ends here, the next start still finds the table to empty.
            service.markCleanupPending()
            ranker.dropCommunity()
        }
        return syncNow()
    }

    fun setAdultEnabled(enabled: Boolean): Job {
        settings.isSourceScoreAdultEnabled = enabled
        if (!enabled) ranker.dropCommunity()
        return scope.launch { runCatchingCancellable { ranker.refresh() } }
    }

    fun setRegion(region: SourceScoreRegion): Job? {
        if (settings.sourceScoreRegion == region) return null
        settings.sourceScoreRegion = region
        ranker.dropCommunity()
        return if (settings.isSourceScoreDownloadEnabled) syncNow() else null
    }

    /** False when the stored counts could not be removed yet; the recorder tries again before it writes anything. */
    suspend fun clearLocalStats(): Boolean = scope.async {
        val isCleared = runCatchingCancellable { recorder.clear() }.getOrDefault(false)
        runCatchingCancellable { ranker.refresh() }
        isCleared
    }.await()

    private fun syncNow(): Job = scope.launch {
        runCatchingCancellable { service.sync(force = true) }
        // Goes on where this try has failed, also after the process is gone.
        scheduler.enqueue()
        runCatchingCancellable { ranker.refresh() }
    }
}
