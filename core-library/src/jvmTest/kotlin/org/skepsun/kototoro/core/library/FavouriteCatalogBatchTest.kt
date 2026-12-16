package org.skepsun.kototoro.core.library

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.db.entity.MangaEntity
import org.skepsun.kototoro.core.db.entity.TrackingSiteItemEntity
import org.skepsun.kototoro.favourites.data.FavouriteCategoryEntity
import org.skepsun.kototoro.favourites.data.FavouriteEntity
import org.skepsun.kototoro.tracking.domain.confirmManualTrackingLink
import org.skepsun.kototoro.scrobbling.common.data.ScrobblingEntity
import org.skepsun.kototoro.tracking.domain.TitleKeys
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FavouriteCatalogBatchTest {
    private val work = CatalogueFavourite(42, "ONLINE", "/series", "漫画", listOf("Book!"), "MANGA")
    private fun item(id: Long) = TrackingSiteItemEntity(
        service = 2, remoteId = id, title = "book", altTitles = null, primaryTitle = null, secondaryTitle = null,
        rating = null, scoreMax = null, rank = null, summary = null, progressText = null, updatedAtText = null,
        tags = null, year = null, authors = null, coverUrl = null, totalEpisodes = null, publishDate = null,
        siteUrl = "https://example.org/manga/$id", cachedAt = 1, updatedAt = 1,
    )

    @Test
    fun requiresOneExactTitleOrAliasOnRequestedSite() {
        fun candidate(vararg rows: TrackingSiteItemEntity) = FavouriteCatalogBatch.candidate(2, work, rows.toList())
        assertEquals(item(1), candidate(item(1), item(1))?.item)
        assertNull(candidate(item(1), item(2)))
        assertNull(candidate(item(1).copy(service = 3)))
        assertNull(candidate(item(1).copy(title = "Book 2")))
    }

    @Test
    fun emptyBatchStillOffersRemainingTitlesWithoutRequeryingEarlierWorks() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder<MangaDatabase>().setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO).build()
        try {
            db.getFavouriteCategoriesDao().upsert(FavouriteCategoryEntity(1, 1, 1, "Test", "", false, true, 0))
            val scope = (1L..13L).map { id ->
                val local = work.copy(id = id, url = "/$id", title = "Work $id")
                db.getMangaDao().upsert(MangaEntity(
                    id = id, title = local.title, altTitles = null, url = local.url, publicUrl = "https://example.org/$id",
                    rating = 0f, isNsfw = false, contentRating = null, coverUrl = "", largeCoverUrl = null,
                    state = null, authors = null, source = local.source,
                ))
                db.getFavouritesDao().upsert(FavouriteEntity(id, 1, 1, false, 1, 0, 1))
                local
            }
            val catalog = FavouriteCatalogBatch(db)
            val queries = mutableListOf<Long>()
            val first = catalog.preview(2, scope) { queries += it.id; emptyList() }
            assertEquals((1L..12L).toList(), queries)
            assertTrue(first.matches.isEmpty())
            assertEquals(listOf(scope.last()), first.remaining)
            val second = catalog.preview(2, first.remaining) { queries += it.id; listOf(item(120)) }
            assertEquals((1L..13L).toList(), queries)
            assertEquals(scope.last(), second.matches.single().work)
            assertTrue(second.remaining.isEmpty())
            db.getFavouritesDao().upsert(FavouriteEntity(13, 1, 1, false, 1, 2, 2))
            assertEquals(0, catalog.apply(second.matches))
        } finally {
            db.close()
        }
    }

    @Test
    fun anonymousPreviewAndApplyDoNotTouchAccountOrDisplayPreferences() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder<MangaDatabase>().setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO).build()
        try {
            db.getMangaDao().upsert(MangaEntity(
                id = 42, title = work.title, altTitles = null, url = work.url, publicUrl = "https://example.org/series",
                rating = 0f, isNsfw = false, contentRating = null, coverUrl = "", largeCoverUrl = null,
                state = null, authors = null, source = work.source,
            ))
            db.getFavouriteCategoriesDao().upsert(FavouriteCategoryEntity(1, 1, 1, "Test", "", false, true, 0))
            db.getFavouritesDao().upsert(FavouriteEntity(42, 1, 1, false, 1, 0, 1))
            val catalog = FavouriteCatalogBatch(db)
            val scope = listOf(work, work, work.copy(id = 77))
            val progress = mutableListOf<FavouriteSearchProgress>()
            val failed = catalog.preview(2, scope, { progress += it }) { error("offline") }
            assertEquals(1, failed.failed)
            assertEquals(listOf(FavouriteSearchProgress(0, 1, 0, 0), FavouriteSearchProgress(1, 1, 0, 1)), progress)
            progress.clear()
            assertFailsWith<CancellationException> {
                catalog.preview(2, scope, { progress += it }) { throw CancellationException("cancel search") }
            }
            assertEquals(listOf(FavouriteSearchProgress(0, 1, 0, 0)), progress)
            progress.clear()
            val preview = catalog.preview(2, scope, { progress += it }) { listOf(item(100)) }
            assertEquals(listOf(FavouriteSearchProgress(0, 1, 0, 0), FavouriteSearchProgress(1, 1, 1, 0)), progress)
            assertEquals(1, preview.searched)
            val dao = db.getTrackingSiteDao()
            assertTrue(dao.findAllLinks().isEmpty())
            assertNull(dao.findItem(2, 100))
            assertEquals(1, catalog.apply(preview.matches))
            assertTrue(dao.findAllLinks().single().isManual)
            assertEquals(100L, dao.findAllLinks().single().remoteId)
            assertTrue(db.getScrobblingDao().findAllByScrobbler(2).isEmpty())
            assertNull(db.getPreferencesDao().find(42))
            assertEquals(0, catalog.preview(2, scope) { error("already linked") }.searched)
            dao.confirmManualTrackingLink(2, 101, 42, work.source, 10)
            assertEquals(0, catalog.apply(preview.matches))
            assertEquals(101L, dao.findAllLinks().single().remoteId)
        } finally {
            db.close()
        }
    }

    @Test
    fun personalLibraryKeepsExistingProgressRejectsAmbiguityAndRevalidatesBeforeWriting() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder<MangaDatabase>().setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO).build()
        try {
            val other = work.copy(id = 43, url = "/dup")
            val named = work.copy(id = 44, url = "/manual", title = "Renamed", aliases = emptyList())
            db.getFavouriteCategoriesDao().upsert(FavouriteCategoryEntity(1, 1, 1, "Test", "", false, true, 0))
            val works = listOf(work, other, named)
            works.forEach {
                db.getMangaDao().upsert(MangaEntity(id = it.id, title = it.title, altTitles = null, url = it.url,
                    publicUrl = "https://example.org${it.url}", rating = 0f, isNsfw = false, contentRating = null,
                    coverUrl = "", largeCoverUrl = null, state = null, authors = null, source = it.source))
                db.getFavouritesDao().upsert(FavouriteEntity(it.id, 1, 1, false, 1, 0, 1))
            }
            val dao = db.getTrackingSiteDao()
            dao.confirmManualTrackingLink(2, 102, named.id, named.source, 1)
            fun entry(id: Long, title: String, type: String = "manga") = PersonalLibraryEntry(
                item(id).copy(title = title), ScrobblingEntity(2, id.toInt(), 0, id, "COMPLETED", 17, "note", 0.8f, type),
                if (type == "anime") TrackerTitleKind.WATCH else TrackerTitleKind.READ,
            )
            val entries = listOf(entry(101, "book"), entry(102, "Other title"), entry(103, "book", "anime"))
            val batch = FavouritePersonalLibrary(db)
            val ambiguous = batch.preview(2, works, entries, TitleKeys::normalize)
            assertEquals(listOf(named.id), ambiguous.map { it.candidate.work.id })
            assertTrue(ambiguous.single().viaSiteLink)
            assertTrue(db.getScrobblingDao().findAllByScrobbler(2).isEmpty())
            val unambiguous = batch.preview(2, listOf(work, named), entries, TitleKeys::normalize)
            assertEquals(setOf(101L, 102L), unambiguous.map { it.candidate.item.remoteId }.toSet())
            val retained = unambiguous.single { it.candidate.work.id == named.id }
            assertEquals(1, batch.apply(listOf(retained)))
            assertEquals(retained.entry.accountRow.copy(mangaId = named.id),
                db.getScrobblingDao().findByLocalManga(2, named.id))
            assertNull(db.getPreferencesDao().find(named.id))
            // A confirmed personal-list binding does not exclude this work from another site's public search.
            val catalog = FavouriteCatalogBatch(db)
            val otherSite = catalog.preview(3, listOf(named)) {
                listOf(item(104).copy(service = 3, title = named.title))
            }
            assertEquals(1, catalog.apply(otherSite.matches))
            assertEquals(setOf(2, 3), SourceTracking(db).bindings(named.id).map { it.service }.toSet())
            assertEquals(retained.entry.accountRow.copy(mangaId = named.id),
                db.getScrobblingDao().findByLocalManga(2, named.id))
            assertNull(db.getScrobblingDao().findByLocalManga(3, named.id))
            assertNull(db.getPreferencesDao().find(named.id))
            db.getFavouritesDao().upsert(FavouriteEntity(work.id, 1, 1, false, 1, 2, 2))
            assertEquals(0, batch.apply(unambiguous))
            assertNull(db.getScrobblingDao().findByLocalManga(2, work.id))
        } finally {
            db.close()
        }
    }


    @Test
    fun oneReviewCanSelectTheSameWorkOnTwoSitesAndSaveBothInOneApply() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder<MangaDatabase>().setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO).build()
        try {
            db.getMangaDao().upsert(MangaEntity(
                work.id, work.title, null, work.url, "https://example.org/series", 0f, false,
                null, "", null, null, null, work.source,
            ))
            db.getFavouriteCategoriesDao().upsert(FavouriteCategoryEntity(1, 1, 1, "Test", "", false, true, 0))
            db.getFavouritesDao().upsert(FavouriteEntity(work.id, 1, 1, false, 1, 0, 1))
            val catalog = FavouriteCatalogBatch(db)
            val first = catalog.preview(2, listOf(work)) { listOf(item(100)) }
            val second = catalog.preview(3, listOf(work)) { listOf(item(100).copy(service = 3)) }
            val review = FavouriteCatalogueReview().append(2, first).append(3, second)
            val keys = review.matches.mapTo(hashSetOf()) { it.key }
            assertEquals(2, keys.size, "Both sites can use the same numeric item ID for this work")
            val one = first.matches.single().key
            assertEquals(listOf(2), review.selected(setOf(one)).map { it.item.service })
            assertEquals(listOf(3), review.without(setOf(one)).matches.map { it.item.service })
            val emptyLaterPage = FavouritePreview(emptyList(), emptyList(), searched = 1, failed = 0)
            val expanded = review.append(2, emptyLaterPage)
            assertEquals(keys, expanded.matches.mapTo(hashSetOf()) { it.key })
            assertEquals(2, catalog.apply(expanded.selected(keys)))
            assertEquals(setOf(2, 3), SourceTracking(db).bindings(work.id).map { it.service }.toSet())
            assertEquals(0, catalog.apply(expanded.selected(keys)))
            assertTrue(db.getScrobblingDao().findAllByScrobblerEntries().isEmpty())
            assertNull(db.getPreferencesDao().find(work.id))
        } finally {
            db.close()
        }
    }

}
