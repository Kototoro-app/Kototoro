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
import org.skepsun.kototoro.sourcescore.domain.SourceScoreDays
import org.skepsun.kototoro.sourcescore.domain.SourceScoreUploadState
import kotlin.random.Random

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
            } else if (service.isCleanupPending()) {
                enqueue(TAG_CLEANUP, NetworkType.NOT_REQUIRED)
            }
            enqueueUploadOrWithdraw(ExistingWorkPolicy.KEEP)
        }

        /** For the start of the app: finishes a removal the last process did not get to. */
        fun enqueuePendingCleanup() {
            // Turned on again, the next check removes them before it downloads anything, and that needs the network.
            if (SourceScoreFeature.isAvailable && !settings.isSourceScoreDownloadEnabled && service.isCleanupPending()) {
                enqueue(TAG_CLEANUP, NetworkType.NOT_REQUIRED)
            }
            enqueueUploadOrWithdraw(ExistingWorkPolicy.KEEP)
        }

        /** The reader just turned upload on or off, or chose to withdraw: reschedule from the new state. */
        fun onUploadSwitched() {
            if (!SourceScoreFeature.isAvailable) return
            if (settings.isSourceScoreUploadEnabled) {
                workManager.cancelUniqueWork(TAG_WITHDRAW)
                enqueueUpload(ExistingWorkPolicy.REPLACE)
            } else {
                workManager.cancelUniqueWork(TAG_UPLOAD)
                enqueueWithdraw(ExistingWorkPolicy.REPLACE)
            }
        }

        /** Adult/region/privacy conditions changed: drop queued upload work and schedule from the new state. */
        fun onUploadPrivacyChanged() {
            if (!SourceScoreFeature.isAvailable) return
            workManager.cancelUniqueWork(TAG_UPLOAD)
            if (settings.isSourceScoreUploadEnabled) {
                enqueueUpload(ExistingWorkPolicy.REPLACE)
            }
        }

        /** Cancels any in-flight or queued upload task; withdrawal work is separate and untouched. */
        fun cancelUpload() {
            workManager.cancelUniqueWork(TAG_UPLOAD)
        }

        /** Called by the upload worker after its single day, so the next day follows the spacing and backoff. */
        fun enqueueUploadAfterRun() {
            if (!SourceScoreFeature.isAvailable || !settings.isSourceScoreUploadEnabled) return
            enqueueUpload(ExistingWorkPolicy.APPEND_OR_REPLACE)
        }

        /** Called by the withdrawal branch after its single day; withdrawal is scheduled independently. */
        fun enqueueWithdrawAfterRun() {
            if (!SourceScoreFeature.isAvailable || settings.isSourceScoreUploadEnabled) return
            enqueueWithdraw(ExistingWorkPolicy.APPEND_OR_REPLACE)
        }

        private fun enqueueUploadOrWithdraw(policy: ExistingWorkPolicy) {
            if (!SourceScoreFeature.isAvailable) return
            if (settings.isSourceScoreUploadEnabled) {
                enqueueUpload(policy)
            } else {
                enqueueWithdraw(policy)
            }
        }

        private fun enqueueUpload(policy: ExistingWorkPolicy) {
            if (runCatching { service.hasWithdrawalPending() }.getOrDefault(false)) return
            val delay = nextUploadDelayMillis() ?: return
            val request = OneTimeWorkRequestBuilder<SourceScoreUploadWorker>()
                .setInputData(androidx.work.workDataOf(SourceScoreUploadWorker.KEY_WITHDRAW to false))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setInitialDelay(delay, TimeUnit.MILLISECONDS)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.HOURS)
                .addTag(TAG_UPLOAD)
                .build()
            workManager.enqueueUniqueWork(TAG_UPLOAD, policy, request)
        }

        private fun enqueueWithdraw(policy: ExistingWorkPolicy) {
            val delay = nextUploadDelayMillis() ?: return
            val request = OneTimeWorkRequestBuilder<SourceScoreUploadWorker>()
                .setInputData(androidx.work.workDataOf(SourceScoreUploadWorker.KEY_WITHDRAW to true))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setInitialDelay(delay, TimeUnit.MILLISECONDS)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.HOURS)
                .addTag(TAG_WITHDRAW)
                .build()
            workManager.enqueueUniqueWork(TAG_WITHDRAW, policy, request)
        }

        /**
         * When the next upload or withdrawal step is allowed: immediately for a queued withdrawal (unless the
         * six-hour pseudonym spacing or Retry-After still applies), otherwise after Retry-After/backoff, the six-hour
         * upload spacing, or the next UTC day plus a random 1–12 hour offset.
         */
        internal fun nextUploadDelayMillis(now: Long = System.currentTimeMillis()): Long? {
            val state = runCatching { service.uploadState() }.getOrDefault(SourceScoreUploadState())
            if (!settings.isSourceScoreUploadEnabled) {
                if (state.withdrawDays.isEmpty()) return null
                return maxOf(
                    (state.nextAttemptAt - now).coerceAtLeast(0),
                    spacingDelay(state, now),
                )
            }
            val retry = state.nextAttemptAt - now
            if (retry > 0) return retry
            if (state.lastUploadAt > 0) {
                val spacing = state.lastUploadAt + UPLOAD_SPACING_MILLIS - now
                if (spacing > 0) return spacing
            }
            spacingDelay(state, now).let { if (it > 0) return it }
            val today = SourceScoreDays.today(now)
            val nextMidnight = (today + 1) * DAY_MILLIS
            // 1–12 hours after UTC midnight: the random part stays below 12 hours.
            val offset = HOUR_MILLIS + Random.nextLong(11 * HOUR_MILLIS)
            return (nextMidnight - now).coerceAtLeast(0) + offset
        }

        private fun spacingDelay(state: SourceScoreUploadState, now: Long): Long =
            if (state.lastSubmittedAt > 0) (state.lastSubmittedAt + UPLOAD_SPACING_MILLIS - now).coerceAtLeast(0) else 0L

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
            const val TAG_UPLOAD = "source_score_upload"
            const val TAG_WITHDRAW = "source_score_withdraw"
            const val DAY_MILLIS = 24 * 60 * 60 * 1000L
            const val HOUR_MILLIS = 60 * 60 * 1000L
            const val UPLOAD_SPACING_MILLIS = 6 * HOUR_MILLIS
        }
    }
}
