package org.skepsun.kototoro.backups.ui.periodical

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import org.skepsun.kototoro.R
import org.skepsun.kototoro.backups.data.BackupRepository
import org.skepsun.kototoro.backups.domain.AutoSyncMethod
import org.skepsun.kototoro.backups.domain.AutoSyncMethodSwitch
import org.skepsun.kototoro.backups.domain.BackupPayloadGuard
import org.skepsun.kototoro.backups.domain.BackupWebDavUploadCoordinator
import org.skepsun.kototoro.backups.domain.BackupUtils
import org.skepsun.kototoro.backups.domain.ExternalBackupStorage
import org.skepsun.kototoro.backups.data.model.BackupEdition
import org.skepsun.kototoro.backups.domain.CrossEditionRestore
import org.skepsun.kototoro.backups.domain.edition
import org.skepsun.kototoro.backups.domain.ownRemoteNamespace
import org.skepsun.kototoro.backups.ui.webdav.NEWEST_FIRST
import org.skepsun.kototoro.backups.ui.webdav.WebDavConnection
import org.skepsun.kototoro.backups.ui.webdav.WebDavConnectionChangedException
import org.skepsun.kototoro.backups.ui.webdav.WebDavManualRestore
import org.skepsun.kototoro.backups.ui.webdav.WebDavSyncState
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.ui.BaseViewModel
import org.skepsun.kototoro.core.ui.util.ReversibleAction
import org.skepsun.kototoro.core.util.ext.MutableEventFlow
import org.skepsun.kototoro.core.util.ext.call
import org.skepsun.kototoro.core.util.ext.resolveFile
import java.util.Date
import java.io.File
import javax.inject.Inject

data class WebDavRemoteBackupState(
    val file: BackupFileInfo,
    val restoreStatus: WebDavRemoteBackupRestoreStatus = WebDavRemoteBackupRestoreStatus.UNKNOWN,
    /** As the file name says until the archive itself has been inspected. */
    val edition: BackupEdition = file.namespace.edition,
) {
    /** Such a backup can only be merged, and without its settings. */
    val isFromOtherEdition: Boolean
        get() = CrossEditionRestore.isForeign(edition)
}

sealed interface BackupDirectoryState {

    data object NotPicked : BackupDirectoryState

    /** Picked once, but gone or no longer writable. */
    data object Unavailable : BackupDirectoryState

    data class Ready(val path: String) : BackupDirectoryState
}

enum class WebDavRemoteBackupRestoreStatus {
    UNKNOWN,
    RESTORABLE,
    UNRESTORABLE,
}

enum class ManualWebDavRestoreMode {
    SNAPSHOT_REPLACE,
    MERGE,
}

@HiltViewModel
class PeriodicalBackupSettingsViewModel @Inject constructor(
    private val settings: AppSettings,
    private val telegramUploader: TelegramBackupUploader,
    private val webDavUploader: WebDavBackupUploader,
    private val backupWebDavUploadCoordinator: BackupWebDavUploadCoordinator,
    private val webDavManualRestore: WebDavManualRestore,
    private val webDavSyncState: WebDavSyncState,
    private val backupStorage: ExternalBackupStorage,
    private val repository: org.skepsun.kototoro.backups.data.BackupRepository,
    private val autoSyncMethods: AutoSyncMethodSwitch,
    @ApplicationContext private val appContext: Context,
) : BaseViewModel() {

    companion object {
        private const val TAG = "PeriodicalBackupVM"
    }

    val isTelegramAvailable
        get() = telegramUploader.isAvailable

    val lastBackupDate = MutableStateFlow<Date?>(null)
    val backupsDirectory = MutableStateFlow<BackupDirectoryState?>(null)
    val autoSyncMethod = autoSyncMethods.observe()
        .stateIn(viewModelScope, SharingStarted.Eagerly, autoSyncMethods.current)

    /** [selectLocalDirectory] found no directory it can write to; the user has to pick one. */
    val onDirectoryRequired = MutableEventFlow<Unit>()
    val isTelegramCheckLoading = MutableStateFlow(false)
    val isWebDavCheckLoading = MutableStateFlow(false)
    val webDavUploadBusyMessageRes = MutableStateFlow<Int?>(null)
    val webDavRestoreBusyMessageRes = MutableStateFlow<Int?>(null)
    val webDavRemoteBackups = MutableStateFlow<List<WebDavRemoteBackupState>>(emptyList())
    val isWebDavRemoteBackupBusy = MutableStateFlow(false)
    val onActionDone = MutableEventFlow<ReversibleAction>()

    // 最近一次 WebDAV 操作（类型文案资源ID，发生时间毫秒）
    val webDavLastAction = MutableStateFlow<Pair<Int, Long>?>(null)

    init {
        settings.observe(
            AppSettings.KEY_BACKUP_WEBDAV_URL,
            AppSettings.KEY_BACKUP_WEBDAV_PATH,
            AppSettings.KEY_BACKUP_WEBDAV_USERNAME,
        ).onEach { dropBackupsOfOtherDirectories() }.launchIn(viewModelScope)
        updateSummaryData()
    }

    fun checkTelegram() {
        launchJob(Dispatchers.Default) {
            try {
                isTelegramCheckLoading.value = true
                telegramUploader.sendTestMessage()
                onActionDone.call(ReversibleAction(R.string.connection_ok, null))
            } finally {
                isTelegramCheckLoading.value = false
            }
        }
    }

    fun checkWebDav() {
        launchJob(Dispatchers.Default) {
            try {
                isWebDavCheckLoading.value = true
                webDavUploadBusyMessageRes.value = R.string.webdav_connection_check_in_progress
                webDavUploader.sendTestConnection()
                onActionDone.call(ReversibleAction(R.string.connection_ok, null))
            } finally {
                isWebDavCheckLoading.value = false
                webDavUploadBusyMessageRes.value = null
            }
        }
    }

    fun selectAutoSyncMethod(method: AutoSyncMethod) {
        launchJob(Dispatchers.Default) { autoSyncMethods.select(method) }
    }

    /** Nothing changes until there is a directory to write to; [isJustPicked] keeps from asking for one again. */
    fun selectLocalDirectory(isJustPicked: Boolean = false) {
        launchJob(Dispatchers.Default) {
            val state = readBackupsDirectory()
            backupsDirectory.value = state
            when {
                state is BackupDirectoryState.Ready -> autoSyncMethods.select(AutoSyncMethod.LOCAL_DIRECTORY)
                isJustPicked ->
                    onActionDone.call(ReversibleAction(R.string.backups_output_directory_unavailable, null))
                else -> onDirectoryRequired.call(Unit)
            }
        }
    }

    fun uploadWebDavNow() {
        launchJob(Dispatchers.Default) {
            try {
                webDavUploadBusyMessageRes.value = R.string.webdav_upload_in_progress
                val isLocalCopyFailed = backupWebDavUploadCoordinator.exclusive { createAndUploadBackup() }
                onActionDone.call(
                    ReversibleAction(
                        if (isLocalCopyFailed) R.string.webdav_upload_success_local_copy_failed
                        else R.string.webdav_upload_success,
                        null,
                    ),
                )
                // 仅在保留本地副本时，更新上次本地备份时间展示
                if (settings.isBackupWebDavKeepLocalCopyEnabled) {
                    updateLastBackupDate()
                }
                updateWebDavLastAction()
            } catch (e: Exception) {
                errorEvent.call(e)
            } finally {
                webDavUploadBusyMessageRes.value = null
            }
        }
    }

    /** Returns whether the local copy the user asked for could not be written. */
    private suspend fun createAndUploadBackup(): Boolean {
        val output = BackupUtils.createTempFile(appContext)
        try {
            java.util.zip.ZipOutputStream(output.outputStream()).use {
                repository.createBackup(it, null)
            }
            // 根据设置决定是否保留本地副本
            var isLocalCopyFailed = false
            if (settings.isBackupWebDavKeepLocalCopyEnabled) {
                // 本地副本失败不应阻断 WebDAV 上传
                runCatching {
                    backupStorage.put(output)
                    backupStorage.trim(settings.periodicalBackupMaxCount)
                }.onFailure { isLocalCopyFailed = true }
            }
            backupWebDavUploadCoordinator.uploadAndCommit(
                file = output,
                uploadKind = "manual",
            )
            return isLocalCopyFailed
        } finally {
            output.delete()
        }
    }

    fun restoreWebDavNow(restoreMode: ManualWebDavRestoreMode = ManualWebDavRestoreMode.SNAPSHOT_REPLACE) {
        launchJob(Dispatchers.Default) {
            try {
                webDavRestoreBusyMessageRes.value = R.string.webdav_restore_in_progress
                val message = webDavManualRestore.restoreLatest(
                    mode = restoreMode.toRepositoryRestoreMode(),
                    includeOldGenerations = false,
                    includeSources = true,
                ) ?: throw IllegalStateException("No current WebDAV work backups found")
                onActionDone.call(ReversibleAction(message, null))
                updateWebDavLastAction()
            } catch (e: Exception) {
                Log.e(TAG, "restoreWebDavNow: failed", e)
                errorEvent.call(e)
            } finally {
                webDavRestoreBusyMessageRes.value = null
            }
        }
    }

    fun refreshWebDavRemoteBackups(inspectPayloads: Boolean = false) {
        launchJob(Dispatchers.Default) {
            try {
                isWebDavRemoteBackupBusy.value = true
                // The names mean something else on another server.
                val connection = WebDavConnection(settings)
                withContext(connection) {
                    val files = webDavUploader.listAllBackupFiles().sortedWith(NEWEST_FIRST)
                    showRemoteBackups(connection, files.map { WebDavRemoteBackupState(it) })
                    if (inspectPayloads) {
                        showRemoteBackups(connection, inspectWebDavRemoteBackups(files))
                    }
                }
            } catch (e: Exception) {
                errorEvent.call(e)
            } finally {
                isWebDavRemoteBackupBusy.value = false
            }
        }
    }

    fun restoreWebDavRemoteBackup(
        file: BackupFileInfo,
        restoreMode: ManualWebDavRestoreMode = ManualWebDavRestoreMode.SNAPSHOT_REPLACE,
    ) {
        launchJob(Dispatchers.Default) {
            try {
                webDavRestoreBusyMessageRes.value = R.string.webdav_restore_in_progress
                val message = webDavManualRestore.restore(file, restoreMode.toRepositoryRestoreMode())
                onActionDone.call(ReversibleAction(message, null))
                updateWebDavLastAction()
            } catch (_: WebDavConnectionChangedException) {
                onWebDavConnectionChanged()
            } catch (e: Exception) {
                Log.e(TAG, "restoreWebDavRemoteBackup: failed name=${file.name}", e)
                errorEvent.call(e)
            } finally {
                webDavRestoreBusyMessageRes.value = null
            }
        }
    }

    fun deleteWebDavRemoteBackup(file: BackupFileInfo) {
        launchJob(Dispatchers.Default) {
            try {
                isWebDavRemoteBackupBusy.value = true
                webDavUploader.deletePicked(listOf(file), ::removeFromList)
                onActionDone.call(ReversibleAction(R.string.webdav_remote_backup_deleted, null))
            } catch (_: WebDavConnectionChangedException) {
                onWebDavConnectionChanged()
            } catch (e: Exception) {
                errorEvent.call(e)
            } finally {
                isWebDavRemoteBackupBusy.value = false
            }
        }
    }

    /** [files] are the ones on screen when the user confirmed; a backup uploaded since then stays. */
    fun clearWebDavRemoteBackups(files: List<BackupFileInfo>) {
        launchJob(Dispatchers.Default) {
            try {
                isWebDavRemoteBackupBusy.value = true
                webDavUploader.deletePicked(files.filter { it.isClearedByThisApp() }, ::removeFromList)
                onActionDone.call(ReversibleAction(R.string.webdav_remote_backups_cleared, null))
            } catch (_: WebDavConnectionChangedException) {
                onWebDavConnectionChanged()
            } catch (e: Exception) {
                errorEvent.call(e)
            } finally {
                isWebDavRemoteBackupBusy.value = false
            }
        }
    }

    private fun removeFromList(file: BackupFileInfo) =
        webDavRemoteBackups.update { list -> list.filterNot { it.file.name == file.name } }

    /** The other edition's backups stay; one of them can still be deleted on its own from the list. */
    private fun BackupFileInfo.isClearedByThisApp() = namespace.edition == ownRemoteNamespace.edition

    private suspend fun inspectWebDavRemoteBackups(files: List<BackupFileInfo>): List<WebDavRemoteBackupState> =
        files.map { file ->
            val tempFile = File.createTempFile("webdav_backup_inspect", ".bk.zip", appContext.cacheDir)
            try {
                webDavUploader.downloadBackup(file.name, tempFile, file.namespace)
                runCatching {
                    BackupPayloadGuard.requireRestorableWorkSnapshot(
                        file = tempFile,
                        operation = "WebDAV backup inspection",
                    )
                    BackupPayloadGuard.detectEdition(tempFile) ?: file.namespace.edition
                }.fold(
                    onSuccess = { WebDavRemoteBackupState(file, WebDavRemoteBackupRestoreStatus.RESTORABLE, it) },
                    onFailure = { WebDavRemoteBackupState(file, WebDavRemoteBackupRestoreStatus.UNRESTORABLE) },
                )
            } finally {
                if (tempFile.exists()) tempFile.delete()
            }
        }

    /** Leaves the list alone when the connection was changed since; it may show the other directory already. */
    private fun showRemoteBackups(connection: WebDavConnection, backups: List<WebDavRemoteBackupState>) {
        if (connection.directoryId == WebDavConnection(settings).directoryId) webDavRemoteBackups.value = backups
        // Changed just now, it would have been too early for the observer.
        dropBackupsOfOtherDirectories()
    }

    /** After the connection was changed, what is listed is no longer what a deletion would act on. */
    private fun dropBackupsOfOtherDirectories() {
        val directoryId = WebDavConnection(settings).directoryId
        webDavRemoteBackups.update { list -> list.filter { it.file.directoryId == directoryId } }
    }

    private suspend fun onWebDavConnectionChanged() {
        dropBackupsOfOtherDirectories()
        onActionDone.call(ReversibleAction(R.string.webdav_remote_backups_outdated, null))
    }

    private fun ManualWebDavRestoreMode.toRepositoryRestoreMode(): BackupRepository.RestoreMode {
        return when (this) {
            ManualWebDavRestoreMode.SNAPSHOT_REPLACE -> BackupRepository.RestoreMode.SNAPSHOT_REPLACE
            ManualWebDavRestoreMode.MERGE -> BackupRepository.RestoreMode.MERGE
        }
    }

    fun updateSummaryData() {
        updateBackupsDirectory()
        updateLastBackupDate()
        updateWebDavLastAction()
    }

    private fun updateBackupsDirectory() = launchJob(Dispatchers.Default) {
        backupsDirectory.value = readBackupsDirectory()
    }

    private fun readBackupsDirectory(): BackupDirectoryState {
        val dir = settings.periodicalBackupDirectory ?: return BackupDirectoryState.NotPicked
        return dir.toUserFriendlyString()?.let(BackupDirectoryState::Ready) ?: BackupDirectoryState.Unavailable
    }

    private fun updateLastBackupDate() = launchJob(Dispatchers.Default) {
        lastBackupDate.value = backupStorage.getLastBackupDate()
    }

    private fun updateWebDavLastAction() = launchJob(Dispatchers.Default) {
        // Until it is resolved, why nothing is uploaded matters more than what happened before.
        webDavSyncState.currentProblem()?.let { (problem, time) ->
            webDavLastAction.value = problem.messageRes to time
            return@launchJob
        }
        val upload = settings.backupWebDavLastUploadTime
        val autoRestore = settings.backupWebDavLastRestoreTime
        val manualRestore = settings.backupWebDavLastManualRestoreTime
        val max = listOf(upload, autoRestore, manualRestore).maxOrNull() ?: 0L
        val label = when (max) {
            upload -> when (settings.backupWebDavLastUploadKind) {
                "manual" -> R.string.action_manual_upload
                else -> R.string.action_auto_upload
            }
            autoRestore -> R.string.action_auto_restore
            manualRestore -> R.string.action_manual_restore
            else -> null
        }
        webDavLastAction.value = label?.let { it to max }
    }

    private fun Uri.toUserFriendlyString(): String? {
        val df = DocumentFile.fromTreeUri(appContext, this)
        if (df?.canWrite() != true) {
            return null
        }
        return resolveFile(appContext)?.path ?: toString()
    }
}
