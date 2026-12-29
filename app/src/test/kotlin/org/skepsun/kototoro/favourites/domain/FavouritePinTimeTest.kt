package org.skepsun.kototoro.favourites.domain

import androidx.room.withTransaction
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.favourites.data.FavouriteEntity
import org.skepsun.kototoro.favourites.data.FavouritesDao

/** Merging compares the time of a favourite, so pinning has to count as a change. */
class FavouritePinTimeTest {

    private val dao = mockk<FavouritesDao>(relaxed = true)
    private val db = mockk<MangaDatabase>(relaxed = true) { every { getFavouritesDao() } returns dao }
    private val repository = FavouritesRepository(db, mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true))

    @Test
    fun `pinning and unpinning update the time of the rows they change`() = runTest {
        // Another device's clock may be ahead of this one's.
        val ahead = System.currentTimeMillis() + 1_000_000L
        val changes: List<suspend (Collection<Long>, Boolean) -> Unit> =
            listOf(repository::setPinned, { ids, pin -> repository.pinSelection(ids, pin) })
        mockkStatic("androidx.room.RoomDatabaseKt")
        try {
            coEvery { db.withTransaction(any<suspend () -> Any?>()) } coAnswers {
                secondArg<suspend () -> Any?>().invoke()
            }
            for (change in changes) for (pin in listOf(true, false)) {
                val stored = ArrayList<FavouriteEntity>()
                coEvery { dao.findAllActiveByMangaIds(any()) } returns
                    listOf(row(1L, !pin, 10L), row(2L, pin, 10L), row(3L, !pin, ahead))
                coEvery { dao.upsert(any<List<FavouriteEntity>>()) } answers { stored += firstArg<List<FavouriteEntity>>() }
                val start = System.currentTimeMillis()

                change(listOf(1L, 2L, 3L), pin)

                assertEquals(listOf(1L, 3L), stored.map { it.mangaId }, "an unchanged row keeps its time")
                assertTrue(stored.all { it.isPinned == pin })
                assertTrue(stored[0].updatedAt >= start)
                assertEquals(ahead + 1, stored[1].updatedAt)
            }
            // Removed rows follow without a new time, or a removal would look more recent than it is.
            coVerify(exactly = 1) { dao.setPinned(listOf(1L, 2L, 3L), true) }
        } finally {
            unmockkStatic("androidx.room.RoomDatabaseKt")
        }
    }

    private fun row(id: Long, isPinned: Boolean, updatedAt: Long) = FavouriteEntity(
        mangaId = id, categoryId = 1L, sortKey = 0, isPinned = isPinned, createdAt = 1L, deletedAt = 0L, updatedAt = updatedAt,
    )
}
