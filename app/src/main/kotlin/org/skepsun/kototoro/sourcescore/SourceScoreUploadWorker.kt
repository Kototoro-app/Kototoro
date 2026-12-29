package org.skepsun.kototoro.sourcescore

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import org.skepsun.kototoro.core.library.sourcescore.SourceScoreService
import org.skepsun.kototoro.core.library.sourcescore.SourceScoreUploadResult
import org.skepsun.kototoro.parsers.util.runCatchingCancellable

/**
 * Moves voluntary upload or withdrawal one day forward per run. The scheduler places it in the random UTC-day window
 * (or immediately for a queued withdrawal); the service enforces the six-hour spacing, Retry-After and exponential
 * backoff and records when the next step is due.
 */
@HiltWorker
class SourceScoreUploadWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted workerParams: WorkerParameters,
    private val service: SourceScoreService,
    private val scheduler: SourceScoreWorker.Scheduler,
) : CoroutineWorker(context, workerParams) {

    override suspend fun doWork(): Result {
        if (!SourceScoreFeature.isAvailable) return Result.success()
        val withdraw = inputData.getBoolean(KEY_WITHDRAW, false)
        val result = runCatchingCancellable {
            if (withdraw) service.withdrawOnce() else service.uploadOnce()
        }
        if (result.isFailure) return Result.retry()
        // A failed local persistence is distinct from a protocol failure: let WorkManager apply its backoff instead of
        // enqueueing another zero-delay withdrawal/upload run that would hit the same failing store immediately.
        if (result.getOrThrow() == SourceScoreUploadResult.PERSIST_FAILED) return Result.retry()
        if (withdraw) {
            scheduler.enqueueWithdrawAfterRun()
        } else {
            scheduler.enqueueUploadAfterRun()
        }
        return Result.success()
    }

    companion object {
        const val KEY_WITHDRAW = "withdraw"
    }
}
