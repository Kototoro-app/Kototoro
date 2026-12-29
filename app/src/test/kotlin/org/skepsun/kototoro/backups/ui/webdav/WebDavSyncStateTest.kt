package org.skepsun.kototoro.backups.ui.webdav

import android.content.Context
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.BackupSettingsFilter
import java.io.File

class WebDavSyncStateTest {

    @TempDir
    lateinit var directory: File

    private var url = "https://fixture.test/dav"
    private var path: String? = "/backup"
    private var user = "reader"

    private val settings = mockk<AppSettings> {
        every { backupWebDavServerUrl } answers { url }
        every { backupWebDavRemotePath } answers { path }
        every { backupWebDavUsername } answers { user }
        every { backupWebDavPassword } returns "fixture-password"
    }

    private fun state() = WebDavSyncState(mockk<Context> { every { noBackupFilesDir } returns directory }, settings)

    /** The next writes fail, as on a full disk. */
    private fun breakWrites() = assertTrue(File(directory, "webdav_sync_state.json.tmp").mkdir())

    @Test
    fun `survives a restart`() {
        state().apply {
            addMerged("a")
            addMerged("b")
            setProblem(WebDavSyncProblem.NEWEST_DAMAGED, now = 5L)
        }
        val restarted = state()
        assertTrue(restarted.isMerged("a"))
        assertTrue(restarted.isMerged("b"))
        assertFalse(restarted.isMerged("c"))
        assertEquals(WebDavSyncProblem.NEWEST_DAMAGED to 5L, restarted.currentProblem())
        restarted.setProblem(null)
        assertNull(state().problem)
    }

    @Test
    fun `an unreadable file means nothing is known to be merged`() {
        state().addMerged("a")
        directory.listFiles()!!.single().writeText("{")
        assertFalse(state().isMerged("a"))
    }

    @Test
    fun `what was merged counts for one directory and account only`() {
        val changes = listOf<() -> Unit>(
            { url = "https://other.test/dav" },
            { path = "/elsewhere" },
            { user = "someone" },
        )
        for (change in changes) {
            url = "https://fixture.test/dav"; path = "/backup"; user = "reader"
            val state = state()
            state.addMerged("a")
            state.setProblem(WebDavSyncProblem.NEWEST_DAMAGED)
            change()
            assertFalse(state.isMerged("a"))
            assertNull(state.problem)
            assertFalse(state().isMerged("a"), "after a restart")
            state.addMerged("b")
            assertFalse(state.isMerged("a"))
        }
    }

    @Test
    fun `the problem to show is that of the directory in the settings`() = runBlocking {
        val state = state()
        state.exclusive {
            state.setProblem(WebDavSyncProblem.NEWEST_DAMAGED, now = 5L)
            assertEquals(WebDavSyncProblem.NEWEST_DAMAGED to 5L, state.currentProblem())
            url = "https://other.test/dav"
            assertNull(state.currentProblem())
            assertEquals(WebDavSyncProblem.NEWEST_DAMAGED, state.problem, "the sync goes on where it started")
        }
        assertNull(state.currentProblem())
        url = "https://fixture.test/dav"
        assertEquals(WebDavSyncProblem.NEWEST_DAMAGED to 5L, state.currentProblem())
    }

    @Test
    fun `the same directory written differently keeps what was merged`() {
        state().addMerged("a")
        url = "HTTPS://Fixture.test:443/dav/"
        path = "backup/"
        assertTrue(state().isMerged("a"))
        val stored = directory.walk().filter { it.isFile }.joinToString { it.readText() }
        for (secret in listOf("fixture.test", "reader", "backup")) assertFalse(secret in stored, secret)
    }

    @Test
    fun `a failed write keeps the names until the next start`() {
        breakWrites()
        val state = state()
        state.addMerged("a")
        state.setProblem(WebDavSyncProblem.UPLOAD_FAILED)
        state.lastOtherCopyTime = 7L
        assertTrue(state.isMerged("a"))
        assertEquals(WebDavSyncProblem.UPLOAD_FAILED, state.problem)
        assertFalse(state().isMerged("a"))
    }

    @Test
    fun `forgotten names do not come back after a failed write`() {
        val state = state()
        state.addMerged("a")
        breakWrites()
        state.forgetMerged()
        assertFalse(state.isMerged("a"))
        assertFalse(state().isMerged("a"))
    }

    @Test
    fun `replacing the library from a file forgets first and waits for a running sync`() = runBlocking {
        val state = state()
        state.addMerged("before")
        val mayFinish = CompletableDeferred<Unit>()
        val sync = launch(start = CoroutineStart.UNDISPATCHED) {
            state.exclusive {
                mayFinish.await()
                state.addMerged("meanwhile")
            }
        }
        var seen: List<Boolean>? = null
        // Runs until it has to wait, which only the lock makes it do.
        val restore = launch(start = CoroutineStart.UNDISPATCHED) {
            state.restoringFile(isLibraryReplaced = true) {
                seen = listOf("before", "meanwhile").map(state::isMerged)
            }
        }
        assertTrue(restore.isActive)
        assertNull(seen)
        mayFinish.complete(Unit)
        sync.join()
        restore.join()
        assertEquals(listOf(false, false), seen)
    }

    @Test
    fun `merging a file keeps the names`() = runBlocking {
        val state = state()
        state.addMerged("a")
        state.restoringFile(isLibraryReplaced = false) { }
        assertTrue(state.isMerged("a"))
    }

    @Test
    fun `retries end after three runs`() {
        assertEquals(listOf(true, true, false, false), List(4, ::canRetryAutoRestore))
    }

    @Test
    fun `when a device last synced stays on that device`() {
        for (key in listOf(
            AppSettings.KEY_BACKUP_WEBDAV_LAST_UPLOAD_TIME,
            AppSettings.KEY_BACKUP_WEBDAV_LAST_AUTO_RESTORE_CHECK_TIME,
        )) {
            assertFalse(BackupSettingsFilter.isBackupableKey(key), key)
        }
        assertTrue(BackupSettingsFilter.isBackupableKey(AppSettings.KEY_BACKUP_WEBDAV_AUTO_RESTORE))
    }
}
