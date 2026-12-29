package org.skepsun.kototoro.backups.ui.webdav

import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.PendingIntentCompat
import androidx.hilt.work.HiltWorker
import androidx.hilt.work.WorkerAssistedFactory
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.await
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import org.skepsun.kototoro.R
import org.skepsun.kototoro.backups.ui.BaseBackupRestoreService
import org.skepsun.kototoro.core.nav.AppRouter
import org.skepsun.kototoro.core.util.ext.checkNotificationPermission
import org.skepsun.kototoro.core.util.ext.trySetForeground
import java.util.concurrent.TimeUnit

@HiltWorker
class WebDavAutoRestoreWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val runner: WebDavAutoRestoreRunner,
    private val syncState: WebDavSyncState,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        trySetForeground()
        return try {
            runner.run()
            NotificationManagerCompat.from(applicationContext).cancel(PROBLEM_NOTIFICATION_ID)
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (canRetryAutoRestore(runAttemptCount)) {
                Result.retry()
            } else {
                // The next app start tries again.
                notifyProblem()
                Result.failure()
            }
        }
    }

    private fun notifyProblem() {
        val (problem) = syncState.currentProblem() ?: return
        if (!applicationContext.checkNotificationPermission(BaseBackupRestoreService.CHANNEL_ID)) return
        BaseBackupRestoreService.createNotificationChannel(applicationContext)
        val message = applicationContext.getString(problem.messageRes)
        val notification = NotificationCompat.Builder(applicationContext, BaseBackupRestoreService.CHANNEL_ID)
            .setContentTitle(applicationContext.getString(R.string.webdav_sync_attention_title))
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setSilent(true)
            .setAutoCancel(true)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentIntent(
                PendingIntentCompat.getActivity(
                    applicationContext,
                    0,
                    AppRouter.periodicBackupSettingsIntent(applicationContext),
                    0,
                    false,
                ),
            )
            .build()
        NotificationManagerCompat.from(applicationContext).notify(PROBLEM_NOTIFICATION_ID, notification)
    }

    override suspend fun getForegroundInfo(): ForegroundInfo {
        BaseBackupRestoreService.createNotificationChannel(applicationContext)
        val notification = NotificationCompat.Builder(applicationContext, BaseBackupRestoreService.CHANNEL_ID)
            .setContentTitle(applicationContext.getString(R.string.webdav_auto_restore))
            .setContentText(applicationContext.getString(R.string.checking_for_backups))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setDefaults(0)
            .setOngoing(true)
            .setSilent(true)
            .setProgress(0, 0, true)
            .setSmallIcon(R.drawable.ic_backup_restore)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_DEFERRED)
            .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        private const val UNIQUE_WORK_NAME = "webdav_auto_restore"
        private const val NOTIFICATION_ID = 2001
        private const val PROBLEM_NOTIFICATION_ID = 2002

        suspend fun enqueue(context: Context, delayMs: Long) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val request = OneTimeWorkRequestBuilder<WebDavAutoRestoreWorker>()
                .setConstraints(constraints)
                .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.MINUTES)
                .build()
            NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
            WorkManager.getInstance(context)
                .enqueueUniqueWork(UNIQUE_WORK_NAME, ExistingWorkPolicy.KEEP, request)
                .await()
        }
    }

    @AssistedFactory
    interface Factory : WorkerAssistedFactory<WebDavAutoRestoreWorker>
}

/** Runs per app start, the first one included, 10 and 20 minutes apart: a lasting failure must not drain the battery. */
private const val MAX_AUTO_RESTORE_RUNS = 3

/** [runAttemptCount] is WorkManager's: 0 during the first run. */
internal fun canRetryAutoRestore(runAttemptCount: Int): Boolean = runAttemptCount + 1 < MAX_AUTO_RESTORE_RUNS
