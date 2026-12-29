package org.skepsun.kototoro.desktop.app

import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.skepsun.kototoro.backups.domain.BackupSection
import org.skepsun.kototoro.bookmarks.data.BookmarkEntity
import org.skepsun.kototoro.desktop.app.WebDavDesktop.Companion.HOUR
import java.nio.file.Path

/** Several devices on one WebDAV directory, with real libraries and archives: nothing any of them has may get lost. */
class DesktopWebDavSyncTest {
    @TempDir lateinit var root: Path

    private val server = FakeWebDav()
    private val devices = ArrayList<WebDavDesktop>()

    @AfterEach
    fun tearDown() {
        devices.forEach(WebDavDesktop::close)
        server.close()
    }

    private fun desktop(name: String) = WebDavDesktop(root.resolve(name), server).also { devices += it }

    private fun test(block: suspend () -> Unit) = runBlocking { withTimeout(120_000) { block() } }

    /** Stores what a phone with [works] uploaded; its archive has sections the desktop does not write. */
    private suspend fun phoneUploads(vararg works: Long): String {
        val phone = desktop("phone-${devices.size}")
        phone.add(*works)
        val settings = """{"backup_periodic_webdav_server":"https://phone.invalid","webdav_server_url":"https://phone.invalid"}"""
        return FakeWebDav.name().also { server.put(it, phone.archive(mapOf(BackupSection.SETTINGS to settings))) }
    }

    private fun broken(archive: ByteArray) = archive.withSections(mapOf(BackupSection.CATEGORIES to "[]"))

    @Test
    fun `a due upload merges the newer backup of a phone first`() = test {
        phoneUploads(1)
        val desktop = desktop("desktop")
        desktop.add(2)
        desktop.configure(intervalHours = 1)

        desktop.operations.autoBackup()
        desktop.operations.autoRestore()

        assertEquals(setOf(1L, 2L), desktop.works())
        assertEquals(setOf(1L, 2L), server.newest().works())
        assertEquals(1, server.count("PUT"))
        // The phone's settings came along in its archive and changed nothing here.
        assertEquals(WebDavDesktop.settings(intervalHours = 1), desktop.operations.ui.value.settings)
    }

    @Test
    fun `the timer and the startup check together upload once`() = test {
        phoneUploads(1)
        val desktop = desktop("desktop")
        desktop.add(2)
        desktop.configure(intervalHours = 1)

        coroutineScope {
            listOf(async { desktop.operations.autoBackup() }, async { desktop.operations.autoRestore() }).awaitAll()
        }

        assertEquals(1, server.count("PUT"))
        assertEquals(setOf(1L, 2L), server.newest().works())
    }

    @Test
    fun `cleanup keeps a backup nobody has merged`() = test {
        val desktop = desktop("desktop")
        desktop.add(2)
        desktop.configure(autoRestore = false, maxCount = 1)
        desktop.operations.upload()
        val phone = phoneUploads(1)

        val second = desktop.operations.upload()

        assertEquals(listOf(phone, second.name), server.names())
    }

    @Test
    fun `with one backup kept two simultaneous uploads both survive`() = test {
        val desktop = desktop("desktop")
        desktop.add(2)
        desktop.configure(autoRestore = false, maxCount = 1)
        var phone: String? = null
        server.intercept = { method, _ ->
            // Stored between this device's upload and its cleanup.
            if (method == "PROPFIND" && phone == null && server.count("PUT") > 0) phone = phoneUploads(1)
            null
        }

        val own = desktop.operations.upload()

        assertEquals(listOf(own.name, phone), server.names())
    }

    @Test
    fun `backups that were never merged with each other are all merged`() = test {
        phoneUploads(1)
        phoneUploads(2)
        phoneUploads(3)
        val desktop = desktop("desktop")
        desktop.configure()

        desktop.operations.autoRestore()

        assertEquals(setOf(1L, 2L, 3L), desktop.works())
        assertEquals(setOf(1L, 2L, 3L), server.newest().works())
    }

    @Test
    fun `an incomplete restore uploads nothing`() = test {
        phoneUploads(1)
        val bad = FakeWebDav.name()
        server.put(bad, broken(server.newest()))
        val desktop = desktop("desktop")
        desktop.add(2)
        desktop.configure()

        desktop.operations.autoRestore()

        assertEquals(0, server.count("PUT"))
        assertEquals(0, server.count("DELETE"))
    }

    @Test
    fun `what the user removes after a merge stays removed and is still uploaded daily`() = test {
        val phone = desktop("phone")
        phone.add(1)
        phone.runtime.database.getBookmarksDao().upsert(listOf(BookmarkEntity(1, 11, 11, 3, 0, "", 5, 0.5f)))
        server.put(FakeWebDav.name(), phone.archive())
        val desktop = desktop("desktop")
        desktop.configure()
        desktop.operations.autoRestore()
        val bookmarks = desktop.runtime.database.getBookmarksDao()
        assertEquals(1, bookmarks.findByMangaId(1).size)
        bookmarks.delete(11)

        desktop.nextDay()
        desktop.operations.autoRestore()

        assertEquals(emptyList<BookmarkEntity>(), bookmarks.findByMangaId(1))
        assertEquals(2, server.count("PUT"))
        assertFalse(server.newest().sections().getValue("bookmarks").contains("\"page_id\":11"))
    }

    @Test
    fun `a manual upload waits for the running merge`() = test {
        phoneUploads(1)
        val desktop = desktop("desktop")
        desktop.add(2)
        desktop.configure()
        lateinit var upload: Job
        coroutineScope {
            server.intercept = { method, _ ->
                if (method == "GET") {
                    upload = this@coroutineScope.launch(Dispatchers.Unconfined, CoroutineStart.UNDISPATCHED) {
                        desktop.operations.upload()
                    }
                }
                null
            }
            desktop.operations.autoRestore()
            upload.join()
        }

        assertEquals(2, server.count("PUT"))
        for (name in server.names().drop(1)) assertEquals(setOf(1L, 2L), server.bytes(name).works())
    }

    @Test
    fun `a backup that arrives during the merge is merged before the upload`() = test {
        phoneUploads(1)
        val desktop = desktop("desktop")
        desktop.add(3)
        desktop.configure()
        var isUploaded = false
        server.intercept = { method, _ ->
            if (method == "GET" && !isUploaded) {
                isUploaded = true
                phoneUploads(2)
            }
            null
        }

        desktop.operations.autoRestore()

        assertEquals(setOf(1L, 2L, 3L), server.newest().works())
        assertEquals(1, server.count("PUT"))
    }

    @Test
    fun `a sync ends on the server it started with`() = test {
        phoneUploads(1)
        val desktop = desktop("desktop")
        desktop.configure()
        server.intercept = { method, _ ->
            if (method == "GET") desktop.configure(path = "b")
            null
        }

        desktop.operations.autoRestore()

        assertEquals(2, server.names("a").size)
        assertEquals(emptyList<String>(), server.names("b"))
        assertTrue(server.requests.none { it.contains(" b/") }, server.requests.toString())
    }

    @Test
    fun `a listed backup is not deleted on another server`() = test {
        val desktop = desktop("desktop")
        val name = phoneUploads(1)
        server.put(name, server.bytes(name), directory = "b")
        desktop.configure(autoRestore = false)
        val listed = desktop.operations.refresh().single()
        desktop.configure(autoRestore = false, path = "b")

        assertTrue(runCatching { desktop.operations.delete(listed) }.isFailure)

        assertEquals(listOf(name), server.names("b"))
        assertEquals(listOf(name), server.names("a"))
    }

    @Test
    fun `an upload counts although the listing after it fails`() = test {
        phoneUploads(1)
        val desktop = desktop("desktop")
        desktop.configure()
        server.intercept = { method, _ ->
            if (method == "PROPFIND" && server.count("PUT") > 0) respond("", HttpStatusCode.InternalServerError) else null
        }

        desktop.operations.autoRestore()
        assertEquals(DesktopAutoRestore.NotDue, desktop.operations.autoRestore())
        desktop.configure(autoRestore = false)
        desktop.operations.upload()

        assertEquals(2, server.count("PUT"))
        assertEquals(desktop.now, desktop.operations.ui.value.lastUploadMillis)
    }

    @Test
    fun `of several backups with the same record the newest one counts`() = test {
        val phone = desktop("phone")
        phone.add(1)
        suspend fun upload(percent: Float, vararg pages: Long) {
            val rows = pages.map { BookmarkEntity(1, it, 11, 3, 0, "", 5, percent) }
            phone.runtime.database.getBookmarksDao().upsert(rows)
            server.put(FakeWebDav.name(), phone.archive())
        }
        suspend fun WebDavDesktop.bookmarks() =
            runtime.database.getBookmarksDao().findByMangaId(1).associate { it.pageId to it.percent }
        upload(0.1f, 11)
        upload(0.2f, 11)
        val fresh = desktop("fresh")
        fresh.configure()
        fresh.operations.autoRestore()
        assertEquals(mapOf(11L to 0.2f), fresh.bookmarks())

        // The newest backup was merged before; only the two older ones are new here.
        upload(0.3f, 11, 12)
        upload(0.4f, 12)
        val own = desktop("own")
        own.configure(autoRestore = false)
        own.operations.upload()
        own.configure()
        own.operations.autoRestore()
        assertEquals(mapOf(11L to 0.3f, 12L to 0.4f), own.bookmarks())
    }

    @Test
    fun `without new backups the timer still uploads and restores nothing again`() = test {
        val desktop = desktop("desktop")
        desktop.add(1)
        desktop.configure(intervalHours = 6)
        repeat(3) {
            desktop.operations.autoBackup()
            desktop.operations.autoRestore()
            assertEquals(6 * HOUR, desktop.operations.autoBackupDelay())
            desktop.now += 6 * HOUR
        }

        assertEquals(3, server.count("PUT"))
        assertEquals(0, server.count("GET"))
    }

    @Test
    fun `two desktops and a phone end up with everything`() = test {
        val first = desktop("first")
        val second = desktop("second")
        first.add(1)
        second.add(2)
        phoneUploads(3)
        // Limits of one, so that every upload tries to clean up what the others wrote.
        for (device in listOf(first, second)) device.configure(intervalHours = 1, maxCount = 1)
        coroutineScope {
            for (device in listOf(first, second)) launch { device.operations.autoBackup() }
        }
        phoneUploads(4)
        for (device in listOf(first, second)) {
            device.now += HOUR
            device.operations.autoBackup()
            device.operations.autoRestore()
        }
        first.now += HOUR
        first.operations.autoBackup()

        for (device in listOf(first, second)) assertEquals(setOf(1L, 2L, 3L, 4L), device.works())
        assertEquals(setOf(1L, 2L, 3L, 4L), server.newest().works())
    }
}
