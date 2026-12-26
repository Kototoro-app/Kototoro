package org.skepsun.kototoro.backups.external

import androidx.room.Room
import androidx.room.immediateTransaction
import androidx.room.useWriterConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.protobuf.ProtoBuf
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.db.entity.MangaEntity
import org.skepsun.kototoro.favourites.data.FavouriteCategoryEntity
import org.skepsun.kototoro.history.data.HistoryEntity
import org.skepsun.kototoro.parsers.model.ContentType

class ExternalLibraryImportRoomTest {

    @Test
    fun `repeated import keeps one work and applies backup progress`() = checkImport(null)

    @Test
    fun `older backup keeps newer progress`() = checkImport(1_700_000_100_000L)

    @Test
    fun `newer backup advances existing progress`() = checkImport(1_699_999_900_000L)

    @Test
    fun `Aniyomi anime use their own category orders`() = withDatabase { database ->
        // Same orders, different categories; ids collide with the other categories' orders on purpose.
        val payload = decode(
            AniyomiBackup(
                backupManga = listOf(
                    AniyomiBackupManga(source = 1, url = "/m", title = "Manga", categories = listOf(0, 1)),
                ),
                backupCategories = listOf(
                    MihonBackupCategory(name = "Manga A", order = 0, id = 1),
                    MihonBackupCategory(name = "Shared", order = 1, id = 2),
                ),
                backupAnime = listOf(
                    AniyomiBackupAnime(source = 2, url = "/one", title = "One", categories = listOf(0)),
                    AniyomiBackupAnime(source = 2, url = "/many", title = "Many", categories = listOf(1, 2)),
                    AniyomiBackupAnime(source = 2, url = "/none", title = "None"),
                    AniyomiBackupAnime(source = 2, url = "/missing", title = "Missing", categories = listOf(99)),
                ),
                backupAnimeCategories = listOf(
                    MihonBackupCategory(name = "Shared", order = 0, id = 2),
                    MihonBackupCategory(name = "Watching", order = 1, id = 3),
                    MihonBackupCategory(name = "Finished", order = 2, id = 1),
                ),
            ),
        )

        repeat(2) { importer(database).import(payload) }

        assertEquals(
            mapOf(
                "Manga" to setOf("Manga A", "Shared"),
                "One" to setOf("Shared"),
                "Many" to setOf("Watching", "Finished"),
                "None" to setOf("Favourites"),
                "Missing" to setOf("Favourites"),
            ),
            database.categoriesByWork(payload),
        )
        assertEquals(
            listOf("Favourites", "Finished", "Manga A", "Shared", "Watching"),
            database.getFavouriteCategoriesDao().findAll().map { it.title }.sorted(),
        )
    }

    @Test
    fun `anime without a category table of their own use the shared one`() = withDatabase { database ->
        val payload = decode(
            AniyomiBackup(
                backupCategories = listOf(MihonBackupCategory(name = "Shared", order = 4, id = 9)),
                backupAnime = listOf(
                    AniyomiBackupAnime(source = 2, url = "/a", title = "Anime", categories = listOf(4)),
                ),
            ),
        )

        importer(database).import(payload)

        assertEquals(mapOf("Anime" to setOf("Shared")), database.categoriesByWork(payload))
    }

    @Test
    fun `import keeps existing favourites untouched`() = withDatabase { database ->
        val payload = decode(
            AniyomiBackup(
                backupAnime = listOf(
                    AniyomiBackupAnime(source = 2, url = "/a", title = "Anime", categories = listOf(0)),
                ),
                backupAnimeCategories = listOf(MihonBackupCategory(name = "Watching", order = 0, id = 1)),
            ),
        )
        val categoriesDao = database.getFavouriteCategoriesDao()
        val ownCategoryId = categoriesDao.insert(
            FavouriteCategoryEntity(
                categoryId = 0,
                createdAt = 1L,
                sortKey = 1,
                title = "Own",
                order = "NEWEST",
                track = false,
                isVisibleInLibrary = true,
                deletedAt = 0L,
            ),
        )
        importer(database).import(payload)
        val favouritesDao = database.getFavouritesDao()
        val mangaId = ExternalLibraryImport.generateContentId(payload.records.single())
        val arranged = favouritesDao.findActiveByMangaId(mangaId).single()
            .copy(sortKey = 5, isPinned = true, folder = "Folder")
        val own = arranged.copy(categoryId = ownCategoryId, folder = null)
        favouritesDao.upsert(listOf(arranged, own))

        importer(database).import(payload)

        assertEquals(setOf(arranged, own), favouritesDao.findActiveByMangaId(mangaId).toSet())
    }

    @Test
    fun `colliding 32-bit Komga TSID works stay separate instead of merging on import`() = withDatabase { database ->
        val sourceName = "MIHON_6903152116398407246"
        val first = ExternalBackupContentRecord(
            app = ExternalBackupApp.MIHON,
            sourceName = sourceName,
            contentType = ContentType.MANGA,
            url = "https://komga.example/api/v1/series/0S5MR89VZZ00P",
            title = "Series A",
            authors = "Author A",
            description = "Desc A",
            tags = listOf("Comedy"),
            coverUrl = "https://komga.example/api/v1/series/0S5MR89VZZ00P/thumbnail",
            publicUrl = "https://komga.example/series/0S5MR89VZZ00P",
            state = null,
            isFavorite = true,
            favoriteTimestamp = 1_700_000_000_000L,
            favoriteCategoryOrders = emptyList(),
            chaptersCount = 10,
            readEntriesCount = 2,
            progressPercent = 0.2f,
            historyPage = 3,
            historyChapterUrl = "https://komga.example/api/v1/books/0S5MR89VZZ10P",
            historyTimestamp = 1_700_000_000_000L,
        )
        val second = first.copy(
            url = "https://komga.example/api/v1/series/0S5MR89VZZ011",
            title = "Series B",
            authors = "Author B",
            description = "Desc B",
            coverUrl = "https://komga.example/api/v1/series/0S5MR89VZZ011/thumbnail",
            publicUrl = "https://komga.example/series/0S5MR89VZZ011",
            historyChapterUrl = "https://komga.example/api/v1/books/0S5MR89VZZ111",
            historyTimestamp = 1_700_000_100_000L,
        )
        // Confirm the legacy 32-bit hash actually collides for these two Komga series URLs.
        assertEquals(
            ExternalLibraryImport.generateContentId(first),
            ExternalLibraryImport.generateContentId(second),
        )

        val summary = importer(database).import(ExternalBackupPayload(records = listOf(first, second)))

        assertEquals(2, summary.favoritesImported)
        assertEquals(2, summary.historyImported)
        val stored = database.getMangaDao().findAllBySource(sourceName).map { it.manga }
        assertEquals(2, stored.size)
        assertEquals(setOf("Series A", "Series B"), stored.map { it.title }.toSet())
        assertEquals(2, stored.map { it.id }.toSet().size)
    }

    @Test
    fun `Aniyomi and Tsundoku imports generate 63-bit SHA-256 chapter IDs matching MihonModelRules`() =
        withDatabase { db ->
        val aniyomiRecord = ExternalBackupContentRecord(
            app = ExternalBackupApp.ANIYOMI,
            sourceName = "ANIYOMI_99",
            contentType = ContentType.VIDEO,
            url = "https://anime.example/show/1",
            title = "Anime 1",
            authors = null,
            description = null,
            tags = emptyList(),
            coverUrl = null,
            publicUrl = "https://anime.example/show/1",
            state = null,
            isFavorite = true,
            favoriteTimestamp = 1_700_000_000_000L,
            favoriteCategoryOrders = emptyList(),
            chaptersCount = 12,
            readEntriesCount = 1,
            progressPercent = 0.1f,
            historyPage = 0,
            historyChapterUrl = "https://anime.example/ep/1",
            historyTimestamp = 1_700_000_000_000L,
        )
        val tsundokuRecord = aniyomiRecord.copy(
            app = ExternalBackupApp.MIHON,
            sourceName = "TSUNDOKU_77",
            contentType = ContentType.NOVEL,
            url = "https://novel.example/book/1",
            title = "Novel 1",
            publicUrl = "https://novel.example/book/1",
            historyChapterUrl = "https://novel.example/book/1/ch1",
        )

        importer(db).import(ExternalBackupPayload(records = listOf(aniyomiRecord, tsundokuRecord)))

        val expectedAniyomiChapterId = org.skepsun.kototoro.core.source.MihonModelRules.chapterId(
            "https://anime.example/ep/1",
            "ANIYOMI_99",
            "https://anime.example/show/1",
        )
        val expectedTsundokuChapterId = org.skepsun.kototoro.core.source.MihonModelRules.chapterId(
            "https://novel.example/book/1/ch1",
            "TSUNDOKU_77",
            "https://novel.example/book/1",
        )
        assertEquals(
            expectedAniyomiChapterId,
            ExternalLibraryImport.generateChapterId(aniyomiRecord, "https://anime.example/ep/1"),
        )
        assertEquals(
            expectedTsundokuChapterId,
            ExternalLibraryImport.generateChapterId(tsundokuRecord, "https://novel.example/book/1/ch1"),
        )
        val animeId = db.getMangaDao().findAllBySource("ANIYOMI_99").single().manga.id
        val novelId = db.getMangaDao().findAllBySource("TSUNDOKU_77").single().manga.id
        assertEquals(expectedAniyomiChapterId, db.getHistoryDao().find(animeId)?.chapterId)
        assertEquals(expectedTsundokuChapterId, db.getHistoryDao().find(novelId)?.chapterId)
    }

    private fun decode(backup: AniyomiBackup): ExternalBackupPayload = requireNotNull(
        decodeMihonOrAniyomiBackup(
            ProtoBuf.encodeToByteArray(AniyomiBackup.serializer(), backup),
            ExternalBackupApp.ANIYOMI,
        ),
    )

    private fun importer(database: MangaDatabase) = ExternalLibraryImport(
        database = database,
        catalog = { emptyList() },
        transaction = object : ExternalImportTransaction {
            override suspend fun <R> run(block: suspend () -> R): R =
                database.useWriterConnection { it.immediateTransaction { block() } }
        },
        defaultCategoryTitle = "Favourites",
    )

    private suspend fun MangaDatabase.categoriesByWork(payload: ExternalBackupPayload): Map<String, Set<String>> {
        val titles = getFavouriteCategoriesDao().findAll().associate { it.categoryId.toLong() to it.title }
        return payload.records.associate { record ->
            val favourites = getFavouritesDao().findActiveByMangaId(ExternalLibraryImport.generateContentId(record))
            record.title to favourites.map { titles.getValue(it.categoryId) }.toSet()
        }
    }

    private fun withDatabase(block: suspend (MangaDatabase) -> Unit) = runBlocking {
        val database = Room.inMemoryDatabaseBuilder<MangaDatabase>()
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO)
            .build()
        try {
            block(database)
        } finally {
            database.close()
        }
    }

    private fun checkImport(storedTimestamp: Long?) = runBlocking {
        val database = Room.inMemoryDatabaseBuilder<MangaDatabase>()
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO)
            .build()
        try {
            val backupTimestamp = 1_700_000_000_000L
            val imported = ExternalBackupContentRecord(
                app = ExternalBackupApp.MIHON,
                sourceName = "MIHON_123",
                contentType = ContentType.MANGA,
                url = "/manga/one-piece",
                title = "Backup title",
                authors = null,
                description = null,
                tags = emptyList(),
                coverUrl = null,
                publicUrl = "https://example.com/manga/one-piece",
                state = null,
                isFavorite = true,
                favoriteTimestamp = backupTimestamp,
                favoriteCategoryOrders = emptyList(),
                chaptersCount = 10,
                readEntriesCount = 0,
                progressPercent = 0.5f,
                historyPage = 7,
                historyChapterUrl = "/chapter/1",
                historyTimestamp = backupTimestamp,
            )
            val storedId = 4937961477870594848L
            val mangaDao = database.getMangaDao()
            mangaDao.upsert(
                MangaEntity(
                    storedId, "Live title", null, imported.url, imported.publicUrl,
                    -1f, false, null, "live-cover", null, null, "Live author", imported.sourceName,
                ),
                emptyList(),
            )
            if (storedTimestamp != null) {
                database.getHistoryDao().upsert(
                    HistoryEntity(
                        mangaId = storedId,
                        createdAt = storedTimestamp,
                        updatedAt = storedTimestamp,
                        chapterId = 777L,
                        page = 42,
                        scroll = 0.25f,
                        percent = 0.9f,
                        deletedAt = 0L,
                        chaptersCount = 10,
                        parentChapterId = null,
                    ),
                )
            }
            val importer = ExternalLibraryImport(
                database = database,
                catalog = { listOf(ExternalSourceCandidate(imported.sourceName, "Source", ExternalSourceKind.MIHON)) },
                transaction = object : ExternalImportTransaction {
                    override suspend fun <R> run(block: suspend () -> R): R =
                        database.useWriterConnection { it.immediateTransaction { block() } }
                },
                defaultCategoryTitle = "Favourites",
                storedWorksBySource = { source ->
                    mangaDao.findAllBySource(source).map { (manga) ->
                        ExternalImportIdentity.StoredWork(manga.id, manga.source, manga.url, manga.publicUrl)
                    }
                },
            )
            val keepStoredProgress = storedTimestamp != null && storedTimestamp >= backupTimestamp
            val payload = ExternalBackupPayload(records = listOf(imported))
            assertEquals(if (keepStoredProgress) 0 else 1, importer.import(payload).historyImported)
            assertEquals(0, importer.import(payload).historyImported)

            val work = mangaDao.findAllBySource(imported.sourceName).single().manga
            assertEquals(storedId, work.id)
            assertEquals("Live title", work.title)
            assertEquals("live-cover", work.coverUrl)
            assertEquals("Live author", work.authors)
            assertEquals(1, database.getFavouritesDao().findActiveByMangaId(storedId).size)
            val history = requireNotNull(database.getHistoryDao().find(storedId))
            val importedChapterId = ExternalLibraryImport.generateChapterId(imported, "/chapter/1")
            assertEquals(if (keepStoredProgress) 42 else 7, history.page)
            assertEquals(if (keepStoredProgress) 0.9f else 0.5f, history.percent)
            assertEquals(if (keepStoredProgress) 0.25f else 0f, history.scroll)
            assertEquals(if (keepStoredProgress) 777L else importedChapterId, history.chapterId)
            assertNull(database.getHistoryDao().find(ExternalLibraryImport.generateContentId(imported)))
        } finally {
            database.close()
        }
    }
}
