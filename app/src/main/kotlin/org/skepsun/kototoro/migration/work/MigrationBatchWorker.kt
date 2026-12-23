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
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.skepsun.kototoro.R
import org.skepsun.kototoro.alternatives.domain.MigrateUseCase
import org.skepsun.kototoro.core.parser.ContentDataRepository
import org.skepsun.kototoro.core.util.ext.printStackTraceDebug
import org.skepsun.kototoro.migration.domain.MergeDuplicatesUseCase
import org.skepsun.kototoro.migration.domain.MigrationDataFlag
import org.skepsun.kototoro.migration.domain.MigrationMode
import org.skepsun.kototoro.migration.domain.MigrationTargetValidation
import org.skepsun.kototoro.migration.work.MigrationBatchRepository.Companion.ITEM_FINISHED
import org.skepsun.kototoro.migration.work.MigrationBatchRepository.Companion.KEY_DONE
import org.skepsun.kototoro.migration.work.MigrationBatchRepository.Companion.KEY_FAILED
import org.skepsun.kototoro.migration.work.MigrationBatchRepository.Companion.KEY_FLAGS
import org.skepsun.kototoro.migration.work.MigrationBatchRepository.Companion.KEY_KIND
import org.skepsun.kototoro.migration.work.MigrationBatchRepository.Companion.KEY_MODE
import org.skepsun.kototoro.migration.work.MigrationBatchRepository.Companion.KEY_TOTAL
import org.skepsun.kototoro.parsers.model.Content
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

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        batches.executionMutex.withLock {
            val mode = MigrationMode.valueOf(checkNotNull(inputData.getString(KEY_MODE)))
            val flags = MigrationDataFlag.fromBits(inputData.getInt(KEY_FLAGS, 0))
            val items = batches.outcomes(id)
            if (items.isEmpty()) return@withLock Result.failure()

            val preflightFailedIds = HashSet<String>()
            if (inputData.getString(KEY_KIND) == MigrationBatchKind.MIGRATION.name) {
                val pending = items.filter { it.done.toInt() != ITEM_FINISHED && it.error == null }
                val pendingIds = pending.mapTo(HashSet()) { it.id }
                val pendingOrigins = ArrayList<Content>(pending.size)
                val candidates = pending.map { entry ->
                    runCatchingCancellable {
                        val item = batches.loadItem(entry.id) as? MigrationBatchItem.Migrate
                            ?: error("Invalid migration item")
                        val origin = contentRepository.findContentById(item.originId, false)
                            ?: error("The original work is no longer in the library")
                        pendingOrigins += origin
                        item.requireOrigin(origin)
                        val target = contentRepository.resolveStoredContent(item.target.toContent())
                        MigrationTargetValidation.MigrationBatchCandidate(entry.id, origin, target)
                    }.getOrElse { error ->
                        MigrationTargetValidation.MigrationBatchCandidate(
                            id = entry.id,
                            origin = null,
                            target = null,
                            failure = error.localizedMessage ?: error.javaClass.simpleName,
                        )
                    }
                }
                val batchOrigins = ArrayList<Content>(pendingOrigins)
                val completedTargets = ArrayList<Content>()
                var completedTargetFailure: String? = null
                // Include finished and previously failed items too: their origins and committed
                // targets still protect the remaining items.
                for (entry in items) {
                    if (entry.id in pendingIds) continue
                    val completed = entry.done.toInt() == ITEM_FINISHED
                    val loaded = runCatchingCancellable { batches.loadItem(entry.id) }
                    val item = loaded.getOrNull()
                    if (item !is MigrationBatchItem.Migrate) {
                        if (completed && completedTargetFailure == null) {
                            val reason = loaded.exceptionOrNull()?.let {
                                it.localizedMessage ?: it.javaClass.simpleName
                            }
                            completedTargetFailure = if (reason == null) {
                                "A completed migration item target could not be determined"
                            } else {
                                "A completed migration item target could not be determined: $reason"
                            }
                        }
                        continue
                    }
                    runCatchingCancellable {
                        contentRepository.findContentById(item.originId, false)
                    }.getOrNull()?.let { batchOrigins += it }
                    if (!completed) continue
                    val rawTargetResult = runCatchingCancellable { item.target.toContent() }
                    val rawTarget = rawTargetResult.getOrNull()
                    if (rawTarget == null) {
                        if (completedTargetFailure == null) {
                            val reason = rawTargetResult.exceptionOrNull()?.let {
                                it.localizedMessage ?: it.javaClass.simpleName
                            }
                            completedTargetFailure = if (reason == null) {
                                "A completed migration item target could not be determined"
                            } else {
                                "A completed migration item target could not be determined: $reason"
                            }
                        }
                        continue
                    }
                    val resolvedTarget = runCatchingCancellable {
                        contentRepository.resolveStoredContent(rawTarget)
                    }.getOrNull()
                    completedTargets += resolvedTarget ?: rawTarget
                }
                val validation = MigrationTargetValidation.validateBatch(
                    candidates = candidates,
                    completedTargets = completedTargets,
                    batchOrigins = batchOrigins,
                    completedTargetFailure = completedTargetFailure,
                )
                for ((entryId, message) in validation.failures) {
                    batches.checkpoint(entryId, error = message)
                    preflightFailedIds += entryId
                }
            }

            var done = items.count { it.done.toInt() == ITEM_FINISHED }
            var failed = items.count { it.done.toInt() != ITEM_FINISHED && it.error != null } + preflightFailedIds.size
            val notificationManager = NotificationManagerCompat.from(applicationContext)
            val inForeground = runCatchingCancellable {
                setForeground(foregroundInfo(done + failed, items.size))
            }.onFailure { it.printStackTraceDebug() }.isSuccess
            var lastUpdate = SystemClock.elapsedRealtime() - PROGRESS_INTERVAL_MS
            for (entry in items) {
                currentCoroutineContext().ensureActive()
                val completed = entry.done.toInt()
                if (completed == ITEM_FINISHED || entry.error != null || entry.id in preflightFailedIds) continue
                runCatchingCancellable {
                    when (val item = batches.loadItem(entry.id)) {
                        is MigrationBatchItem.Migrate -> {
                            val origin = checkNotNull(contentRepository.findContentById(item.originId, withChapters = false))
                            item.requireOrigin(origin)
                            migrate(
                                origin,
                                item.target.toContent(),
                                mode,
                                flags,
                                onLocalCommit = { batches.checkpoint(entry.id, ITEM_FINISHED) },
                                onPostCommitError = {
                                    // ITEM_FINISHED was written in the same transaction as the migration.
                                    // Retain that status, even when the optional remote follow-up failed.
                                    batches.checkpoint(entry.id, ITEM_FINISHED, "Follow-up update failed")
                                },
                            )
                        }

                        is MigrationBatchItem.Merge -> {
                            var followUpFailed = false
                            mergeDuplicates.merge(
                                item.keepId,
                                item.steps.drop(completed),
                                onPostCommitError = {
                                    followUpFailed = true
                                    it.printStackTraceDebug()
                                },
                            ) { advanced ->
                                val next = completed + advanced
                                batches.checkpoint(entry.id, if (next == item.steps.size) ITEM_FINISHED else next)
                            }
                            // A warning may only be written once every step is done: the worker skips
                            // items with an error, so writing it earlier would drop the remaining steps on resume.
                            if (followUpFailed) {
                                batches.checkpoint(entry.id, ITEM_FINISHED, "Follow-up update failed")
                            }
                        }
                    }
                }.onSuccess {
                    done++
                }.onFailure { error ->
                    error.printStackTraceDebug()
                    val committed = batches.outcomes(id).any { it.id == entry.id && it.done.toInt() == ITEM_FINISHED }
                    batches.checkpoint(entry.id, error = error.localizedMessage ?: error.javaClass.simpleName)
                    if (committed) done++ else failed++
                }
                val now = SystemClock.elapsedRealtime()
                if (now - lastUpdate >= PROGRESS_INTERVAL_MS) {
                    setProgress(workDataOf(KEY_DONE to done, KEY_FAILED to failed, KEY_TOTAL to items.size))
                    if (inForeground) {
                        val info = foregroundInfo(done + failed, items.size)
                        try {
                            notificationManager.notify(info.notificationId, info.notification)
                        } catch (_: SecurityException) {
                            // The batch can continue when notification permission changes.
                        }
                    }
                    lastUpdate = now
                }
            }
            Result.success(workDataOf(KEY_DONE to done, KEY_FAILED to failed, KEY_TOTAL to items.size))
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
