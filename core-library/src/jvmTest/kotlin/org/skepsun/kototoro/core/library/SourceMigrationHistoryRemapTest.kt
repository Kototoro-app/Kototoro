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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SourceMigrationHistoryRemapTest {

    @Test
    fun newerTargetHistoryFollowsRenamedChaptersWithoutChangingTimestamps() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder<MangaDatabase>().setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO).build()
        try {
            val library = SourceLibrary(db) { null }
            val old = work(1, "OLD", listOf(101, 102, 103))
            val targetOld = work(2, "NEW", listOf(201, 202, 203))
            val targetNew = work(2, "NEW", listOf(301, 302, 303))
            library.addFavourite(old)
            library.save(targetOld)
            val history = db.getHistoryDao()
            history.upsert(HistoryEntity(old.id, 1, 10, 102, 1, 0f, 0.5f, 0, 3, furthestChapterId = 103))
            val kept = HistoryEntity(
                targetOld.id, 2, 50, 202, 4, 15.5f, 0.75f, 0, 3,
                parentChapterId = null, furthestChapterId = 203,
            )
            history.upsert(kept)

            library.migrate(old, targetNew, keepOriginal = false)

            assertEquals(kept.copy(chapterId = 302, furthestChapterId = 303), history.find(targetOld.id))
            assertNull(history.find(old.id))
        } finally {
            db.close()
        }
    }

    @Test
    fun unchangedChapterIdsLeavePreservedTargetHistoryUntouched() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder<MangaDatabase>().setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO).build()
        try {
            val library = SourceLibrary(db) { null }
            val old = work(1, "OLD", listOf(101, 102))
            val target = work(2, "NEW", listOf(201, 202))
            library.addFavourite(old)
            library.save(target)
            val history = db.getHistoryDao()
            history.upsert(HistoryEntity(old.id, 1, 10, 101, 1, 0f, 0.25f, 0, 2, furthestChapterId = 101))
            val kept = HistoryEntity(
                target.id, 2, 50, 202, 7, 2.5f, 0.9f, 0, 2,
                parentChapterId = 202, furthestChapterId = 202,
            )
            history.upsert(kept)

            library.migrate(old, target, keepOriginal = false)

            assertEquals(kept, history.find(target.id))
            assertNull(history.find(old.id))
        } finally {
            db.close()
        }
    }

    @Test
    fun epubParentThatRemainsInTheNewListKeepsInternalHistoryChapter() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder<MangaDatabase>().setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO).build()
        try {
            val library = SourceLibrary(db) { null }
            val old = work(1, "OLD", listOf(101, 102))
            val targetOld = work(2, "NEW", listOf(201, 202))
            val targetNew = work(2, "NEW", listOf(301, 202))
            library.addFavourite(old)
            library.save(targetOld)
            val history = db.getHistoryDao()
            history.upsert(HistoryEntity(old.id, 1, 10, 101, 1, 0f, 0.25f, 0, 2, furthestChapterId = 101))
            val kept = HistoryEntity(
                targetOld.id, 2, 50, 9000, 2, 4f, 0.6f, 0, 2,
                parentChapterId = 202, furthestChapterId = 202,
            )
            history.upsert(kept)

            library.migrate(old, targetNew, keepOriginal = false)

            assertEquals(kept, history.find(targetOld.id))
            assertNull(history.find(old.id))
        } finally {
            db.close()
        }
    }

    private fun work(id: Long, key: String, chapterIds: List<Long>): SourceContent {
        val source = SourceRef(key, "zh", "NOVEL")
        return SourceContent(
            id = id, title = "Work $id", altTitles = emptySet(), url = "/$id",
            publicUrl = "https://fixture.invalid/$id", rating = 0f, contentRating = null, coverUrl = null,
            tags = emptySet(), state = null, authors = emptySet(), source = source,
            chapters = chapterIds.mapIndexed { index, chapterId ->
                SourceChapter(
                    chapterId, "Chapter ${index + 1}", (index + 1).toFloat(), 1, "/$id/${chapterId}",
                    null, 0, null, source,
                )
            },
        )
    }
}
