package org.skepsun.kototoro.core.library

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.db.entity.MangaEntity
import org.skepsun.kototoro.sync.google.data.model.GoogleDriveSyncSnapshot
import org.skepsun.kototoro.sync.google.data.model.SyncContent
import org.skepsun.kototoro.sync.google.data.model.SyncHistory
import org.skepsun.kototoro.sync.lan.LanProgressBatch
import org.skepsun.kototoro.sync.lan.LanProgressCodec
import org.skepsun.kototoro.sync.lan.LanProgressEntry
import org.skepsun.kototoro.sync.lan.LanWork
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class LibraryLanProgressSyncTest {
    private val configured = setOf("ONLINE")

    @Test
    fun peerDeleteAndDriveRevisitUseTheSameStoredTimeline() = runBlocking {
        val db = database()
        try {
            db.getMangaDao().upsert(work(42))
            val lan = LibraryLanProgressSync(db)
            val drive = LibraryDriveSync(db)
            val stale = SyncHistory(900, 10, 30, chapterId = 14)
            val deleted = SyncHistory(700, 10, 40, deletedAt = 40)
            assertEquals(LanProgressImportResult(1, 0), lan.importBatch(packet(deleted), configured))
            assertEquals(LanProgressImportResult(0, unchanged = 1), lan.importBatch(packet(deleted), configured))
            assertNull(db.getHistoryDao().find(42))
            val merged = drive.merge(drivePacket(stale), "fixture", 9000)
            assertEquals(40L, merged.history.single().deletedAt)
            val deletedOnWire = LanProgressCodec.decode(lan.exportBatches(configured).single()).entries.single()
            assertEquals(40L, deletedOnWire.progress.deletedAt)
            assertEquals(42L, deletedOnWire.progress.mangaId)
            drive.merge(drivePacket(SyncHistory(900, 1, 50, chapterId = 2)), "fixture", 9100)
            val current = assertNotNull(db.getHistoryDao().find(42))
            assertEquals(2L, current.chapterId)
            assertEquals(50L, current.updatedAt)
            assertEquals(10L, current.createdAt)
            assertEquals(LanProgressImportResult(0, unchanged = 1), lan.importBatch(packet(deleted), configured))
        } finally {
            db.close()
        }
    }

    @Test
    fun onlyOneExactKnownOnlineIdentityCanReceiveProgress() = runBlocking {
        val db = database()
        try {
            val lan = LibraryLanProgressSync(db)
            val progress = SyncHistory(42, 10, 30, chapterId = 14)
            val remote = packet(progress)
            db.getMangaDao().upsert(work(42).copy(publicUrl = "https://example.org/unrelated"))
            assertEquals(LanProgressImportResult(0, missingWork = 1), lan.importBatch(remote, configured))
            db.getMangaDao().upsert(work(200))
            assertEquals(LanProgressImportResult(0, unavailableSource = 1), lan.importBatch(remote, emptySet()))
            assertEquals(LanProgressImportResult(1, 0), lan.importBatch(remote, configured))
            assertNull(db.getHistoryDao().find(42))
            assertEquals(14L, db.getHistoryDao().find(200)?.chapterId)
            db.getMangaDao().upsert(work(201).copy(url = "/alternative"))
            assertEquals(LanProgressImportResult(0, ambiguousWork = 1), lan.importBatch(packet(SyncHistory(42, 10, 50)), configured))
            assertNull(db.getHistoryDao().find(201))
        } finally {
            db.close()
        }
    }

    @Test
    fun largeTransferSeparatesMissingDisabledAmbiguousAndAlreadyCurrentRows() = runBlocking {
        val db = database()
        try {
            val lan = LibraryLanProgressSync(db)
            // Two out of 1,704 have unique enabled local identities. One is already current.
            val rows = (1..1704).map { id ->
                LanProgressEntry(
                    if (id == 1703) "OFFLINE" else "ONLINE",
                    "https://example.org/$id",
                    SyncHistory(id.toLong(), 10, 30, chapterId = 14),
                )
            }
            val works = db.getMangaDao()
            works.upsert(work(10001).copy(publicUrl = rows[0].publicUrl))
            works.upsert(work(10002).copy(publicUrl = rows[1].publicUrl))
            works.upsert(work(10003).copy(publicUrl = rows.last().publicUrl))
            works.upsert(work(10004).copy(publicUrl = rows.last().publicUrl))
            works.upsert(work(10005).copy(publicUrl = rows[0].publicUrl, source = "OTHER"))
            db.getHistoryDao().upsertSync(rows[1].progress.toEntity(10002))
            val batches = rows.chunked(128).map { LanProgressCodec.encode(LanProgressBatch(1, it)) }
            val expected = LanProgressImportResult(
                changed = 1, unchanged = 1, unavailableSource = 1, missingWork = 1700, ambiguousWork = 1,
            )
            assertEquals(expected, lan.importBatches(batches, configured))
            assertEquals(1702, expected.skipped)
            assertEquals(expected.copy(changed = 0, unchanged = 2), lan.importBatches(batches, configured))
            assertEquals(14L, db.getHistoryDao().find(10001)?.chapterId)
            assertNull(db.getHistoryDao().find(10005))
            assertNull(db.getHistoryDao().find(10003))
        } finally {
            db.close()
        }
    }

    @Test
    fun optedInTransferBootstrapsAnEmptyDatabaseAndNeverReusesTheRemoteKey() = runBlocking {
        val sender = database()
        val db = database()
        try {
            var lookups = 0
            val enabled = LibraryLanProgressSync(db) { lookups++; "https://EXAMPLE.org/" }.forExchange(true)
            val outgoing = LibraryLanProgressSync(sender)
            sender.getMangaDao().upsert(work(123).copy(title = "Real title", coverUrl = "https://other.invalid/a"))
            sender.getHistoryDao().upsertSync(SyncHistory(123, 10, 20, chapterId = 3).toEntity())
            val legacy = outgoing.exportBatches(configured).single()
            assertFalse(legacy.decodeToString().contains("\"work\""))
            val packet = outgoing.forExchange(true).exportBatches(configured).single()
            assertFalse(packet.decodeToString().contains("other.invalid"))
            assertFailsWith<IllegalArgumentException> { LibraryLanProgressSync(db).importBatch(packet, configured) }
            assertFailsWith<IllegalArgumentException> { enabled.importBatch(legacy, configured) }
            assertFailsWith<IllegalArgumentException> { enabled.importBatches(listOf(packet, packet), configured) }
            assertEquals(0, lookups)
            assertEquals(LanProgressImportResult(0, unavailableSource = 1), enabled.importBatch(packet, emptySet()))
            assertEquals(0, lookups)
            assertEquals(LanProgressImportResult(1, addedWorks = 1), enabled.importBatch(packet, configured))
            assertEquals("Real title", db.getMangaDao().find(-1)?.manga?.title)
            assertEquals("/series", db.getMangaDao().find(-1)?.manga?.url)
            assertNull(db.getMangaDao().find(123))
            assertEquals(3L, db.getHistoryDao().find(-1)?.chapterId)
            assertEquals(LanProgressImportResult(0, unchanged = 1), enabled.importBatch(packet, configured))
            val drive = LibraryDriveSync(db)
            drive.merge(drivePacket(SyncHistory(123, 1, 50, chapterId = 2)), "fixture", 9100)
            assertEquals(2L, db.getHistoryDao().find(-1)?.chapterId)
            assertNull(db.getMangaDao().find(123))
            assertEquals(LanProgressImportResult(0, unchanged = 1), enabled.importBatch(packet, configured))
        } finally {
            sender.close()
            db.close()
        }
    }

    @Test
    fun importRequiresAnExactLocalSiteAndCanonicalLocatorAndDoesNotInventDeletedWorks() = runBlocking {
        val db = database()
        try {
            val store = LibraryLanProgressSync(db) { "https://example.org" }.forExchange(true)
            val urls = listOf("http://example.org/b", "https://example.org.evil.org/c", "https://example.org//a",
                "https://example.org/../d", "https://example.org/%2Ff", "https://127.0.0.1/test")
            val metadata = LanWork("Example", true, "MANGA", false, null)
            val rows = urls.map { LanProgressEntry("ONLINE", it, SyncHistory(123, 1, 2, chapterId = 5), metadata) } +
                LanProgressEntry("ONLINE", "https://example.org/empty", SyncHistory(123, 1, 2), metadata) +
                LanProgressEntry("ONLINE", "https://example.org/deleted", SyncHistory(234, 1, 2, deletedAt = 2))
            val packet = LanProgressCodec.encode(LanProgressBatch(2, rows), true)
            assertEquals(LanProgressImportResult(0, missingWork = rows.size), store.importBatch(packet, configured))
            assertNull(db.getMangaDao().findMinId())
            db.getMangaDao().upsert(work(123).copy(publicUrl = "https://example.org/another"))
            val conflict = LanProgressEntry("ONLINE", "https://example.org/series", SyncHistory(123, 1, 2, chapterId = 5), metadata)
            val payload = LanProgressCodec.encode(LanProgressBatch(2, listOf(conflict)), true)
            assertEquals(LanProgressImportResult(0, ambiguousWork = 1), store.importBatch(payload, configured))
            assertNull(db.getHistoryDao().find(123))
        } finally {
            db.close()
        }
    }

    @Test
    fun firstSyncOf1701WorksIsIdempotentAndResolvesEachSourceOnce() = runBlocking {
        val db = database()
        try {
            var resolutions = 0
            val store = LibraryLanProgressSync(db) { resolutions++; "https://example.org/" }.forExchange(true)
            val rows = (1..1701).map { id ->
                LanProgressEntry("ONLINE", "https://example.org/$id", SyncHistory(id.toLong(), 10, 30, chapterId = 14),
                    LanWork("Fixture $id", true, "MANGA", false, null))
            }
            val packets = rows.chunked(64).map { LanProgressCodec.encode(LanProgressBatch(2, it), true) }
            assertEquals(LanProgressImportResult(1701, addedWorks = 1701), store.importBatches(packets, configured))
            assertEquals(1, resolutions)
            assertEquals(LanProgressImportResult(0, unchanged = 1701), store.importBatches(packets, configured))
            assertEquals(1701, db.getHistoryDao().findAllEntriesIncludingDeleted().size)
        } finally {
            db.close()
        }
    }

    @Test
    fun lanSyncPrefersMigratedChapterIdOnTieAndRemapsNewerIncomingLegacyId() = runBlocking {
        val db = database()
        try {
            val sourceName = "MIHON_6903152116398407246"
            val seriesUrl = "https://komga.example/api/v1/series/0S5MR89VZZ4XE"
            val book1Url = "https://komga.example/api/v1/books/0S5MR89VZZ001"
            val book2Url = "https://komga.example/api/v1/books/0S5MR89VZZ002"
            val legacyBook1Id = org.skepsun.kototoro.core.source.MihonModelRules
                .legacyChapterId(book1Url, sourceName, seriesUrl)
            val newBook1Id = org.skepsun.kototoro.core.source.MihonModelRules
                .chapterId(book1Url, sourceName, seriesUrl)
            val legacyBook2Id = org.skepsun.kototoro.core.source.MihonModelRules
                .legacyChapterId(book2Url, sourceName, seriesUrl)
            val newBook2Id = org.skepsun.kototoro.core.source.MihonModelRules
                .chapterId(book2Url, sourceName, seriesUrl)

            db.getMangaDao().upsert(
                work(42).copy(
                    source = sourceName,
                    url = seriesUrl,
                    publicUrl = "https://komga.example/series/0S5MR89VZZ4XE",
                ),
            )
            db.getChaptersDao().replaceAll(
                42,
                listOf(
                    org.skepsun.kototoro.core.db.entity.ChapterEntity(
                        newBook1Id, 42, "Ch 1", 1f, 0, book1Url, null, 0L, null, sourceName, 0,
                    ),
                    org.skepsun.kototoro.core.db.entity.ChapterEntity(
                        newBook2Id, 42, "Ch 2", 2f, 0, book2Url, null, 0L, null, sourceName, 1,
                    ),
                ),
            )
            db.getHistoryDao().upsertSync(SyncHistory(42, 10, 100, chapterId = newBook1Id).toEntity())

            val lan = LibraryLanProgressSync(db)
            val sources = setOf(sourceName)
            fun komgaPacket(progress: SyncHistory) = LanProgressCodec.encode(
                LanProgressBatch(
                    1,
                    listOf(LanProgressEntry(sourceName, "https://komga.example/series/0S5MR89VZZ4XE", progress)),
                ),
            )

            // Equal timestamp with a numerically larger negative-hash legacy ID must NOT undo the 63-bit ID.
            val largerLegacy = (-17).toLong() and Long.MAX_VALUE
            assertEquals(
                LanProgressImportResult(0, unchanged = 1),
                lan.importBatch(komgaPacket(SyncHistory(42, 10, 100, chapterId = largerLegacy)), sources),
            )
            assertEquals(newBook1Id, db.getHistoryDao().find(42)?.chapterId)

            // A newer remote peer still on legacy 32-bit IDs advances history AND gets remapped to the 63-bit ID.
            assertEquals(
                LanProgressImportResult(changed = 1),
                lan.importBatch(komgaPacket(SyncHistory(42, 10, 200, chapterId = legacyBook2Id)), sources),
            )
            assertEquals(newBook2Id, db.getHistoryDao().find(42)?.chapterId)
            assertEquals(200L, db.getHistoryDao().find(42)?.updatedAt)
        } finally {
            db.close()
        }
    }

    private fun work(id: Long) = MangaEntity(
        id = id, title = "Fixture", altTitles = null, url = "/series", publicUrl = "https://example.org/series",
        rating = 0f, isNsfw = false, contentRating = null, coverUrl = "", largeCoverUrl = null,
        state = null, authors = null, source = "ONLINE",
    )

    private fun packet(progress: SyncHistory) = LanProgressCodec.encode(
        LanProgressBatch(1, listOf(LanProgressEntry("ONLINE", "https://example.org/series", progress))),
    )

    private fun drivePacket(progress: SyncHistory) = GoogleDriveSyncSnapshot(
        content = listOf(SyncContent(work(progress.mangaId))), history = listOf(progress),
    )

    private fun database(): MangaDatabase = Room.inMemoryDatabaseBuilder<MangaDatabase>()
        .setDriver(BundledSQLiteDriver())
        .setQueryCoroutineContext(Dispatchers.IO)
        .build()
}
