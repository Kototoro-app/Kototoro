package org.skepsun.kototoro.backups.domain

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.observeAsFlow
import org.skepsun.kototoro.sync.google.data.GoogleDriveSyncSettings
import org.skepsun.kototoro.sync.google.work.GoogleDriveSyncWorker
import javax.inject.Inject

/** The one way the library leaves this device on its own. The methods exclude each other. */
enum class AutoSyncMethod {
    OFF,
    LOCAL_DIRECTORY,
    GOOGLE_DRIVE,
    WEBDAV,
    ;

    companion object {

        /**
         * The method the stored switches add up to. WebDAV comes first, as on the start of the app, which then turns
         * Google Drive off.
         */
        fun of(isWebDavEnabled: Boolean, isGoogleDriveActive: Boolean, isLocalDirectoryEnabled: Boolean) = when {
            isWebDavEnabled -> WEBDAV
            isGoogleDriveActive -> GOOGLE_DRIVE
            isLocalDirectoryEnabled -> LOCAL_DIRECTORY
            else -> OFF
        }
    }
}

/**
 * Reads and writes the [AutoSyncMethod]. It is not stored itself: WebDAV and Google Drive keep the switches they always
 * had, so an update changes nothing and an older version still understands them.
 */
class AutoSyncMethodSwitch @Inject constructor(
    private val settings: AppSettings,
    private val googleDriveSettings: GoogleDriveSyncSettings,
    private val googleDriveScheduler: GoogleDriveSyncWorker.Scheduler,
) {

    val current: AutoSyncMethod
        get() = AutoSyncMethod.of(
            isWebDavEnabled = settings.isBackupWebDavUploadEnabled,
            isGoogleDriveActive = googleDriveSettings.isSignedIn && googleDriveSettings.isSyncEnabled,
            isLocalDirectoryEnabled = settings.isLocalAutoBackupEnabled,
        )

    fun observe(): Flow<AutoSyncMethod> = combine(
        settings.observeAsFlow(AppSettings.KEY_BACKUP_WEBDAV_ENABLED) { isBackupWebDavUploadEnabled },
        settings.observeAsFlow(AppSettings.KEY_BACKUP_LOCAL_AUTO) { isLocalAutoBackupEnabled },
        googleDriveSettings.changes(
            GoogleDriveSyncSettings.KEY_SYNC_ENABLED,
            GoogleDriveSyncSettings.KEY_ACCOUNT_EMAIL,
        ),
    ) { _, _, _ -> current }.distinctUntilChanged()

    /**
     * Google Drive needs an account first, see `GoogleDriveSyncSettingsViewModel.requestSignIn`; a local directory has
     * to be picked first.
     */
    suspend fun select(method: AutoSyncMethod) {
        settings.isBackupWebDavUploadEnabled = method == AutoSyncMethod.WEBDAV
        settings.isLocalAutoBackupEnabled = method == AutoSyncMethod.LOCAL_DIRECTORY
        if (method == AutoSyncMethod.GOOGLE_DRIVE) {
            settings.isBackupWebDavAutoRestoreEnabled = false
        }
        googleDriveSettings.isSyncEnabled = method == AutoSyncMethod.GOOGLE_DRIVE
        if (method == AutoSyncMethod.GOOGLE_DRIVE) {
            googleDriveScheduler.schedule()
        } else {
            googleDriveScheduler.unschedule()
        }
    }
}
