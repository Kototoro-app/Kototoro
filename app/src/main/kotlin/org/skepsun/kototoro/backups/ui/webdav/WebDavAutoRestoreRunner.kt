package org.skepsun.kototoro.backups.ui.webdav

import android.content.Context
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import org.skepsun.kototoro.backups.data.BackupRepository
import org.skepsun.kototoro.backups.data.OlderBackupsMerge
import org.skepsun.kototoro.backups.data.model.BackupEdition
import org.skepsun.kototoro.backups.domain.BackupFlowPolicy
import org.skepsun.kototoro.backups.domain.BackupWebDavRestoreCoordinator
import org.skepsun.kototoro.backups.domain.BackupWebDavUploadCoordinator
import org.skepsun.kototoro.backups.domain.CrossEditionRestore
import org.skepsun.kototoro.backups.domain.ownBackupEdition
import org.skepsun.kototoro.backups.domain.ownRemoteNamespace
import org.skepsun.kototoro.backups.ui.periodical.BackupFileInfo
import org.skepsun.kototoro.backups.ui.periodical.RemoteNamespace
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

/** The automatic restore stopped before uploading because the upload could have hidden data only the server has. */
class WebDavSyncIncompleteException(val problem: WebDavSyncProblem, cause: Throwable? = null) :
    Exception("WebDAV sync is incomplete: $problem", cause)

/**
 * The automatic WebDAV sync: merges what the server has and this device has not seen, then uploads the result. It runs
 * once a day, and again when a periodical upload is due, so that no upload is made from data older than the server's.
 */
@Singleton
class WebDavAutoRestoreRunner @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val settings: AppSettings,
    private val backupRepository: BackupRepository,
    private val webDavUploader: WebDavBackupUploader,
    private val backupWebDavRestoreCoordinator: BackupWebDavRestoreCoordinator,
    private val backupWebDavUploadCoordinator: BackupWebDavUploadCoordinator,
    private val backupFlowPolicy: BackupFlowPolicy,
    private val syncState: WebDavSyncState,
) {

    private val backups = WebDavEditionBackups(
        createFile = { File.createTempFile("webdav_backup", ".bk.zip", appContext.cacheDir) },
        download = { info, file -> webDavUploader.downloadBackup(info.name, file, info.namespace) },
    )

    /** What merging a group of backups led to. */
    private class MergeResult(
        /** A backup is in this library, whether it was merged now or before. */
        val isAnyMerged: Boolean = false,
        val isUploadAllowed: Boolean = false,
        /** Something may be missing here that an upload would hide. */
        val failure: Exception? = null,
        /** The server could not be read, which may be different next time. */
        val isDownloadFailure: Boolean = false,
    )

    /** What one sync has looked at so far, across its passes. */
    private class Progress {
        val handled = HashSet<String>()

        /** No backup that is not newer than this one may bring settings. */
        private var settingsBarrier: BackupFileInfo? = null

        /** Whether [backup] is newer than every one asked about before. */
        fun isNewestForSettings(backup: BackupFileInfo): Boolean {
            val barrier = settingsBarrier
            if (barrier != null && NEWEST_FIRST.compare(backup, barrier) >= 0) return false
            settingsBarrier = backup
            return true
        }
    }

    suspend fun run() = syncState.exclusive {
        // It may have been switched off while this run was scheduled, was to be repeated or waited for the lock.
        val decision = backupFlowPolicy.autoRestoreStartupDecision()
        if (!decision.allowed) {
            log("start_skipped", decision.reason)
            return@exclusive
        }
        val now = System.currentTimeMillis()
        val isUploadDue = backupFlowPolicy.isWebDavUploadDue(now)
        if (isSameDay(settings.backupWebDavLastAutoRestoreCheckTime, now) && !isUploadDue) {
            log("start_skipped", "already_checked_today")
            return@exclusive
        }
        log("restore_check_started")
        try {
            sync(now, isUploadDue)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Messages may quote the server's address or answer.
            Log.e(TAG, "Automatic restore failed: ${e.describe()}")
            when {
                e is WebDavSyncIncompleteException -> syncState.setProblem(e.problem)
                backupFlowPolicy.isWebDavUploadDue(now) -> syncState.setProblem(WebDavSyncProblem.UPLOAD_FAILED)
            }
            // Not settled for today: the next run has to look again.
            throw e
        }
        syncState.setProblem(null)
        settings.backupWebDavLastAutoRestoreCheckTime = now
    }

    private suspend fun sync(now: Long, isUploadDue: Boolean) {
        Log.d(TAG, "sync: listing backups")
        val files = webDavUploader.listAllBackupFiles()
        val progress = Progress()
        val own = mergeOwn(files, progress, isFirstPass = true, now)
        // Either edition may be missing or broken without keeping the other from being restored.
        val isOwnMissing = files.none { it.namespace == ownRemoteNamespace }
        val other = mergeOther(files, progress, isOwnMissing, now)
        if (own.isAnyMerged || other.isAnyMerged) {
            settings.hasCompletedBackupWebDavV2Migration = true
        }
        own.failure?.let { throw it }
        val otherFailure = other.failure?.takeIf {
            other.isDownloadFailure || !own.isAnyMerged && !other.isAnyMerged
        }
        // The other edition must not keep this one's backups from being made for good.
        if (otherFailure != null && !isUploadDue && !own.isUploadAllowed) throw otherFailure
        if (!isUploadDue && isSameDay(syncState.lastSyncUploadTime, now)) {
            // Only the other edition was still missing. What it brought goes along with tomorrow's upload.
            log("merged_snapshot_upload_skipped", "already_uploaded_today")
        } else if (own.isUploadAllowed || other.isUploadAllowed) {
            uploadUnlessChanged(progress, uploadKind = "auto_restore_merge", now)
        } else if (isUploadDue) {
            uploadUnlessChanged(progress, uploadKind = "auto", now)
        } else {
            log(
                "merged_snapshot_upload_skipped",
                if (files.isEmpty()) "no_remote_backups" else "non_authoritative_restore",
            )
        }
        if (otherFailure != null && other.isDownloadFailure) throw otherFailure
    }

    /**
     * Merges this app's backups this device has not merged yet, oldest first so that the newest one has the last word.
     * Older ones can hold data the newest lacks when a device uploaded without merging.
     *
     * One that is in this library already is not restored again, because it would undo what the user changed since. The
     * newest one still lets the library be uploaded then, and keeps older ones from bringing their settings.
     *
     * Only the newest one can fail the run. An older one that cannot be merged stays on the server, because retention
     * leaves alone what [WebDavSyncState] does not know. It is tried again after all the others, so that a few broken
     * ones cannot take up every pass.
     */
    private suspend fun mergeOwn(
        files: List<BackupFileInfo>,
        progress: Progress,
        isFirstPass: Boolean,
        now: Long,
    ): MergeResult {
        val own = files.newestIn(ownRemoteNamespace)
        val newest = own.firstOrNull()
        val failedBefore = syncState.failed
        val candidates = own.filter { info ->
            info.name !in progress.handled && !syncState.isMerged(info.name)
        }.sortedBy { if (it == newest) -1 else failedBefore.indexOf(it.name) }
            .take(MAX_BACKUPS_PER_PASS)
            .sortedWith(NEWEST_FIRST)
        // The rest of a long backlog is left for the next days.
        (if (isFirstPass) own else candidates).mapTo(progress.handled) { it.name }

        own.firstOrNull { syncState.isMerged(it.name) }?.let(progress::isNewestForSettings)
        var isAnyMerged = newest != null && syncState.isMerged(newest.name)
        var isUploadAllowed = isAnyMerged && newest != null && !syncState.isOutdated(newest.name)
        var failure: Exception? = null
        fun onFailure(info: BackupFileInfo, e: Exception) {
            Log.e(TAG, "Failed to merge ${info.name}: ${e.describe()}")
            syncState.addFailed(info.name)
            if (info == newest) failure = e
        }

        val fetched = ArrayList<FetchedWebDavBackup>(candidates.size)
        var settingsSource: FetchedWebDavBackup? = null
        // Only the newest backup that can have this app's settings may bring them, even if it cannot be read.
        var isSettingsSourceKnown = false
        try {
            for (info in candidates) {
                var backup: FetchedWebDavBackup? = null
                try {
                    backup = backups.fetchForMerge(info)
                    fetched += backup
                } catch (e: CancellationException) {
                    throw e
                } catch (e: DamagedWebDavBackupException) {
                    onFailure(info, WebDavSyncIncompleteException(WebDavSyncProblem.NEWEST_DAMAGED, e))
                } catch (e: Exception) {
                    onFailure(info, e)
                    if (failure != null) break
                }
                if (!isSettingsSourceKnown && (backup == null || backup.edition == ownBackupEdition)) {
                    isSettingsSourceKnown = true
                    if (progress.isNewestForSettings(info)) settingsSource = backup
                }
            }
            val olderBackups = OlderBackupsMerge()
            for (backup in fetched.asReversed()) {
                val isForeign = CrossEditionRestore.isForeign(backup.edition)
                try {
                    val context = restore(
                        backup, now, withSettings = backup === settingsSource,
                        olderBackups = olderBackups.takeIf { backup.info != newest },
                    )
                    isUploadAllowed = isUploadAllowed || context.isAuthoritativeSchema
                    isAnyMerged = true
                    // Records of the other edition that do not fit are no error, but it is not merged either.
                    if (!syncState.isMerged(backup.info.name)) syncState.addFailed(backup.info.name)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (isForeign) {
                        Log.e(TAG, "Failed to merge ${backup.info.name}: ${e.describe()}")
                        syncState.addFailed(backup.info.name)
                    } else {
                        onFailure(backup.info, WebDavSyncIncompleteException(WebDavSyncProblem.RECORDS_NOT_RESTORED, e))
                    }
                }
            }
        } finally {
            fetched.forEach(FetchedWebDavBackup::delete)
        }
        return MergeResult(isAnyMerged, isUploadAllowed, failure)
    }

    /**
     * Merges the other edition's newest usable backup. Early Kototoro Pure builds uploaded under the full app's name;
     * such a backup counts as this app's own while there is no other.
     */
    private suspend fun mergeOther(
        files: List<BackupFileInfo>,
        progress: Progress,
        isOwnMissing: Boolean,
        now: Long,
    ): MergeResult {
        val namespace = if (ownRemoteNamespace == RemoteNamespace.PURE) RemoteNamespace.V3 else RemoteNamespace.PURE
        val newestOwn = files.newestIn(ownRemoteNamespace).firstOrNull()
        var needsOwn = isOwnMissing
        var isAnyMerged = false
        var isUploadAllowed = false
        var failure: Exception? = null
        for (info in files.newestIn(namespace).take(MAX_BACKUPS_PER_PASS)) {
            // Also when it is merged already: only the archive tells which edition wrote it.
            val backup = try {
                backups.fetchForMerge(info)
            } catch (e: CancellationException) {
                throw e
            } catch (e: DamagedWebDavBackupException) {
                Log.e(TAG, "Skipping damaged ${info.name}: ${e.describe()}")
                failure = failure ?: e
                continue
            } catch (e: Exception) {
                return MergeResult(isAnyMerged, isUploadAllowed, e, isDownloadFailure = true)
            }
            try {
                val isOwn = backup.edition == ownBackupEdition
                if (isOwn && !needsOwn) continue
                val isNewestForSettings = isOwn && progress.isNewestForSettings(info)
                val isCurrentFormat = if (syncState.isMerged(info.name)) {
                    !syncState.isOutdated(info.name)
                } else {
                    val isOlder = newestOwn != null && NEWEST_FIRST.compare(info, newestOwn) > 0
                    restore(backup, now, isNewestForSettings, if (isOlder) OlderBackupsMerge() else null)
                        .isAuthoritativeSchema
                }
                isAnyMerged = true
                isUploadAllowed = isUploadAllowed || isCurrentFormat
                if (!isOwn) break
                needsOwn = false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed to merge ${info.name}: ${e.describe()}")
                failure = failure ?: e
                if (backup.edition != ownBackupEdition) break
            } finally {
                backup.delete()
            }
        }
        return MergeResult(isAnyMerged, isUploadAllowed, failure)
    }

    /**
     * Merges [backup]; throws when some of this app's own records could not be stored. [olderBackups] is for one that
     * is not the latest word.
     */
    private suspend fun restore(
        backup: FetchedWebDavBackup,
        now: Long,
        withSettings: Boolean,
        olderBackups: OlderBackupsMerge?,
    ): BackupRepository.RestoreSemanticContext {
        val candidate = backup.info
        val isForeign = CrossEditionRestore.isForeign(backup.edition)
        log(
            "backup_selected",
            null,
            "name" to candidate.name,
            "edition" to backup.edition,
            "version" to candidate.dataVersion,
            "modified" to candidate.lastModified,
            "writerGeneration" to candidate.writerGeneration,
        )
        val restoreResult = ZipInputStream(FileInputStream(backup.file)).use { zis ->
            backupRepository.restoreBackup(
                input = zis,
                sections = CrossEditionRestore.sections(
                    mergedSections(isForeign) + (if (withSettings) SETTINGS_SECTIONS else emptySet()),
                    backup.edition,
                ),
                progress = null,
                restoreMode = BackupRepository.RestoreMode.MERGE,
                preserveLocalSources = true,
                isFromWebDav = true,
                olderBackups = olderBackups,
            )
        }
        val restoreContext = backupRepository.resolveRestoreSemanticContext(restoreResult.backupIndex)
        val failures = restoreResult.result.failures
        if (failures.isNotEmpty()) {
            Log.w(TAG, "${failures.size} records of ${candidate.name} were not stored: ${failures.first().describe()}")
        } else {
            syncState.addMerged(candidate.name, isOutdated = !restoreContext.isAuthoritativeSchema)
        }
        val commit = backupWebDavRestoreCoordinator.commitAutoRestore(
            // Each edition counts its own uploads.
            restoredVersion = candidate.dataVersion.takeUnless { isForeign },
            state = BackupWebDavRestoreCoordinator.RestoreSemanticState(
                semanticSchemaVersion = restoreContext.semanticSchemaVersion,
                transportGeneration = restoreContext.transportGeneration,
            ),
            now = now,
        )
        log(
            "restore_complete",
            null,
            "edition" to backup.edition,
            "changesApplied" to !restoreResult.result.isEmpty,
            "version" to commit.restoredVersion,
            "semanticSchemaVersion" to commit.semanticSchemaVersion,
            "transportGeneration" to commit.transportGeneration,
            "legacyJarReposImported" to restoreResult.legacyJarReposImported,
            "legacyMigration" to false,
        )
        // What did fit is kept, but the backup does not count as merged.
        if (failures.isNotEmpty() && !isForeign) {
            throw IllegalStateException("${failures.size} records were not stored", failures.first())
        }
        return restoreContext
    }

    /**
     * Uploads the library unless this app's backups on the server changed since they were merged; new ones are merged
     * first. WebDAV has no transactions, so another device can still upload after the last look. Its backup then stays
     * on the server, being unknown here, and is merged by the next run.
     */
    private suspend fun uploadUnlessChanged(progress: Progress, uploadKind: String, now: Long) {
        repeat(MAX_UPLOAD_PASSES) {
            val output = File.createTempFile("webdav_upload", ".bk.zip", appContext.cacheDir)
            val files = try {
                ZipOutputStream(output.outputStream()).use { zip ->
                    backupRepository.createBackup(zip, null)
                }
                val files = webDavUploader.listAllBackupFiles()
                val hasNew = files.any {
                    it.namespace == ownRemoteNamespace && it.name !in progress.handled && !syncState.isMerged(it.name)
                }
                if (!hasNew) {
                    val result = backupWebDavUploadCoordinator.uploadAndCommit(output, uploadKind, now)
                    syncState.lastSyncUploadTime = now
                    log("merged_snapshot_uploaded", null, "nextVersion" to result.targetVersion)
                    return
                }
                files
            } finally {
                output.delete()
            }
            log("merged_snapshot_outdated", "new_remote_backup")
            mergeOwn(files, progress, isFirstPass = false, now).failure?.let { throw it }
        }
        throw IllegalStateException("The WebDAV directory keeps changing")
    }

    /** [time] is 0 for something that has not happened yet. */
    private fun isSameDay(time: Long, now: Long): Boolean {
        if (time <= 0L) {
            return false
        }
        val dayFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        return dayFormat.format(Date(time)) == dayFormat.format(Date(now))
    }

    private fun Throwable.describe(): String =
        generateSequence(this) { it.cause }.take(3).joinToString(" <- ") { it.javaClass.simpleName }

    private fun log(event: String, reason: String? = null, vararg details: Pair<String, Any?>) =
        logBackupFlow(TAG, flow = BackupFlow.WEBDAV_AUTO_RESTORE, event = event, reason = reason, *details)

    private companion object {
        private const val TAG = "WebDavAutoRestore"
        private const val MAX_BACKUPS_PER_PASS = 5
        private const val MAX_UPLOAD_PASSES = 3
    }
}
