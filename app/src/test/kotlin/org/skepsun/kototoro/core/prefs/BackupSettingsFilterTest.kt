package org.skepsun.kototoro.core.prefs

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BackupSettingsFilterTest {

    @Test
    fun `local-only keys are excluded`() {
        assertFalse(BackupSettingsFilter.isBackupableKey("app_password"))
        assertFalse(BackupSettingsFilter.isBackupableKey("available_sources"))
    }

    @Test
    fun `webdav credentials and paths are kept`() {
        assertTrue(BackupSettingsFilter.isBackupableKey("backup_periodic_webdav_password"))
        assertTrue(BackupSettingsFilter.isBackupableKey("backup_periodic_webdav_remote_path"))
    }

    @Test
    fun `regular reader setting is included`() {
        assertTrue(BackupSettingsFilter.isBackupableKey("reader_mode"))
    }

    @Test
    fun `source score settings stay on the device`() {
        val keys = listOf(
            AppSettings.KEY_SOURCE_SCORE_DOWNLOAD,
            AppSettings.KEY_SOURCE_SCORE_ADULT,
            AppSettings.KEY_SOURCE_SCORE_REGION,
            AppSettings.KEY_SOURCE_SCORE_SYNC_STATE,
            AppSettings.KEY_SOURCE_SCORE_UPLOAD,
            AppSettings.KEY_SOURCE_SCORE_UPLOAD_SINCE,
            AppSettings.KEY_SOURCE_SCORE_UPLOAD_STATE,
        )
        keys.forEach { key ->
            assertFalse(BackupSettingsFilter.isBackupableKey(key), "Expected '$key' not to leave the device")
            assertFalse(BackupSettingsFilter.isRestorableKey(key, isPure = false), "Expected '$key' not to be restored")
            assertFalse(BackupSettingsFilter.isRestorableKey(key, isPure = true), "Expected '$key' not to be restored in Pure")
        }
    }
}
