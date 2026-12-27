package org.skepsun.kototoro.backups.external

import eu.kanade.tachiyomi.source.model.SChapter
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.protobuf.ProtoBuf
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.source.MihonModelRules
import org.skepsun.kototoro.history.data.HistoryEntity
import org.skepsun.kototoro.mihon.model.toKotoChapter
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.model.ContentType

class ExternalLibraryImportProgressTest {

    @Test
    fun `Mihon history matches loaded chapters when the extension is installed`() = runTest {
        assertImportedProgress(installed = true)
    }

    @Test
    fun `Mihon history matches loaded chapters after a missing extension is installed`() = runTest {
        assertImportedProgress(installed = false)
    }

    @Test
    fun `Mihon histories distinguish the same chapter URL under different manga`() = runTest {
        val histories = assertImportedProgress(
            installed = true,
            mangaUrls = listOf("/manga/first", "/manga/second"),
        )
        assertNotEquals(histories.first().chapterId, histories.last().chapterId)
    }

    @Test
    fun `non extension chapters keep existing identities and extension chapters match MihonModelRules`() {
        val record = payload().records.first()
        val chapterUrl = "/chapter/1"
        assertEquals(
            9223372036222790504L,
            ExternalLibraryImport.generateChapterId(record.copy(sourceName = "MANGADEX"), chapterUrl),
        )
        assertEquals(
            9223372035474050452L,
            ExternalLibraryImport.generateChapterId(
                record.copy(sourceName = "JSON_test", contentType = ContentType.VIDEO),
                chapterUrl,
            ),
        )
        listOf(
            "MIHON_123" to ContentType.MANGA,
            "MIHON_123" to ContentType.VIDEO,
            "ANIYOMI_123" to ContentType.MANGA,
            "ANIYOMI_123" to ContentType.VIDEO,
            "TSUNDOKU_123" to ContentType.MANGA,
        ).forEach { (sourceName, contentType) ->
            assertEquals(
                MihonModelRules.chapterId(chapterUrl, sourceName, record.url),
                ExternalLibraryImport.generateChapterId(
                    record.copy(sourceName = sourceName, contentType = contentType),
                    chapterUrl,
                ),
            )
        }
    }

    private suspend fun assertImportedProgress(
        installed: Boolean,
        mangaUrls: List<String> = listOf("/manga/first"),
    ): List<HistoryEntity> {
        val payload = payload(mangaUrls)
        val sourceName = payload.records.first().sourceName
        val database = mockk<MangaDatabase>(relaxed = true)
        val histories = slot<Iterable<HistoryEntity>>()
        coEvery { database.getFavouriteCategoriesDao().findAll() } returns emptyList()
        coEvery { database.getFavouriteCategoriesDao().insert(any()) } returns 1L
        coEvery { database.getHistoryDao().findAllByMangaIdsIncludingDeleted(any()) } returns emptyList()
        coEvery { database.getHistoryDao().upsert(capture(histories)) } returns Unit
        val importer = ExternalLibraryImport(
            database = database,
            catalog = {
                if (installed) {
                    listOf(ExternalSourceCandidate(sourceName, "Test source", ExternalSourceKind.MIHON))
                } else {
                    emptyList()
                }
            },
            transaction = object : ExternalImportTransaction {
                override suspend fun <R> run(block: suspend () -> R): R = block()
            },
            defaultCategoryTitle = "Favourites",
            now = { 1_700_000_200_000L },
        )

        val summary = importer.import(payload)

        assertEquals(mangaUrls.size, summary.favoritesImported)
        assertEquals(mangaUrls.size, summary.historyImported)
        assertEquals(0, summary.failedCount)
        assertEquals(if (installed) 0 else 1, summary.uninstalledSources.size)
        val rows = histories.captured.associateBy { it.mangaId }
        assertEquals(mangaUrls.size, rows.size)
        val source = mockk<ContentSource> { every { name } returns sourceName }
        payload.records.forEach { record ->
            val chapter = SChapter.create().apply {
                url = requireNotNull(record.historyChapterUrl)
                name = "Chapter 1"
                chapter_number = 1f
            }.toKotoChapter(source, overrideNumber = 1f, parentUrl = record.url)
            val history = rows.getValue(ExternalLibraryImport.generateContentId(record))
            assertEquals(chapter.id, history.chapterId, "Imported history must resolve to a loaded chapter")
            assertEquals(0.5f, history.percent)
            assertEquals(7, history.page, "Imported history must resume at the backed-up page")
            assertEquals(2, history.chaptersCount)
            assertEquals(record.historyTimestamp, history.updatedAt)
        }
        return rows.values.toList()
    }

    @Test
    fun `Usagi sources bind to the installed source and report the ones that are missing`() = runTest {
        val record = ExternalBackupContentRecord(
            app = ExternalBackupApp.USAGI,
            sourceName = "MANGA_DEX",
            contentType = ContentType.MANGA,
            url = "/manga/usagi",
            title = "Usagi work",
            authors = null,
            description = null,
            tags = emptyList(),
            coverUrl = null,
            publicUrl = "https://example.org/manga/usagi",
            state = null,
            isFavorite = true,
            favoriteTimestamp = 1_700_000_000_000L,
            favoriteCategoryOrders = emptyList(),
            chaptersCount = 0,
            readEntriesCount = 0,
            progressPercent = null,
            historyChapterUrl = null,
            historyTimestamp = null,
        )
        suspend fun import(installed: Boolean): ExternalBackupImportSummary {
            val database = mockk<MangaDatabase>(relaxed = true)
            coEvery { database.getFavouriteCategoriesDao().findAll() } returns emptyList()
            coEvery { database.getFavouriteCategoriesDao().insert(any()) } returns 1L
            return ExternalLibraryImport(
                database = database,
                catalog = {
                    if (installed) {
                        listOf(ExternalSourceCandidate("MANGA_DEX", "MangaDex", ExternalSourceKind.NATIVE))
                    } else {
                        emptyList()
                    }
                },
                transaction = object : ExternalImportTransaction {
                    override suspend fun <R> run(block: suspend () -> R): R = block()
                },
                defaultCategoryTitle = "Favourites",
                now = { 1_700_000_200_000L },
            ).import(ExternalBackupPayload(records = listOf(record)))
        }

        val installedSummary = import(installed = true)
        assertEquals(1, installedSummary.favoritesImported)
        assertEquals(0, installedSummary.failedCount)
        assertEquals(emptyList<ExternalBackupUninstalledSource>(), installedSummary.uninstalledSources)

        // A Usagi source that is not installed still imports, but is reported like an uninstalled extension.
        val missingSummary = import(installed = false)
        assertEquals(1, missingSummary.favoritesImported)
        assertEquals(0, missingSummary.failedCount)
        assertEquals(listOf("MANGA_DEX"), missingSummary.uninstalledSources.map { it.sourceKey })
    }

    private fun payload(mangaUrls: List<String> = listOf("/manga/first")): ExternalBackupPayload {
        val backup = MihonBackup(
            backupManga = mangaUrls.map { mangaUrl ->
                MihonBackupManga(
                    source = 123,
                    url = mangaUrl,
                    title = mangaUrl,
                    chapters = listOf(
                        MihonBackupChapter(url = "/chapter/1", name = "Chapter 1", read = true, lastPageRead = 7),
                        MihonBackupChapter(url = "/chapter/2", name = "Chapter 2"),
                    ),
                    history = listOf(MihonBackupHistory(url = "/chapter/1", lastRead = 1_700_000_100_000L)),
                )
            },
        )
        return requireNotNull(
            decodeMihonOrAniyomiBackup(
                ProtoBuf.encodeToByteArray(MihonBackup.serializer(), backup),
                ExternalBackupApp.MIHON,
            ),
        )
    }
}
