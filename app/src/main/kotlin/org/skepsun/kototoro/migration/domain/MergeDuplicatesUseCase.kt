package org.skepsun.kototoro.migration.domain

import kotlinx.serialization.Serializable
import org.skepsun.kototoro.alternatives.domain.MigrateUseCase
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.parser.ContentDataRepository
import org.skepsun.kototoro.migration.data.LibraryRow
import javax.inject.Inject

/**
 * Folds duplicate favourites into the one the user keeps. Categories, notes, stats and
 * tracking move over; reading progress moves only when a duplicate was read further than
 * the kept entry, so the furthest progress always survives. The duplicates leave
 * favourites and history, but their rows stay (local downloads, bookmarks).
 */
class MergeDuplicatesUseCase @Inject constructor(
    private val database: MangaDatabase,
    private val contentDataRepository: ContentDataRepository,
    private val migrateUseCase: MigrateUseCase,
) {

    suspend operator fun invoke(keep: LibraryRow, duplicates: List<LibraryRow>) {
        merge(keep.id, plan(keep, duplicates))
    }

    suspend fun merge(
        keepId: Long,
        steps: List<MergeDuplicateStep>,
        onPostCommitError: (suspend (Throwable) -> Unit)? = null,
        onLocalCommit: suspend (completed: Int) -> Unit = {},
    ) {
        val target = checkNotNull(contentDataRepository.findContentById(keepId, withChapters = true)) {
            "Content $keepId not found"
        }
        steps.forEachIndexed { index, step ->
            val flags = if (step.takeProgress) MigrationDataFlag.ALL else MigrationDataFlag.ALL - MigrationDataFlag.PROGRESS
            val source = checkNotNull(contentDataRepository.findContentById(step.duplicateId, withChapters = true)) {
                "Content ${step.duplicateId} not found"
            }
            migrateUseCase(
                source,
                target,
                MigrationMode.REPLACE,
                flags,
                targetInLibrary = true,
                onLocalCommit = {
                    // A duplicate leaves history even if its progress could not be mapped.
                    database.getHistoryDao().delete(step.duplicateId)
                    onLocalCommit(index + 1)
                },
                onPostCommitError = onPostCommitError,
            )
        }
    }

    companion object {
        fun plan(keep: LibraryRow, duplicates: List<LibraryRow>): List<MergeDuplicateStep> {
            var furthest = keep
            return duplicates.map { duplicate ->
                val takeProgress = DuplicateGrouper.isFurther(duplicate, furthest)
                if (takeProgress) furthest = duplicate
                MergeDuplicateStep(duplicate.id, takeProgress)
            }
        }
    }
}

@Serializable
data class MergeDuplicateStep(val duplicateId: Long, val takeProgress: Boolean)
