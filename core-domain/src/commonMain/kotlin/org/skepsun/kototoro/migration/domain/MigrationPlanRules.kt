package org.skepsun.kototoro.migration.domain

import org.skepsun.kototoro.core.db.entity.MangaPrefsEntity
import org.skepsun.kototoro.core.db.entity.TrackingSiteLinkEntity
import org.skepsun.kototoro.favourites.data.FavouriteEntity
import org.skepsun.kototoro.history.data.HistoryEntity
import org.skepsun.kototoro.notes.data.MediaNoteEntity
import org.skepsun.kototoro.readingrecord.data.ReadingJumpPointEntity
import org.skepsun.kototoro.readingrecord.data.ReadingRecordEntity
import org.skepsun.kototoro.tracker.data.TrackEntity

/** Everything the old entry owns that a migration may carry over. */
data class MigrationSnapshot(
    val favourites: List<FavouriteEntity>,
    val history: HistoryEntity?,
    val prefs: MangaPrefsEntity?,
    val trackingLinks: List<TrackingSiteLinkEntity>,
    val track: TrackEntity?,
    val notes: List<MediaNoteEntity>,
    val sessions: List<ReadingRecordEntity>,
    val jumpPoints: List<ReadingJumpPointEntity>,
)

/** Database writes for one migration, applied inside a single transaction. */
data class MigrationPlan(
    val favouritesToUpsert: List<FavouriteEntity>,
    val deleteOldFavourites: Boolean,
    val historyToUpsert: HistoryEntity?,
    val deleteOldHistory: Boolean,
    val prefsToUpsert: MangaPrefsEntity?,
    val trackingLinksToUpsert: List<TrackingSiteLinkEntity>,
    val trackingLinksToDelete: List<TrackingSiteLinkEntity>,
    val trackToUpsert: TrackEntity?,
    val deleteOldTrack: Boolean,
    val notesToInsert: List<MediaNoteEntity>,
    val notesToUpdate: List<MediaNoteEntity>,
    val moveStats: Boolean,
    val sessionsToUpdate: List<ReadingRecordEntity>,
    val jumpPointsToUpdate: List<ReadingJumpPointEntity>,
    val unmappedChapterReferences: Boolean = false,
)

object MigrationPlanRules {

    fun plan(
        old: MigrationContentInput,
        new: MigrationContentInput,
        snapshot: MigrationSnapshot,
        mode: MigrationMode,
        flags: Set<MigrationDataFlag>,
        now: Long,
        strictChapterOwnership: Boolean = false,
    ): MigrationPlan {
        val replace = mode == MigrationMode.REPLACE
        val oldChapters = old.chapters.orEmpty()
        val newChapters = new.chapters.orEmpty()
        val chapterMap = MigrationChapterMapper.map(oldChapters, newChapters)
        val strictChapterMap = if (strictChapterOwnership) {
            MigrationChapterMapper.map(oldChapters, newChapters, strict = true)
        } else {
            null
        }
        fun remap(chapterId: Long) = chapterMap[chapterId] ?: chapterId

        val progress = MigrationDataFlag.PROGRESS in flags
        val tracking = MigrationDataFlag.TRACKING in flags
        val notes = MigrationDataFlag.NOTES in flags
        val stats = MigrationDataFlag.STATS in flags && replace

        val newHistory = snapshot.history
            ?.takeIf { progress && newChapters.isNotEmpty() }
            ?.let {
                val sourceHistory = if (strictChapterOwnership) {
                    // The parent is the source-owned chapter when history refers to an internal EPUB chapter.
                    it.copy(
                        chapterId = it.parentChapterId ?: it.chapterId,
                        parentChapterId = null,
                        furthestChapterId = chapterMap[it.furthestChapterId] ?: 0L,
                    )
                } else {
                    it
                }
                makeNewHistory(old, new, sourceHistory)
            }

        var notesUnmapped = false
        val movedNotes = if (notes) {
            snapshot.notes.map { note ->
                val chapterId = if (strictChapterOwnership) {
                    val sourceChapter = oldChapters.firstOrNull { it.id == note.chapterId }
                        ?: if (note.mediaType == MediaNoteEntity.MEDIA_TYPE_MANGA_CROP) {
                            // Manga crop notes store an index into the full source chapter list, not a branch-filtered one.
                            oldChapters.getOrNull(note.chapterIndex)
                        } else {
                            // Video notes store the index in whatever chapter list the player displayed at the time.
                            null
                        }
                    val mapped = sourceChapter?.let { strictChapterMap?.get(it.id) }
                    if (mapped == null) notesUnmapped = true
                    mapped ?: note.chapterId
                } else {
                    chapterMap[note.chapterId]
                        ?: MigrationChapterMapper.idAtIndex(newChapters, note.chapterIndex)
                        ?: note.chapterId
                }
                note.copy(mangaId = new.id, chapterId = chapterId, updatedAt = now)
            }
        } else {
            emptyList()
        }

        val lastNewChapter = newChapters.lastOrNull()
        var jumpPointsUnmapped = false
        val movedJumpPoints = if (stats) {
            snapshot.jumpPoints.map { point ->
                val fromChapterId = if (strictChapterOwnership) {
                    val mapped = strictChapterMap?.get(point.fromChapterId)
                    if (mapped == null) jumpPointsUnmapped = true
                    mapped ?: point.fromChapterId
                } else {
                    chapterMap[point.fromChapterId] ?: point.fromChapterId
                }
                val toChapterId = if (strictChapterOwnership) {
                    val mapped = strictChapterMap?.get(point.toChapterId)
                    if (mapped == null) jumpPointsUnmapped = true
                    mapped ?: point.toChapterId
                } else {
                    chapterMap[point.toChapterId] ?: point.toChapterId
                }
                point.copy(mangaId = new.id, fromChapterId = fromChapterId, toChapterId = toChapterId)
            }
        } else {
            emptyList()
        }
        return MigrationPlan(
            favouritesToUpsert = snapshot.favourites.map { it.copy(mangaId = new.id, updatedAt = now) },
            deleteOldFavourites = replace && snapshot.favourites.isNotEmpty(),
            historyToUpsert = newHistory,
            deleteOldHistory = replace && newHistory != null,
            prefsToUpsert = snapshot.prefs?.copy(mangaId = new.id),
            trackingLinksToUpsert = if (tracking) {
                snapshot.trackingLinks.map { it.copy(mangaId = new.id, sourceName = new.sourceName, updatedAt = now) }
            } else {
                emptyList()
            },
            trackingLinksToDelete = if (tracking && replace) snapshot.trackingLinks else emptyList(),
            trackToUpsert = snapshot.track?.takeIf { tracking }?.let {
                TrackEntity(
                    mangaId = new.id,
                    lastChapterId = lastNewChapter?.id ?: 0L,
                    newChapters = 0,
                    lastCheckTime = now,
                    lastChapterDate = lastNewChapter?.uploadDate ?: 0L,
                    lastResult = TrackEntity.RESULT_EXTERNAL_MODIFICATION,
                    lastError = null,
                )
            },
            deleteOldTrack = tracking && replace && snapshot.track != null,
            notesToInsert = if (replace) emptyList() else movedNotes.map { it.copy(id = 0L) },
            notesToUpdate = if (replace) movedNotes else emptyList(),
            moveStats = stats,
            sessionsToUpdate = if (stats) {
                snapshot.sessions.map {
                    it.copy(mangaId = new.id, startChapterId = remap(it.startChapterId), endChapterId = remap(it.endChapterId))
                }
            } else {
                emptyList()
            },
            jumpPointsToUpdate = movedJumpPoints,
            unmappedChapterReferences = strictChapterOwnership && (notesUnmapped || jumpPointsUnmapped),
        )
    }

    // Branch selection is supplied by the platform; history remapping remains shared.
    private fun makeNewHistory(
        oldContent: MigrationContentInput,
        newContent: MigrationContentInput,
        history: HistoryEntity,
    ): HistoryEntity {
        if (oldContent.chapters.isEmpty()) {
            val branch = newContent.preferredBranch
            val chapters = newContent.chapters.filter { it.branch == branch }
            val currentChapter = if (history.percent in 0f..1f) {
                chapters[(chapters.lastIndex * history.percent).toInt()]
            } else {
                chapters.first()
            }
            return history.copy(
                mangaId = newContent.id,
                chapterId = currentChapter.id,
                deletedAt = 0,
                chaptersCount = chapters.count { it.branch == currentChapter.branch },
            )
        }
        val branch = oldContent.preferredBranch
        val oldChapters = oldContent.chapters.filter { it.branch == branch }
        var index = oldChapters.indexOfFirst { it.id == history.chapterId }
        if (index < 0) {
            index = if (history.percent in 0f..1f) (oldChapters.lastIndex * history.percent).toInt() else 0
        }
        val newChapters = newContent.chapters.groupBy { it.branch }
        val newBranch = if (newChapters.containsKey(branch)) branch else newContent.preferredBranch
        val branchChapters = checkNotNull(newChapters[newBranch])
        val oldChapter = oldChapters[index]
        val newChapterId = (branchChapters.findByNumber(oldChapter.volume, oldChapter.number)
            ?: branchChapters.getOrNull(index)
            ?: branchChapters.last()).id
        return history.copy(
            mangaId = newContent.id,
            chapterId = newChapterId,
            percent = -1f,
            deletedAt = 0,
            chaptersCount = branchChapters.size,
        )
    }

    private fun List<MigrationChapter>.findByNumber(volume: Int, number: Float): MigrationChapter? =
        if (number <= 0f) null else firstOrNull { it.volume == volume && it.number == number }
}

/** A normal source migration must move requested user data, not merely store a search candidate. */
fun MigrationPlan.requireTransferableData(hasStats: Boolean) {
    require(favouritesToUpsert.isNotEmpty() || historyToUpsert != null || prefsToUpsert != null ||
        trackingLinksToUpsert.isNotEmpty() || trackToUpsert != null || notesToInsert.isNotEmpty() ||
        notesToUpdate.isNotEmpty() || sessionsToUpdate.isNotEmpty() || jumpPointsToUpdate.isNotEmpty() ||
        hasStats) { "There is no selected user data to migrate" }
}

/** Do not reassign chapter-bound annotations/navigation to IDs absent from the target. */
fun MigrationPlan.requireMappedReferences(targetChapterIds: Set<Long>) {
    require(!unmappedChapterReferences && (notesToInsert + notesToUpdate).all { it.chapterId in targetChapterIds } &&
        jumpPointsToUpdate.all { it.fromChapterId in targetChapterIds && it.toChapterId in targetChapterIds }) {
        "Some notes or reading jump points cannot be mapped to the target. No data was moved."
    }
}
