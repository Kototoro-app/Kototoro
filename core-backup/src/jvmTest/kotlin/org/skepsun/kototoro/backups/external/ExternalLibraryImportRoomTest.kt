package org.skepsun.kototoro.backups.external

import androidx.room.Room
import androidx.room.immediateTransaction
import androidx.room.useWriterConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.db.entity.MangaEntity
import org.skepsun.kototoro.history.data.HistoryEntity
import org.skepsun.kototoro.parsers.model.ContentType

class ExternalLibraryImportRoomTest {

    @Test
    fun `repeated import keeps one work and applies backup progress`() = checkImport(null)

    @Test
    fun `older backup keeps newer progress`() = checkImport(1_700_000_100_000L)

    @Test
    fun `newer backup advances existing progress`() = checkImport(1_699_999_900_000L)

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
