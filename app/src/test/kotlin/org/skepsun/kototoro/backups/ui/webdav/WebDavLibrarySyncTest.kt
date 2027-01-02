package org.skepsun.kototoro.backups.ui.webdav

import io.ktor.utils.io.writeFully
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.backups.ui.periodical.RemoteNamespace
import org.skepsun.kototoro.backups.ui.periodical.createWebDavHttpClient
import org.skepsun.kototoro.backups.ui.periodical.parseWebDavResponse
import org.skepsun.kototoro.backups.webdav.WebDavBackupClient
import org.skepsun.kototoro.core.library.WebDavLibrarySync
import org.skepsun.kototoro.core.library.WebDavSettings
import org.skepsun.kototoro.core.library.WebDavUploadLog

/** The WebDAV backup of iOS, in a directory it shares with Android devices. */
class WebDavLibrarySyncTest {

    private val server = FakeWebDavServer()
    private val settings = WebDavSettings(serverUrl = server.url, maxCount = 1)
    private val client = OkHttpClient().let { base ->
        WebDavBackupClient(createWebDavHttpClient(base, 30), createWebDavHttpClient(base, 120), ::parseWebDavResponse)
    }
    private var saved = emptyList<String>()
    private var sync = start()
    private var uploads = 0

    @AfterEach
    fun tearDown() = server.close()

    @Test
    fun `the cleanup removes old uploads of this device and no backup of another one`() = test {
        val others = List(3) { server.putBackup(it + 1, listOf("only-on-android-$it"), RemoteNamespace.V3) }
        val first = upload()
        assertEquals(emptyList<String>(), sync.trim(settings, first))

        // Also after the app was started again.
        sync = start()
        val second = upload()
        assertEquals(listOf(first), sync.trim(settings, second))
        assertEquals((others + second).toSet(), server.names.toSet())
    }

    @Test
    fun `the backup just uploaded stays when another device uploads before the cleanup`() = test {
        val name = upload()
        val late = server.putBackup(2, listOf("late"), RemoteNamespace.V3)
        assertEquals(emptyList<String>(), sync.trim(settings, name))
        assertEquals(setOf(name, late), server.names.toSet())
    }

    @Test
    fun `what a failed upload left behind is cleaned up later`() = test {
        server.intercept = { method, name ->
            if (method == "PUT") {
                server.put(name, ByteArray(1))
                MockResponse().setResponseCode(507)
            } else {
                null
            }
        }
        assertTrue(runCatching { upload() }.isFailure)
        val partial = server.names.single()
        server.intercept = { _, _ -> null }
        val name = upload()
        assertEquals(listOf(partial), sync.trim(settings, name))
        assertEquals(listOf(name), server.names)
    }

    @Test
    fun `backups nothing is known about stay when the list of uploads is lost`() = test {
        val first = upload()
        saved = emptyList()
        sync = start()
        val second = upload()
        assertEquals(emptyList<String>(), sync.trim(settings, second))
        assertEquals(setOf(first, second), server.names.toSet())
    }

    private fun start() = WebDavLibrarySync(client, WebDavUploadLog(load = { saved }, save = { saved = it }))

    private suspend fun upload(): String {
        val name = sync.remoteName(1, "20270102-0000%02d".format(uploads++))
        val bytes = FakeWebDavServer.archive(listOf("on-ios"))
        sync.upload(settings, name, bytes.size.toLong()) { it.writeFully(bytes) }
        return name
    }

    private fun test(block: suspend () -> Unit) = runBlocking { withTimeout(60_000) { block() } }
}
