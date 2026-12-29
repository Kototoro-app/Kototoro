package org.skepsun.kototoro.core.library

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.db.entity.MangaEntity
import org.skepsun.kototoro.favourites.data.FavouriteCategoryEntity
import org.skepsun.kototoro.favourites.data.FavouriteEntity
import kotlin.test.Test
import kotlin.test.assertEquals

/** Merging compares the time of a favourite, so pinning has to count as a change. */
class FavouritePinTimeTest {
    @Test
    fun `pinning updates the time of the rows it changes and of no others`() = runBlocking {
        for (pin in listOf(true, false)) withLibrary { db, library ->
            val before = listOf(
                row(1, 1, !pin, 10),
                row(1, 2, pin, 10),
                // Another device's clock may be ahead of this one's, or this one's was set back.
                row(2, 1, !pin, 5_000),
                // A removed row follows without a new time, which would make the removal look more recent.
                row(3, 1, !pin, 20, deletedAt = 20),
                row(4, 1, !pin, 10),
            )
            db.getFavouritesDao().upsert(before)

            library.setPinned(listOf(1, 2, 2, 3, 99), pin)

            val expected = listOf(
                before[0].copy(isPinned = pin, updatedAt = NOW),
                before[1],
                before[2].copy(isPinned = pin, updatedAt = 5_001),
                before[3].copy(isPinned = pin),
                before[4],
            )
            assertEquals(expected, db.rows())
            library.setPinned(listOf(1, 2, 3), pin)
            library.setPinned(emptyList(), !pin)
            assertEquals(expected, db.rows(), "nothing changed, so no time does")
        }
    }

    @Test
    fun `a whole shelf can be pinned at once`() = runBlocking {
        withLibrary(works = 2_000) { db, library ->
            db.getFavouritesDao().upsert((1L..2_000L).map { row(it, 1, false, 10) })
            library.setPinned((1L..2_000L).toList(), true)
            assertEquals(setOf(true to NOW), db.rows().map { it.isPinned to it.updatedAt }.toSet())
        }
    }

    private suspend fun withLibrary(works: Long = 4, block: suspend (MangaDatabase, SourceLibrary) -> Unit) {
        val db = Room.inMemoryDatabaseBuilder<MangaDatabase>().setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO).build()
        try {
            for (id in 1..2) {
                db.getFavouriteCategoriesDao().upsert(FavouriteCategoryEntity(id, 1, id, "$id", "", false, true, 0))
            }
            for (id in 1..works) db.getMangaDao().upsert(MangaEntity(
                id = id, title = "$id", altTitles = null, url = "/$id", publicUrl = "https://example.org/$id",
                rating = 0f, isNsfw = false, contentRating = null, coverUrl = "", largeCoverUrl = null,
                state = null, authors = null, source = "S",
            ))
            block(db, SourceLibrary(db, clock = { NOW }) { null })
        } finally {
            db.close()
        }
    }

    private suspend fun MangaDatabase.rows() =
        getFavouritesDao().findAllEntriesIncludingDeleted().sortedWith(compareBy({ it.mangaId }, { it.categoryId }))

    private fun row(id: Long, category: Long, isPinned: Boolean, updatedAt: Long, deletedAt: Long = 0) = FavouriteEntity(
        mangaId = id, categoryId = category, sortKey = 0, isPinned = isPinned, createdAt = 1, deletedAt = deletedAt,
        updatedAt = updatedAt,
    )

    private companion object {
        const val NOW = 1_000L
    }
}
