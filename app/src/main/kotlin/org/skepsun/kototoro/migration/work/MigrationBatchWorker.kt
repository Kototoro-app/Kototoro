package org.skepsun.kototoro.migration.work

import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.SystemClock
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.skepsun.kototoro.R
import org.skepsun.kototoro.alternatives.domain.MigrateUseCase
import org.skepsun.kototoro.core.parser.ContentDataRepository
import org.skepsun.kototoro.core.util.ext.printStackTraceDebug
import org.skepsun.kototoro.migration.domain.MergeDuplicatesUseCase
import org.skepsun.kototoro.migration.domain.MigrationDataFlag
import org.skepsun.kototoro.migration.domain.MigrationMode
import org.skepsun.kototoro.migration.work.MigrationBatchRepository.Companion.KEY_DONE
import org.skepsun.kototoro.migration.work.MigrationBatchRepository.Companion.KEY_FAILED
import org.skepsun.kototoro.migration.work.MigrationBatchRepository.Companion.KEY_FLAGS
import org.skepsun.kototoro.migration.work.MigrationBatchRepository.Companion.KEY_KIND
import org.skepsun.kototoro.migration.work.MigrationBatchRepository.Companion.KEY_MODE
import org.skepsun.kototoro.migration.work.MigrationBatchRepository.Companion.KEY_TOTAL
import org.skepsun.kototoro.parsers.util.runCatchingCancellable

@HiltWorker
class MigrationBatchWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val batches: MigrationBatchRepository,
    private val contentRepository: ContentDataRepository,
    private val migrate: MigrateUseCase,
    private val mergeDuplicates: MergeDuplicatesUseCase,
) : CoroutineWorker(context, params) {

    private val runner = MigrationBatchRunner(batches, contentRepository, migrate, mergeDuplicates)

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        batches.executionMutex.withLock {
            val mode = MigrationMode.valueOf(checkNotNull(inputData.getString(KEY_MODE)))
            val flags = MigrationDataFlag.fromBits(inputData.getInt(KEY_FLAGS, 0))
            val kind = when (inputData.getString(KEY_KIND)) {
                MigrationBatchKind.MIGRATION.name -> MigrationBatchKind.MIGRATION
                MigrationBatchKind.DUPLICATES.name -> MigrationBatchKind.DUPLICATES
                else -> null
            }
            var notificationManager: NotificationManagerCompat? = null
            var inForeground = false
            var lastUpdate = 0L
            val result = runner.run(
                batchId = id,
                kind = kind,
                mode = mode,
                flags = flags,
                onStart = { done, failed, total ->
                    notificationManager = NotificationManagerCompat.from(applicationContext)
                    inForeground = runCatchingCancellable {
                        setForeground(foregroundInfo(done + failed, total))
                    }.onFailure { it.printStackTraceDebug() }.isSuccess
                    lastUpdate = SystemClock.elapsedRealtime() - PROGRESS_INTERVAL_MS
                },
                onProgress = { done, failed, total ->
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastUpdate >= PROGRESS_INTERVAL_MS) {
                        setProgress(workDataOf(KEY_DONE to done, KEY_FAILED to failed, KEY_TOTAL to total))
                        if (inForeground) {
                            val info = foregroundInfo(done + failed, total)
                            try {
                                notificationManager?.notify(info.notificationId, info.notification)
                            } catch (_: SecurityException) {
                                // The batch can continue when notification permission changes.
                            }
                        }
                        lastUpdate = now
                    }
                },
            ) ?: return@withLock Result.failure()
            Result.success(
                workDataOf(KEY_DONE to result.done, KEY_FAILED to result.failed, KEY_TOTAL to result.total),
            )
        }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo = foregroundInfo(0, 0)

    private fun foregroundInfo(completed: Int, total: Int): ForegroundInfo {
        val context = applicationContext
        val title = context.getString(
            if (inputData.getString(KEY_KIND) == MigrationBatchKind.DUPLICATES.name) {
                R.string.library_duplicates_merge
            } else {
                R.string.migration_migrating
            },
        )
        val channel = NotificationChannelCompat.Builder(CHANNEL, NotificationManagerCompat.IMPORTANCE_LOW)
            .setName(context.getString(R.string.migration_title))
            .build()
        NotificationManagerCompat.from(context).createNotificationChannel(channel)
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setContentTitle(title)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setProgress(total, completed, total == 0)
            .addAction(
                0,
                context.getString(android.R.string.cancel),
                WorkManager.getInstance(context).createCancelPendingIntent(id),
            )
            .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }

    private companion object {
        const val CHANNEL = "library_migration_batch"
        const val NOTIFICATION_ID = 73
        const val PROGRESS_INTERVAL_MS = 750L
    }
}
