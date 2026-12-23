package org.skepsun.kototoro.migration.work

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.skepsun.kototoro.alternatives.domain.MigrateUseCase
import org.skepsun.kototoro.core.parser.ContentDataRepository
import org.skepsun.kototoro.core.util.ext.printStackTraceDebug
import org.skepsun.kototoro.migration.domain.MergeDuplicatesUseCase
import org.skepsun.kototoro.migration.domain.MigrationDataFlag
import org.skepsun.kototoro.migration.domain.MigrationMode
import org.skepsun.kototoro.migration.domain.MigrationTargetValidation
import org.skepsun.kototoro.migration.work.MigrationBatchRepository.Companion.ITEM_FINISHED
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
import java.util.UUID

internal data class MigrationBatchRunResult(val done: Int, val failed: Int, val total: Int)

/**
 * Preflight and execution loop of a library migration batch, free of Android framework classes so the worker
 * only keeps notifications, the foreground service and progress throttling.
 */
internal class MigrationBatchRunner(
    private val batches: MigrationBatchRepository,
    private val contentRepository: ContentDataRepository,
    private val migrate: MigrateUseCase,
    private val mergeDuplicates: MergeDuplicatesUseCase,
) {

    /** Returns null when [batchId] has no recorded items. */
    suspend fun run(
        batchId: UUID,
        kind: MigrationBatchKind?,
        mode: MigrationMode,
        flags: Set<MigrationDataFlag>,
        onStart: suspend (done: Int, failed: Int, total: Int) -> Unit = { _, _, _ -> },
        onProgress: suspend (done: Int, failed: Int, total: Int) -> Unit = { _, _, _ -> },
    ): MigrationBatchRunResult? {
        val items = batches.outcomes(batchId)
        if (items.isEmpty()) return null

        val preflightFailedIds = HashSet<String>()
        if (kind == MigrationBatchKind.MIGRATION) {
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
        onStart(done, failed, items.size)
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
                val committed = batches.outcomes(batchId).any { it.id == entry.id && it.done.toInt() == ITEM_FINISHED }
                batches.checkpoint(entry.id, error = error.localizedMessage ?: error.javaClass.simpleName)
                if (committed) done++ else failed++
            }
            onProgress(done, failed, items.size)
        }
        return MigrationBatchRunResult(done, failed, items.size)
    }
}
