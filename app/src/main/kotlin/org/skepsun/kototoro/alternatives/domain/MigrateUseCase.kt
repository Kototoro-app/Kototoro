package org.skepsun.kototoro.alternatives.domain

import androidx.room.withTransaction
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.db.entity.ChapterEntity
import org.skepsun.kototoro.core.util.ext.printStackTraceDebug
import org.skepsun.kototoro.history.data.HistoryEntity
import org.skepsun.kototoro.migration.domain.HistoryChapterRemap
import org.skepsun.kototoro.migration.domain.MigrationTargetValidation
import org.skepsun.kototoro.migration.domain.requireTransferableData
import org.skepsun.kototoro.core.parser.ContentDataRepository
import org.skepsun.kototoro.core.parser.ContentRepository
import org.skepsun.kototoro.details.domain.ProgressUpdateUseCase
import org.skepsun.kototoro.migration.domain.MigrationDataFlag
import org.skepsun.kototoro.migration.domain.MigrationMode
import org.skepsun.kototoro.migration.domain.MigrationPlan
import org.skepsun.kototoro.migration.domain.MigrationPlanner
import org.skepsun.kototoro.migration.domain.MigrationSnapshot
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
import org.skepsun.kototoro.scrobbling.common.domain.Scrobbler
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerContent
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblingStatus
import javax.inject.Inject

/**
 * Moves (or copies) one entry's user data onto another entry. Everything is written in a
 * single transaction; the old manga row itself is never deleted so local downloads and
 * foreign-key children that migration does not carry (bookmarks) survive.
 */
class MigrateUseCase @Inject constructor(
    private val mangaRepositoryFactory: ContentRepository.Factory,
    private val mangaDataRepository: ContentDataRepository,
    private val database: MangaDatabase,
    private val progressUpdateUseCase: ProgressUpdateUseCase,
    private val scrobblers: Set<@JvmSuppressWildcards Scrobbler>,
) {

    suspend operator fun invoke(
        oldContent: Content,
        newContent: Content,
        mode: MigrationMode = MigrationMode.REPLACE,
        flags: Set<MigrationDataFlag> = MigrationDataFlag.ALL,
        /**
         * The target already lives in the library (merging duplicates): use it as stored,
         * without refetching details or rewriting its row, so a dead target source is fine.
         */
        targetInLibrary: Boolean = false,
        // The detail page can explicitly switch to another work without library records.
        allowEmptySource: Boolean = false,
        onLocalCommit: (suspend () -> Unit)? = null,
        onPostCommitError: (suspend (Throwable) -> Unit)? = null,
    ): Content {
        require(oldContent.id != newContent.id || !targetInLibrary) { "Select a different work" }
        if (!targetInLibrary) MigrationTargetValidation.requireSelection(oldContent, newContent)
        // A stale/failed origin parser must not replace the identity of the local row being moved.
        val storedOrigin = mangaDataRepository.findContentById(oldContent.id, withChapters = true)
        // A work saved under another canonical ID still owns the user's records and must be migrated.
        val oldStored = storedOrigin ?: run {
            val canonical = mangaDataRepository.resolveStoredContent(oldContent)
            if (canonical.id == oldContent.id) {
                null
            } else {
                mangaDataRepository.findContentById(canonical.id, withChapters = true)
            }
        }
        if (oldStored == null) {
            check(allowEmptySource && !targetInLibrary) { "The original work is no longer in the library" }
            val targetDetails = if (!newContent.chapters.isNullOrEmpty()) {
                newContent
            } else {
                mangaRepositoryFactory.create(newContent.source).getDetails(newContent)
            }
            MigrationTargetValidation.requireSameWork(newContent, targetDetails, allowCanonicalId = true)
            MigrationTargetValidation.requireTarget(targetDetails)
            return switchOnly(oldContent, targetDetails, onLocalCommit)
        }
        MigrationTargetValidation.requireSameWork(oldContent, oldStored, allowCanonicalId = true)
        val oldDetails = if (oldStored.chapters.isNullOrEmpty()) {
            oldContent.takeIf { !it.chapters.isNullOrEmpty() }
                ?.copy(id = oldStored.id)
                ?: runCatchingCancellable {
                    mangaRepositoryFactory.create(oldStored.source).getDetails(oldStored)
                }.getOrNull()?.takeIf {
                    MigrationTargetValidation.isSameWork(oldStored, it, allowCanonicalId = true)
                }?.copy(id = oldStored.id)
                ?: oldStored
        } else {
            oldStored
        }
        val targetDetails = if (targetInLibrary || !newContent.chapters.isNullOrEmpty()) {
            newContent
        } else {
            mangaRepositoryFactory.create(newContent.source).getDetails(newContent)
        }
        if (!targetInLibrary) {
            MigrationTargetValidation.requireSameWork(newContent, targetDetails, allowCanonicalId = true)
            MigrationTargetValidation.requireTarget(targetDetails)
        }
        val migrationDao = database.getMigrationDao()
        val oldId = oldStored.id
        val (stored, plan) = database.withTransaction {
            val currentOrigin = requireNotNull(mangaDataRepository.findContentById(oldId, withChapters = false)) {
                "The original work is no longer in the library"
            }
            MigrationTargetValidation.requireSameWork(oldStored, currentOrigin)
            var previousTargetChapters: List<ChapterEntity> = emptyList()
            var previousTargetHistory: HistoryEntity? = null
            val stored = if (targetInLibrary) {
                requireNotNull(mangaDataRepository.findContentById(targetDetails.id, withChapters = true)).also {
                    MigrationTargetValidation.requireSameWork(targetDetails, it)
                }
            } else {
                // Capture the target row's old chapter list and history before overwriting its chapters,
                // using the resolved ID it will actually be stored under.
                val resolvedTargetId = mangaDataRepository.resolveStoredContent(targetDetails).id
                val snapshotIds = setOf(targetDetails.id, resolvedTargetId)
                val oldChaptersById = snapshotIds.associateWith { database.getChaptersDao().findAll(it) }
                val oldHistoryById = snapshotIds.associateWith { database.getHistoryDao().find(it) }
                val resolved = mangaDataRepository.storeContentAndReturn(targetDetails, replaceExisting = true)
                val persisted = requireNotNull(mangaDataRepository.findContentById(resolved.id, withChapters = true))
                MigrationTargetValidation.requireSameWork(targetDetails, persisted, allowCanonicalId = true)
                MigrationTargetValidation.requirePersistedTarget(targetDetails, persisted)
                require(database.getChaptersDao().findAll(persisted.id).all { it.source == persisted.source.name }) {
                    "The stored target contains chapters from another source"
                }
                previousTargetChapters = oldChaptersById[persisted.id].orEmpty()
                previousTargetHistory = oldHistoryById[persisted.id]
                persisted
            }
            require(oldId != stored.id) { "Select a different work" }
            if (!targetInLibrary) MigrationTargetValidation.requireSelection(currentOrigin, stored)
            val snapshot = MigrationSnapshot(
                favourites = database.getFavouritesDao().findActiveByMangaId(oldId),
                history = database.getHistoryDao().find(oldId),
                prefs = database.getPreferencesDao().find(oldId),
                trackingLinks = database.getTrackingSiteDao().findLinksByManga(oldId),
                track = database.getTracksDao().find(oldId),
                notes = migrationDao.findNotes(oldId),
                sessions = migrationDao.findSessions(oldId),
                jumpPoints = migrationDao.findJumpPoints(oldId),
            )
            val plan = MigrationPlanner.plan(
                oldDetails, stored, snapshot, mode, flags, System.currentTimeMillis(),
                strictChapterOwnership = !targetInLibrary,
            )
            if (!targetInLibrary) {
                if (!allowEmptySource) {
                    plan.requireTransferableData(
                        hasStats = plan.moveStats && database.getStatsDao().findAll(oldId).isNotEmpty(),
                    )
                }
                // Note/jump-point references must actually belong to the persisted target.
                MigrationTargetValidation.requireMappedReferences(plan, stored)
            }

            val favouritesDao = database.getFavouritesDao()
            if (plan.deleteOldFavourites) favouritesDao.delete(oldId)
            plan.favouritesToUpsert.forEach {
                if (targetInLibrary || favouritesDao.find(stored.id, it.categoryId)?.deletedAt != 0L) {
                    favouritesDao.upsert(it)
                }
            }

            val historyDao = database.getHistoryDao()
            val targetHistory = if (targetInLibrary) historyDao.find(stored.id) else previousTargetHistory
            val carriedHistory = plan.historyToUpsert?.takeIf {
                targetInLibrary || targetHistory == null || targetHistory.deletedAt != 0L ||
                    targetHistory.updatedAt < it.updatedAt
            }
            if (plan.deleteOldHistory) historyDao.delete(oldId)
            carriedHistory?.let { historyDao.upsert(it) }
            if (!targetInLibrary && carriedHistory == null) {
                historyDao.find(stored.id)?.let { kept ->
                    val remapped = HistoryChapterRemap.remap(
                        kept,
                        previousTargetChapters,
                        database.getChaptersDao().findAll(stored.id),
                    )
                    if (remapped != kept) historyDao.upsert(remapped)
                }
            }

            plan.prefsToUpsert?.let {
                if (targetInLibrary || database.getPreferencesDao().find(stored.id) == null) {
                    database.getPreferencesDao().upsert(it)
                }
            }

            val trackingSiteDao = database.getTrackingSiteDao()
            plan.trackingLinksToDelete.forEach { trackingSiteDao.deleteLink(it.service, it.remoteId, it.mangaId) }
            plan.trackingLinksToUpsert.forEach { trackingSiteDao.upsertLink(it) }

            val tracksDao = database.getTracksDao()
            if (plan.deleteOldTrack) tracksDao.delete(oldId)
            plan.trackToUpsert?.let { tracksDao.upsert(it) }

            if (plan.notesToUpdate.isNotEmpty()) migrationDao.updateNotes(plan.notesToUpdate)
            if (plan.notesToInsert.isNotEmpty()) migrationDao.insertNotes(plan.notesToInsert)
            if (plan.moveStats) migrationDao.moveStats(oldId, stored.id)
            if (plan.sessionsToUpdate.isNotEmpty()) migrationDao.updateSessions(plan.sessionsToUpdate)
            if (plan.jumpPointsToUpdate.isNotEmpty()) migrationDao.updateJumpPoints(plan.jumpPointsToUpdate)
            onLocalCommit?.invoke()
            stored to plan.copy(historyToUpsert = carriedHistory)
        }
        // The database and checkpoint have committed. A follow-up failure is not a failed migration.
        val followUp = runCatchingCancellable { updateAfterCommit(oldId, stored, mode, flags, plan) }
        followUp.exceptionOrNull()?.let { error ->
            error.printStackTraceDebug()
            runCatchingCancellable { onPostCommitError?.invoke(error) }
                .onFailure { it.printStackTraceDebug() }
        }
        return stored
    }

    /**
     * Switches a work with no library records to [targetDetails] without migrating or deleting any
     * user data. The target is stored and validated in the same transaction; if the original
     * appeared in the meantime its records are not silently ignored.
     */
    private suspend fun switchOnly(
        oldContent: Content,
        targetDetails: Content,
        onLocalCommit: (suspend () -> Unit)?,
    ): Content = database.withTransaction {
        val canonicalOriginId = mangaDataRepository.resolveStoredContent(oldContent).id
        val originExists = mangaDataRepository.findContentById(canonicalOriginId, withChapters = false) != null ||
            (canonicalOriginId != oldContent.id &&
                mangaDataRepository.findContentById(oldContent.id, withChapters = false) != null)
        check(!originExists) { "The original work is now in the library. Retry the migration." }
        val resolved = mangaDataRepository.storeContentAndReturn(targetDetails, replaceExisting = true)
        val persisted = requireNotNull(mangaDataRepository.findContentById(resolved.id, withChapters = true)) {
            "The target work could not be stored"
        }
        MigrationTargetValidation.requireSameWork(targetDetails, persisted, allowCanonicalId = true)
        MigrationTargetValidation.requirePersistedTarget(targetDetails, persisted)
        require(database.getChaptersDao().findAll(persisted.id).all { it.source == persisted.source.name }) {
            "The stored target contains chapters from another source"
        }
        require(oldContent.id != persisted.id) { "Select a different work" }
        onLocalCommit?.invoke()
        persisted
    }

    private suspend fun updateAfterCommit(
        oldId: Long,
        stored: Content,
        mode: MigrationMode,
        flags: Set<MigrationDataFlag>,
        plan: MigrationPlan,
    ) {
        if (MigrationDataFlag.TRACKING in flags) {
            migrateScrobbling(oldId, stored, mode, plan.historyToUpsert?.chapterId, plan.historyToUpsert?.percent)
        }
        progressUpdateUseCase(stored)
    }

    private suspend fun migrateScrobbling(
        oldId: Long,
        stored: Content,
        mode: MigrationMode,
        historyChapterId: Long?,
        historyPercent: Float?,
    ) {
        for (scrobbler in scrobblers) {
            if (!scrobbler.isEnabled) continue
            val prevInfo = scrobbler.getScrobblingInfoOrNull(oldId) ?: continue
            val initializeFromLocal = scrobbler.linkContent(
                stored.id,
                ScrobblerContent(
                    id = prevInfo.targetId,
                    name = prevInfo.title,
                    altName = null,
                    cover = prevInfo.coverUrl,
                    url = prevInfo.externalUrl,
                    mediaType = prevInfo.mediaType,
                ),
            )
            if (mode == MigrationMode.REPLACE) {
                scrobbler.unregisterScrobbling(oldId)
            }
            if (!initializeFromLocal) continue
            scrobbler.updateScrobblingInfo(
                mangaId = stored.id,
                rating = prevInfo.rating,
                status = prevInfo.status ?: when {
                    historyChapterId == null -> ScrobblingStatus.PLANNED
                    historyPercent == 1f -> ScrobblingStatus.COMPLETED
                    else -> ScrobblingStatus.READING
                },
                comment = prevInfo.comment,
            )
            if (historyChapterId != null) {
                scrobbler.scrobble(manga = stored, chapterId = historyChapterId)
            }
        }
    }
}
