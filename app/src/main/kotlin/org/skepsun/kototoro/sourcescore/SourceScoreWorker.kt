package org.skepsun.kototoro.sourcescore

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.Reusable
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import org.skepsun.kototoro.core.library.sourcescore.SourceScoreService
import org.skepsun.kototoro.core.library.sourcescore.SourceScoreSyncResult
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.parsers.util.runCatchingCancellable

/**
 * Daily score snapshot refresh: unique work, KEEP, connected network; failures only back off silently. Once the reader
 * has turned scores off it removes the downloaded ones instead, and tries again until they are gone.
 */
@HiltWorker
class SourceScoreWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted workerParams: WorkerParameters,
    private val service: SourceScoreService,
    private val ranker: SourceScoreRanker,
) : CoroutineWorker(context, workerParams) {

    override suspend fun doWork(): Result {
        val result = runCatchingCancellable { service.sync() }.getOrNull()
        when (result) {
            SourceScoreSyncResult.UPDATED,
            SourceScoreSyncResult.NOT_MODIFIED,
            SourceScoreSyncResult.DISABLED -> runCatchingCancellable { ranker.refresh() }
            SourceScoreSyncResult.FAILED -> if (org.skepsun.kototoro.BuildConfig.DEBUG) {
                android.util.Log.d("SourceScoreWorker", "score sync failed: ${service.state().lastError}")
            }
            else -> Unit
        }
        return if (service.isCleanupPending()) Result.retry() else Result.success()
    }

    @Reusable
    class Scheduler @Inject constructor(
        private val workManager: WorkManager,
        private val settings: AppSettings,
        private val service: SourceScoreService,
    ) {

        fun enqueue() {
            if (!SourceScoreFeature.isAvailable) return
            if (settings.isSourceScoreDownloadEnabled) {
                enqueue(TAG, NetworkType.CONNECTED)
            } else {
                enqueuePendingCleanup()
            }
        }

        /** For the start of the app: finishes a removal the last process did not get to. */
        fun enqueuePendingCleanup() {
            // Turned on again, the next check removes them before it downloads anything, and that needs the network.
            if (SourceScoreFeature.isAvailable && !settings.isSourceScoreDownloadEnabled && service.isCleanupPending()) {
                enqueue(TAG_CLEANUP, NetworkType.NOT_REQUIRED)
            }
        }

        private fun enqueue(name: String, networkType: NetworkType) {
            val request = OneTimeWorkRequestBuilder<SourceScoreWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(networkType).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
                .addTag(name)
                .build()
            workManager.enqueueUniqueWork(name, ExistingWorkPolicy.KEEP, request)
        }

        private companion object {
            const val TAG = "source_score_sync"
            const val TAG_CLEANUP = "source_score_cleanup"
        }
    }
}
