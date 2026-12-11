package org.skepsun.kototoro.desktop.runtime

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.skepsun.kototoro.core.library.LibraryDriveSync
import org.skepsun.kototoro.core.library.SourceTracking
import org.skepsun.kototoro.core.source.SourceContent
import org.skepsun.kototoro.core.source.SourceRef
import org.skepsun.kototoro.sync.google.data.model.GoogleDriveSyncSnapshot
import org.skepsun.kototoro.sync.google.data.model.SyncContent
import org.skepsun.kototoro.sync.google.data.model.SyncTrackingBinding
import org.skepsun.kototoro.sync.google.data.model.SyncTrackingCatalogItem
import org.skepsun.kototoro.sync.google.domain.GoogleDriveSyncCodec
import org.skepsun.kototoro.sync.google.domain.GoogleDriveSyncMerger
import java.nio.file.Path

/** Manual tracking-site links across Drive snapshots and Kototoro ZIP archives, on the real shared Room schema. */
class DesktopTrackingBindingSyncTest {
    @TempDir lateinit var directory: Path
    private val source = SourceRef("MIHON_123", "zh", "MANGA")
    private val work = SourceContent(42, "Source title", emptySet(), "/original", "https://source.invalid/original",
        0f, null, null, emptySet(), null, emptySet(), source)
    private val catalog = SyncTrackingCatalogItem("Tracking title", siteUrl = "https://example.invalid/manga/91",
        updatedAt = 5)

    private fun library(runtime: DesktopRuntime) = DesktopLibrary(runtime.database) { if (it == source.name) source else null }

    private fun wire(snapshot: GoogleDriveSyncSnapshot) = GoogleDriveSyncCodec.decode(GoogleDriveSyncCodec.encode(snapshot))

    @Test
    fun `links round-trip by work identity and an unlink is not resurrected by a stale snapshot`() = runBlocking<Unit> {
        DesktopRuntime.open(directory.resolve("phone")).use { phone ->
            library(phone).addFavourite(work)
            SourceTracking(phone.database) { 10L }.bind(work, catalog.toEntity(2, 91), useMetadata = true)
            val uploaded = wire(LibraryDriveSync(phone.database).merge(null, "phone", 10))
            assertEquals(GoogleDriveSyncSnapshot.SCHEMA_VERSION, uploaded.schemaVersion)
            assertEquals(91L, uploaded.trackingBindings.single().remoteId)

            DesktopRuntime.open(directory.resolve("tablet")).use { tablet ->
                // The tablet already stores a different work under the same numeric id.
                tablet.database.getMangaDao().upsert(uploaded.content.single().toEntity()
                    .copy(url = "/different", publicUrl = "https://source.invalid/different"))
                tablet.database.getTrackingSiteDao().upsertItem(catalog.copy(title = "Cached title", updatedAt = 1)
                    .toEntity(2, 91).copy(progressText = "Local progress", updatedAtText = "Local date"))
                val tabletSync = LibraryDriveSync(tablet.database)
                tabletSync.merge(uploaded, "tablet", 11)
                val mapped = tablet.database.getMangaDao().findBySourceAndUrl(source.name, work.url)!!.manga.id
                assertTrue(mapped != 42L)
                assertTrue(tablet.database.getTrackingSiteDao().findLinksByManga(42).isEmpty())
                val tracking = SourceTracking(tablet.database)
                assertEquals(91L, tracking.bindings(mapped).single().remoteId)
                val selected = tracking.selected(mapped)
                assertEquals("Tracking title", selected?.title)
                assertEquals("Local progress", selected?.progressText)
                assertEquals("Local date", selected?.updatedAtText)

                SourceTracking(tablet.database) { 15L }.unbind(work.copy(id = mapped), 2)
                val afterRemoval = wire(tabletSync.merge(uploaded, "tablet", 20))
                assertTrue(tracking.bindings(mapped).isEmpty(), "the stale link must not come back")
                assertNull(afterRemoval.trackingBindings.single().remoteId)
                assertEquals(15L, afterRemoval.trackingBindings.single().updatedAt)

                // The phone receives the removal even when its old upload is merged in again.
                LibraryDriveSync(phone.database).merge(GoogleDriveSyncMerger.mergeSnapshots(uploaded, afterRemoval), "phone", 25)
                assertTrue(SourceTracking(phone.database).bindings(42).isEmpty())
                assertNull(SourceTracking(phone.database).selected(42))

                // A later edit on a device whose clock is behind still wins over the removal it has seen.
                SourceTracking(phone.database) { 12L }.bind(work, catalog.copy(updatedAt = 9).toEntity(2, 92))
                val rebound = LibraryDriveSync(phone.database).merge(afterRemoval, "phone", 30)
                assertEquals(92L, rebound.trackingBindings.single().remoteId)
                assertEquals(16L, rebound.trackingBindings.single().updatedAt)
            }
        }
    }

    @Test
    fun `a snapshot rewritten by an older client neither breaks sync nor loses local links`() = runBlocking<Unit> {
        DesktopRuntime.open(directory.resolve("phone")).use { phone ->
            library(phone).addFavourite(work)
            SourceTracking(phone.database) { 10L }.bind(work, catalog.toEntity(2, 91), useMetadata = true)
            val encoded = GoogleDriveSyncCodec.encode(LibraryDriveSync(phone.database).merge(null, "phone", 10))
            // A released client ignores the unknown key and uploads its merge result without it.
            val stripped = JsonObject(GoogleDriveSyncCodec.json.parseToJsonElement(encoded.decodeToString())
                .jsonObject - "tracking_bindings")
            val olderUpload = GoogleDriveSyncCodec.decode(stripped.toString().encodeToByteArray())
            assertTrue(olderUpload.trackingBindings.isEmpty())

            val next = LibraryDriveSync(phone.database).merge(olderUpload, "phone", 20)
            assertEquals(91L, SourceTracking(phone.database).bindings(42).single().remoteId)
            assertEquals(91L, next.trackingBindings.single().remoteId, "the upgraded device publishes its link again")
        }
    }

    @Test
    fun `a removal for a work this device never stored is kept in the snapshot without creating a row`() = runBlocking<Unit> {
        DesktopRuntime.open(directory.resolve("desktop")).use { desktop ->
            val unknown = SyncContent(77, "Unknown", url = "/unknown", publicUrl = "https://source.invalid/unknown",
                rating = 0f, isNsfw = false, coverUrl = "", source = source.name)
            val removal = SyncTrackingBinding(unknown, service = 2, updatedAt = 30)
            val result = LibraryDriveSync(desktop.database).merge(GoogleDriveSyncSnapshot(trackingBindings = listOf(removal)),
                "desktop", 40)
            assertNull(desktop.database.getMangaDao().findBySourceAndUrl(source.name, unknown.url))
            assertEquals(30L, desktop.database.getTrackingSiteDao().findUnlinks().single().removedAt)
            assertNull(result.trackingBindings.single().remoteId, "the marker still protects other devices")

            val stale = removal.copy(remoteId = 91, updatedAt = 20, item = catalog)
            val oldArchive = directory.resolve("stale.zip")
            DesktopRuntime.open(directory.resolve("stale-device")).use { staleDevice ->
                LibraryDriveSync(staleDevice.database).merge(
                    GoogleDriveSyncSnapshot(trackingBindings = listOf(stale)), "stale-device", 20,
                )
                DesktopLibraryBackup(staleDevice.database).export(oldArchive)
            }
            val backups = DesktopLibraryBackup(desktop.database)
            backups.preview(oldArchive).use { backups.restore(it) }
            assertNull(desktop.database.getMangaDao().findBySourceAndUrl(source.name, unknown.url))
            val next = LibraryDriveSync(desktop.database).merge(null, "desktop", 50)
            assertNull(next.trackingBindings.single().remoteId)
        }
    }

    @Test
    fun `zip archives carry links and unlinks and an older archive cannot restore an unlinked work`() = runBlocking<Unit> {
        val linked = directory.resolve("linked.zip")
        val unlinked = directory.resolve("unlinked.zip")
        DesktopRuntime.open(directory.resolve("first")).use { first ->
            library(first).addFavourite(work)
            SourceTracking(first.database) { 100L }.bind(work, catalog.toEntity(1, 82), useMetadata = true)
            DesktopLibraryBackup(first.database).export(linked)

            DesktopRuntime.open(directory.resolve("second")).use { second ->
                val backups = DesktopLibraryBackup(second.database)
                backups.preview(linked).use { backups.restore(it) }
                val tracking = SourceTracking(second.database) { 200L }
                assertEquals(82L, tracking.bindings(work.id).single().remoteId)
                assertEquals(82L, tracking.selected(work.id)?.remoteId)

                tracking.unbind(work, 1)
                backups.preview(linked).use { backups.restore(it) }
                assertTrue(tracking.bindings(work.id).isEmpty())
                assertNull(tracking.selected(work.id))
                backups.export(unlinked)
            }
            val backups = DesktopLibraryBackup(first.database)
            backups.preview(unlinked).use { backups.restore(it) }
            assertTrue(SourceTracking(first.database).bindings(work.id).isEmpty())
            assertEquals(200L, first.database.getTrackingSiteDao().findUnlink(1, work.id)?.removedAt)
        }
    }
}
