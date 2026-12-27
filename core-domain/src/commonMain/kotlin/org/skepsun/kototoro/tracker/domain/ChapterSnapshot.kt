package org.skepsun.kototoro.tracker.domain

import org.skepsun.kototoro.bookmarks.data.BookmarkEntity
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.db.entity.ChapterEntity
import org.skepsun.kototoro.core.source.MihonModelRules
import org.skepsun.kototoro.history.data.HistoryDao
import org.skepsun.kototoro.history.data.HistoryEntity
import org.skepsun.kototoro.tracker.data.TrackEntity

/*
 * New chapters are found where a work's chapter list is stored, after Mihon's SyncChaptersWithSource: the stored
 * list is the baseline and every refresh of it, from a check, the details page or the reader, is compared with it.
 * See docs/architecture/chapter-update-detection-plan-2026-11.md.
 */

/** What [MangaDatabase.storeChapterSnapshot] did with a chapter list. */
sealed interface ChapterSnapshotResult {

    /**
     * Stored without reporting anything: the work is not tracked, this is its first list, or the list changed its
     * identities too widely to tell new chapters from renamed ones.
     */
    data object Stored : ChapterSnapshotResult

    /** Stored; [reported] are the new chapters recorded as updates (possibly none), in list order. */
    data class Updated(val reported: List<ChapterEntity>) : ChapterSnapshotResult

    /** Not stored: the list shrank too far to be a complete one, so the previous list stays the baseline. */
    data object Incomplete : ChapterSnapshotResult
}

/** How [diffChapterSnapshots] sees a new chapter list against the stored one. */
data class ChapterSnapshotDiff(
    /** Chapters that were not in the stored list and are not re-uploads of removed ones, in list order. */
    val fresh: List<ChapterEntity>,
    /** Removed chapter to the chapter that replaces it under a new identity. */
    val reuploads: Map<ChapterEntity, ChapterEntity>,
)

/** Lists at least this long are protected from being replaced by a fraction of themselves. */
const val INCOMPLETE_LIST_MIN_SIZE = 10

/** More fresh chapters than this, and more than half the list, means the list was re-identified, not extended. */
const val REIDENTIFIED_LIST_MIN_FRESH = 10

/** True when [new] is too short to stand for [old]: a chapter list cut off by paging or by a failing source. */
fun isIncompleteChapterList(old: List<ChapterEntity>, new: List<ChapterEntity>): Boolean =
    old.size >= INCOMPLETE_LIST_MIN_SIZE && new.size * 2 < old.size

/**
 * Chapters of [new] that [old] does not have by update key, with chapters re-uploaded under a new identity taken
 * out: a removed chapter and an added one in the same branch with the same trusted number
 * ([ChapterNumberRules.trusted]) are the same chapter, as in Mihon.
 */
fun diffChapterSnapshots(old: List<ChapterEntity>, new: List<ChapterEntity>, workTitle: String): ChapterSnapshotDiff {
    val oldKeys = old.mapTo(HashSet()) { it.updateKey() }
    val newKeys = new.mapTo(HashSet()) { it.updateKey() }
    val added = new.filter { it.updateKey() !in oldKeys }
    val removed = old.filter { it.updateKey() !in newKeys }
    if (added.isEmpty() || removed.isEmpty()) return ChapterSnapshotDiff(added, emptyMap())
    val oldNumbers = old.trustedNumbers(workTitle)
    val newNumbers = new.trustedNumbers(workTitle)
    // Only a number one removed chapter of the branch has can name it.
    val removedByNumber = removed
        .mapNotNull { chapter -> oldNumbers[chapter]?.let { (chapter.branch to it) to chapter } }
        .groupBy({ it.first }, { it.second })
        .filterValues { it.size == 1 }
        .mapValues { it.value.single() }
    val reuploads = LinkedHashMap<ChapterEntity, ChapterEntity>()
    val fresh = added.filter { chapter ->
        val number = newNumbers[chapter] ?: return@filter true
        val previous = removedByNumber[chapter.branch to number] ?: return@filter true
        if (previous in reuploads) return@filter true
        reuploads[previous] = chapter
        false
    }
    return ChapterSnapshotDiff(fresh, reuploads)
}

private fun List<ChapterEntity>.trustedNumbers(workTitle: String): Map<ChapterEntity, Float?> =
    zip(ChapterNumberRules.trusted(this, workTitle, ChapterEntity::title, ChapterEntity::number)).toMap()

/**
 * Stores [chapters] as the chapter list of work [mangaId] and, for a tracked work, records the new ones as updates:
 * the chapters [diffChapterSnapshots] finds in the branch being read, after [reportedNewChapters] dropped those
 * before the reading position or long released. Re-uploaded chapters carry their update state over to the new
 * identity. When [markDuplicatesRead], a new chapter whose trusted number a read chapter already has is recorded as
 * read. The track's last chapter moves to the end of the branch; its check time is the checker's to set.
 *
 * The branch being read is the reading position's, else the track's last chapter's, else [fallbackBranch], else the
 * last chapter's. Runs inside the caller's write transaction.
 */
suspend fun MangaDatabase.storeChapterSnapshot(
    mangaId: Long,
    workTitle: String,
    chapters: List<ChapterEntity>,
    now: Long,
    fallbackBranch: String? = null,
    markDuplicatesRead: Boolean = false,
    suppressRecoveredLegacyCollisions: Boolean = false,
): ChapterSnapshotResult {
    val chaptersDao = getChaptersDao()
    val old = chaptersDao.findAll(mangaId)
    var track = getTracksDao().find(mangaId)
    val involvesExtension = chapters.any { MihonModelRules.isExtensionSourceName(it.source) } ||
        old.any { MihonModelRules.isExtensionSourceName(it.source) }
    val parentUrl = if (involvesExtension) getMangaDao().find(mangaId)?.manga?.url.orEmpty() else ""

    // Never let a stale in-memory snapshot carrying legacy 32-bit extension chapter IDs overwrite an already
    // migrated 63-bit chapter list (which would re-drop collided chapters and regress persisted references).
    if (involvesExtension && old.isNotEmpty() && chapters.isNotEmpty()) {
        val oldHasMigrated = old.any {
            MihonModelRules.isExtensionSourceName(it.source) &&
                it.url.isNotBlank() &&
                !MihonModelRules.isLegacyStoredChapterId(it.chapterId, it.url, it.source)
        }
        val incomingHasLegacy = chapters.any {
            MihonModelRules.isLegacyStoredChapterId(it.chapterId, it.url, it.source)
        }
        if (oldHasMigrated && incomingHasLegacy) {
            return ChapterSnapshotResult.Stored
        }
    }

    if (track != null && old.isNotEmpty() && isIncompleteChapterList(old, chapters)) {
        return ChapterSnapshotResult.Incomplete
    }

    val extensionUrlMoves = if (involvesExtension && old.isNotEmpty() && chapters.isNotEmpty()) {
        legacyExtensionChapterIdMovesByUrl(old, chapters, parentUrl)
    } else {
        emptyMap()
    }
    val legacyRefMoves = if (involvesExtension && chapters.isNotEmpty()) {
        buildLegacyExtensionReferenceMoves(chapters, parentUrl) + extensionUrlMoves
    } else {
        emptyMap()
    }
    val shouldRekeyReferences = legacyRefMoves.isNotEmpty() && (
        extensionUrlMoves.isNotEmpty() ||
            old.isEmpty() ||
            hasAnyLegacyReference(mangaId, legacyRefMoves)
        )
    if (shouldRekeyReferences) {
        rekeyChapterReferences(mangaId, legacyRefMoves)
        track = getTracksDao().find(mangaId)
    }
    val oldLegacyIds = if (extensionUrlMoves.isNotEmpty()) {
        old.asSequence()
            .filter { MihonModelRules.isLegacyStoredChapterId(it.chapterId, it.url, it.source) }
            .mapTo(HashSet()) { it.chapterId }
    } else if (suppressRecoveredLegacyCollisions && involvesExtension && old.isNotEmpty()) {
        old.asSequence()
            .filter { MihonModelRules.isExtensionSourceName(it.source) && it.url.isNotBlank() }
            .flatMap { MihonModelRules.legacyChapterIds(it.url, it.source, parentUrl).asSequence() }
            .toHashSet()
    } else {
        emptySet()
    }
    val effectiveOld = if (extensionUrlMoves.isEmpty()) {
        old
    } else {
        old.map { chapter ->
            extensionUrlMoves[chapter.chapterId]?.let { target ->
                chapter.copy(chapterId = target.chapterId)
            } ?: chapter
        }
    }
    val recoveredCollidedIds = if (oldLegacyIds.isEmpty()) {
        emptySet()
    } else {
        val knownNewIds = if (extensionUrlMoves.isNotEmpty()) {
            extensionUrlMoves.values.mapTo(HashSet()) { it.chapterId }
        } else {
            effectiveOld.mapTo(HashSet()) { it.chapterId }
        }
        chapters.asSequence()
            .filter { ch ->
                ch.chapterId !in knownNewIds &&
                    MihonModelRules.legacyChapterIds(ch.url, ch.source, parentUrl).any { it in oldLegacyIds }
            }
            .mapTo(HashSet()) { it.chapterId }
    }

    // Without a stored list a track may still know its last chapter: a restored backup carries tracks but no
    // chapter lists, and the chapters released since the backup are found from that anchor instead.
    val anchored = track != null && effectiveOld.isEmpty() && !isEmptyTrack(track.lastChapterId)
    if (track == null || (effectiveOld.isEmpty() && !anchored) || chapters.isEmpty()) {
        chaptersDao.replaceAll(mangaId, chapters)
        if (track != null && extensionUrlMoves.isNotEmpty()) {
            refreshPendingUpdateCount(mangaId)
        }
        return ChapterSnapshotResult.Stored
    }

    val history = getHistoryDao().find(mangaId)?.takeIf { it.deletedAt == 0L }
    val readChapterId = history?.chapterId ?: 0L
    val fresh: List<ChapterEntity>
    val anchorId: Long
    if (anchored) {
        anchorId = track.lastChapterId
        val anchorBranch = branchBeingRead(chapters, effectiveOld, readChapterId, anchorId, fallbackBranch)
        val comparison = compareTrackedChapters(
            chapters = chapters.filter { it.branch == anchorBranch },
            id = ChapterEntity::chapterId,
            lastChapterId = track.lastChapterId,
            uploadDate = ChapterEntity::uploadDate,
            lastChapterDate = track.lastChapterDate,
            historyChapterId = readChapterId,
        )
        if (!comparison.isValid) {
            chaptersDao.replaceAll(mangaId, chapters)
            return ChapterSnapshotResult.Stored
        }
        fresh = comparison.newChapters
    } else {
        val diff = diffChapterSnapshots(effectiveOld, chapters, workTitle)
        if (diff.reuploads.isNotEmpty()) rekeyUpdateChapters(mangaId, diff.reuploads)
        anchorId = diff.reuploads.entries.firstOrNull { it.key.chapterId == track.lastChapterId }?.value?.chapterId
            ?: track.lastChapterId
        val nonRecoveredFresh = if (recoveredCollidedIds.isEmpty()) {
            diff.fresh
        } else {
            diff.fresh.filterNot { it.chapterId in recoveredCollidedIds }
        }
        if (nonRecoveredFresh.size > REIDENTIFIED_LIST_MIN_FRESH && nonRecoveredFresh.size * 2 > chapters.size) {
            chaptersDao.replaceAll(mangaId, chapters)
            return ChapterSnapshotResult.Stored
        }
        fresh = nonRecoveredFresh
    }

    val branch = branchBeingRead(chapters, effectiveOld, readChapterId, anchorId, fallbackBranch)
    val branchChapters = chapters.filter { it.branch == branch }
    val reported = reportedNewChapters(
        newChapters = fresh.filter { it.branch == branch },
        branch = branchChapters,
        id = ChapterEntity::chapterId,
        uploadDate = ChapterEntity::uploadDate,
        readChapterId = readChapterId,
        now = now,
    )
    chaptersDao.replaceAll(mangaId, chapters)
    if (reported.isNotEmpty()) {
        recordUpdateChapters(mangaId, reported, now)
        if (history != null) {
            // A finished work has new chapters to read: its stored 100% was measured against the old list, so
            // cards would keep saying "completed" and hide the new-chapter count until the details page is opened.
            val oldBranchSize = effectiveOld.count { it.branch == branch }
            rescaleCompletedHistory(history, getHistoryDao(), branchChapters.size, oldBranchSize)
        }
        if (markDuplicatesRead) {
            for (chapter in readDuplicates(reported, branchChapters, readChapterId, workTitle)) {
                completeUpdateChapter(mangaId, chapter.chapterId, now)
            }
        }
    } else if (extensionUrlMoves.isNotEmpty()) {
        refreshPendingUpdateCount(mangaId)
    }
    branchChapters.lastOrNull()?.let { last ->
        if (last.chapterId != track.lastChapterId || anchorId != track.lastChapterId) {
            getTracksDao().upsert(TrackEntity(
                mangaId = track.mangaId,
                lastChapterId = last.chapterId,
                newChapters = getTracksDao().find(mangaId)?.newChapters ?: track.newChapters,
                lastCheckTime = track.lastCheckTime,
                lastChapterDate = trackedLastChapterDate(reported.map { it.uploadDate }, last.uploadDate, now)
                    .takeIf { it > 0L } ?: track.lastChapterDate,
                lastResult = track.lastResult,
                lastError = track.lastError,
            ))
        }
    }
    return ChapterSnapshotResult.Updated(reported)
}

private fun branchBeingRead(
    chapters: List<ChapterEntity>,
    old: List<ChapterEntity>,
    readChapterId: Long,
    anchorId: Long,
    fallbackBranch: String?,
): String? {
    if (readChapterId != 0L) {
        (chapters.firstOrNull { it.chapterId == readChapterId } ?: old.firstOrNull { it.chapterId == readChapterId })
            ?.let { return it.branch }
    }
    if (anchorId != 0L) {
        (chapters.firstOrNull { it.chapterId == anchorId } ?: old.firstOrNull { it.chapterId == anchorId })
            ?.let { return it.branch }
    }
    if (fallbackBranch != null && chapters.any { it.branch == fallbackBranch }) return fallbackBranch
    return chapters.last().branch
}

/** The [reported] chapters whose trusted number a chapter at or before the reading position already has. */
private fun readDuplicates(
    reported: List<ChapterEntity>,
    branch: List<ChapterEntity>,
    readChapterId: Long,
    workTitle: String,
): List<ChapterEntity> {
    val readIndex = branch.indexOfFirst { it.chapterId == readChapterId }
    if (readIndex < 0) return emptyList()
    val numbers = branch.trustedNumbers(workTitle)
    val readNumbers = branch.take(readIndex + 1).mapNotNullTo(HashSet()) { numbers[it] }
    return reported.filter { chapter -> numbers[chapter]?.let { it in readNumbers } == true }
}

/** Stored progress at or above this counts as finished, as `ReadingProgress.isCompleted` does. */
private const val COMPLETED_PERCENT = 0.999f

/**
 * Moves a finished history entry's progress onto a longer chapter list, the way the details page does
 * (`percent * oldCount / newCount`). Only the progress and its chapter count change; the reading position, the
 * update time and the persisted reading status stay as they were.
 */
private suspend fun rescaleCompletedHistory(
    history: HistoryEntity,
    dao: HistoryDao,
    newBranchSize: Int,
    oldBranchSize: Int,
) {
    if (history.percent < COMPLETED_PERCENT || newBranchSize <= 0) return
    val baseCount = history.chaptersCount.takeIf { it > 0 } ?: oldBranchSize
    if (baseCount <= 0 || newBranchSize <= baseCount) return
    val rescaled = (history.percent * baseCount / newBranchSize).coerceIn(0f, 1f)
    if (rescaled >= COMPLETED_PERCENT) return
    dao.update(history.copy(percent = rescaled, chaptersCount = newBranchSize))
}

/**
 * Locally upgrades stored legacy 32-bit extension chapter IDs for [mangaId] to their canonical 63-bit SHA-256
 * IDs and rekeys all persisted references inside the caller's write transaction, without requiring network access.
 *
 * Returns `true` when stored chapter rows themselves were upgraded from legacy 32-bit IDs (meaning collided
 * chapters may have been dropped under the old hash and a one-time background refresh can recover them).
 */
suspend fun MangaDatabase.rekeyLegacyExtensionWorkInTransaction(mangaId: Long): Boolean {
    val manga = getMangaDao().find(mangaId)?.manga ?: return false
    if (!MihonModelRules.isExtensionSourceName(manga.source)) return false
    val chaptersDao = getChaptersDao()
    val stored = chaptersDao.findAll(mangaId)
    if (stored.isEmpty()) return false
    val parentUrl = manga.url
    val parentForHash = parentUrl.takeIf(String::isNotBlank)
    val chapterMoves = LinkedHashMap<Long, ChapterEntity>()
    val upgraded = stored.map { chapter ->
        if (MihonModelRules.isLegacyStoredChapterId(chapter.chapterId, chapter.url, chapter.source)) {
            val newId = MihonModelRules.chapterId(chapter.url, chapter.source, parentForHash)
            val next = chapter.copy(chapterId = newId)
            if (newId != chapter.chapterId) {
                chapterMoves[chapter.chapterId] = next
            }
            next
        } else {
            chapter
        }
    }
    val allMoves = buildLegacyExtensionReferenceMoves(upgraded, parentUrl) + chapterMoves
    if (allMoves.isEmpty()) return false
    val referencesNeedRekey = chapterMoves.isNotEmpty() || hasAnyLegacyReference(mangaId, allMoves)
    if (referencesNeedRekey) {
        rekeyChapterReferences(mangaId, allMoves)
    }
    if (chapterMoves.isNotEmpty()) {
        chaptersDao.replaceAll(mangaId, upgraded)
        if (getTracksDao().find(mangaId) != null) {
            refreshPendingUpdateCount(mangaId)
        }
    }
    return chapterMoves.isNotEmpty()
}

/**
 * Translates a single legacy 32-bit extension [chapterId] of [mangaId] to its canonical 63-bit SHA-256 ID using
 * the work's stored chapter rows. Returns [chapterId] unchanged when it is not a legacy extension chapter ID or
 * no stored chapter matches.
 */
suspend fun MangaDatabase.remapLegacyExtensionChapterId(mangaId: Long, chapterId: Long): Long {
    if (chapterId == 0L || !MihonModelRules.isLegacyChapterIdShape(chapterId)) return chapterId
    val manga = getMangaDao().find(mangaId)?.manga ?: return chapterId
    if (!MihonModelRules.isExtensionSourceName(manga.source)) return chapterId
    val stored = getChaptersDao().findAll(mangaId)
    if (stored.isEmpty()) return chapterId
    val parentUrl = manga.url
    val parentForHash = parentUrl.takeIf(String::isNotBlank)
    var matched: Long? = null
    for (chapter in stored) {
        if (!MihonModelRules.isExtensionSourceName(chapter.source) || chapter.url.isBlank()) continue
        // The row that carries this very ID owns it, whichever parent URL it was hashed with.
        val ownsId = chapter.chapterId == chapterId
        if (ownsId || chapterId in MihonModelRules.legacyChapterIds(chapter.url, chapter.source, parentUrl)) {
            matched = if (
                MihonModelRules.isLegacyStoredChapterId(chapter.chapterId, chapter.url, chapter.source)
            ) {
                MihonModelRules.chapterId(chapter.url, chapter.source, parentForHash)
            } else {
                chapter.chapterId
            }
            if (ownsId) return matched
        }
    }
    return matched ?: chapterId
}

/**
 * Matches stored legacy 32-bit extension chapters (or chapters hashed under an alternate parent URL form)
 * whose remote URL stayed the same while moving to a canonical 63-bit extension chapter ID. Never matches
 * non-extension sources (such as position-indexed LNReader/JS chapters) and never moves a non-legacy chapter
 * back to a legacy 32-bit ID.
 */
internal fun legacyExtensionChapterIdMovesByUrl(
    old: List<ChapterEntity>,
    new: List<ChapterEntity>,
    parentUrl: String,
): Map<Long, ChapterEntity> {
    val newIds = new.mapTo(HashSet()) { it.chapterId }
    val movableOld = old.filter { chapter ->
        chapter.url.isNotBlank() && (
            // An unchanged ID maps onto itself; checking it first spares hashing every chapter on each refresh.
            chapter.chapterId in newIds ||
                MihonModelRules.isLegacyStoredChapterId(chapter.chapterId, chapter.url, chapter.source) ||
                chapter.chapterId in MihonModelRules.alternateParentChapterIds(chapter.url, chapter.source, parentUrl)
            )
    }
    if (movableOld.isEmpty()) return emptyMap()
    val upgradedNew = new.filter { chapter ->
        chapter.url.isNotBlank() &&
            MihonModelRules.isExtensionSourceName(chapter.source) &&
            !MihonModelRules.isLegacyStoredChapterId(chapter.chapterId, chapter.url, chapter.source)
    }
    if (upgradedNew.isEmpty()) return emptyMap()

    val moves = LinkedHashMap<Long, ChapterEntity>()
    val matchedOld = HashSet<Long>()
    val matchedNew = HashSet<Long>()

    fun matchPass(keyOf: (ChapterEntity) -> Any?) {
        val oldUnique = movableOld.asSequence()
            .filter { it.chapterId !in matchedOld }
            .mapNotNull { chapter -> keyOf(chapter)?.let { it to chapter } }
            .groupBy({ it.first }, { it.second })
            .filterValues { it.size == 1 }
            .mapValues { it.value.single() }
        val newUnique = upgradedNew.asSequence()
            .filter { it.chapterId !in matchedNew }
            .mapNotNull { chapter -> keyOf(chapter)?.let { it to chapter } }
            .groupBy({ it.first }, { it.second })
            .filterValues { it.size == 1 }
            .mapValues { it.value.single() }
        for ((key, oldChapter) in oldUnique) {
            val newChapter = newUnique[key] ?: continue
            matchedOld += oldChapter.chapterId
            matchedNew += newChapter.chapterId
            if (oldChapter.chapterId != newChapter.chapterId) {
                moves[oldChapter.chapterId] = newChapter
            }
        }
    }

    matchPass { chapter -> Triple(chapter.source, chapter.branch, chapter.url) }
    matchPass { chapter -> chapter.source to chapter.url }
    return moves
}

/**
 * Maps every legacy 32-bit chapter ID of the non-legacy extension chapters in [chapters] to its upgraded
 * [ChapterEntity]. Iterating in list order matches Room's previous `REPLACE` overwrite order on colliding IDs.
 */
private fun buildLegacyExtensionReferenceMoves(
    chapters: List<ChapterEntity>,
    parentUrl: String,
): Map<Long, ChapterEntity> {
    val moves = LinkedHashMap<Long, ChapterEntity>()
    for (chapter in chapters) {
        if (!MihonModelRules.isExtensionSourceName(chapter.source) || chapter.url.isBlank()) continue
        if (MihonModelRules.isLegacyStoredChapterId(chapter.chapterId, chapter.url, chapter.source)) continue
        for (legacyId in MihonModelRules.legacyChapterIds(chapter.url, chapter.source, parentUrl)) {
            if (legacyId != chapter.chapterId) {
                moves[legacyId] = chapter
            }
        }
    }
    return moves
}

private suspend fun MangaDatabase.hasAnyLegacyReference(
    mangaId: Long,
    moves: Map<Long, ChapterEntity>,
): Boolean {
    if (moves.isEmpty()) return false
    getHistoryDao().findIncludingDeleted(mangaId)?.let { h ->
        if (h.chapterId in moves || h.parentChapterId in moves || h.furthestChapterId in moves) return true
    }
    getTracksDao().find(mangaId)?.let { t ->
        if (t.lastChapterId in moves) return true
    }
    if (getBookmarksDao().findByMangaId(mangaId).any { it.chapterId in moves }) return true
    if (getTrackLogsDao().findByOwner(mangaId).any { log ->
            decodeUpdateChapters(log.chapterMetadata).any { it.chapterId in moves }
        }
    ) {
        return true
    }
    if (getTrackerProgressDao().findAll(mangaId).any { it.importedChapterId in moves }) return true
    if (getMediaNoteDao().findAll(mangaId).any { it.chapterId in moves }) return true
    if (getNovelMarkingDao().findAll(mangaId).any { it.chapterId in moves }) return true
    if (getReadingRecordDao().findSessions(mangaId).any {
            it.startChapterId in moves || it.endChapterId in moves
        }
    ) {
        return true
    }
    if (getReadingRecordDao().findAllJumpPoints(mangaId).any {
            it.fromChapterId in moves || it.toChapterId in moves
        }
    ) {
        return true
    }
    if (getEpubChapterMappingDao().findByContentId(mangaId).any { it.parentChapterId in moves }) return true
    return false
}

/**
 * Rekeys every persisted reference to chapter IDs of [mangaId] inside the caller's write transaction,
 * preserving timestamps, progress percentages, pins, and read status.
 */
private suspend fun MangaDatabase.rekeyChapterReferences(
    mangaId: Long,
    moves: Map<Long, ChapterEntity>,
) {
    if (moves.isEmpty()) return
    fun remap(id: Long): Long = moves[id]?.chapterId ?: id

    getHistoryDao().findIncludingDeleted(mangaId)?.let { history ->
        val nextChapterId = remap(history.chapterId)
        val nextParentId = history.parentChapterId?.let(::remap)
        val nextFurthestId = remap(history.furthestChapterId)
        if (
            nextChapterId != history.chapterId ||
            nextParentId != history.parentChapterId ||
            nextFurthestId != history.furthestChapterId
        ) {
            getHistoryDao().updateChapterIds(
                mangaId = mangaId,
                chapterId = nextChapterId,
                parentChapterId = nextParentId,
                furthestChapterId = nextFurthestId,
            )
        }
    }

    getTracksDao().find(mangaId)?.let { track ->
        val nextLastChapterId = remap(track.lastChapterId)
        if (nextLastChapterId != track.lastChapterId) {
            getTracksDao().updateLastChapterId(mangaId, nextLastChapterId)
        }
    }

    val trackLogsDao = getTrackLogsDao()
    for (log in trackLogsDao.findByOwner(mangaId)) {
        val updates = decodeUpdateChapters(log.chapterMetadata)
        if (updates.none { it.chapterId in moves }) continue
        val rekeyed = updates.map { item ->
            moves[item.chapterId]?.let { target ->
                item.copy(key = target.updateKey(), chapterId = target.chapterId)
            } ?: item
        }
        trackLogsDao.updateChapterMetadata(log.id, encodeUpdateChapters(rekeyed))
    }

    val bookmarksDao = getBookmarksDao()
    val existingBookmarks = bookmarksDao.findByMangaId(mangaId)
    if (existingBookmarks.isNotEmpty()) {
        val toDelete = ArrayList<BookmarkEntity>()
        val toUpsert = ArrayList<BookmarkEntity>()
        for (bookmark in existingBookmarks) {
            val nextChapterId = remap(bookmark.chapterId)
            if (nextChapterId == bookmark.chapterId) continue
            val nextPageId = if (bookmark.pageId == bookmark.chapterId) nextChapterId else bookmark.pageId
            if (nextPageId != bookmark.pageId) {
                toDelete += bookmark
            }
            toUpsert += bookmark.copy(pageId = nextPageId, chapterId = nextChapterId)
        }
        for (oldBookmark in toDelete) {
            bookmarksDao.delete(oldBookmark)
        }
        if (toUpsert.isNotEmpty()) {
            bookmarksDao.upsert(toUpsert)
        }
    }

    val trackerProgressDao = getTrackerProgressDao()
    for (row in trackerProgressDao.findAll(mangaId)) {
        val imported = row.importedChapterId ?: continue
        val nextImported = remap(imported)
        if (nextImported != imported) {
            trackerProgressDao.upsert(row.copy(importedChapterId = nextImported))
        }
    }

    val mediaNoteDao = getMediaNoteDao()
    for (note in mediaNoteDao.findAll(mangaId)) {
        val nextChapterId = remap(note.chapterId)
        if (nextChapterId != note.chapterId) {
            mediaNoteDao.updateChapterId(note.id, nextChapterId)
        }
    }

    val novelMarkingDao = getNovelMarkingDao()
    for (marking in novelMarkingDao.findAll(mangaId)) {
        val nextChapterId = remap(marking.chapterId)
        if (nextChapterId != marking.chapterId) {
            novelMarkingDao.updateChapterId(marking.id, nextChapterId)
        }
    }

    val readingRecordDao = getReadingRecordDao()
    for (session in readingRecordDao.findSessions(mangaId)) {
        val nextStart = remap(session.startChapterId)
        val nextEnd = remap(session.endChapterId)
        if (nextStart != session.startChapterId || nextEnd != session.endChapterId) {
            readingRecordDao.updateSessionChapterIds(session.id, nextStart, nextEnd)
        }
    }
    for (jump in readingRecordDao.findAllJumpPoints(mangaId)) {
        val nextFrom = remap(jump.fromChapterId)
        val nextTo = remap(jump.toChapterId)
        if (nextFrom != jump.fromChapterId || nextTo != jump.toChapterId) {
            readingRecordDao.updateJumpPointChapterIds(jump.id, nextFrom, nextTo)
        }
    }

    val epubMappingDao = getEpubChapterMappingDao()
    val updatedEpubMappings = epubMappingDao.findByContentId(mangaId).mapNotNull { mapping ->
        val nextParent = remap(mapping.parentChapterId)
        if (nextParent != mapping.parentChapterId) mapping.copy(parentChapterId = nextParent) else null
    }
    if (updatedEpubMappings.isNotEmpty()) {
        epubMappingDao.insertAll(updatedEpubMappings)
    }
}
