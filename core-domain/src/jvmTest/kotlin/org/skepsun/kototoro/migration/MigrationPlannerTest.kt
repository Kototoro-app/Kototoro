package org.skepsun.kototoro.migration

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.assertThrows
import org.skepsun.kototoro.migration.domain.requireMappedReferences
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.db.entity.TrackingSiteLinkEntity
import org.skepsun.kototoro.favourites.data.FavouriteEntity
import org.skepsun.kototoro.history.data.HistoryEntity
import org.skepsun.kototoro.migration.domain.MigrationDataFlag
import org.skepsun.kototoro.migration.domain.MigrationMode
import org.skepsun.kototoro.migration.domain.MigrationPlanRules
import org.skepsun.kototoro.migration.domain.MigrationContentInput
import org.skepsun.kototoro.migration.domain.MigrationChapter
import org.skepsun.kototoro.migration.domain.MigrationSnapshot
import org.skepsun.kototoro.notes.data.MediaNoteEntity
import org.skepsun.kototoro.readingrecord.data.ReadingJumpPointEntity
import org.skepsun.kototoro.readingrecord.data.ReadingRecordEntity
import org.skepsun.kototoro.tracker.data.TrackEntity

class MigrationPlannerTest {

    private fun content(id: Long, vararg chapters: Long) = MigrationContentInput(
        id = id,
        sourceName = "TEST",
        chapters = chapters.mapIndexed { index, chapterId ->
            MigrationChapter(chapterId, volume = 0, number = (index + 1).toFloat(), branch = null, uploadDate = 0)
        },
        preferredBranch = null,
    )

    private val old = content(1, 101, 102, 103)
    private val new = content(2, 201, 202, 203, 204)

    private val favourite = FavouriteEntity(
        mangaId = 1, categoryId = 7, sortKey = 3, isPinned = true, createdAt = 10, deletedAt = 0, updatedAt = 10,
    )
    private val history = HistoryEntity(
        mangaId = 1, createdAt = 5, updatedAt = 6, chapterId = 102, page = 4, scroll = 0f, percent = 0.5f,
        deletedAt = 0, chaptersCount = 3,
    )
    private val note = MediaNoteEntity(
        id = 55, mangaId = 1, chapterId = 103, chapterIndex = 2, mediaType = 0, createdAt = 1, updatedAt = 1,
    )
    private val session = ReadingRecordEntity(
        id = 9, mangaId = 1, startAt = 1, endAt = 2, startChapterId = 101, startPage = 0, startScroll = 0,
        endChapterId = 102, endPage = 0, endScroll = 0, startPercent = 0f, endPercent = 0f,
    )
    private val link = TrackingSiteLinkEntity(
        service = 1, remoteId = 99, mangaId = 1, sourceName = "OLD", confidence = 1f, isManual = true,
        createdAt = 1, updatedAt = 1,
    )
    private val track = TrackEntity(1, 103, 0, 0, 0, TrackEntity.RESULT_FAILED, "boom")
    private val jumpPoint = ReadingJumpPointEntity(
        mangaId = 1, createdAt = 1, fromChapterId = 101, fromPage = 0, fromScroll = 0, fromPercent = 0f,
        toChapterId = 102, toPage = 0, toScroll = 0, toPercent = 0f, source = "TEST",
    )

    private val snapshot = MigrationSnapshot(
        favourites = listOf(favourite), history = history, prefs = null, trackingLinks = listOf(link),
        track = track, notes = listOf(note), sessions = listOf(session), jumpPoints = emptyList(),
    )

    @Test
    fun `replace moves favourites and deletes old ones`() {
        val plan = MigrationPlanRules.plan(old, new, snapshot, MigrationMode.REPLACE, MigrationDataFlag.ALL, now = 100)
        assertEquals(listOf(favourite.copy(mangaId = 2, updatedAt = 100)), plan.favouritesToUpsert)
        assertTrue(plan.deleteOldFavourites)
    }

    @Test
    fun `copy keeps old favourites`() {
        val plan = MigrationPlanRules.plan(old, new, snapshot, MigrationMode.COPY, MigrationDataFlag.ALL, now = 100)
        assertFalse(plan.deleteOldFavourites)
        assertFalse(plan.deleteOldHistory)
        assertEquals(2L, plan.favouritesToUpsert.single().mangaId)
    }

    @Test
    fun `history is remapped by chapter number`() {
        val plan = MigrationPlanRules.plan(old, new, snapshot, MigrationMode.REPLACE, MigrationDataFlag.ALL, now = 100)
        val newHistory = checkNotNull(plan.historyToUpsert)
        assertEquals(2L, newHistory.mangaId)
        assertEquals(202L, newHistory.chapterId)
        assertEquals(4, newHistory.chaptersCount)
    }

    @Test
    fun `progress flag off skips history`() {
        val flags = MigrationDataFlag.ALL - MigrationDataFlag.PROGRESS
        val plan = MigrationPlanRules.plan(old, new, snapshot, MigrationMode.REPLACE, flags, now = 100)
        assertNull(plan.historyToUpsert)
        assertFalse(plan.deleteOldHistory)
    }

    @Test
    fun `replace updates notes in place with remapped chapter`() {
        val plan = MigrationPlanRules.plan(old, new, snapshot, MigrationMode.REPLACE, MigrationDataFlag.ALL, now = 100)
        assertEquals(listOf(note.copy(mangaId = 2, chapterId = 203, updatedAt = 100)), plan.notesToUpdate)
        assertTrue(plan.notesToInsert.isEmpty())
    }

    @Test
    fun `copy inserts note copies with fresh ids`() {
        val plan = MigrationPlanRules.plan(old, new, snapshot, MigrationMode.COPY, MigrationDataFlag.ALL, now = 100)
        assertEquals(0L, plan.notesToInsert.single().id)
        assertTrue(plan.notesToUpdate.isEmpty())
    }

    @Test
    fun `stats move only in replace mode`() {
        val replace = MigrationPlanRules.plan(old, new, snapshot, MigrationMode.REPLACE, MigrationDataFlag.ALL, now = 100)
        val copy = MigrationPlanRules.plan(old, new, snapshot, MigrationMode.COPY, MigrationDataFlag.ALL, now = 100)
        assertTrue(replace.moveStats)
        assertEquals(listOf(session.copy(mangaId = 2, startChapterId = 201, endChapterId = 202)), replace.sessionsToUpdate)
        assertFalse(copy.moveStats)
        assertTrue(copy.sessionsToUpdate.isEmpty())
    }

    @Test
    fun `tracking is moved in replace and copied in copy`() {
        val replace = MigrationPlanRules.plan(old, new, snapshot, MigrationMode.REPLACE, MigrationDataFlag.ALL, now = 100)
        val copy = MigrationPlanRules.plan(old, new, snapshot, MigrationMode.COPY, MigrationDataFlag.ALL, now = 100)
        assertEquals(listOf(link), replace.trackingLinksToDelete)
        assertEquals(2L, replace.trackingLinksToUpsert.single().mangaId)
        assertTrue(replace.deleteOldTrack)
        assertTrue(copy.trackingLinksToDelete.isEmpty())
        assertFalse(copy.deleteOldTrack)
        assertEquals(2L, copy.trackToUpsert?.mangaId)
        assertEquals(204L, copy.trackToUpsert?.lastChapterId)
    }

    @Test
    fun `tracking flag off leaves tracking untouched`() {
        val flags = MigrationDataFlag.ALL - MigrationDataFlag.TRACKING
        val plan = MigrationPlanRules.plan(old, new, snapshot, MigrationMode.REPLACE, flags, now = 100)
        assertTrue(plan.trackingLinksToUpsert.isEmpty())
        assertNull(plan.trackToUpsert)
        assertFalse(plan.deleteOldTrack)
    }

    @Test
    fun `unknown old chapters carry proportional progress on the selected target branch`() {
        val target = new.copy(
            chapters = new.chapters.map { it.copy(branch = "B") } +
                listOf(MigrationChapter(999, 0, 1f, "A", 0)),
            preferredBranch = "B",
        )
        val plan = MigrationPlanRules.plan(
            old.copy(chapters = emptyList()), target, snapshot,
            MigrationMode.REPLACE, MigrationDataFlag.ALL, now = 100,
        )
        val carried = checkNotNull(plan.historyToUpsert)
        assertEquals(202L, carried.chapterId)
        assertEquals(0.5f, carried.percent)
        assertEquals(4, carried.chaptersCount)
    }

    @Test
    fun `empty target keeps old history and note chapter identities`() {
        val plan = MigrationPlanRules.plan(
            old, new.copy(chapters = emptyList()), snapshot,
            MigrationMode.REPLACE, MigrationDataFlag.ALL, now = 100,
        )
        assertNull(plan.historyToUpsert)
        assertFalse(plan.deleteOldHistory)
        assertEquals(note.chapterId, plan.notesToUpdate.single().chapterId)
        assertEquals(0L, plan.trackToUpsert?.lastChapterId)
    }

    @Test
    fun `history branch fallback follows platform policy while notes use the largest branch`() {
        val target = new.copy(
            chapters = listOf(
                MigrationChapter(301, 0, 1f, "B", 0),
                MigrationChapter(302, 0, 2f, "B", 0),
                MigrationChapter(401, 0, 1f, "C", 0),
            ),
            preferredBranch = "C",
        )
        val source = old.copy(chapters = old.chapters.map { it.copy(branch = "A") }, preferredBranch = "A")
        val plan = MigrationPlanRules.plan(
            source, target, snapshot, MigrationMode.REPLACE, MigrationDataFlag.ALL, now = 100,
        )
        assertEquals(401L, plan.historyToUpsert?.chapterId)
        assertEquals(-1f, plan.historyToUpsert?.percent)
        assertEquals(302L, plan.notesToUpdate.single().chapterId)
    }

    @Test
    fun `missing history chapter falls back to progress index and clamps to the target end`() {
        val plan = MigrationPlanRules.plan(
            old, content(2, 201, 202), snapshot.copy(history = history.copy(chapterId = 999, percent = 1f)),
            MigrationMode.REPLACE, MigrationDataFlag.ALL, now = 100,
        )
        assertEquals(202L, plan.historyToUpsert?.chapterId)
        assertEquals(-1f, plan.historyToUpsert?.percent)
    }
    @Test
    fun ordinaryMigrationMapsParentAndFurthestInsteadOfRetainingSourceIds() {
        val internal = history.copy(chapterId = 9000, parentChapterId = 102, furthestChapterId = 103)
        val plan = MigrationPlanRules.plan(
            old, new, snapshot.copy(history = internal), MigrationMode.REPLACE, MigrationDataFlag.ALL, 100,
            strictChapterOwnership = true,
        )
        val moved = checkNotNull(plan.historyToUpsert)
        assertEquals(202L, moved.chapterId)
        assertEquals(203L, moved.furthestChapterId)
        assertNull(moved.parentChapterId)
        val unavailable = MigrationPlanRules.plan(
            old.copy(chapters = emptyList()), new, snapshot.copy(history = internal),
            MigrationMode.REPLACE, MigrationDataFlag.ALL, 100, strictChapterOwnership = true,
        ).historyToUpsert
        assertEquals(0L, unavailable?.furthestChapterId)
        assertNull(unavailable?.parentChapterId)
    }

    @Test
    fun unmatchedNoteCannotBeReboundToCoincidentallyEqualTargetChapterId() {
        val badNote = note.copy(chapterId = 201, chapterIndex = -1)
        val plan = MigrationPlanRules.plan(old, new, snapshot.copy(notes = listOf(badNote)),
            MigrationMode.REPLACE, MigrationDataFlag.ALL, 100, strictChapterOwnership = true)
        assertThrows(IllegalArgumentException::class.java) {
            plan.requireMappedReferences(new.chapters.mapTo(HashSet()) { it.id })
        }
    }

    private fun chapters(id: Long, count: Int, idBase: Long) = MigrationContentInput(
        id = id,
        sourceName = "TEST",
        chapters = (1..count).map { index ->
            MigrationChapter(idBase + index, volume = 0, number = index.toFloat(), branch = null, uploadDate = 0)
        },
        preferredBranch = null,
    )

    @Test
    fun strictOwnershipRejectsNoteBeyondTargetChapterRange() {
        val old100 = chapters(1, 100, 1000)
        val new10 = chapters(2, 10, 2000)
        val longNote = note.copy(chapterId = old100.chapters[79].id, chapterIndex = 79)
        val plan = MigrationPlanRules.plan(
            old100, new10, snapshot.copy(notes = listOf(longNote), jumpPoints = emptyList()),
            MigrationMode.REPLACE, MigrationDataFlag.ALL, 100, strictChapterOwnership = true,
        )
        assertTrue(plan.unmappedChapterReferences)
        assertThrows(IllegalArgumentException::class.java) {
            plan.requireMappedReferences(new10.chapters.mapTo(HashSet()) { it.id })
        }
    }

    @Test
    fun strictOwnershipRejectsJumpPointBeyondTargetChapterRange() {
        val old100 = chapters(1, 100, 1000)
        val new10 = chapters(2, 10, 2000)
        val longJump = jumpPoint.copy(
            fromChapterId = old100.chapters[79].id,
            toChapterId = old100.chapters[89].id,
        )
        val plan = MigrationPlanRules.plan(
            old100, new10, snapshot.copy(notes = emptyList(), jumpPoints = listOf(longJump)),
            MigrationMode.REPLACE, MigrationDataFlag.ALL, 100, strictChapterOwnership = true,
        )
        assertTrue(plan.unmappedChapterReferences)
        assertThrows(IllegalArgumentException::class.java) {
            plan.requireMappedReferences(new10.chapters.mapTo(HashSet()) { it.id })
        }
    }

    @Test
    fun progressAndSessionsKeepLooseFallbackUnderStrictOwnership() {
        val old100 = chapters(1, 100, 1000)
        val new10 = chapters(2, 10, 2000)
        val plan = MigrationPlanRules.plan(
            old100, new10,
            snapshot.copy(
                notes = emptyList(),
                jumpPoints = emptyList(),
                history = history.copy(chapterId = old100.chapters[79].id, chaptersCount = 100),
                sessions = listOf(session.copy(
                    startChapterId = old100.chapters[79].id,
                    endChapterId = old100.chapters[89].id,
                )),
            ),
            MigrationMode.REPLACE, MigrationDataFlag.ALL, 100, strictChapterOwnership = true,
        )
        assertEquals(new10.chapters.last().id, plan.historyToUpsert?.chapterId)
        assertEquals(new10.chapters.last().id, plan.sessionsToUpdate.single().startChapterId)
        assertFalse(plan.unmappedChapterReferences)
    }

    @Test
    fun strictOwnershipMapsUniqueNumberAcrossVolumesForNotesAndJumpPoints() {
        val source = old.copy(chapters = listOf(
            MigrationChapter(101, 1, 5f, null, 0), MigrationChapter(102, 1, 6f, null, 0),
        ))
        val target = new.copy(chapters = listOf(
            MigrationChapter(201, 4, 4f, null, 0),
            MigrationChapter(202, 4, 5f, null, 0),
            MigrationChapter(203, 4, 6f, null, 0),
        ))
        val plan = MigrationPlanRules.plan(
            source, target,
            snapshot.copy(
                notes = listOf(note.copy(chapterId = 101, chapterIndex = 0)),
                jumpPoints = listOf(jumpPoint.copy(fromChapterId = 101, toChapterId = 102)),
            ),
            MigrationMode.REPLACE, MigrationDataFlag.ALL, 100, strictChapterOwnership = true,
        )
        assertEquals(202L, plan.notesToUpdate.single().chapterId)
        assertEquals(202L, plan.jumpPointsToUpdate.single().fromChapterId)
        assertEquals(203L, plan.jumpPointsToUpdate.single().toChapterId)
        assertFalse(plan.unmappedChapterReferences)
        plan.requireMappedReferences(target.chapters.mapTo(HashSet()) { it.id })
    }

    @Test
    fun strictOwnershipRejectsUnnumberedChaptersWhenBranchSizesDiffer() {
        val source = old.copy(chapters = listOf(MigrationChapter(101, 0, 0f, null, 0)))
        val target = new.copy(chapters = listOf(
            MigrationChapter(201, 0, 0f, null, 0), MigrationChapter(202, 0, 0f, null, 0),
        ))
        val plan = MigrationPlanRules.plan(
            source, target, snapshot.copy(notes = listOf(note.copy(chapterId = 101, chapterIndex = 0))),
            MigrationMode.REPLACE, MigrationDataFlag.ALL, 100, strictChapterOwnership = true,
        )
        assertTrue(plan.unmappedChapterReferences)
        assertThrows(IllegalArgumentException::class.java) {
            plan.requireMappedReferences(target.chapters.mapTo(HashSet()) { it.id })
        }
    }

    @Test
    fun nonStrictMigrationKeepsLegacyNoteFallback() {
        val old100 = chapters(1, 100, 1000)
        val new10 = chapters(2, 10, 2000)
        val longNote = note.copy(chapterId = old100.chapters[79].id, chapterIndex = 79)
        val plan = MigrationPlanRules.plan(
            old100, new10, snapshot.copy(notes = listOf(longNote), jumpPoints = emptyList()),
            MigrationMode.REPLACE, MigrationDataFlag.ALL, 100,
        )
        assertEquals(new10.chapters.last().id, plan.notesToUpdate.single().chapterId)
        assertFalse(plan.unmappedChapterReferences)
    }

    @Test
    fun strictOwnershipLocatesDetachedMangaNoteByFullListIndex() {
        val oldShort = content(1, 101, 102, 103, 104, 105)
        val newShort = content(2, 201, 202, 203, 204, 205)
        val detached = note.copy(chapterId = 9999, chapterIndex = 3)
        val plan = MigrationPlanRules.plan(
            oldShort, newShort, snapshot.copy(notes = listOf(detached), jumpPoints = emptyList()),
            MigrationMode.REPLACE, MigrationDataFlag.ALL, 100, strictChapterOwnership = true,
        )
        assertEquals(204L, plan.notesToUpdate.single().chapterId)
        assertFalse(plan.unmappedChapterReferences)
        plan.requireMappedReferences(newShort.chapters.mapTo(HashSet()) { it.id })

        val missing = detached.copy(chapterIndex = 99)
        val failed = MigrationPlanRules.plan(
            oldShort, newShort, snapshot.copy(notes = listOf(missing), jumpPoints = emptyList()),
            MigrationMode.REPLACE, MigrationDataFlag.ALL, 100, strictChapterOwnership = true,
        )
        assertTrue(failed.unmappedChapterReferences)

        val video = detached.copy(mediaType = MediaNoteEntity.MEDIA_TYPE_VIDEO_TIMESTAMP)
        val failedVideo = MigrationPlanRules.plan(
            oldShort, newShort, snapshot.copy(notes = listOf(video), jumpPoints = emptyList()),
            MigrationMode.REPLACE, MigrationDataFlag.ALL, 100, strictChapterOwnership = true,
        )
        assertTrue(failedVideo.unmappedChapterReferences)
    }

}
