package org.skepsun.kototoro.backups.ui.periodical

import android.content.Context
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import org.skepsun.kototoro.backups.data.BackupRepository
import org.skepsun.kototoro.backups.domain.BackupFlowPolicy
import org.skepsun.kototoro.backups.domain.BackupFlowPolicy.PeriodicalBackupDestinations
import org.skepsun.kototoro.backups.domain.BackupFlowPolicy.PeriodicalBackupPlan
import org.skepsun.kototoro.backups.domain.BackupUtils
import org.skepsun.kototoro.backups.domain.BackupWebDavUploadCoordinator
import org.skepsun.kototoro.backups.domain.ExternalBackupStorage
import org.skepsun.kototoro.backups.ui.webdav.WebDavSyncState
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.util.BackupFlow
import org.skepsun.kototoro.core.util.logBackupFlow
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
import java.io.File
import java.util.zip.ZipOutputStream
import javax.inject.Inject

/**
 * The periodical backup. With the automatic restore switched on, the WebDAV upload belongs to
 * [org.skepsun.kototoro.backups.ui.webdav.WebDavAutoRestoreRunner], which merges the server's backups first; only the
 * local and Telegram copies are written here then.
 */
class PeriodicalBackupRunner @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val externalBackupStorage: ExternalBackupStorage,
    private val telegramBackupUploader: TelegramBackupUploader,
    private val repository: BackupRepository,
    private val settings: AppSettings,
    private val backupFlowPolicy: BackupFlowPolicy,
    private val backupWebDavUploadCoordinator: BackupWebDavUploadCoordinator,
    private val syncState: WebDavSyncState,
) {

    suspend fun run() {
        log("backup_start")
        val plan = allowedPlan() ?: return
        if (plan.isWebDavLeftToAutoRestore) {
            // Not under the lock: these copies must not wait for the server.
            backUpWithoutWebDav(plan.destinations.copy(hasWebDavDestination = false))
            return
        }
        backupWebDavUploadCoordinator.exclusive {
            // The user may have changed the settings during the wait.
            val current = allowedPlan() ?: return@exclusive
            if (current.isWebDavLeftToAutoRestore) {
                backUpWithoutWebDav(current.destinations.copy(hasWebDavDestination = false))
            } else {
                backUp(current.destinations)
            }
        }
    }

    private fun allowedPlan(): PeriodicalBackupPlan? {
        val plan = backupFlowPolicy.periodicalBackupPlan(telegramBackupUploader.isAvailable)
        if (plan.decision.allowed) return plan
        log("backup_skipped", plan.decision.reason)
        return null
    }

    private suspend fun backUp(destinations: PeriodicalBackupDestinations) {
        // 频率判定：如果保留本地副本，则参考本地最近一次备份时间；
        // 如果不保留本地副本但启用了 WebDAV 上传，则参考最近一次 WebDAV 上传时间。
        val decision = backupFlowPolicy.periodicalBackupFrequencyDecision(
            now = System.currentTimeMillis(),
            localLastBackupTime = lastLocalCopyTime(destinations),
            webDavLastUploadTime = if (destinations.hasWebDavDestination) settings.backupWebDavLastUploadTime else 0L,
            destinations = destinations,
        )
        if (!decision.allowed) {
            log("backup_skipped", decision.reason)
            return
        }
        withSnapshot { output ->
            writeOtherCopies(output, destinations, isLocalCopyRequired = !destinations.hasWebDavDestination)
            if (destinations.hasWebDavDestination) {
                val result = backupWebDavUploadCoordinator.uploadAndCommit(file = output, uploadKind = "auto")
                log("webdav_upload_complete", null, "nextVersion" to result.targetVersion)
            }
        }
        log("backup_complete")
    }

    private suspend fun backUpWithoutWebDav(destinations: PeriodicalBackupDestinations) {
        if (!destinations.hasAnyDestination) {
            log("backup_skipped", "webdav_left_to_auto_restore")
            return
        }
        // The merged upload happens daily and says nothing about when these copies were last written.
        val decision = backupFlowPolicy.otherCopiesDecision(
            now = System.currentTimeMillis(),
            lastCopyTime = maxOf(lastLocalCopyTime(destinations) ?: 0L, syncState.lastOtherCopyTime),
        )
        if (!decision.allowed) {
            log("backup_skipped", decision.reason)
            return
        }
        withSnapshot { output ->
            if (writeOtherCopies(output, destinations)) {
                syncState.lastOtherCopyTime = System.currentTimeMillis()
            }
        }
        log("backup_complete")
    }

    private suspend fun lastLocalCopyTime(destinations: PeriodicalBackupDestinations): Long? =
        if (destinations.hasLocalCopyDestination) externalBackupStorage.getLastBackupDate()?.time else null

    /**
     * Returns whether any copy was written. When nothing else receives the backup, [isLocalCopyRequired] makes a
     * directory that is gone or read-only a failure the user is told about.
     */
    private suspend fun writeOtherCopies(
        output: File,
        destinations: PeriodicalBackupDestinations,
        isLocalCopyRequired: Boolean = false,
    ): Boolean {
        var isWritten = false
        // 仅在启用了“保留本地副本”（或自动方式为“仅本地目录”）且配置了目录时写入本地
        if (destinations.hasLocalCopyDestination) {
            runCatchingCancellable {
                externalBackupStorage.put(output)
            }.onSuccess {
                isWritten = true
                log("local_copy_written")
                runCatchingCancellable {
                    externalBackupStorage.trim(settings.periodicalBackupMaxCount)
                }.onFailure { e -> Log.e(TAG, "Failed to delete old local backup copies", e) }
            }.onFailure {
                Log.e(TAG, "Failed to write local backup copy", it)
                if (isLocalCopyRequired) throw it
            }
        }
        if (destinations.hasTelegramDestination) {
            telegramBackupUploader.uploadBackup(output)
            isWritten = true
            log("telegram_upload_complete")
        }
        return isWritten
    }

    /**
     * The file name becomes the name of the local copy and only counts minutes, so a directory of its own keeps the
     * snapshot apart from one another entry point creates at the same time.
     */
    private suspend fun withSnapshot(block: suspend (File) -> Unit) {
        val directory = File.createTempFile("periodical_backup", null, appContext.cacheDir)
        try {
            check(directory.delete() && directory.mkdir()) { "Cannot create a directory for the backup" }
            val output = File(directory, BackupUtils.generateFileName(appContext))
            ZipOutputStream(output.outputStream()).use { repository.createBackup(it, null) }
            block(output)
        } finally {
            directory.deleteRecursively()
        }
    }

    private fun log(event: String, reason: String? = null, vararg details: Pair<String, Any?>) =
        logBackupFlow(TAG, flow = BackupFlow.PERIODICAL_BACKUP, event = event, reason = reason, *details)

    private companion object {
        const val TAG = "periodical_backup"
    }
}
