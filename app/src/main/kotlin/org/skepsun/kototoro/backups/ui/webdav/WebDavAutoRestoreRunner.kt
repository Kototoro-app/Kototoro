package org.skepsun.kototoro.backups.ui.webdav

import android.content.Context
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import org.skepsun.kototoro.backups.data.BackupRepository
import org.skepsun.kototoro.backups.data.model.BackupEdition
import org.skepsun.kototoro.backups.domain.BackupSection
import org.skepsun.kototoro.backups.domain.BackupUtils
import org.skepsun.kototoro.backups.domain.BackupWebDavRestoreCoordinator
import org.skepsun.kototoro.backups.domain.BackupWebDavUploadCoordinator
import org.skepsun.kototoro.backups.domain.CrossEditionRestore
import org.skepsun.kototoro.backups.domain.ownBackupEdition
import org.skepsun.kototoro.backups.ui.periodical.WebDavBackupUploader
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.util.BackupFlow
import org.skepsun.kototoro.core.util.logBackupFlow
import java.io.File
import java.io.FileInputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class WebDavAutoRestoreRunner @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val settings: AppSettings,
    private val backupRepository: BackupRepository,
    private val webDavUploader: WebDavBackupUploader,
    private val backupWebDavRestoreCoordinator: BackupWebDavRestoreCoordinator,
    private val backupWebDavUploadCoordinator: BackupWebDavUploadCoordinator,
) {

    private val backups = WebDavEditionBackups(
        createFile = { File.createTempFile("webdav_backup", ".bk.zip", appContext.cacheDir) },
        download = { info, file -> webDavUploader.downloadBackup(info.name, file, info.namespace) },
    )

    suspend fun run() {
        val currentTime = System.currentTimeMillis()
        if (isAlreadyCheckedToday(currentTime)) {
            logBackupFlow(TAG, flow = BackupFlow.WEBDAV_AUTO_RESTORE, event = "start_skipped", reason = "already_checked_today")
            return
        }

        logBackupFlow(TAG, flow = BackupFlow.WEBDAV_AUTO_RESTORE, event = "restore_check_started")

        try {
            Log.d(TAG, "performAutoRestore: listing backups once...")
            val allRemoteFiles = webDavUploader.listAllBackupFiles()
            val newest = backups.newestOfEach(allRemoteFiles)
            try {
                restoreNewest(newest, currentTime, reasonIfNone = if (allRemoteFiles.isEmpty()) {
                    "no_remote_backups"
                } else {
                    "no_compatible_backup"
                })
            } finally {
                newest.delete()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to perform auto restore", e)
            throw e
        }

        settings.backupWebDavLastAutoRestoreCheckTime = currentTime
    }

    /**
     * Merges this app's newest backup and then the other edition's; either may be missing or broken without keeping
     * the other from being restored. The merged result is uploaded once, as this app's backup, and only if nothing of
     * this app's own remote state may have been missed: the upload becomes its newest backup.
     */
    private suspend fun restoreNewest(newest: NewestWebDavBackups, currentTime: Long, reasonIfNone: String) {
        var isAnyRestored = false
        var isUploadAllowed = false
        var ownFailure: Exception? = null
        var otherFailure: Exception? = null
        for (edition in listOf(ownBackupEdition) + (BackupEdition.entries - ownBackupEdition)) {
            val backup = newest[edition] ?: continue
            try {
                val context = restoreCandidate(backup, currentTime)
                isAnyRestored = true
                isUploadAllowed = isUploadAllowed || context.isAuthoritativeSchema
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed to restore ${backup.info.name}", e)
                if (edition == ownBackupEdition) ownFailure = e else otherFailure = e
            }
        }
        // Not settled for today: the next run has to look again.
        (newest.downloadFailure ?: ownFailure)?.let { throw it }
        if (!isAnyRestored) {
            (otherFailure ?: newest.damaged)?.let { throw it }
            logBackupFlow(TAG, flow = BackupFlow.WEBDAV_AUTO_RESTORE, event = "restore_skipped", reason = reasonIfNone)
            return
        }
        if (isUploadAllowed) {
            uploadMergedSnapshot(currentTime)
        } else {
            logBackupFlow(
                TAG,
                flow = BackupFlow.WEBDAV_AUTO_RESTORE,
                event = "merged_snapshot_upload_skipped",
                reason = "non_authoritative_restore",
            )
        }
        settings.hasCompletedBackupWebDavV2Migration = true
    }

    private suspend fun restoreCandidate(
        backup: FetchedWebDavBackup,
        currentTime: Long,
    ): BackupRepository.RestoreSemanticContext {
        val candidate = backup.info
        val isForeign = CrossEditionRestore.isForeign(backup.edition)
        logBackupFlow(
            TAG,
            flow = BackupFlow.WEBDAV_AUTO_RESTORE,
            event = "backup_selected",
            reason = null,
            "name" to candidate.name,
            "edition" to backup.edition,
            "version" to candidate.dataVersion,
            "modified" to candidate.lastModified,
            "writerGeneration" to candidate.writerGeneration,
        )
        val restoreResult = ZipInputStream(FileInputStream(backup.file)).use { zis ->
            backupRepository.restoreBackup(
                input = zis,
                sections = CrossEditionRestore.sections(buildRestoreSections(isForeign), backup.edition),
                progress = null,
                restoreMode = BackupRepository.RestoreMode.MERGE,
                preserveLocalSources = true,
            )
        }
        val restoreContext = backupRepository.resolveRestoreSemanticContext(restoreResult.backupIndex)
        val restoreResultCommit = backupWebDavRestoreCoordinator.commitAutoRestore(
            // Each edition counts its own uploads.
            restoredVersion = candidate.dataVersion.takeUnless { isForeign },
            state = BackupWebDavRestoreCoordinator.RestoreSemanticState(
                semanticSchemaVersion = restoreContext.semanticSchemaVersion,
                transportGeneration = restoreContext.transportGeneration,
            ),
            now = currentTime,
        )
        logBackupFlow(
            TAG,
            flow = BackupFlow.WEBDAV_AUTO_RESTORE,
            event = "restore_complete",
            reason = null,
            "edition" to backup.edition,
            "changesApplied" to !restoreResult.result.isEmpty,
            "version" to restoreResultCommit.restoredVersion,
            "semanticSchemaVersion" to restoreResultCommit.semanticSchemaVersion,
            "transportGeneration" to restoreResultCommit.transportGeneration,
            "legacyJarReposImported" to restoreResult.legacyJarReposImported,
            "legacyMigration" to false,
        )
        return restoreContext
    }

    private suspend fun uploadMergedSnapshot(currentTime: Long) {
        val output = BackupUtils.createTempFile(appContext)
        try {
            ZipOutputStream(output.outputStream()).use { zip ->
                backupRepository.createBackup(zip, null)
            }
            val uploadResult = backupWebDavUploadCoordinator.uploadAndCommit(
                file = output,
                uploadKind = "auto_restore_merge",
                now = currentTime,
            )
            logBackupFlow(
                TAG,
                flow = BackupFlow.WEBDAV_AUTO_RESTORE,
                event = "merged_snapshot_uploaded",
                reason = null,
                "nextVersion" to uploadResult.targetVersion,
            )
        } finally {
            output.delete()
        }
    }

    private fun buildRestoreSections(isForeign: Boolean): Set<BackupSection> = buildSet {
        add(BackupSection.INDEX)
        add(BackupSection.HISTORY)
        add(BackupSection.CATEGORIES)
        add(BackupSection.FAVOURITES)
        add(BackupSection.BOOKMARKS)
        add(BackupSection.STATS)
        add(BackupSection.EXTENSION_REPOS)
        add(BackupSection.EXTENSION_GROUPS)
        add(BackupSection.TRACKS)
        add(BackupSection.TRACK_LOGS)
        add(BackupSection.TRACKING_BINDINGS)
        add(BackupSection.GLOSSARIES)
        add(BackupSection.ENTITY_GRAPH_ENTITIES)
        add(BackupSection.ENTITY_GRAPH_BINDINGS)
        add(BackupSection.ENTITY_GRAPH_RELATIONS)
        add(BackupSection.ENTITY_GRAPH_PREFS)
        add(BackupSection.WORK_HISTORY)
        add(BackupSection.WORK_FAVOURITES)
        add(BackupSection.WORK_STATS)
        add(BackupSection.SETTINGS)
        add(BackupSection.SETTINGS_READER_GRID)
        if (isForeign) add(BackupSection.SOURCE_ORIGINS)
    }

    private fun isAlreadyCheckedToday(now: Long): Boolean {
        val lastCheck = settings.backupWebDavLastAutoRestoreCheckTime
        if (lastCheck <= 0L) {
            return false
        }
        val dayFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        return dayFormat.format(Date(lastCheck)) == dayFormat.format(Date(now))
    }

    private companion object {
        private const val TAG = "WebDavAutoRestore"
    }
}
