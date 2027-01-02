package org.skepsun.kototoro.backups.ui.periodical

import android.content.Context
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.skepsun.kototoro.backups.domain.BackupFlowPolicy
import org.skepsun.kototoro.backups.domain.BackupWebDavUploadCoordinator
import org.skepsun.kototoro.backups.domain.ExternalBackupStorage
import org.skepsun.kototoro.backups.ui.webdav.WebDavSyncState
import org.skepsun.kototoro.core.prefs.AppSettings
import java.io.File
import java.util.Date

/** "Local folder only": the periodical backup without WebDAV. */
class LocalAutoBackupTest {

    @TempDir
    lateinit var directory: File

    private var lastBackup: Date? = null
    private var isEnabled = true

    private val settings = mockk<AppSettings>(relaxed = true) {
        every { isBackupWebDavUploadEnabled } returns false
        every { isLocalAutoBackupEnabled } answers { isEnabled }
        every { isPeriodicalBackupEnabled } answers { isEnabled }
        // Only says what happens next to an upload.
        every { isBackupWebDavKeepLocalCopyEnabled } returns false
        every { periodicalBackupDirectory } returns mockk()
        every { periodicalBackupFrequencyMillis } returns DAY
        every { periodicalBackupMaxCount } returns 4
    }
    private val storage = mockk<ExternalBackupStorage>(relaxed = true) {
        coEvery { getLastBackupDate() } answers { lastBackup }
        coEvery { put(any()) } answers {
            assertTrue(firstArg<File>().isFile)
            lastBackup = Date()
            mockk()
        }
    }
    private val uploader = mockk<WebDavBackupUploader>(relaxed = true)

    private val context by lazy {
        mockk<Context>(relaxed = true) {
            every { cacheDir } returns directory
            every { noBackupFilesDir } returns File(directory, "no_backup").apply { mkdirs() }
            every { getString(any()) } returns "Kototoro"
        }
    }

    private fun runner() = PeriodicalBackupRunner(
        appContext = context,
        externalBackupStorage = storage,
        telegramBackupUploader = mockk(relaxed = true) { every { isAvailable } returns false },
        repository = mockk(relaxed = true),
        settings = settings,
        backupFlowPolicy = BackupFlowPolicy(settings),
        backupWebDavUploadCoordinator = BackupWebDavUploadCoordinator(
            settings, uploader, WebDavSyncState(context, settings),
        ),
        syncState = mockk(relaxed = true),
    )

    @Test
    fun `it writes one backup per interval trims the folder and uploads nothing`() = runTest {
        runner().run()
        runner().run()
        coVerify(exactly = 1) { storage.put(any()) }
        coVerify(exactly = 1) { storage.trim(4) }

        lastBackup = Date(System.currentTimeMillis() - 2 * DAY)
        runner().run()
        coVerify(exactly = 2) { storage.put(any()) }
        coVerify(exactly = 0) { uploader.uploadBackup(any(), any(), any()) }
    }

    @Test
    fun `it does nothing while another method or none is chosen`() = runTest {
        isEnabled = false
        runner().run()
        coVerify(exactly = 0) { storage.put(any()) }
    }

    @Test
    fun `a folder that is gone is reported instead of skipped in silence`() = runTest {
        coEvery { storage.put(any()) } throws IllegalStateException("gone")
        assertEquals("gone", runCatching { runner().run() }.exceptionOrNull()?.message)
    }

    @Test
    fun `a backup that was written counts even when old ones cannot be deleted`() = runTest {
        coEvery { storage.trim(any()) } throws IllegalStateException("read-only")
        runner().run()
        coVerify(exactly = 1) { storage.put(any()) }
    }

    private companion object {
        const val DAY = 24L * 60 * 60 * 1000
    }
}
