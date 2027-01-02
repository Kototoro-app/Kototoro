package org.skepsun.kototoro.settings.userdata

import android.content.Intent
import android.os.Bundle
import android.text.format.DateUtils
import android.text.format.Formatter
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import org.skepsun.kototoro.backups.ui.restore.titleRes
import org.skepsun.kototoro.core.network.LocalNetworkPermissionHelper
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.fragment.app.viewModels
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.android.material.snackbar.Snackbar
import org.skepsun.kototoro.BuildConfig
import org.skepsun.kototoro.R
import org.skepsun.kototoro.backups.domain.AutoSyncMethod
import org.skepsun.kototoro.backups.domain.BackupUtils
import org.skepsun.kototoro.backups.external.ExternalBackupApp
import org.skepsun.kototoro.backups.ui.backup.BackupService
import org.skepsun.kototoro.backups.ui.backup.MihonBackupExportService
import org.skepsun.kototoro.backups.ui.periodical.BackupDirectoryState
import org.skepsun.kototoro.backups.ui.periodical.ManualWebDavRestoreMode
import org.skepsun.kototoro.backups.ui.periodical.PeriodicalBackupSettingsViewModel
import org.skepsun.kototoro.backups.ui.periodical.WebDavRemoteBackupRestoreStatus
import org.skepsun.kototoro.backups.ui.restore.ExternalBackupImportService
import org.skepsun.kototoro.core.nav.router
import org.skepsun.kototoro.core.os.OpenDocumentTreeHelper
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.observeAsState
import org.skepsun.kototoro.core.ui.theme.KototoroTheme
import org.skepsun.kototoro.core.util.ext.getDisplayMessage
import org.skepsun.kototoro.core.util.ext.tryLaunch
import org.skepsun.kototoro.settings.SettingsActivity
import org.skepsun.kototoro.settings.compose.BackupsSettingsScreen
import org.skepsun.kototoro.settings.compose.BackupsSettingsUiState
import org.skepsun.kototoro.settings.compose.LanPairingSettingsEntry
import org.skepsun.kototoro.settings.compose.LanSyncSettingsEntry
import org.skepsun.kototoro.settings.compose.SettingsChoiceOption
import org.skepsun.kototoro.settings.compose.WebDavRemoteBackupUiItem
import org.skepsun.kototoro.sync.google.ui.GoogleDriveSyncSettingsViewModel
import javax.inject.Inject

@Composable
fun BackupsSettingsRoute(
    settings: AppSettings,
    viewModel: PeriodicalBackupSettingsViewModel,
    /** Picks the directory; the flag says whether it is for the "local folder only" method, which then starts. */
    onPickBackupDirectory: (forLocalMethod: Boolean) -> Unit,
    onCreateBackupClick: () -> Unit,
    onRestoreBackupClick: () -> Unit,
    onExportKotatsuBackupClick: () -> Unit,
    onExportMihonBackupClick: () -> Unit,
    onExportAniyomiBackupClick: () -> Unit,
    onExportUsagiBackupClick: () -> Unit,
    onImportExternalBackupFilePick: (ExternalBackupApp) -> Unit,
    googleDriveSyncViewModel: GoogleDriveSyncSettingsViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    var pendingLocalNetworkWebDavAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val localNetworkPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val action = pendingLocalNetworkWebDavAction
        pendingLocalNetworkWebDavAction = null
        if (granted) {
            action?.invoke()
        } else {
            Toast.makeText(context, R.string.local_network_permission_required_message, Toast.LENGTH_LONG).show()
        }
    }
    val lastBackupDate = viewModel.lastBackupDate.collectAsStateWithLifecycle().value
    val backupDirectory = viewModel.backupsDirectory.collectAsStateWithLifecycle().value
    val webDavLastAction = viewModel.webDavLastAction.collectAsStateWithLifecycle().value
    val isWebDavCheckLoading = viewModel.isWebDavCheckLoading.collectAsStateWithLifecycle().value
    val webDavUploadBusyMessageRes = viewModel.webDavUploadBusyMessageRes.collectAsStateWithLifecycle().value
    val webDavRestoreBusyMessageRes = viewModel.webDavRestoreBusyMessageRes.collectAsStateWithLifecycle().value
    val webDavRemoteBackups = viewModel.webDavRemoteBackups.collectAsStateWithLifecycle().value
    val isWebDavRemoteBackupBusy = viewModel.isWebDavRemoteBackupBusy.collectAsStateWithLifecycle().value
    val backupFrequency =
        settings.observeAsState(AppSettings.KEY_BACKUP_PERIODICAL_FREQUENCY) { periodicalBackupFrequency }.value
    val isPeriodicalTrimEnabled =
        settings.observeAsState(AppSettings.KEY_BACKUP_PERIODICAL_TRIM) { isPeriodicalBackupTrimEnabled }.value
    val periodicalBackupCount =
        settings.observeAsState(AppSettings.KEY_BACKUP_PERIODICAL_COUNT) { periodicalBackupCount }.value
    val autoSyncMethod = viewModel.autoSyncMethod.collectAsStateWithLifecycle().value
    val googleDriveState = googleDriveSyncViewModel.uiState.collectAsStateWithLifecycle().value
    var isGoogleSignInRequested by rememberSaveable { mutableStateOf(false) }
    val webDavServerUrl =
        settings.observeAsState(AppSettings.KEY_BACKUP_WEBDAV_URL) { backupWebDavServerUrl.orEmpty() }.value
    val webDavUsername =
        settings.observeAsState(AppSettings.KEY_BACKUP_WEBDAV_USERNAME) { backupWebDavUsername.orEmpty() }.value
    val webDavPassword =
        settings.observeAsState(AppSettings.KEY_BACKUP_WEBDAV_PASSWORD) { backupWebDavPassword.orEmpty() }.value
    val webDavRemotePath =
        settings.observeAsState(AppSettings.KEY_BACKUP_WEBDAV_PATH) { backupWebDavRemotePath.orEmpty() }.value
    val isWebDavAutoRestoreEnabled =
        settings.observeAsState(AppSettings.KEY_BACKUP_WEBDAV_AUTO_RESTORE) { isBackupWebDavAutoRestoreEnabled }.value
    val isWebDavKeepLocalCopyEnabled =
        settings.observeAsState(AppSettings.KEY_BACKUP_WEBDAV_KEEP_LOCAL_COPY) { isBackupWebDavKeepLocalCopyEnabled }.value
    val snackbarHostState = remember { SnackbarHostState() }
    GoogleDriveAuthorizationEffect(googleDriveSyncViewModel)
    LaunchedEffect(googleDriveState.isSignedIn) {
        if (googleDriveState.isSignedIn) isGoogleSignInRequested = false
    }
    LaunchedEffect(viewModel.onDirectoryRequired) {
        viewModel.onDirectoryRequired.collect { event ->
            event?.consume { onPickBackupDirectory(true) }
        }
    }
    val backupFrequencyLabels = context.resources.getStringArray(R.array.backup_frequency)
    val backupFrequencyValues = context.resources.getStringArray(R.array.values_backup_frequency)
    val backupFrequencyOptions = backupFrequencyLabels.zip(backupFrequencyValues).mapNotNull { (label, value) ->
        value.toFloatOrNull()?.let { SettingsChoiceOption(it, label) }
    }
    LaunchedEffect(viewModel.onError, context, snackbarHostState) {
        viewModel.onError.collect { event ->
            event?.consume { error ->
                snackbarHostState.showSnackbar(error.getDisplayMessage(context.resources))
            }
        }
    }
    LaunchedEffect(viewModel.onActionDone, context, snackbarHostState) {
        viewModel.onActionDone.collect { event ->
            event?.consume { action ->
                snackbarHostState.showSnackbar(context.getString(action.stringResId))
            }
        }
    }

    val lastBackupSummary = when {
        lastBackupDate != null -> context.getString(
            R.string.last_successful_backup,
            DateUtils.getRelativeTimeSpanString(lastBackupDate.time),
        )
        else -> null
    }
    val webDavLastActionSummary = webDavLastAction?.let {
        context.getString(it.first) + " - " + DateUtils.getRelativeTimeSpanString(it.second)
    }
    val isWebDavBusy = webDavUploadBusyMessageRes != null || webDavRestoreBusyMessageRes != null
    val webDavRemoteBackupItems = webDavRemoteBackups.map { remote ->
        val file = remote.file
        val status = when (remote.restoreStatus) {
            WebDavRemoteBackupRestoreStatus.UNKNOWN -> context.getString(R.string.webdav_remote_backup_status_unknown)
            WebDavRemoteBackupRestoreStatus.RESTORABLE -> context.getString(R.string.webdav_remote_backup_status_restorable)
            WebDavRemoteBackupRestoreStatus.UNRESTORABLE -> context.getString(R.string.webdav_remote_backup_status_unrestorable)
        }
        val summary = buildString {
            append(status)
            append(" - ")
            append(Formatter.formatFileSize(context, file.size))
            append(" - ")
            append(DateUtils.getRelativeTimeSpanString(file.lastModified.time))
            file.dataVersion?.let {
                append(" - v")
                append(it)
            }
            append(" - ")
            append(context.getString(remote.edition.titleRes))
        }
        WebDavRemoteBackupUiItem(
            file = file,
            title = file.name,
            summary = summary,
            restoreStatus = remote.restoreStatus,
            otherEditionTitle = if (remote.isFromOtherEdition) context.getString(remote.edition.titleRes) else null,
        )
    }
    val isAnyWebDavBusy = isWebDavBusy || isWebDavRemoteBackupBusy
    val state = BackupsSettingsUiState(
        autoSyncMethod = autoSyncMethod,
        isGoogleDriveSectionVisible = autoSyncMethod == AutoSyncMethod.GOOGLE_DRIVE ||
            (isGoogleSignInRequested && !googleDriveState.isSignedIn),
        googleDriveAccountSummary = (googleDriveState.accountName ?: googleDriveState.accountEmail)
            .takeIf { googleDriveState.isSignedIn },
        backupOutputSummary = when (backupDirectory) {
            null -> ""
            BackupDirectoryState.NotPicked -> context.getString(R.string.not_set)
            BackupDirectoryState.Unavailable -> context.getString(R.string.backups_output_directory_unavailable)
            is BackupDirectoryState.Ready -> backupDirectory.path
        },
        isBackupOutputInvalid = backupDirectory == BackupDirectoryState.Unavailable,
        backupFrequency = backupFrequency,
        isPeriodicalTrimEnabled = isPeriodicalTrimEnabled,
        periodicalBackupCount = periodicalBackupCount,
        lastBackupSummary = lastBackupSummary,
        webDavServerUrl = webDavServerUrl,
        webDavUsername = webDavUsername,
        webDavPassword = webDavPassword,
        webDavRemotePath = webDavRemotePath,
        isWebDavCheckLoading = isWebDavCheckLoading,
        isWebDavAutoRestoreEnabled = isWebDavAutoRestoreEnabled,
        isWebDavKeepLocalCopyEnabled = isWebDavKeepLocalCopyEnabled,
        webDavLastActionSummary = webDavLastActionSummary,
        webDavUploadBusySummary = webDavUploadBusyMessageRes?.let(context::getString),
        webDavRestoreBusySummary = webDavRestoreBusyMessageRes?.let(context::getString),
        webDavRemoteBackupBusySummary = if (isWebDavRemoteBackupBusy) {
            context.getString(R.string.webdav_remote_backups_loading)
        } else {
            null
        },
        webDavRemoteBackups = webDavRemoteBackupItems,
        isWebDavBusy = isAnyWebDavBusy,
    )

    BackupsSettingsScreen(
        state = state,
        snackbarHostState = snackbarHostState,
        backupFrequencyOptions = backupFrequencyOptions,
        onAutoSyncMethodChange = { method ->
            isGoogleSignInRequested = method == AutoSyncMethod.GOOGLE_DRIVE && !googleDriveState.isSignedIn
            when {
                isGoogleSignInRequested -> googleDriveSyncViewModel.requestSignIn() // Turns the sync on.
                method == AutoSyncMethod.LOCAL_DIRECTORY -> viewModel.selectLocalDirectory()
                else -> viewModel.selectAutoSyncMethod(method)
            }
        },
        onGoogleDriveSignOutClick = { googleDriveSyncViewModel.signOut() },
        onBackupOutputClick = { onPickBackupDirectory(false) },
        onBackupFrequencyChange = { settings.periodicalBackupFrequency = it },
        onPeriodicalTrimChange = { settings.isPeriodicalBackupTrimEnabled = it },
        onPeriodicalBackupCountChange = { settings.periodicalBackupCount = it },
        onCreateBackupClick = onCreateBackupClick,
        onRestoreBackupClick = onRestoreBackupClick,
        onExportKotatsuBackupClick = onExportKotatsuBackupClick,
        onExportMihonBackupClick = onExportMihonBackupClick,
        onExportAniyomiBackupClick = onExportAniyomiBackupClick,
        onExportUsagiBackupClick = onExportUsagiBackupClick,
        onImportExternalBackupClick = onImportExternalBackupFilePick,
        onWebDavServerUrlChange = { settings.backupWebDavServerUrl = it },
        onWebDavUsernameChange = { settings.backupWebDavUsername = it },
        onWebDavPasswordChange = { settings.backupWebDavPassword = it },
        onWebDavRemotePathChange = { settings.backupWebDavRemotePath = it },
        onWebDavTestClick = {
            if (LocalNetworkPermissionHelper.needsPermissionForHost(context, settings.backupWebDavServerUrl)) {
                pendingLocalNetworkWebDavAction = { viewModel.checkWebDav() }
                localNetworkPermissionLauncher.launch(LocalNetworkPermissionHelper.PERMISSION)
            } else {
                viewModel.checkWebDav()
            }
        },
        onWebDavUploadNowClick = {
            if (LocalNetworkPermissionHelper.needsPermissionForHost(context, settings.backupWebDavServerUrl)) {
                pendingLocalNetworkWebDavAction = { viewModel.uploadWebDavNow() }
                localNetworkPermissionLauncher.launch(LocalNetworkPermissionHelper.PERMISSION)
            } else {
                viewModel.uploadWebDavNow()
            }
        },
        onWebDavRestoreNowClick = { mode ->
            if (LocalNetworkPermissionHelper.needsPermissionForHost(context, settings.backupWebDavServerUrl)) {
                pendingLocalNetworkWebDavAction = { viewModel.restoreWebDavNow(mode) }
                localNetworkPermissionLauncher.launch(LocalNetworkPermissionHelper.PERMISSION)
            } else {
                viewModel.restoreWebDavNow(mode)
            }
        },
        onWebDavRefreshRemoteBackupsClick = {
            if (LocalNetworkPermissionHelper.needsPermissionForHost(context, settings.backupWebDavServerUrl)) {
                pendingLocalNetworkWebDavAction = { viewModel.refreshWebDavRemoteBackups(inspectPayloads = false) }
                localNetworkPermissionLauncher.launch(LocalNetworkPermissionHelper.PERMISSION)
            } else {
                viewModel.refreshWebDavRemoteBackups(inspectPayloads = false)
            }
        },
        onWebDavInspectRemoteBackupsClick = {
            if (LocalNetworkPermissionHelper.needsPermissionForHost(context, settings.backupWebDavServerUrl)) {
                pendingLocalNetworkWebDavAction = { viewModel.refreshWebDavRemoteBackups(inspectPayloads = true) }
                localNetworkPermissionLauncher.launch(LocalNetworkPermissionHelper.PERMISSION)
            } else {
                viewModel.refreshWebDavRemoteBackups(inspectPayloads = true)
            }
        },
        onWebDavRestoreRemoteBackupClick = { file, mode ->
            if (LocalNetworkPermissionHelper.needsPermissionForHost(context, settings.backupWebDavServerUrl)) {
                pendingLocalNetworkWebDavAction = { viewModel.restoreWebDavRemoteBackup(file, mode) }
                localNetworkPermissionLauncher.launch(LocalNetworkPermissionHelper.PERMISSION)
            } else {
                viewModel.restoreWebDavRemoteBackup(file, mode)
            }
        },
        onWebDavDeleteRemoteBackupClick = {
            if (LocalNetworkPermissionHelper.needsPermissionForHost(context, settings.backupWebDavServerUrl)) {
                pendingLocalNetworkWebDavAction = { viewModel.deleteWebDavRemoteBackup(it) }
                localNetworkPermissionLauncher.launch(LocalNetworkPermissionHelper.PERMISSION)
            } else {
                viewModel.deleteWebDavRemoteBackup(it)
            }
        },
        onWebDavClearRemoteBackupsClick = {
            val files = viewModel.webDavRemoteBackups.value.map { it.file }
            if (LocalNetworkPermissionHelper.needsPermissionForHost(context, settings.backupWebDavServerUrl)) {
                pendingLocalNetworkWebDavAction = { viewModel.clearWebDavRemoteBackups(files) }
                localNetworkPermissionLauncher.launch(LocalNetworkPermissionHelper.PERMISSION)
            } else {
                viewModel.clearWebDavRemoteBackups(files)
            }
        },
        onWebDavAutoRestoreChange = { settings.isBackupWebDavAutoRestoreEnabled = it },
        onWebDavKeepLocalCopyChange = { settings.isBackupWebDavKeepLocalCopyEnabled = it },
        googleDriveSection = {
            GoogleDriveSyncSection(
                viewModel = googleDriveSyncViewModel,
                state = googleDriveState,
                isWebDavEnabled = autoSyncMethod == AutoSyncMethod.WEBDAV,
            )
        },
        nearbyDevicesSection = if (BuildConfig.LAN_SYNC_AVAILABLE) {
            {
                LanPairingSettingsEntry()
                LanSyncSettingsEntry()
            }
        } else {
            null
        },
    )
}
