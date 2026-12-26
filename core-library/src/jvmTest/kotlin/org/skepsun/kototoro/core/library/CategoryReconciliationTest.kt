package org.skepsun.kototoro.core.library

import androidx.room.Room
import androidx.room.immediateTransaction
import androidx.room.useWriterConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.db.entity.MangaEntity
import org.skepsun.kototoro.favourites.data.FavouriteCategoryEntity
import org.skepsun.kototoro.favourites.data.FavouriteEntity
import org.skepsun.kototoro.sync.google.data.model.GoogleDriveSyncSnapshot
import org.skepsun.kototoro.sync.google.data.model.SyncContent
import org.skepsun.kototoro.sync.google.data.model.SyncFavourite
import org.skepsun.kototoro.sync.google.data.model.SyncFavouriteCategory
import org.skepsun.kototoro.sync.google.domain.GoogleDriveSyncMerger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** Kototoro Pure's categories against a real database and the real Drive merger. */
class CategoryReconciliationTest {

    @Test
    fun differentCategoriesUnderOneNumberAreKeptApart() = withDatabase { db ->
        db.add(category(1, 10, "Pure list"), works = listOf(1, 2))
        db.add(category(2, 11, "Free number"), works = listOf(1))
        // The full app's next numbers, one of them deleted, must stay out of reach as well.
        val cloud = cloud(listOf(category(1, 20, "Anime"), category(3, 30, "Old", deletedAt = 40)), 1L to 7L)

        db.reconcile(cloud)

        val moved = db.categories().single { it.title == "Pure list" }
        assertNotEquals(1, moved.categoryId)
        assertTrue(moved.categoryId !in setOf(1, 2, 3))
        assertEquals(setOf(1L, 2L), db.members(moved.categoryId))
        assertEquals(setOf(1L), db.members(2))
        assertTrue(db.categories().none { it.categoryId == 1 })

        val merged = GoogleDriveSyncMerger.mergeSnapshots(db.snapshot(), cloud)
        assertEquals("Anime", merged.categories.single { it.id == 1L }.title)
        assertEquals(setOf(7L), merged.favourites.filter { it.categoryId == 1L }.map { it.mangaId }.toSet())

        // Before the upload and after it alike, a second run has nothing left to do.
        assertTrue(db.plan(cloud).isEmpty())
        assertTrue(db.plan(merged).isEmpty())
    }

    @Test
    fun sameTitleBecomesTheCloudCategoryWithoutLosingWorks() = withDatabase { db ->
        db.add(category(1, 10, "Reading"), works = listOf(1, 2), removed = listOf(3))
        // The full app removed work 2 from its own list later; that was not about Pure's list.
        val cloud = cloud(
            listOf(category(4, 20, "Reading"), category(1, 21, "Anime")),
            4L to 3L, 1L to 7L, removals = listOf(4L to 2L),
        )

        db.reconcile(cloud)

        assertEquals(listOf(category(4, 20, "Reading")), db.categories())
        val merged = GoogleDriveSyncMerger.mergeSnapshots(db.snapshot(), cloud)
        assertEquals(
            setOf(1L, 2L, 3L),
            merged.favourites.filter { it.categoryId == 4L && it.deletedAt == 0L }.map { it.mangaId }.toSet(),
        )
        assertEquals(setOf(7L), merged.favourites.filter { it.categoryId == 1L }.map { it.mangaId }.toSet())
        assertTrue(db.plan(cloud).isEmpty())
    }

    @Test
    fun sameNumberAndTitleAdoptTheCloudIdentity() = withDatabase { db ->
        db.add(category(1, 99, "Later"), works = listOf(1), removed = listOf(2))
        val cloud = cloud(listOf(category(1, 20, "Later")), 1L to 2L)

        db.reconcile(cloud)

        assertEquals(20L, db.categories().single().createdAt)
        val merged = GoogleDriveSyncMerger.mergeSnapshots(db.snapshot(), cloud)
        assertEquals(setOf(1L, 2L), merged.favourites.filter { it.deletedAt == 0L }.map { it.mangaId }.toSet())
        assertTrue(db.plan(cloud).isEmpty())
    }

    @Test
    fun numbersCanBeHandedOnWithinOneRun() = withDatabase { db ->
        db.add(category(1, 10, "A"), works = listOf(1))
        db.add(category(2, 11, "B"), works = listOf(2))
        db.add(category(3, 12, "C"), works = listOf(3))
        val cloud = cloud(listOf(category(1, 20, "B"), category(2, 21, "C"), category(3, 22, "D")))

        db.reconcile(cloud)

        val byTitle = db.categories().associate { it.title to db.members(it.categoryId) }
        assertEquals(mapOf("A" to setOf(1L), "B" to setOf(2L), "C" to setOf(3L)), byTitle)
        assertEquals(1, db.categories().single { it.title == "B" }.categoryId)
        assertEquals(2, db.categories().single { it.title == "C" }.categoryId)
        assertTrue(db.plan(cloud).isEmpty())
    }

    @Test
    fun renamesAndDeletionsOfSharedCategoriesAreNoConflict() = withDatabase { db ->
        db.add(category(1, 10, "Renamed here"))
        db.add(category(2, 11, "Two", deletedAt = 50))
        db.add(category(3, 12, "Three"))
        val cloud = cloud(
            listOf(category(1, 10, "One"), category(2, 11, "Two"), category(3, 12, "Three", deletedAt = 60)),
        )
        assertTrue(db.plan(cloud).isEmpty())
    }

    @Test
    fun aDeletionOfAnotherCategoryNeverReachesTheCloudsNumber() = withDatabase { db ->
        db.add(category(1, 10, "Later", deletedAt = 500), removed = listOf(1))
        val cloud = cloud(listOf(category(1, 20, "Anime")), 1L to 1L)

        db.reconcile(cloud)

        val merged = GoogleDriveSyncMerger.mergeSnapshots(db.snapshot(), cloud)
        assertEquals(0L, merged.categories.single { it.id == 1L }.deletedAt)
        assertEquals(0L, merged.favourites.single { it.categoryId == 1L }.deletedAt)
    }

    @Test
    fun aNewCategoryDoesNotJoinOneDeletedHere() = withDatabase { db ->
        db.add(category(4, 20, "Anime", deletedAt = 500))
        db.add(category(9, 600, "Anime"), works = listOf(1))
        // The full app still has novels in it, so the cloud keeps it alive.
        assertTrue(db.plan(cloud(listOf(category(4, 20, "Anime")))).isEmpty())
    }

    @Test
    fun aFailedRunLeavesEverythingInPlace() = withDatabase { db ->
        db.add(category(1, 10, "Pure list"), works = listOf(1, 2))
        val cloud = cloud(listOf(category(1, 20, "Anime")))
        val failure = runCatching {
            db.useWriterConnection { connection ->
                connection.immediateTransaction {
                    val reconciliation = CategoryReconciliation(cloud)
                    reconciliation.apply(db, db.plan(cloud))
                    error("process went away")
                }
            }
        }
        assertTrue(failure.isFailure)
        assertEquals(listOf(category(1, 10, "Pure list")), db.categories())
        assertEquals(setOf(1L, 2L), db.members(1))
    }

    @Test
    fun pureNumbersStayAwayFromTheFullAppsCounting() {
        val taken = HashSet<Int>()
        repeat(10_000) { taken += PureCategoryIds.fresh(1_790_000_000_000L + it, taken) }
        assertEquals(10_000, taken.size)
        assertTrue(taken.min() >= 1_000_000)
        // Counting on from an imported number does not run into the next one Pure picks.
        assertTrue(taken.none { it + 1 in taken })
    }

    private fun withDatabase(block: suspend (MangaDatabase) -> Unit) = runBlocking {
        val db = Room.inMemoryDatabaseBuilder<MangaDatabase>()
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO)
            .build()
        try {
            for (id in 1L..3L) db.getMangaDao().upsert(manga(id))
            block(db)
        } finally {
            db.close()
        }
    }

    private suspend fun MangaDatabase.plan(cloud: GoogleDriveSyncSnapshot) =
        CategoryReconciliation(cloud).plan(getFavouriteCategoriesDao().dump())

    private suspend fun MangaDatabase.reconcile(cloud: GoogleDriveSyncSnapshot) {
        val changes = plan(cloud)
        useWriterConnection { it.immediateTransaction { CategoryReconciliation(cloud).apply(this@reconcile, changes) } }
    }

    private suspend fun MangaDatabase.add(
        category: FavouriteCategoryEntity,
        works: List<Long> = emptyList(),
        removed: List<Long> = emptyList(),
    ) {
        getFavouriteCategoriesDao().upsert(category)
        for (id in works) getFavouritesDao().upsert(favourite(id, category.categoryId, updatedAt = 100))
        for (id in removed) getFavouritesDao().upsert(favourite(id, category.categoryId, updatedAt = 900, deletedAt = 900))
    }

    private suspend fun MangaDatabase.categories() = getFavouriteCategoriesDao().findAll()

    private suspend fun MangaDatabase.members(id: Int) = getFavouritesDao().findActiveMangaIds(id.toLong()).toSet()

    private suspend fun MangaDatabase.snapshot() = GoogleDriveSyncSnapshot(
        content = (1L..3L).map { SyncContent(manga(it)) },
        categories = getFavouriteCategoriesDao().dump().map(::SyncFavouriteCategory),
        favourites = getFavouritesDao().findAllEntriesIncludingDeleted().map(::SyncFavourite),
    )

    private fun cloud(
        categories: List<FavouriteCategoryEntity>,
        vararg members: Pair<Long, Long>,
        removals: List<Pair<Long, Long>> = emptyList(),
    ) = GoogleDriveSyncSnapshot(
        content = (members.map { it.second } + removals.map { it.second }).distinct().map { SyncContent(manga(it)) },
        categories = categories.map(::SyncFavouriteCategory),
        favourites = members.map { (category, manga) -> SyncFavourite(favourite(manga, category.toInt(), updatedAt = 200)) } +
            removals.map { (category, manga) ->
                SyncFavourite(favourite(manga, category.toInt(), updatedAt = 300, deletedAt = 300))
            },
    )

    private fun category(id: Int, createdAt: Long, title: String, deletedAt: Long = 0) = FavouriteCategoryEntity(
        categoryId = id, createdAt = createdAt, sortKey = 0, title = title, order = "NEWEST", track = true,
        isVisibleInLibrary = true, deletedAt = deletedAt,
    )

    private fun favourite(mangaId: Long, categoryId: Int, updatedAt: Long, deletedAt: Long = 0) = FavouriteEntity(
        mangaId = mangaId, categoryId = categoryId.toLong(), sortKey = 0, isPinned = false, createdAt = 1,
        deletedAt = deletedAt, updatedAt = updatedAt,
    )

    private fun manga(id: Long) = MangaEntity(
        id = id, title = "t$id", altTitles = null, url = "/$id", publicUrl = "https://example.org/$id",
        rating = 0f, isNsfw = false, contentRating = null, coverUrl = "", largeCoverUrl = null, state = null,
        authors = null, source = "MIHON_1", contentType = null,
    )
}
