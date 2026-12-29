package org.skepsun.kototoro.desktop.app

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.skepsun.kototoro.backups.domain.BackupSection
import org.skepsun.kototoro.desktop.app.WebDavDesktop.Companion.HOUR
import java.nio.file.Files
import java.nio.file.Path

/** What the desktop remembers about merged backups, and when it stops uploading on its own. */
class DesktopWebDavSyncStateTest {
    @TempDir lateinit var root: Path

    private val server = FakeWebDav()
    private val devices = ArrayList<WebDavDesktop>()

    @AfterEach
    fun tearDown() {
        devices.forEach(WebDavDesktop::close)
        server.close()
    }

    private fun desktop(name: String = "desktop") = WebDavDesktop(root.resolve(name), server).also { devices += it }

    private fun test(block: suspend () -> Unit) = runBlocking { withTimeout(120_000) { block() } }

    private suspend fun archive(vararg works: Long): ByteArray {
        val phone = desktop("phone-${devices.size}")
        phone.add(*works)
        return phone.archive()
    }

    private suspend fun put(vararg works: Long): String = FakeWebDav.name().also { server.put(it, archive(*works)) }

    private suspend fun damaged() = archive(9).let { it.copyOf(it.size / 2) }

    /** Readable, but its favourites belong to no category. */
    private suspend fun incomplete() = archive(9).withSections(mapOf(BackupSection.CATEGORIES to "[]"))

    private val WebDavDesktop.stateFile get() = runtime.paths.webDavSyncState

    @Test
    fun `a newest backup that cannot be merged pauses automatic uploads only`() = test {
        val cases = mapOf(
            DesktopWebDavProblem.NEWEST_DAMAGED to damaged(),
            DesktopWebDavProblem.RECORDS_NOT_RESTORED to incomplete(),
        )
        for ((problem, bytes) in cases) {
            server.names().forEach { server.remove(it) }
            val older = put(1)
            val bad = FakeWebDav.name().also { server.put(it, bytes) }
            val desktop = desktop("desktop-$problem")
            desktop.add(2)
            desktop.configure(intervalHours = 1, maxCount = 1)

            assertEquals(DesktopAutoBackup.Paused, desktop.operations.autoBackup())
            assertEquals(DesktopAutoRestore.Paused, desktop.operations.autoRestore())

            assertEquals(problem, desktop.operations.ui.value.problem)
            assertEquals(listOf(older, bad), server.names())
            assertEquals(setOf(1L, 2L), desktop.works())
            // It is still known after a restart.
            assertEquals(problem, DesktopWebDavSyncState(desktop.stateFile).problem(desktop.directoryId()))

            val manual = desktop.operations.upload()

            assertNull(desktop.operations.ui.value.problem)
            assertEquals(listOf(bad, manual.name), server.names(), "only the merged one is cleaned up")
            desktop.now += HOUR
            assertEquals(DesktopAutoBackup.Uploaded, desktop.operations.autoBackup())
            assertTrue(bad in server.names())
        }
    }

    @Test
    fun `broken old backups neither stop the sync nor take up every pass`() = test {
        val broken = List(6) { FakeWebDav.name().also { name -> server.put(name, damaged()) } }
        val desktop = desktop()
        desktop.configure(intervalHours = 1, maxCount = 1)
        put(1)
        desktop.operations.autoRestore()
        val late = FakeWebDav.name().also { server.putOldest(it, archive(2)) }
        val downloads = server.count("GET")

        desktop.now += HOUR
        assertTrue(desktop.operations.autoBackup() is DesktopAutoBackup.Merged)

        assertEquals(setOf(1L, 2L), desktop.works())
        // One was not tried yet; the others wait for the next day.
        assertTrue(server.count("GET") - downloads <= 3)
        assertTrue(server.names().containsAll(broken))
        assertFalse(late in server.names())
        assertNull(desktop.operations.ui.value.problem)
    }

    @Test
    fun `a long backlog is merged in portions`() = test {
        repeat(8) { put(it + 1L) }
        val desktop = desktop()
        desktop.configure(maxCount = 1)

        val first = desktop.operations.autoRestore() as DesktopAutoRestore.Restored
        assertEquals(5, first.names.size)
        desktop.nextDay()
        val second = desktop.operations.autoRestore() as DesktopAutoRestore.Restored

        assertEquals(3, second.names.size)
        assertEquals((1L..8L).toSet(), desktop.works())
        assertEquals(1, server.names().size)
    }

    @Test
    fun `a server that keeps changing gets no upload`() = test {
        put(1)
        val desktop = desktop()
        desktop.configure()
        server.intercept = { method, _ ->
            if (method == "GET") put(1)
            null
        }

        assertEquals(DesktopAutoRestore.Failed, desktop.operations.autoRestore())
        assertEquals(0, server.count("PUT"))

        server.intercept = { _, _ -> null }
        assertTrue(desktop.operations.autoRestore() is DesktopAutoRestore.Restored)
    }

    @Test
    fun `an unreadable list only means merging again`() = test {
        val phone = put(1)
        val desktop = desktop()
        desktop.configure(maxCount = 1)
        Files.writeString(desktop.stateFile, """{"directory":"${desktop.directoryId()}","merged":["$phone""")

        desktop.operations.upload()
        assertTrue(phone in server.names())
        assertTrue(desktop.operations.autoRestore() is DesktopAutoRestore.Restored)

        assertEquals(setOf(1L), desktop.works())
        assertFalse(phone in server.names())
    }

    @Test
    fun `an upload does not depend on storing the list`() = test {
        val desktop = desktop()
        // A directory in the way of the temporary file.
        Files.createDirectory(desktop.stateFile.resolveSibling("${desktop.stateFile.fileName}.tmp"))
        desktop.configure(intervalHours = 1)

        assertEquals(DesktopAutoBackup.Uploaded, desktop.operations.autoBackup())
        assertFalse(Files.exists(desktop.stateFile))
        desktop.now += HOUR
        assertEquals(DesktopAutoBackup.Uploaded, desktop.operations.autoBackup())
        assertEquals(0, server.count("GET"))
    }

    @Test
    fun `the list belongs to one directory and account and does not show the address`() = test {
        val name = put(1)
        val desktop = desktop()
        desktop.configure()
        desktop.operations.autoRestore()
        val settings = WebDavDesktop.settings()
        val directory = desktop.directoryId()
        val state = DesktopWebDavSyncState(desktop.stateFile)

        assertTrue(state.isMerged(directory, name))
        val stored = Files.readString(desktop.stateFile)
        for (secret in listOf("fixture.test", "\"${settings.username}\"", settings.password)) {
            assertFalse(stored.contains(secret), stored)
        }
        assertEquals(directory, id(settings.copy(serverUrl = "HTTPS://Fixture.test:443/", remotePath = "/a/", password = "x")))
        val others = listOf(
            settings.copy(serverUrl = "https://other.test"), settings.copy(remotePath = "b"), settings.copy(username = "b"),
        )
        for (other in others) assertFalse(state.isMerged(id(other), name))
    }

    @Test
    fun `restoring the newest backup by hand settles the problem and is not repeated`() = test {
        val desktop = desktop()
        val bad = put(1)
        desktop.configure(intervalHours = 1)
        server.intercept = { method, _ ->
            // Damaged only the first time, as when the other device was still uploading it.
            if (method == "GET") server.replace(bad, damaged())
            null
        }
        assertEquals(DesktopAutoBackup.Paused, desktop.operations.autoBackup())
        server.intercept = { _, _ -> null }
        server.replace(bad, archive(1))

        val listed = desktop.operations.refresh().single()
        desktop.operations.preview(listed).use { desktop.operations.restore(it) }

        assertNull(desktop.operations.ui.value.problem)
        assertEquals(setOf(1L), desktop.works())
        assertEquals(DesktopAutoBackup.Uploaded, desktop.operations.autoBackup())
    }

    @Test
    fun `the local copy does not wait for the server`() = test {
        server.put(FakeWebDav.name(), damaged())
        val desktop = desktop()
        desktop.configure(intervalHours = 6, keepLocalCopy = true)

        assertEquals(DesktopAutoBackup.Paused, desktop.operations.autoBackup())
        assertEquals(desktop.now, desktop.operations.ui.value.lastLocalMillis)
        desktop.now += HOUR
        assertEquals(DesktopAutoBackup.Paused, desktop.operations.autoBackup())
        assertEquals(1, desktop.operations.ui.value.localFiles.size)
        desktop.now += 5 * HOUR
        assertEquals(DesktopAutoBackup.Paused, desktop.operations.autoBackup())
        assertEquals(2, desktop.operations.ui.value.localFiles.size)
    }

    @Test
    fun `a sync that waited does nothing once it is switched off`() = test {
        val desktop = desktop()
        desktop.configure()
        lateinit var waiting: Deferred<DesktopAutoRestore>
        coroutineScope {
            server.intercept = { method, _ ->
                if (method == "PUT") {
                    waiting = this@coroutineScope.async(Dispatchers.Unconfined, CoroutineStart.UNDISPATCHED) {
                        desktop.operations.autoRestore()
                    }
                    desktop.configure(autoRestore = false)
                }
                null
            }
            desktop.operations.upload()
            assertEquals(DesktopAutoRestore.Disabled, waiting.await())
        }
        assertEquals(1, server.count("PUT"))
    }

    @Test
    fun `changing the directory empties the listing and keeps the old server's times away`() = test {
        put(1)
        val desktop = desktop()
        desktop.configure()
        server.intercept = { method, _ ->
            if (method == "PUT") desktop.configure(path = "b")
            null
        }

        desktop.operations.autoRestore()

        val ui = desktop.operations.ui.value
        assertFalse(ui.listed)
        assertTrue(ui.files.isEmpty())
        assertEquals(0L, ui.lastUploadMillis)
        assertEquals(0L, ui.lastAutoRestoreCheckMillis)
    }

    private fun WebDavDesktop.directoryId() = id(operations.ui.value.settings)

    private fun id(settings: DesktopWebDavSettings) = DesktopWebDavConnection(settings).directoryId
}
