package org.skepsun.kototoro.core.library

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Timeout
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.db.entity.MangaEntity
import org.skepsun.kototoro.sync.google.data.model.SyncContent
import org.skepsun.kototoro.sync.google.data.model.SyncTrackingBinding
import org.skepsun.kototoro.sync.google.data.model.SyncTrackingCatalogItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * Tracking bindings are the only part of a backup or Drive file that writes the preferences table. The format has no
 * reading mode at all, so restoring must neither invent a mode or its origin nor touch the ones on this device.
 */
@Timeout(60)
class RestoredReaderModeOriginTest {

    @Test
    fun restoredBindingsLeaveTheReadingModeAlone() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder<MangaDatabase>().setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO).build()
        try {
            val works = (1L..2L).map { id ->
                MangaEntity(
                    id = id, title = "Work $id", altTitles = null, url = "/$id", publicUrl = "https://example.org/$id",
                    rating = 0f, isNsfw = false, contentRating = null, coverUrl = "", largeCoverUrl = null,
                    state = null, authors = null, source = "FIXTURE",
                )
            }
            works.forEach { db.getMangaDao().upsert(it) }
            fun rows(remoteId: Long, updatedAt: Long) = works.map {
                SyncTrackingBinding(
                    owner = SyncContent(it), service = 2, remoteId = remoteId + it.id, updatedAt = updatedAt,
                    useMetadata = true, item = SyncTrackingCatalogItem("Item"),
                )
            }.let { Json.decodeFromString<List<SyncTrackingBinding>>(Json.encodeToString(it)) }

            db.applyBackupTrackingBindings(rows(10, updatedAt = 1))
            val dao = db.getPreferencesDao()
            val created = assertNotNull(dao.find(1))
            assertEquals("tracking", created.metadataSourceKind)
            assertEquals(-1, created.mode)
            assertNull(created.modeOrigin)

            dao.upsert(created.copy(mode = 2, modeOrigin = 1))
            db.applyBackupTrackingBindings(rows(20, updatedAt = 2))
            val updated = assertNotNull(dao.find(1))
            assertEquals(21L, updated.metadataSourceRemoteId)
            assertEquals(2, updated.mode)
            assertEquals(1, updated.modeOrigin)
        } finally {
            db.close()
        }
    }
}
