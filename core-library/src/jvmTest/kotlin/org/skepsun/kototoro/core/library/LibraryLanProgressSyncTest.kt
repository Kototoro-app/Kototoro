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
import kotlin.test.Test
import kotlin.test.assertEquals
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
            assertEquals(LanProgressImportResult(0, 0), lan.importBatch(packet(deleted), configured))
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
            assertEquals(LanProgressImportResult(0, 0), lan.importBatch(packet(deleted), configured))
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
            assertEquals(LanProgressImportResult(0, 1), lan.importBatch(remote, configured))
            db.getMangaDao().upsert(work(200))
            assertEquals(LanProgressImportResult(0, 1), lan.importBatch(remote, emptySet()))
            assertEquals(LanProgressImportResult(1, 0), lan.importBatch(remote, configured))
            assertNull(db.getHistoryDao().find(42))
            assertEquals(14L, db.getHistoryDao().find(200)?.chapterId)
            db.getMangaDao().upsert(work(201).copy(url = "/alternative"))
            assertEquals(LanProgressImportResult(0, 1), lan.importBatch(packet(SyncHistory(42, 10, 50)), configured))
            assertNull(db.getHistoryDao().find(201))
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
