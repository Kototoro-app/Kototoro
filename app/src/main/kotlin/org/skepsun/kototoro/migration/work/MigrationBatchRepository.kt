package org.skepsun.kototoro.migration.work

import android.content.Context
import androidx.room.withTransaction
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.await
import androidx.work.workDataOf
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.db.entity.RestoreCheckpointEntity
import org.skepsun.kototoro.migration.domain.MigrationDataFlag
import org.skepsun.kototoro.migration.domain.MigrationMode
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

enum class MigrationBatchKind { MIGRATION, DUPLICATES }

@Singleton
class MigrationBatchRepository @Inject constructor(
    @ApplicationContext context: Context,
    private val database: MangaDatabase,
) {
    private val workManager = WorkManager.getInstance(context)
    private val checkpoints = database.getRestoreCheckpointDao()
    internal val executionMutex = Mutex()

    val activeWork = workManager.getWorkInfosForUniqueWorkFlow(WORK_NAME)
        .map { work -> work.firstOrNull { !it.state.isFinished } }

    fun observe(id: UUID) = workManager.getWorkInfoByIdFlow(id)

    suspend fun enqueue(
        kind: MigrationBatchKind,
        items: List<MigrationBatchItem>,
        mode: MigrationMode = MigrationMode.REPLACE,
        flags: Set<MigrationDataFlag> = MigrationDataFlag.ALL,
    ): UUID? = withContext(NonCancellable + Dispatchers.IO) {
        if (items.isEmpty() || hasActiveWork()) return@withContext null
        executionMutex.withLock {
            if (hasActiveWork()) return@withLock null
            val request = OneTimeWorkRequestBuilder<MigrationBatchWorker>()
                .addTag(kind.name)
                .setInputData(
                    workDataOf(KEY_KIND to kind.name, KEY_MODE to mode.name, KEY_FLAGS to MigrationDataFlag.toBits(flags)),
                )
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .build()
            val now = System.currentTimeMillis()
            val checkpointMode = "library_batch/${kind.name}"
            database.withTransaction {
                checkpoints.pruneBatchItems(checkpointMode, now - CHECKPOINT_RETENTION)
                for (chunk in items.withIndex().asSequence().chunked(32)) {
                    checkpoints.insertBatchItems(chunk.map { (index, item) ->
                        val originId = (item as? MigrationBatchItem.Migrate)?.originId ?: 0L
                        RestoreCheckpointEntity(
                            id = "${prefix(request.id)}$index/$originId",
                            mode = checkpointMode,
                            sectionsJson = json.encodeToString<MigrationBatchItem>(item),
                            doneJson = "0",
                            mappingJson = null,
                            updatedAt = now,
                        )
                    })
                }
            }
            workManager.enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.KEEP, request).await()
            request.id
        }
    }

    fun cancel(id: UUID) {
        workManager.cancelWorkById(id)
    }

    internal suspend fun outcomes(id: UUID) =
        checkpoints.findBatchOutcomes(prefix(id)).sortedBy { it.id.substringAfter(prefix(id)).substringBefore('/').toInt() }

    internal suspend fun loadItem(id: String): MigrationBatchItem =
        json.decodeFromString(checkNotNull(checkpoints.findById(id)).sectionsJson)

    internal suspend fun checkpoint(id: String, completed: Int? = null, error: String? = null) {
        check(checkpoints.updateBatchItem(id, completed?.toString(), error) == 1)
    }

    private suspend fun hasActiveWork() = activeWork.first() != null

    companion object {
        private const val WORK_NAME = "library_migration_batch"
        private const val CHECKPOINT_RETENTION = 7 * 24 * 60 * 60 * 1000L
        private val json = Json { allowSpecialFloatingPointValues = true }
        private fun prefix(id: UUID) = "library-batch/$id/"

        internal const val KEY_KIND = "kind"
        internal const val KEY_MODE = "mode"
        internal const val KEY_FLAGS = "flags"
        internal const val KEY_TOTAL = "total"
        internal const val KEY_DONE = "done"
        internal const val KEY_FAILED = "failed"
        internal const val ITEM_FINISHED = -1

        internal fun WorkInfo.isBatch(kind: MigrationBatchKind) = kind.name in tags
    }
}
