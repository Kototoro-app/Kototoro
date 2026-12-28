package org.skepsun.kototoro.backups.ui.webdav

import android.content.Context
import io.mockk.every
import io.mockk.mockk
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

    private fun state() = WebDavSyncState(mockk<Context> { every { noBackupFilesDir } returns directory })

    @Test
    fun `survives a restart and forgets files that left the server`() {
        state().apply {
            addMerged("a")
            addMerged("b")
            setProblem(WebDavSyncProblem.NEWEST_DAMAGED, now = 5L)
            retainMerged(setOf("b", "c"))
        }
        val restarted = state()
        assertFalse(restarted.isMerged("a"))
        assertTrue(restarted.isMerged("b"))
        assertFalse(restarted.isMerged("c"))
        assertEquals(WebDavSyncProblem.NEWEST_DAMAGED, restarted.problem)
        assertEquals(5L, restarted.problemTime)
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
