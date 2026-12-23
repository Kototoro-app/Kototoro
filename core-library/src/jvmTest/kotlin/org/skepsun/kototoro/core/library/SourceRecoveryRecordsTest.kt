package org.skepsun.kototoro.core.library

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.source.SourceChapter
import org.skepsun.kototoro.core.source.SourceContent
import org.skepsun.kototoro.core.source.SourceRef
import org.skepsun.kototoro.history.data.HistoryEntity
import org.skepsun.kototoro.notes.data.MediaNoteEntity
import org.skepsun.kototoro.readingrecord.data.ReadingJumpPointEntity
import org.skepsun.kototoro.tracker.data.TrackEntity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.skepsun.kototoro.scrobbling.common.data.ScrobblingEntity

class SourceRecoveryRecordsTest {
    @Test
    fun historyOnlyCanMoveAndRecordRemovalCannotCrossSourceOrKind() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder<MangaDatabase>().setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO).build()
        try {
            val library = SourceLibrary(db) { null }
            val key = "MIHON_123"
            val saved = work(1, key)
            val historyOnly = work(2, key)
            val other = work(3, "ANIYOMI_123")
            val target = work(4, "NEW")
            library.addFavourite(saved)
            library.addFavourite(other)
            library.save(historyOnly)
            val history = db.getHistoryDao()
            suspend fun markRead(content: SourceContent) {
                history.upsert(HistoryEntity(content.id, 1, 2, content.chapters!!.single().id, 1, 0f, 0.5f, 0, 1))
            }
            listOf(saved, historyOnly, other).forEach { markRead(it) }
            assertEquals(setOf(1L, 2L), library.recoveryWorks(key).map { it.id }.toSet())
            assertFailsWith<IllegalStateException> { library.removeRecoveryRecords(key, false, 1, emptySet()) }
            assertFailsWith<IllegalArgumentException> { library.removeRecoveryRecords(key, false, 2, setOf(key)) }
            assertEquals(setOf(1L, 2L, 3L), library.history().map { it.id }.toSet())

            library.migrate(library.recoveryWorks(key).single { it.id == 2L }, target, keepOriginal = false)
            assertNull(history.find(historyOnly.id))
            assertEquals(target.chapters!!.single().id, history.find(target.id)?.chapterId)
            assertFalse(library.isFavourite(target.id))

            library.removeRecoveryRecords(key, false, 1, emptySet())
            assertTrue(library.isFavourite(saved.id))
            assertNull(history.find(saved.id))
            markRead(saved)
            library.removeRecoveryRecords(key, true, 1, emptySet())
            assertFalse(library.isFavourite(saved.id))
            assertTrue(library.isFavourite(other.id))
            assertEquals(setOf(1L, 3L, 4L), library.history().map { it.id }.toSet())
        } finally { db.close() }
    }

    @Test
    fun invalidTargetAndNoOwnedDataNeverCommitMigration() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder<MangaDatabase>().setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO).build()
        try {
            val library = SourceLibrary(db) { null }
            val old = work(1, "OLD")
            val target = work(2, "NEW")
            library.addFavourite(old)
            val history = db.getHistoryDao()
            history.upsert(HistoryEntity(old.id, 1, 2, old.chapters!!.single().id, 1, 0f, 0.5f, 0, 1))
            for (invalid in listOf(
                target.copy(chapters = emptyList()),
                target.copy(chapters = listOf(target.chapters!!.single().copy(source = old.source))),
                target.copy(chapters = target.chapters!! + target.chapters!!),
            )) {
                assertFailsWith<IllegalArgumentException> { library.migrate(old, invalid, false) }
                assertTrue(library.isFavourite(old.id))
                assertEquals(old.chapters!!.single().id, history.find(old.id)?.chapterId)
                assertNull(library.find(target.id))
            }
            val noRecords = work(3, "OLD")
            library.save(noRecords)
            assertFailsWith<IllegalArgumentException> { library.migrate(noRecords, target, false) }
            assertNull(library.find(target.id))
            library.migrate(old, target, false)
            assertFalse(library.isFavourite(old.id))
            assertTrue(library.isFavourite(target.id))
            assertEquals(target.chapters!!.single().id, history.find(target.id)?.chapterId)
        } finally { db.close() }
    }

    @Test
    fun existingTargetResumeIsNotRegressedByMigration() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder<MangaDatabase>().setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO).build()
        try {
            val library = SourceLibrary(db) { null }
            val old = work(1, "OLD")
            val target = work(2, "NEW")
            library.addFavourite(old)
            library.addFavourite(target)
            val history = db.getHistoryDao()
            history.upsert(HistoryEntity(old.id, 1, 2, old.chapters!!.single().id, 1, 0f, 0.5f, 0, 1))
            val newer = HistoryEntity(target.id, 1, 50, target.chapters!!.single().id, 8, 0f, 0.9f, 0, 1)
            history.upsert(newer)
            library.migrate(old, target, false)
            assertEquals(newer, history.find(target.id))
            assertNull(history.find(old.id))
            assertTrue(library.isFavourite(target.id))
        } finally { db.close() }
    }

    @Test
    fun additionalLocalScrobblingWritesParticipateInSourceMigrationRollback() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder<MangaDatabase>().setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO).build()
        try {
            val library = SourceLibrary(db) { null }
            val old = work(61, "OLD")
            val target = work(62, "NEW")
            library.addFavourite(old)
            val history = db.getHistoryDao()
            history.upsert(HistoryEntity(old.id, 1, 2, old.chapters!!.single().id, 1, 0f, 0.5f, 0, 1))
            val entries = db.getScrobblingDao()
            val original = ScrobblingEntity(
                scrobbler = 2, id = 61, mangaId = old.id, targetId = 100, status = "CURRENT",
                chapter = 1, comment = null, rating = 0f, mediaType = "NOVEL",
            )
            entries.upsert(original)
            assertFailsWith<IllegalStateException> {
                library.migrate(old, target, keepOriginal = false) { committedId ->
                    assertEquals(target.id, committedId)
                    entries.upsert(original.copy(mangaId = committedId))
                    entries.deleteByLocalManga(original.scrobbler, old.id)
                    error("injected failure after account rows")
                }
            }
            assertTrue(library.isFavourite(old.id))
            assertFalse(library.isFavourite(target.id))
            assertEquals(old.chapters!!.single().id, history.find(old.id)?.chapterId)
            assertNull(history.find(target.id))
            assertEquals(original, entries.findByLocalManga(original.scrobbler, old.id))
            assertNull(entries.findByLocalManga(original.scrobbler, target.id))
            library.migrate(old, target, keepOriginal = false) { committedId ->
                entries.upsert(original.copy(mangaId = committedId))
                entries.deleteByLocalManga(original.scrobbler, old.id)
            }
            assertFalse(library.isFavourite(old.id))
            assertTrue(library.isFavourite(target.id))
            assertNull(history.find(old.id))
            assertEquals(target.chapters!!.single().id, history.find(target.id)?.chapterId)
            assertNull(entries.findByLocalManga(original.scrobbler, old.id))
            assertEquals(original.copy(mangaId = target.id), entries.findByLocalManga(original.scrobbler, target.id))
        } finally { db.close() }
    }

    @Test
    fun incompleteTrackedSnapshotRollsBackRatherThanMovingToUnstoredChapter() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder<MangaDatabase>().setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO).build()
        try {
            val library = SourceLibrary(db) { null }
            val old = work(1, "OLD")
            val targetSeed = work(2, "NEW")
            val chapter = targetSeed.chapters!!.single()
            val target = targetSeed.copy(chapters = List(12) { index ->
                chapter.copy(id = 200L + index, number = index.toFloat() + 1)
            })
            library.addFavourite(old)
            library.save(target)
            db.getTracksDao().upsert(TrackEntity(target.id, 211, 0, 0, 0, TrackEntity.RESULT_EXTERNAL_MODIFICATION, null))
            val incomplete = target.copy(chapters = listOf(chapter.copy(id = 999)))
            assertFailsWith<IllegalArgumentException> { library.migrate(old, incomplete, false) }
            assertTrue(library.isFavourite(old.id))
            assertFalse(library.isFavourite(target.id))
            assertEquals(target.chapters!!.map { it.id }, library.find(target.id)?.chapters?.map { it.id })
        } finally { db.close() }
    }

    @Test
    fun directNavigationCanOpenValidatedTargetWithoutRecords() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder<MangaDatabase>().setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO).build()
        try {
            val library = SourceLibrary(db) { null }
            val old = work(1, "OLD")
            val target = work(2, "NEW")
            library.save(old)
            library.migrate(old, target, keepOriginal = false, allowEmptySource = true)
            assertEquals(target.id, library.find(target.id)?.id)
            assertFalse(library.isFavourite(target.id))
            assertNull(db.getHistoryDao().find(target.id))
        } finally { db.close() }
    }

    @Test
    fun unmappableStrictNoteRollsBackWholeMigrationWithoutChangingSourceRecords() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder<MangaDatabase>().setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO).build()
        try {
            val library = SourceLibrary(db) { null }
            val old = workWithChapters(1, "OLD", 100)
            val target = workWithChapters(2, "NEW", 10)
            library.addFavourite(old)
            val oldChapter80 = old.chapters!![79]
            val oldChapter90 = old.chapters!![89]
            val history = db.getHistoryDao()
            val oldHistory = HistoryEntity(
                old.id, 1, 2, oldChapter80.id, 1, 0f, 0.8f, 0, old.chapters!!.size,
            )
            history.upsert(oldHistory)
            val noteId = db.getMediaNoteDao().insert(MediaNoteEntity(
                mangaId = old.id, chapterId = oldChapter80.id, chapterIndex = 79,
                mediaType = MediaNoteEntity.MEDIA_TYPE_MANGA_CROP, note = "keep", createdAt = 1, updatedAt = 1,
            ))
            val oldNote = MediaNoteEntity(
                id = noteId, mangaId = old.id, chapterId = oldChapter80.id, chapterIndex = 79,
                mediaType = MediaNoteEntity.MEDIA_TYPE_MANGA_CROP, note = "keep", createdAt = 1, updatedAt = 1,
            )
            val jumpId = db.getReadingRecordDao().insertJumpPoint(ReadingJumpPointEntity(
                mangaId = old.id, createdAt = 1,
                fromChapterId = oldChapter80.id, fromPage = 1, fromScroll = 2, fromPercent = 0.5f,
                toChapterId = oldChapter90.id, toPage = 3, toScroll = 4, toPercent = 0.6f, source = "OLD",
            ))
            val oldJump = ReadingJumpPointEntity(
                id = jumpId, mangaId = old.id, createdAt = 1,
                fromChapterId = oldChapter80.id, fromPage = 1, fromScroll = 2, fromPercent = 0.5f,
                toChapterId = oldChapter90.id, toPage = 3, toScroll = 4, toPercent = 0.6f, source = "OLD",
            )
            assertFailsWith<IllegalArgumentException> { library.migrate(old, target, keepOriginal = false) }
            assertTrue(library.isFavourite(old.id))
            assertFalse(library.isFavourite(target.id))
            assertNull(library.find(target.id))
            assertEquals(oldHistory, history.find(old.id))
            assertNull(history.find(target.id))
            assertEquals(listOf(oldNote), db.getMigrationDao().findNotes(old.id))
            assertTrue(db.getMigrationDao().findNotes(target.id).isEmpty())
            assertEquals(listOf(oldJump), db.getMigrationDao().findJumpPoints(old.id))
            assertTrue(db.getMigrationDao().findJumpPoints(target.id).isEmpty())
        } finally { db.close() }
    }

    private fun work(id: Long, key: String): SourceContent {
        val source = SourceRef(key, "zh", "NOVEL")
        return SourceContent(id, "Work $id", emptySet(), "/$id", "https://fixture.invalid/$id",
            0f, null, null, emptySet(), null, emptySet(), source, chapters = listOf(
                SourceChapter(id * 10, "Chapter 1", 1f, 1, "/$id/1", null, 0, null, source)))
    }

    private fun workWithChapters(id: Long, key: String, count: Int): SourceContent {
        val source = SourceRef(key, "zh", "NOVEL")
        return SourceContent(id, "Work $id", emptySet(), "/$id", "https://fixture.invalid/$id",
            0f, null, null, emptySet(), null, emptySet(), source, chapters = (1..count).map { number ->
                SourceChapter(id * 1000 + number, "Chapter $number", number.toFloat(), 1,
                    "/$id/$number", null, 0, null, source)
            })
    }
}
