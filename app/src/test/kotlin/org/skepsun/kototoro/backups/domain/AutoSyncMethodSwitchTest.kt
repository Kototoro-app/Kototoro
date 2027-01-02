package org.skepsun.kototoro.backups.domain

import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.BackupSettingsFilter
import org.skepsun.kototoro.sync.google.data.GoogleDriveSyncSettings
import org.skepsun.kototoro.sync.google.work.GoogleDriveSyncWorker

class AutoSyncMethodSwitchTest {

    private var isWebDav = false
    private var isAutoRestore = false
    private var isLocal = false
    private var isDrive = true // As stored before anyone signed in.
    private var isSignedIn = false

    private val settings = mockk<AppSettings>(relaxed = true) {
        every { isBackupWebDavUploadEnabled } answers { isWebDav }
        every { isBackupWebDavUploadEnabled = any() } answers { isWebDav = firstArg() }
        every { isBackupWebDavAutoRestoreEnabled } answers { isAutoRestore }
        every { isBackupWebDavAutoRestoreEnabled = any() } answers { isAutoRestore = firstArg() }
        every { isLocalAutoBackupEnabled } answers { isLocal }
        every { isLocalAutoBackupEnabled = any() } answers { isLocal = firstArg() }
    }
    private val drive = mockk<GoogleDriveSyncSettings>(relaxed = true) {
        every { isSyncEnabled } answers { isDrive }
        every { isSyncEnabled = any() } answers { isDrive = firstArg() }
        every { isSignedIn } answers { this@AutoSyncMethodSwitchTest.isSignedIn }
    }
    private val scheduler = mockk<GoogleDriveSyncWorker.Scheduler>(relaxed = true)
    private val methods = AutoSyncMethodSwitch(settings, drive, scheduler)

    @Test
    fun `what was set before the choice existed is shown as it works`() {
        assertEquals(AutoSyncMethod.OFF, methods.current)
        isSignedIn = true
        assertEquals(AutoSyncMethod.GOOGLE_DRIVE, methods.current)
        isWebDav = true
        assertEquals(AutoSyncMethod.WEBDAV, methods.current)
        isDrive = false
        assertEquals(AutoSyncMethod.WEBDAV, methods.current)
        isWebDav = false
        assertEquals(AutoSyncMethod.OFF, methods.current)
    }

    @Test
    fun `a directory picked earlier does not start local backups`() {
        every { settings.periodicalBackupDirectory } returns mockk()
        assertEquals(AutoSyncMethod.OFF, methods.current)
        assertFalse(BackupFlowPolicy(settings).periodicalBackupPlan(telegramAvailable = false).decision.allowed)
        verify(exactly = 0) { settings.isLocalAutoBackupEnabled = any() }
    }

    @Test
    fun `every method replaces the others`() = runTest {
        isSignedIn = true
        for (from in AutoSyncMethod.entries) for (to in AutoSyncMethod.entries) {
            methods.select(from)
            methods.select(to)
            assertEquals(to, methods.current)
            assertEquals(
                listOf(to == AutoSyncMethod.LOCAL_DIRECTORY, to == AutoSyncMethod.GOOGLE_DRIVE, to == AutoSyncMethod.WEBDAV),
                listOf(isLocal, isDrive, isWebDav),
                "$from to $to",
            )
        }
    }

    @Test
    fun `only google drive is scheduled and it ends the merging over webdav`() = runTest {
        isSignedIn = true
        isAutoRestore = true
        methods.select(AutoSyncMethod.WEBDAV)
        assertTrue(isAutoRestore)
        coVerify(exactly = 1) { scheduler.unschedule() }
        methods.select(AutoSyncMethod.OFF)
        assertTrue(isAutoRestore, "the switch keeps its position for the next time")
        methods.select(AutoSyncMethod.GOOGLE_DRIVE)
        assertFalse(isAutoRestore)
        coVerify(exactly = 1) { scheduler.schedule() }
    }

    @Test
    fun `no backup or synchronized settings can start local backups on another device`() {
        assertFalse(BackupSettingsFilter.isBackupableKey(AppSettings.KEY_BACKUP_LOCAL_AUTO))
        assertTrue(AppSettings.KEY_BACKUP_LOCAL_AUTO in AppSettings.DEVICE_LOCAL_KEYS)
    }
}
