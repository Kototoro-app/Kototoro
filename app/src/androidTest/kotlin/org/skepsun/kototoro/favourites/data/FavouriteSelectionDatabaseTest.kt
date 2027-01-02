package org.skepsun.kototoro.favourites.data

import android.content.Context
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.library.applySyncedHistory
import org.skepsun.kototoro.core.parser.StoredContentIdentityResolver
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.favourites.domain.FavouritesRepository
import org.skepsun.kototoro.history.data.HistoryEntity
import org.skepsun.kototoro.history.data.deleteSelectedHistory
import org.skepsun.kototoro.history.data.restoreSelectedHistory
import org.skepsun.kototoro.sync.google.data.model.SyncHistory
import org.skepsun.kototoro.tracker.domain.SourceTrackerEvent
import org.skepsun.kototoro.tracker.domain.SourceTrackerEventEmitter

@RunWith(AndroidJUnit4::class)
class FavouriteSelectionDatabaseTest {
    @Test
    fun historyUndoOutranksSyncedDeletionAndSkipsNewerProgressAndDeletions() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, MangaDatabase::class.java).build()
        try {
            val dao = db.getHistoryDao()
            val rows = (1L..3L).map { id ->
                FavouriteLibrarySeed.insertManga(db.openHelper.writableDatabase, id, "Book $id")
                HistoryEntity(id, 1L, 1000L + id, 12L, 3, .25f, .5f, 0L, 5, furthestChapterId = 15L)
            }
            rows.forEach { dao.upsert(it) }
            val deleted = db.withTransaction { dao.deleteSelectedHistory(setOf(1, 2, 3, 4)) }
            assertEquals(3, deleted.size)
            val tombstone = deleted.single { it.before.mangaId == 1L }.deleted
            val later = tombstone.updatedAt + 1
            val newer = rows[1].copy(page = 15, updatedAt = later)
            dao.update(newer)
            val deletedAgain = rows[2].copy(updatedAt = later, deletedAt = later)
            dao.upsertSync(deletedAgain)
            db.withTransaction { dao.restoreSelectedHistory(deleted) }
            val restored = requireNotNull(dao.find(1))
            assertTrue(restored.updatedAt > tombstone.deletedAt)
            assertEquals(rows[0].copy(updatedAt = restored.updatedAt), restored)
            assertFalse(db.withTransaction { db.applySyncedHistory(1, SyncHistory(tombstone)) })
            assertEquals(newer, dao.find(2))
            assertEquals(deletedAgain, dao.findIncludingDeleted(3))
        } finally {
            db.close()
        }
    }

    @Test
    fun largeRemoteListMembershipLookupRetainsAllIdsAndOrder() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, MangaDatabase::class.java).build()
        try {
            val events = object : SourceTrackerEventEmitter {
                override val events = MutableSharedFlow<SourceTrackerEvent>()
                override fun emit(event: SourceTrackerEvent) = Unit
            }
            val repository = FavouritesRepository(db, AppSettings(context), events, StoredContentIdentityResolver(db))
            val sql = db.openHelper.writableDatabase
            FavouriteLibrarySeed.insertCategory(sql, 10, "First")
            FavouriteLibrarySeed.insertCategory(sql, 11, "Second")
            for (id in listOf(1L, 901L, 1801L, 2001L)) {
                FavouriteLibrarySeed.insertManga(sql, id, "Title $id")
            }
            FavouriteLibrarySeed.insertFavourite(sql, 1, 10)
            FavouriteLibrarySeed.insertFavourite(sql, 1, 11)
            FavouriteLibrarySeed.insertFavourite(sql, 901, 10)
            FavouriteLibrarySeed.insertFavourite(sql, 1801, 11, pinned = true)
            FavouriteLibrarySeed.insertFavourite(sql, 2001, 10, deletedAt = 1)

            // This is the repository entry point used by both source browsing and discovery feed.
            val ids = (2001L downTo 1L).toList() + listOf(1L, 901L)
            val categories = repository.getCategoriesIds(ids)
            assertEquals(ids.distinct(), categories.keys.toList())
            assertEquals(setOf(10L, 11L), categories[1L])
            assertEquals(setOf(10L), categories[901L])
            assertEquals(setOf(11L), categories[1801L])
            assertEquals(emptySet<Long>(), categories[2001L])
            assertEquals(emptySet<Long>(), categories[1000L])
            assertEquals(setOf(1801L), repository.getPinnedIds(ids))
            assertEquals(emptyMap<Long, Set<Long>>(), repository.getCategoriesIds(emptyList()))
        } finally {
            db.close()
        }
    }

    @Test
    fun batchEditsAndUndoPreserveOtherMemberships() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, MangaDatabase::class.java).build()
        try {
            val events = object : SourceTrackerEventEmitter {
                override val events = MutableSharedFlow<SourceTrackerEvent>()
                override fun emit(event: SourceTrackerEvent) = Unit
            }
            val repository = FavouritesRepository(db, AppSettings(context), events, StoredContentIdentityResolver(db))
            val sql = db.openHelper.writableDatabase
            val ids = listOf(1L, 2L, 3L)
            FavouriteLibrarySeed.insertCategory(sql, 10, "Read later")
            FavouriteLibrarySeed.insertCategory(sql, 11, "Other")
            for (id in ids) {
                FavouriteLibrarySeed.insertManga(sql, id, "Title $id")
                FavouriteLibrarySeed.insertFavourite(sql, id, 11, pinned = id == 1L)
            }
            FavouriteLibrarySeed.insertFavourite(sql, 1, 10, pinned = true)
            FavouriteLibrarySeed.insertFavourite(sql, 2, 10, deletedAt = 9)
            val dao = db.getFavouritesDao()
            suspend fun snapshot() = dao.findAllActiveEntries().map { it.copy(updatedAt = 0) }.toSet()
            val initial = snapshot()

            val titles = repository.getAllContent()
            val combined = repository.applySelectionCategories(titles, mapOf(10L to true, 11L to false))
            assertEquals(3, combined.count)
            assertEquals(ids.toSet(), dao.findActiveMangaIds(10).toSet())
            assertEquals(emptyList<Long>(), dao.findActiveMangaIds(11))
            combined.undo.reverse()
            assertEquals(initial, snapshot())
            val noChange = repository.applySelectionCategories(titles, mapOf(11L to true))
            assertEquals(0, noChange.count)
            assertEquals(initial, snapshot())
            val add = repository.addSelection(10, titles + titles.first())
            assertEquals(2, add.count)
            assertEquals(ids.toSet(), dao.findActiveMangaIds(10).toSet())
            assertEquals(0, repository.addSelection(10, titles).count)
            add.undo.reverse()
            assertEquals(initial, snapshot())
            assertEquals(9L, dao.find(2, 10)?.deletedAt)
            val reAdd = repository.applySelectionCategories(titles, mapOf(10L to true))
            assertEquals(2, reAdd.count)
            assertEquals(ids.toSet(), dao.findActiveMangaIds(10).toSet())
            reAdd.undo.reverse()
            assertEquals(initial, snapshot())

            val pin = repository.pinSelection(ids, pin = true)
            assertEquals(2, pin.count)
            assertEquals(ids.toSet(), dao.findPinnedIds(ids).toSet())
            pin.undo.reverse()
            assertEquals(initial, snapshot())

            val unpin = repository.pinSelection(ids, pin = false)
            assertEquals(1, unpin.count)
            assertEquals(emptyList<Long>(), dao.findPinnedIds(ids))
            unpin.undo.reverse()
            assertEquals(initial, snapshot())

            val move = repository.moveSelection(ids, 11, "Shelf")
            assertEquals(3, move.count)
            assertEquals(0, repository.moveSelection(ids, 11, "Shelf").count)
            val moved = snapshot()
            val remove = repository.removeSelection(11, ids)
            assertEquals(3, remove.count)
            assertEquals(1, snapshot().size)
            remove.undo.reverse()
            assertEquals(moved, snapshot())
        } finally {
            db.close()
        }
    }
}
