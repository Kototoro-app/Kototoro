package org.skepsun.kototoro.backups.ui.periodical

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.skepsun.kototoro.backups.ui.webdav.WebDavSyncState
import org.skepsun.kototoro.backups.webdav.WebDavBackupClient
import org.skepsun.kototoro.backups.webdav.WebDavBackupFile
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.core.prefs.AppSettings
import java.io.File

class WebDavBackupUploaderTest {
    private val settings = mockk<AppSettings>(relaxed = true).also {
        every { it.backupWebDavServerUrl } returns "https://fixture.test/"
        every { it.backupWebDavRemotePath } returns ""
        every { it.periodicalBackupRemoteMaxCount } returns 1
    }
    private val client = mockk<WebDavBackupClient>(relaxed = true)

    @TempDir
    lateinit var directory: File

    private val unmerged = HashSet<String>()
    private val syncState = mockk<WebDavSyncState>(relaxed = true).also {
        every { it.isMerged(any()) } answers { firstArg<String>() !in unmerged }
    }
    private val uploader = WebDavBackupUploader(settings, client, syncState)
    private val files = listOf("new.zip", "old.zip", "oldest.zip").mapIndexed { index, name ->
        WebDavBackupFile(name, (3 - index).toLong(), 1, 8, RemoteNamespace.V3)
    } + WebDavBackupFile("v2.zip", 0, 1, 7, RemoteNamespace.V2)

    @Test
    fun `disabled retention performs no listing`() = runBlocking {
        uploader.trimRemote(0)
        uploader.trimRemote(-1)
        coVerify(exactly = 0) { client.list(any()) }
        coVerify(exactly = 0) { client.delete(any(), any()) }
    }

    @Test
    fun `ordinary delete failure continues with remaining selected backups`() = runBlocking {
        coEvery { client.list(any()) } returns files
        coEvery { client.delete(any(), "old.zip") } throws java.io.IOException("offline")
        uploader.trimRemote(1, RemoteNamespace.V3)
        coVerify(exactly = 1) { client.delete(any(), "old.zip") }
        coVerify(exactly = 1) { client.delete(any(), "oldest.zip") }
        coVerify(exactly = 0) { client.delete(any(), "v2.zip") }
        coVerify(exactly = 0) { client.delete(any(), "new.zip") }
    }

    @Test
    fun `retention leaves a backup that was not merged here`() = runBlocking {
        coEvery { client.list(any()) } returns files
        unmerged += "old.zip"
        uploader.trimRemote(1, RemoteNamespace.V3)
        coVerify(exactly = 1) { client.delete(any(), any()) }
        coVerify(exactly = 1) { client.delete(any(), "oldest.zip") }
    }

    @Test
    fun `deleting picked backups waits for a running sync and spares newer ones`() = runBlocking {
        val state = WebDavSyncState(mockk { every { noBackupFilesDir } returns directory }, settings)
        val uploader = WebDavBackupUploader(settings, client, state)
        coEvery { client.list(any()) } returns files
        val picked = uploader.listAllBackupFiles().filter { it.name != "new.zip" }
        val mayFinish = CompletableDeferred<Unit>()
        val sync = launch(start = CoroutineStart.UNDISPATCHED) { state.exclusive { mayFinish.await() } }
        val deleted = ArrayList<String>()

        // Runs until it has to wait. Only the lock makes it wait: the client answers at once.
        val deletion = launch(start = CoroutineStart.UNDISPATCHED) { uploader.deletePicked(picked) { deleted += it.name } }
        assertTrue(deletion.isActive)
        coVerify(exactly = 0) { client.delete(any(), any()) }

        mayFinish.complete(Unit)
        sync.join()
        deletion.join()
        assertEquals(listOf("old.zip", "oldest.zip", "v2.zip"), deleted)
        coVerify(exactly = 0) { client.delete(any(), "new.zip") }
    }

    @Test
    fun `retention cancellation stops subsequent deletion`() = runBlocking {
        coEvery { client.list(any()) } returns files
        coEvery { client.delete(any(), "old.zip") } throws CancellationException("cancel")
        assertTrue(runCatching { uploader.trimRemote(1, RemoteNamespace.V3) }.exceptionOrNull() is CancellationException)
        coVerify(exactly = 0) { client.delete(any(), "oldest.zip") }
    }

    @Test
    fun `post upload retention cancellation propagates`() = runBlocking {
        coEvery { client.list(any()) } throws CancellationException("cancel")
        val file = File.createTempFile("webdav-upload-cancel-", ".zip").apply { deleteOnExit() }
        assertTrue(runCatching { uploader.uploadBackup(file, 8) }.exceptionOrNull() is CancellationException)
    }

    @Test
    fun `post upload ordinary retention failure remains best effort`() = runBlocking {
        coEvery { client.list(any()) } throws java.io.IOException("offline")
        val file = File.createTempFile("webdav-upload-trim-", ".zip").apply { deleteOnExit() }
        uploader.uploadBackup(file, 8)
        coVerify(exactly = 1) { client.upload(any(), any(), any(), any()) }
    }

    @Test
    fun `each edition uploads under its own name and trims only its own backups`() = runBlocking {
        coEvery { client.list(any()) } returns RemoteNamespace.entries.flatMap { namespace ->
            listOf(2L, 1L).map { WebDavBackupFile("$namespace-$it", it, 1, 8, namespace) }
        }
        val file = File.createTempFile("webdav-upload-own-", ".zip").apply { deleteOnExit() }

        uploader.uploadBackup(file, 8)

        val prefix = if (EditionProfile.isPure) "kototoro-pure-work-v8-" else "kototoro-v3-work-v8-"
        coVerify(exactly = 1) { client.upload(any(), match { it.startsWith(prefix) }, any(), any()) }
        coVerify(exactly = 1) { client.delete(any(), any()) }
        coVerify(exactly = 1) { client.delete(any(), if (EditionProfile.isPure) "PURE-1" else "V3-1") }
    }
}
