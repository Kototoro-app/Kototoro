package org.skepsun.kototoro.core.library

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.db.entity.MangaEntity
import org.skepsun.kototoro.core.db.entity.TrackingSiteLinkEntity
import org.skepsun.kototoro.favourites.data.FavouriteCategoryEntity
import org.skepsun.kototoro.favourites.data.FavouriteEntity
import org.skepsun.kototoro.history.data.HistoryEntity
import org.skepsun.kototoro.stats.data.StatsEntity
import org.skepsun.kototoro.tracker.data.TrackEntity
import kotlin.test.Test
import kotlin.test.assertEquals

/** The clean-up Kototoro Pure runs over works it cannot open. */
class MangaPurgeTest {

    @Test
    fun purgeRemovesTheWorkAndItsStateWithoutTombstones() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder<MangaDatabase>()
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO)
            .build()
        try {
            db.getFavouriteCategoriesDao().upsert(
                FavouriteCategoryEntity(
                    categoryId = 1, createdAt = 1, sortKey = 0, title = "Shelf", order = "NEWEST", track = false,
                    isVisibleInLibrary = true, deletedAt = 0,
                ),
            )
            add(db, 1, "MIHON_1", null)
            add(db, 2, "ANIYOMI_1", null)
            add(db, 3, "ANIYOMI_1", "VIDEO")
            add(db, 4, "PARSER", "NOVEL", deletedAt = 50)
            add(db, 5, "PARSER", null)

            val dao = db.getMangaDao()
            val rows = dao.findSourceContentTypes().associate { (source, type) -> (source to type) to Unit }
            assertEquals(
                setOf("MIHON_1" to null, "ANIYOMI_1" to null, "ANIYOMI_1" to "VIDEO", "PARSER" to "NOVEL", "PARSER" to null),
                rows.keys,
            )
            assertEquals(1, dao.purgeWorks("ANIYOMI_1", null))
            assertEquals(1, dao.purgeWorks("ANIYOMI_1", "VIDEO"))
            assertEquals(1, dao.purgeWorks("PARSER", "NOVEL"))
            assertEquals(0, dao.purgeWorks("ANIYOMI_1", "VIDEO"))

            val kept = setOf(1L, 5L)
            assertEquals(kept, db.getFavouritesDao().findAllEntriesIncludingDeleted().map { it.mangaId }.toSet())
            assertEquals(kept, db.getHistoryDao().findAllEntriesIncludingDeleted().map { it.mangaId }.toSet())
            assertEquals(kept, db.getTracksDao().dump().map { it.mangaId }.toSet())
            assertEquals(kept, db.getTrackingSiteDao().findManualLinks().map { it.mangaId }.toSet())
            // The category badge and the shelf read the same works.
            assertEquals(kept, db.getFavouritesDao().observeCategoryCountEntries().first().map { it.mangaId }.toSet())
            assertEquals(2, db.getFavouritesDao().observeCountActive().first())
            assertEquals(2, db.getFavouriteLibraryReadDao().observeFavouriteCardBaseRows().first().size)
        } finally {
            db.close()
        }
    }

    private suspend fun add(db: MangaDatabase, id: Long, source: String, type: String?, deletedAt: Long = 0) {
        db.getMangaDao().upsert(
            MangaEntity(
                id = id, title = "t$id", altTitles = null, url = "/$id", publicUrl = "https://example.org/$id",
                rating = 0f, isNsfw = false, contentRating = null, coverUrl = "", largeCoverUrl = null, state = null,
                authors = null, source = source, contentType = type,
            ),
        )
        db.getFavouritesDao().upsert(
            FavouriteEntity(
                mangaId = id, categoryId = 1, sortKey = 0, isPinned = false, createdAt = 1, deletedAt = deletedAt,
                updatedAt = 1,
            ),
        )
        db.getHistoryDao().upsertSync(
            HistoryEntity(
                mangaId = id, createdAt = 1, updatedAt = 1, chapterId = 1, page = 0, scroll = 0f, percent = 0f,
                deletedAt = deletedAt, chaptersCount = 1, parentChapterId = null,
            ),
        )
        db.getStatsDao().upsert(StatsEntity(mangaId = id, startedAt = 1, duration = 2, pages = 3))
        db.getTracksDao().upsert(
            TrackEntity(
                mangaId = id, lastChapterId = 1, newChapters = 0, lastCheckTime = 0, lastChapterDate = 0,
                lastResult = 0, lastError = null,
            ),
        )
        db.getTrackingSiteDao().upsertLink(TrackingSiteLinkEntity(1, id, id, source, 1f, true, 1, 1))
    }
}
