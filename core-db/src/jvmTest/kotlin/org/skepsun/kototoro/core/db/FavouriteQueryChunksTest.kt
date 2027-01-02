package org.skepsun.kototoro.core.db

import androidx.room.Room
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.db.entity.MangaEntity
import org.skepsun.kototoro.favourites.data.FavouriteCategoryEntity
import org.skepsun.kototoro.favourites.data.FavouriteEntity

/** Actual Room-generated queries and SQLite, with the statement bind limit of older Android devices. */
class FavouriteQueryChunksTest {

    @Test
    fun `large selections preserve memberships pins and folders with the legacy SQLite bind limit`() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder<MangaDatabase>()
            .setDriver(LegacyBindLimitDriver())
            .setQueryCoroutineContext(Dispatchers.IO)
            .build()
        try {
            // A small stored library; the remote source supplies many additional IDs that are not favourited.
            val storedIds = listOf(1L, 901L, 1801L, 2001L, 3001L)
            for (id in storedIds) {
                db.getMangaDao().upsert(MangaEntity(
                    id = id, title = "Work $id", altTitles = null, url = "$id", publicUrl = "https://example.org/$id",
                    rating = 0f, isNsfw = false, contentRating = null, coverUrl = "", largeCoverUrl = null,
                    state = null, authors = null, source = "TEST",
                ))
            }
            val firstCategory = db.getFavouriteCategoriesDao().insert(
                FavouriteCategoryEntity(0, 1, 0, "First", "NEWEST", false, true, 0),
            )
            val secondCategory = db.getFavouriteCategoriesDao().insert(
                FavouriteCategoryEntity(0, 1, 0, "Second", "NEWEST", false, true, 0),
            )
            fun row(id: Long, category: Long, pinned: Boolean = false, deleted: Long = 0) = FavouriteEntity(
                mangaId = id, categoryId = category, sortKey = 0, isPinned = pinned,
                createdAt = 1, deletedAt = deleted, updatedAt = 1,
            )
            val activeRows = listOf(
                row(1, firstCategory), row(1, secondCategory),
                row(901, firstCategory), row(1801, firstCategory, pinned = true),
            )
            val deleted = row(2001, firstCategory, pinned = true, deleted = 9)
            val unrelated = row(3001, firstCategory)
            val dao = db.getFavouritesDao()
            dao.upsert(activeRows + deleted + unrelated)

            // Duplicates from different pages must not duplicate memberships across query chunks.
            val requested = (1L..2001L).toList() + listOf(1L, 901L, 1801L)
            val memberships = dao.findAllActiveByMangaIds(requested)
            assertEquals(activeRows.toSet(), memberships.toSet())
            assertEquals(activeRows.size, memberships.size)
            assertEquals(emptyList<FavouriteEntity>(), dao.findAllActiveByMangaIds(emptyList()))

            assertEquals(listOf(1801L), dao.findPinnedIds(requested))
            assertEquals(emptyList<Long>(), dao.findPinnedIds(emptyList()))
            assertEquals(true, dao.isPinned(requested))
            assertEquals(true, dao.isPinned(listOf(2001L)), "MAX includes removed memberships as before")
            assertEquals(false, dao.isPinned(listOf(1L, 901L) + (1000L..1800L)))
            assertNull(dao.isPinned((3002L..4502L).toList()))
            assertNull(dao.isPinned(emptyList()))

            dao.setFolder(firstCategory, requested, "Shelf", updatedAt = 10)
            assertEquals("Shelf", dao.find(1, firstCategory)?.folder)
            assertEquals("Shelf", dao.find(901, firstCategory)?.folder)
            assertEquals("Shelf", dao.find(1801, firstCategory)?.folder)
            assertEquals(10L, dao.find(1801, firstCategory)?.updatedAt)
            assertNull(dao.find(1, secondCategory)?.folder)
            assertEquals(deleted, dao.find(2001, firstCategory))
            assertEquals(unrelated, dao.find(3001, firstCategory))

            dao.setPinned(requested, true)
            assertEquals(setOf(1L, 901L, 1801L), dao.findPinnedIds(requested).toSet())
            assertTrue(requireNotNull(dao.find(1, secondCategory)).isPinned)
            assertTrue(requireNotNull(dao.find(2001, firstCategory)).isPinned)
            assertFalse(requireNotNull(dao.find(3001, firstCategory)).isPinned)
            dao.setPinned(emptyList(), false)
            assertEquals(true, dao.isPinned(requested))
            dao.setPinned(requested, false)
            assertEquals(false, dao.isPinned(requested))
            assertEquals(false, dao.isPinned(listOf(2001L)))
            assertEquals(emptyList<Long>(), dao.findPinnedIds(requested))

            dao.setFolder(firstCategory, requested, null, updatedAt = 11)
            assertNull(dao.find(1801, firstCategory)?.folder)
            assertEquals(11L, dao.find(1801, firstCategory)?.updatedAt)
            dao.setFolder(firstCategory, emptyList(), "Unused", updatedAt = 12)
            assertEquals(11L, dao.find(1801, firstCategory)?.updatedAt)
        } finally {
            db.close()
        }
    }

    // The bundled driver's native limit is larger than 999; constrain generated statements so this regression
    // would also fail for a 1,000-parameter implementation. Delegate all actual queries to the real driver.
    private class LegacyBindLimitDriver(private val delegate: SQLiteDriver = BundledSQLiteDriver()) :
        SQLiteDriver by delegate {
        override fun open(fileName: String): SQLiteConnection {
            val native = delegate.open(fileName)
            return object : SQLiteConnection by native {
                override fun prepare(sql: String): SQLiteStatement {
                    check(sql.count { it == '?' } <= 999) { "too many SQL variables" }
                    return native.prepare(sql)
                }
            }
        }
    }
}
