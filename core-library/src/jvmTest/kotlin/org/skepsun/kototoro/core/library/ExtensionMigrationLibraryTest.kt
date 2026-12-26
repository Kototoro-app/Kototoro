package org.skepsun.kototoro.core.library

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.DeserializationStrategy
import org.skepsun.kototoro.backups.data.model.BookmarkBackup
import org.skepsun.kototoro.backups.data.model.ContentBackup
import org.skepsun.kototoro.backups.data.model.HistoryBackup
import org.skepsun.kototoro.backups.domain.BackupSection
import org.skepsun.kototoro.bookmarks.data.BookmarkEntity
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.db.entity.ChapterEntity
import org.skepsun.kototoro.core.db.entity.MangaEntity
import org.skepsun.kototoro.core.source.MihonModelRules
import org.skepsun.kototoro.core.source.SourceChapter
import org.skepsun.kototoro.core.source.SourceContent
import org.skepsun.kototoro.core.source.SourceRef
import org.skepsun.kototoro.history.data.HistoryEntity
import org.skepsun.kototoro.tracker.data.TrackEntity
import kotlin.test.Test
import kotlin.test.assertEquals

class ExtensionMigrationLibraryTest {

    private val komgaSource = SourceRef("MIHON_6903152116398407246", "all", "MANGA")
    private val seriesUrl = "https://komga.example/api/v1/series/0S5MR89VZZ4XE"
    private val book1Url = "https://komga.example/api/v1/books/0S5MR89VZZ001"
    private val book2Url = "https://komga.example/api/v1/books/0S5MR89VZZ002"
    private val book3Url = "https://komga.example/api/v1/books/0S5MR89VZZ003"

    private fun withDb(block: suspend (MangaDatabase) -> Unit) = runBlocking {
        val db = Room.inMemoryDatabaseBuilder<MangaDatabase>()
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO)
            .build()
        try {
            block(db)
        } finally {
            db.close()
        }
    }

    @Test
    fun restoringOlderBackupAllowsRekeyedBookmarksAndNeverDowngradesEqualTimestampHistory() = withDb { db ->
        val legacyCh1Id = MihonModelRules.legacyChapterId(book1Url, komgaSource.name, seriesUrl)
        val newCh1Id = MihonModelRules.chapterId(book1Url, komgaSource.name, seriesUrl)
        val manga = MangaEntity(
            id = 42L,
            title = "QQ",
            altTitles = null,
            url = seriesUrl,
            publicUrl = "https://komga.example/series/0S5MR89VZZ4XE",
            rating = 0f,
            isNsfw = false,
            contentRating = null,
            coverUrl = "",
            largeCoverUrl = null,
            state = null,
            authors = null,
            source = komgaSource.name,
        )
        db.getMangaDao().upsert(manga)
        db.getChaptersDao().replaceAll(
            42L,
            listOf(ChapterEntity(newCh1Id, 42L, "Ch 1", 1f, 0, book1Url, null, 0L, null, komgaSource.name, 0)),
        )
        db.getHistoryDao().upsertSync(
            HistoryEntity(
                mangaId = 42L, createdAt = 10L, updatedAt = 100L, chapterId = newCh1Id, page = 4, scroll = 0f,
                percent = 0.5f, chaptersCount = 1, deletedAt = 0L, parentChapterId = null,
            ),
        )
        // Rekeyed bookmark: kept original pageId 90001L but now points at newCh1Id.
        db.getBookmarksDao().insert(BookmarkEntity(42L, 90001L, newCh1Id, 4, 0, "img", 50L, 0.5f))

        // Backup written BEFORE migration: carries legacy 32-bit chapterId for both history and bookmark.
        val unmappedLegacyId = (-77).toLong() and Long.MAX_VALUE
        val contentBackup = ContentBackup(
            id = 42L,
            title = "QQ",
            url = seriesUrl,
            publicUrl = "https://komga.example/series/0S5MR89VZZ4XE",
            coverUrl = "",
            source = komgaSource.name,
        )
        val historyRow = HistoryBackup(
            mangaId = 42L,
            createdAt = 10L,
            updatedAt = 100L,
            chapterId = unmappedLegacyId,
            page = 4,
            scroll = 0f,
            percent = 0.5f,
            chaptersCount = 1,
            manga = contentBackup,
        )
        val bookmarkRow = BookmarkBackup(
            manga = contentBackup,
            bookmarks = listOf(
                BookmarkBackup.Bookmark(
                    mangaId = 42L,
                    pageId = 90001L,
                    chapterId = legacyCh1Id,
                    page = 4,
                    scroll = 0,
                    imageUrl = "img",
                    createdAt = 50L,
                    percent = 0.5f,
                ),
                BookmarkBackup.Bookmark(
                    mangaId = 42L,
                    pageId = 90001L,
                    chapterId = unmappedLegacyId,
                    page = 4,
                    scroll = 0,
                    imageUrl = "img",
                    createdAt = 60L,
                    percent = 0.5f,
                ),
            ),
        )

        val input = object : LibraryBackupInput {
            @Suppress("UNCHECKED_CAST")
            override suspend fun <T> rows(
                section: BackupSection,
                serializer: DeserializationStrategy<T>,
                consume: suspend (T) -> Unit,
            ) {
                when (section) {
                    BackupSection.HISTORY -> consume(historyRow as T)
                    BackupSection.BOOKMARKS -> consume(bookmarkRow as T)
                    else -> Unit
                }
            }
        }

        LibraryBackup(db).restore(input)

        // Equal-timestamp legacy history must NOT overwrite local 63-bit history, and bookmark stays at newCh1Id.
        assertEquals(newCh1Id, db.getHistoryDao().find(42L)?.chapterId)
        assertEquals(newCh1Id, db.getBookmarksDao().find(42L, 90001L)?.chapterId)
    }

    @Test
    fun restoringMigratedBackupUpgradesLegacyLocalBookmarkAndDeduplicatesWorkByUrl() = withDb { db ->
        val legacyWorkId = 42L
        val migratedWorkId = MihonModelRules.contentId(seriesUrl, komgaSource.name, "QQ")
        val legacyCh1Id = MihonModelRules.legacyChapterId(book1Url, komgaSource.name, seriesUrl)
        val newCh1Id = MihonModelRules.chapterId(book1Url, komgaSource.name, seriesUrl)
        db.getMangaDao().upsert(
            MangaEntity(
                id = legacyWorkId,
                title = "QQ",
                altTitles = null,
                url = seriesUrl,
                publicUrl = "https://komga.example/series/0S5MR89VZZ4XE",
                rating = 0f,
                isNsfw = false,
                contentRating = null,
                coverUrl = "",
                largeCoverUrl = null,
                state = null,
                authors = null,
                source = komgaSource.name,
            ),
        )
        // Local device still holds the legacy 32-bit bookmark under legacyWorkId.
        db.getBookmarksDao().insert(BookmarkEntity(legacyWorkId, 90001L, legacyCh1Id, 4, 0, "img", 80L, 0.5f))

        // Backup came from another device that migrated the same series to migratedWorkId and newCh1Id.
        val migratedContent = ContentBackup(
            id = migratedWorkId,
            title = "QQ",
            url = seriesUrl,
            publicUrl = "https://komga.example/series/0S5MR89VZZ4XE",
            coverUrl = "",
            source = komgaSource.name,
        )
        val historyRow = HistoryBackup(
            mangaId = migratedWorkId,
            createdAt = 10L,
            updatedAt = 200L,
            chapterId = newCh1Id,
            page = 4,
            scroll = 0f,
            percent = 0.5f,
            chaptersCount = 1,
            manga = migratedContent,
        )
        val bookmarkRow = BookmarkBackup(
            manga = migratedContent,
            bookmarks = listOf(
                BookmarkBackup.Bookmark(
                    mangaId = migratedWorkId,
                    pageId = 90001L,
                    chapterId = newCh1Id,
                    page = 4,
                    scroll = 0,
                    imageUrl = "img",
                    createdAt = 50L,
                    percent = 0.5f,
                ),
            ),
        )
        val input = object : LibraryBackupInput {
            @Suppress("UNCHECKED_CAST")
            override suspend fun <T> rows(
                section: BackupSection,
                serializer: DeserializationStrategy<T>,
                consume: suspend (T) -> Unit,
            ) {
                when (section) {
                    BackupSection.HISTORY -> consume(historyRow as T)
                    BackupSection.BOOKMARKS -> consume(bookmarkRow as T)
                    else -> Unit
                }
            }
        }

        LibraryBackup(db).restore(input)

        // Work must land on existing legacyWorkId (no duplicate row) and upgrade the legacy bookmark to newCh1Id.
        assertEquals(listOf(legacyWorkId), db.getMangaDao().findAllBySource(komgaSource.name).map { it.manga.id })
        assertEquals(newCh1Id, db.getHistoryDao().find(legacyWorkId)?.chapterId)
        assertEquals(newCh1Id, db.getBookmarksDao().find(legacyWorkId, 90001L)?.chapterId)
    }

    @Test
    fun sourceLibraryAddFavouriteUsesReAnchoredIdAndPendingLegacyRecoverySuppressesCollisions() = withDb { db ->
        val now = 1_000L * 86_400_000L
        val library = SourceLibrary(db, clock = { now }, sourceLookup = { komgaSource })
        val bookCollidedUrl = "https://komga.example/api/v1/books/0S5MR89VZZ00P"
        val bookSurvivingUrl = "https://komga.example/api/v1/books/0S5MR89VZZ011"
        val legacyId = MihonModelRules.legacyChapterId(bookSurvivingUrl, komgaSource.name, seriesUrl)
        val survivingId = MihonModelRules.chapterId(bookSurvivingUrl, komgaSource.name, seriesUrl)
        val collidedId = MihonModelRules.chapterId(bookCollidedUrl, komgaSource.name, seriesUrl)
        db.getMangaDao().upsert(
            MangaEntity(
                id = 100L, title = "QQ", altTitles = null, url = seriesUrl, publicUrl = seriesUrl,
                rating = 0f, isNsfw = false, contentRating = null, coverUrl = "", largeCoverUrl = null,
                state = null, authors = null, source = komgaSource.name,
            ),
        )
        db.getTracksDao().upsert(TrackEntity(100L, legacyId, 0, 0, now - 2_000L, TrackEntity.RESULT_NO_UPDATE, null))
        db.getChaptersDao().replaceAll(
            100L,
            listOf(
                ChapterEntity(
                    legacyId, 100L, "Ch 28", 28f, 0, bookSurvivingUrl, null, now - 2_000L, null, komgaSource.name, 0,
                ),
            ),
        )

        // addFavourite with an unresolved new SHA-256 content ID must attach membership to existing row 100L.
        val shaWorkId = MihonModelRules.contentId(seriesUrl, komgaSource.name, "QQ")
        library.addFavourite(sourceContent(id = shaWorkId, title = "QQ"))
        assertEquals(listOf(100L), db.getMangaDao().findAllBySource(komgaSource.name).map { it.manga.id })
        assertEquals(true, library.isFavourite(100L))

        // Local rekey remembers pending recovery so the next plain save suppresses the recovered collided chapter.
        assertEquals(true, library.rekeyLegacyExtensionWork(100L))
        val refreshed = sourceContent(
            id = 100L,
            title = "QQ",
            chapters = listOf(
                SourceChapter(collidedId, "Ch 17", 17f, 0, bookCollidedUrl, null, now - 1_000L, null, komgaSource),
                SourceChapter(survivingId, "Ch 28", 28f, 0, bookSurvivingUrl, null, now - 2_000L, null, komgaSource),
            ),
        )
        val result = library.save(refreshed, now = now)
        val updated = result as org.skepsun.kototoro.tracker.domain.ChapterSnapshotResult.Updated
        assertEquals(emptyList<Long>(), updated.reported.map { it.chapterId })
    }

    @Test
    fun sourceLibraryReAnchorsUpgradedWorksPreservesDistinctDuplicateRowsAndSavesWithoutDuplicating() = withDb { db ->
        val library = SourceLibrary(db, sourceLookup = { komgaSource })
        val legacyRow1 = MangaEntity(
            id = 100L, title = "Row 1", altTitles = null, url = seriesUrl, publicUrl = seriesUrl,
            rating = 0f, isNsfw = false, contentRating = null, coverUrl = "", largeCoverUrl = null,
            state = null, authors = null, source = komgaSource.name,
        )
        val legacyRow2 = legacyRow1.copy(id = 200L, title = "Row 2")
        db.getMangaDao().upsert(legacyRow1)
        db.getMangaDao().upsert(legacyRow2)

        val stored1 = sourceContent(id = 100L, title = "Row 1")
        val stored2 = sourceContent(id = 200L, title = "Row 2")
        val resolvedExisting = library.resolveStoredContents(listOf(stored1, stored2))
        assertEquals(listOf(100L, 200L), resolvedExisting.map { it.id })

        val shaId = MihonModelRules.contentId(seriesUrl, komgaSource.name, "QQ")
        val browseCard = sourceContent(id = shaId, title = "QQ")
        assertEquals(100L, library.resolveStoredContent(browseCard).id)

        // Direct save with new SHA-256 ID re-anchors onto existing row 100L instead of creating a duplicate row.
        library.save(browseCard.copy(title = "QQ Updated"))
        assertEquals(setOf(100L, 200L), db.getMangaDao().findAllBySource(komgaSource.name).map { it.manga.id }.toSet())
        assertEquals("QQ Updated", db.getMangaDao().find(100L)?.manga?.title)
    }

    @Test
    fun sourceTrackerSelectsCorrectBranchWhenHistoryHoldsLegacy32BitChapterId() = withDb { db ->
        val now = 1_000L * 86_400_000L
        val library = SourceLibrary(db, clock = { now }, sourceLookup = { komgaSource })
        val legacyB1 = MihonModelRules.legacyChapterId(book1Url, komgaSource.name, seriesUrl)
        val newB1 = MihonModelRules.chapterId(book1Url, komgaSource.name, seriesUrl)
        val newB2 = MihonModelRules.chapterId(book2Url, komgaSource.name, seriesUrl)
        val newA1 = MihonModelRules.chapterId(book3Url, komgaSource.name, seriesUrl)

        db.getMangaDao().upsert(
            MangaEntity(
                id = 50L, title = "MultiBranch", altTitles = null, url = seriesUrl, publicUrl = seriesUrl,
                rating = 0f, isNsfw = false, contentRating = null, coverUrl = "", largeCoverUrl = null,
                state = null, authors = null, source = komgaSource.name,
            ),
        )
        db.getChaptersDao().replaceAll(
            50L,
            listOf(
                ChapterEntity(
                    legacyB1, 50L, "Ch 1", 1f, 0, book1Url, "Group B", now - 2_000L, "Group B", komgaSource.name, 0,
                ),
                ChapterEntity(
                    newA1, 50L, "Ch 1", 1f, 0, book3Url, "Group A", now - 2_000L, "Group A", komgaSource.name, 1,
                ),
            ),
        )
        db.getHistoryDao().upsertSync(
            HistoryEntity(
                mangaId = 50L, createdAt = 1L, updatedAt = 10L, chapterId = legacyB1, page = 0, scroll = 0f,
                percent = 0.5f, chaptersCount = 1, deletedAt = 0L, parentChapterId = null,
            ),
        )
        db.getTracksDao().upsert(TrackEntity(50L, legacyB1, 0, 0, now - 2_000L, TrackEntity.RESULT_NO_UPDATE, null))

        val fetched = sourceContent(
            id = 50L,
            title = "MultiBranch",
            chapters = listOf(
                SourceChapter(newB1, "Ch 1", 1f, 0, book1Url, "Group B", now - 2_000L, "Group B", komgaSource),
                SourceChapter(newB2, "Ch 2", 2f, 0, book2Url, "Group B", now - 1_000L, "Group B", komgaSource),
                SourceChapter(newA1, "Ch 1", 1f, 0, book3Url, "Group A", now - 2_000L, "Group A", komgaSource),
            ),
        )
        val tracker = SourceTracker(
            database = db,
            library = library,
            fetchDetails = { fetched },
            preferredBranch = { "Group A" },
            now = { now },
        )

        val newCount = tracker.check(50L)

        // Must anchor to Group B (from legacy history chapter) rather than falling back to preferredBranch "Group A".
        assertEquals(1, newCount)
        assertEquals(newB2, db.getTracksDao().find(50L)?.lastChapterId)
        assertEquals(newB1, db.getHistoryDao().find(50L)?.chapterId)
    }

    private fun sourceContent(
        id: Long,
        title: String,
        chapters: List<SourceChapter>? = null,
    ) = SourceContent(
        id = id,
        title = title,
        altTitles = emptySet(),
        url = seriesUrl,
        publicUrl = seriesUrl,
        rating = 0f,
        contentRating = null,
        coverUrl = null,
        tags = emptySet(),
        state = null,
        authors = emptySet(),
        chapters = chapters,
        source = komgaSource,
    )
}
