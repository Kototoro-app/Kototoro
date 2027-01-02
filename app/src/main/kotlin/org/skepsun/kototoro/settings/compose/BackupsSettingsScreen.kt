package org.skepsun.kototoro.settings.compose

import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.core.ui.settings.SettingsSearchLazyReveal
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.skepsun.kototoro.R
import org.skepsun.kototoro.backups.domain.AutoSyncMethod
import org.skepsun.kototoro.backups.external.ExternalBackupApp
import org.skepsun.kototoro.backups.ui.periodical.BackupFileInfo
import org.skepsun.kototoro.backups.ui.periodical.ManualWebDavRestoreMode
import org.skepsun.kototoro.backups.ui.periodical.WebDavRemoteBackupRestoreStatus
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.ui.compose.KototoroSnackbarHost

data class BackupsSettingsUiState(
    val autoSyncMethod: AutoSyncMethod,
    /** Also while the user signs in, so that a failure can be read and tried again. */
    val isGoogleDriveSectionVisible: Boolean,
    /** The connected account; it stays when another method is chosen. */
    val googleDriveAccountSummary: String?,
    val backupOutputSummary: String,
    val isBackupOutputInvalid: Boolean,
    val backupFrequency: Float,
    val isPeriodicalTrimEnabled: Boolean,
    val periodicalBackupCount: Int,
    val lastBackupSummary: String?,
    val webDavServerUrl: String,
    val webDavUsername: String,
    val webDavPassword: String,
    val webDavRemotePath: String,
    val isWebDavCheckLoading: Boolean,
    val isWebDavAutoRestoreEnabled: Boolean,
    val isWebDavKeepLocalCopyEnabled: Boolean,
    val webDavLastActionSummary: String?,
    val webDavUploadBusySummary: String?,
    val webDavRestoreBusySummary: String?,
    val webDavRemoteBackupBusySummary: String?,
    val webDavRemoteBackups: List<WebDavRemoteBackupUiItem>,
    val isWebDavBusy: Boolean,
) {
    val isWebDavIdle: Boolean
        get() = !isWebDavCheckLoading && !isWebDavBusy
}

data class WebDavRemoteBackupUiItem(
    val file: BackupFileInfo,
    val title: String,
    val summary: String,
    val restoreStatus: WebDavRemoteBackupRestoreStatus,
    /** Name of the other Kototoro edition when it wrote this backup, which then can only be merged. */
    val otherEditionTitle: String?,
)

@Composable
fun BackupsSettingsScreen(
    state: BackupsSettingsUiState,
    snackbarHostState: SnackbarHostState,
    backupFrequencyOptions: List<SettingsChoiceOption<Float>>,
    onAutoSyncMethodChange: (AutoSyncMethod) -> Unit,
    onGoogleDriveSignOutClick: () -> Unit,
    onBackupOutputClick: () -> Unit,
    onBackupFrequencyChange: (Float) -> Unit,
    onPeriodicalTrimChange: (Boolean) -> Unit,
    onPeriodicalBackupCountChange: (Int) -> Unit,
    onCreateBackupClick: () -> Unit,
    onRestoreBackupClick: () -> Unit,
    onExportKotatsuBackupClick: () -> Unit,
    onExportMihonBackupClick: () -> Unit,
    onExportAniyomiBackupClick: () -> Unit,
    onExportUsagiBackupClick: () -> Unit,
    onImportExternalBackupClick: (ExternalBackupApp) -> Unit,
    onWebDavServerUrlChange: (String) -> Unit,
    onWebDavUsernameChange: (String) -> Unit,
    onWebDavPasswordChange: (String) -> Unit,
    onWebDavRemotePathChange: (String) -> Unit,
    onWebDavTestClick: () -> Unit,
    onWebDavUploadNowClick: () -> Unit,
    onWebDavRestoreNowClick: (ManualWebDavRestoreMode) -> Unit,
    onWebDavRefreshRemoteBackupsClick: () -> Unit,
    onWebDavInspectRemoteBackupsClick: () -> Unit,
    onWebDavRestoreRemoteBackupClick: (BackupFileInfo, ManualWebDavRestoreMode) -> Unit,
    onWebDavDeleteRemoteBackupClick: (BackupFileInfo) -> Unit,
    onWebDavClearRemoteBackupsClick: () -> Unit,
    onWebDavAutoRestoreChange: (Boolean) -> Unit,
    onWebDavKeepLocalCopyChange: (Boolean) -> Unit,
    googleDriveSection: @Composable () -> Unit,
    nearbyDevicesSection: (@Composable () -> Unit)?,
) {
    Scaffold(
        snackbarHost = {
            KototoroSnackbarHost(hostState = snackbarHostState)
        },
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
    ) { innerPadding ->
        val listState = rememberSaveable(saver = LazyListState.Saver) { LazyListState(0, 0) }
        var selectedRemoteBackup by remember { mutableStateOf<WebDavRemoteBackupUiItem?>(null) }
        var pendingRestoreRemoteBackup by remember { mutableStateOf<WebDavRemoteBackupUiItem?>(null) }
        var isExportTypeDialogVisible by rememberSaveable { mutableStateOf(false) }
        var isImportTypeDialogVisible by rememberSaveable { mutableStateOf(false) }
        var isRestoreLatestModeDialogVisible by rememberSaveable { mutableStateOf(false) }
        var isClearRemoteBackupsConfirmVisible by rememberSaveable { mutableStateOf(false) }
        // Replacing one remote with the other waits for a confirmation.
        var pendingRemoteSwitch by rememberSaveable { mutableStateOf<AutoSyncMethod?>(null) }
        SettingsSearchLazyReveal(listState)
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(
                start = SettingsContentHorizontalPadding,
                end = SettingsContentHorizontalPadding,
                top = settingsContentTopInset(),
                bottom = innerPadding.calculateBottomPadding() +
                    WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item(key = "auto_sync") {
                SettingsPreferenceGroup(title = stringResource(R.string.auto_sync_group)) {
                    item(AUTO_SYNC_METHOD_SEARCH_KEY) { SettingsChoicePreference(
                        title = stringResource(R.string.auto_sync_method),
                        iconRes = R.drawable.ic_sync,
                        value = state.autoSyncMethod,
                        options = AutoSyncMethod.entries.map { SettingsChoiceOption(it, stringResource(it.titleRes)) },
                        summary = stringResource(state.autoSyncMethod.summaryRes),
                        dialogFooter = { AutoSyncMethodExplanation() },
                        showsPickAtOnce = false,
                        onValueChange = { method ->
                            when {
                                method == state.autoSyncMethod -> Unit
                                method.replacesRemoteOf(state.autoSyncMethod) -> pendingRemoteSwitch = method
                                else -> onAutoSyncMethodChange(method)
                            }
                        },
                    ) }
                    when (state.autoSyncMethod) {
                        AutoSyncMethod.LOCAL_DIRECTORY -> item(AppSettings.KEY_BACKUP_PERIODICAL_OUTPUT) {
                            BackupDirectoryPreference(state, onBackupOutputClick)
                        }

                        AutoSyncMethod.WEBDAV -> {
                            item("backup_periodic_webdav_upload_now") { SettingsActionPreference(
                                title = stringResource(R.string.webdav_upload_now),
                                iconRes = R.drawable.ic_cloud_upload,
                                summary = state.webDavUploadBusySummary
                                    ?: state.webDavLastActionSummary
                                    ?: stringResource(R.string.sync_webdav_enable_summary),
                                enabled = state.isWebDavIdle,
                                onClick = onWebDavUploadNowClick,
                            ) }
                            item(AppSettings.KEY_BACKUP_WEBDAV_AUTO_RESTORE) { SettingsSwitchPreference(
                                title = stringResource(R.string.webdav_auto_merge),
                                iconRes = R.drawable.ic_sync,
                                checked = state.isWebDavAutoRestoreEnabled,
                                summary = stringResource(R.string.webdav_auto_restore_summary),
                                onCheckedChange = onWebDavAutoRestoreChange,
                            ) }
                        }

                        AutoSyncMethod.OFF, AutoSyncMethod.GOOGLE_DRIVE -> Unit
                    }
                }
            }
            if (state.isGoogleDriveSectionVisible) {
                item(key = "google_drive") {
                    Column(modifier = Modifier.fillMaxWidth()) { googleDriveSection() }
                }
            }
            if (state.autoSyncMethod == AutoSyncMethod.WEBDAV) {
                item(key = "webdav_server") {
                    SettingsCollapsiblePreferenceGroup(
                        title = stringResource(R.string.webdav_server_group),
                        summary = state.webDavServerUrl.ifBlank { stringResource(R.string.not_set) },
                        // Nothing works before the address is there.
                        initiallyExpanded = state.webDavServerUrl.isBlank(),
                    ) {
                        item(AppSettings.KEY_BACKUP_WEBDAV_URL) { SettingsTextInputPreference(
                            title = stringResource(R.string.webdav_server_url),
                            iconRes = R.drawable.ic_web,
                            value = state.webDavServerUrl,
                            placeholder = "https://example.com/dav",
                            onValueChange = onWebDavServerUrlChange,
                        ) }
                        item(AppSettings.KEY_BACKUP_WEBDAV_USERNAME) { SettingsTextInputPreference(
                            title = stringResource(R.string.webdav_username),
                            iconRes = R.drawable.ic_user,
                            value = state.webDavUsername,
                            placeholder = stringResource(R.string.username),
                            onValueChange = onWebDavUsernameChange,
                        ) }
                        item(AppSettings.KEY_BACKUP_WEBDAV_PASSWORD) { SettingsTextInputPreference(
                            title = stringResource(R.string.webdav_password),
                            iconRes = R.drawable.ic_key,
                            value = state.webDavPassword,
                            isPassword = true,
                            onValueChange = onWebDavPasswordChange,
                        ) }
                        item(AppSettings.KEY_BACKUP_WEBDAV_PATH) { SettingsTextInputPreference(
                            title = stringResource(R.string.webdav_remote_path),
                            iconRes = R.drawable.ic_folder_file,
                            value = state.webDavRemotePath,
                            placeholder = "/backup",
                            onValueChange = onWebDavRemotePathChange,
                        ) }
                        item("backup_periodic_webdav_test") { SettingsActionPreference(
                            title = stringResource(R.string.test_connection),
                            iconRes = R.drawable.ic_plug,
                            enabled = !state.isWebDavCheckLoading,
                            onClick = onWebDavTestClick,
                        ) }
                    }
                }
                item(key = "webdav_remote_backups") {
                    SettingsCollapsiblePreferenceGroup(
                        title = stringResource(R.string.webdav_remote_backups_group),
                        summary = state.webDavRemoteBackupBusySummary ?: state.webDavRestoreBusySummary,
                    ) {
                        item("backup_periodic_webdav_restore_now") { SettingsActionPreference(
                            title = stringResource(R.string.webdav_restore_now),
                            iconRes = R.drawable.ic_cloud_download,
                            summary = state.webDavRestoreBusySummary,
                            enabled = state.isWebDavIdle,
                            onClick = { isRestoreLatestModeDialogVisible = true },
                        ) }
                        item { SettingsActionPreference(
                            title = stringResource(R.string.webdav_remote_backups_refresh),
                            iconRes = R.drawable.ic_sync,
                            summary = state.webDavRemoteBackupBusySummary
                                ?: stringResource(R.string.webdav_remote_backups_refresh_summary),
                            enabled = state.isWebDavIdle,
                            onClick = onWebDavRefreshRemoteBackupsClick,
                        ) }
                        state.webDavRemoteBackups.forEach { backup ->
                            item { SettingsActionPreference(
                                title = backup.title,
                                iconRes = R.drawable.ic_file_zip,
                                summary = backup.summary,
                                enabled = state.isWebDavIdle,
                                onClick = { selectedRemoteBackup = backup },
                            ) }
                        }
                        item { SettingsActionPreference(
                            title = stringResource(R.string.webdav_remote_backups_inspect),
                            iconRes = R.drawable.ic_list_detailed,
                            summary = stringResource(R.string.webdav_remote_backups_inspect_summary),
                            enabled = state.isWebDavIdle,
                            onClick = onWebDavInspectRemoteBackupsClick,
                        ) }
                        item { SettingsActionPreference(
                            title = stringResource(R.string.webdav_remote_backups_clear),
                            iconRes = R.drawable.ic_delete_all,
                            summary = stringResource(R.string.webdav_remote_backups_clear_summary),
                            enabled = state.isWebDavIdle && state.webDavRemoteBackups.isNotEmpty(),
                            showChevron = false,
                            onClick = { isClearRemoteBackupsConfirmVisible = true },
                        ) }
                    }
                }
            }
            val writesBackups = state.autoSyncMethod == AutoSyncMethod.LOCAL_DIRECTORY ||
                state.autoSyncMethod == AutoSyncMethod.WEBDAV
            val isGoogleAccountLeft = state.googleDriveAccountSummary != null &&
                state.autoSyncMethod != AutoSyncMethod.GOOGLE_DRIVE
            if (writesBackups || isGoogleAccountLeft) {
                item(key = "auto_sync_advanced") {
                    SettingsCollapsiblePreferenceGroup(title = stringResource(R.string.advanced)) {
                        if (writesBackups) {
                            item(AppSettings.KEY_BACKUP_PERIODICAL_FREQUENCY) { SettingsChoicePreference(
                                title = stringResource(R.string.backup_frequency),
                                iconRes = R.drawable.ic_schedule,
                                value = state.backupFrequency,
                                options = backupFrequencyOptions,
                                onValueChange = onBackupFrequencyChange,
                            ) }
                        }
                        if (state.autoSyncMethod == AutoSyncMethod.WEBDAV) {
                            item(AppSettings.KEY_BACKUP_WEBDAV_KEEP_LOCAL_COPY) { SettingsSwitchPreference(
                                title = stringResource(R.string.webdav_keep_local_copy),
                                iconRes = R.drawable.ic_save,
                                checked = state.isWebDavKeepLocalCopyEnabled,
                                summary = stringResource(R.string.webdav_keep_local_copy_summary),
                                onCheckedChange = onWebDavKeepLocalCopyChange,
                            ) }
                            if (state.isWebDavKeepLocalCopyEnabled) {
                                item(AppSettings.KEY_BACKUP_PERIODICAL_OUTPUT) {
                                    BackupDirectoryPreference(state, onBackupOutputClick)
                                }
                            }
                        }
                        if (writesBackups) {
                            item(AppSettings.KEY_BACKUP_PERIODICAL_TRIM) { SettingsSwitchPreference(
                                title = stringResource(R.string.delete_old_backups),
                                iconRes = R.drawable.ic_delete,
                                checked = state.isPeriodicalTrimEnabled,
                                summary = stringResource(R.string.delete_old_backups_summary),
                                onCheckedChange = onPeriodicalTrimChange,
                            ) }
                            item(AppSettings.KEY_BACKUP_PERIODICAL_COUNT) { SettingsSliderPreference(
                                title = stringResource(R.string.max_backups_count),
                                iconRes = R.drawable.ic_timeline,
                                value = state.periodicalBackupCount,
                                valueRange = 1..32,
                                step = 1,
                                enabled = state.isPeriodicalTrimEnabled,
                                valueText = { it.toString() },
                                onValueChange = onPeriodicalBackupCountChange,
                            ) }
                        }
                        if (isGoogleAccountLeft) {
                            item { SettingsActionPreference(
                                title = stringResource(R.string.google_drive_sign_out),
                                iconRes = R.drawable.ic_user,
                                summary = state.googleDriveAccountSummary,
                                onClick = onGoogleDriveSignOutClick,
                            ) }
                        }
                    }
                }
            }
            item(key = "backup_files") {
                SettingsPreferenceGroup(title = stringResource(R.string.backup_files_group)) {
                    item("backup") { SettingsActionPreference(
                        title = stringResource(R.string.create_backup),
                        summary = state.lastBackupSummary ?: stringResource(R.string.backup_information),
                        iconRes = R.drawable.ic_backup_restore,
                        onClick = onCreateBackupClick,
                    ) }
                    item("restore") { SettingsActionPreference(
                        title = stringResource(R.string.restore_kototoro_backup),
                        summary = stringResource(R.string.restore_kototoro_backup_summary),
                        iconRes = R.drawable.ic_revert,
                        onClick = onRestoreBackupClick,
                    ) }
                    item { SettingsActionPreference(
                        title = stringResource(R.string.import_compatible_backup),
                        iconRes = R.drawable.ic_import,
                        summary = stringResource(R.string.import_compatible_backup_summary),
                        onClick = { isImportTypeDialogVisible = true },
                    ) }
                    item { SettingsActionPreference(
                        title = stringResource(R.string.export_backup_for_other_apps),
                        summary = stringResource(R.string.export_backup_for_other_apps_summary),
                        iconRes = R.drawable.ic_share,
                        onClick = { isExportTypeDialogVisible = true },
                    ) }
                }
            }
            if (nearbyDevicesSection != null) {
                item(key = "nearby_devices") {
                    Column(modifier = Modifier.fillMaxWidth()) { nearbyDevicesSection() }
                }
            }
        }
        if (isExportTypeDialogVisible) {
            SettingsAlertDialog(
                onDismissRequest = { isExportTypeDialogVisible = false },
                title = stringResource(R.string.export_backup_choose_target_app),
                text = {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val exportTargets = backupExportTargets()
                        exportTargets.forEachIndexed { index, target ->
                            SettingsDialogActionButton(
                                text = stringResource(target.titleRes),
                                onClick = {
                                    isExportTypeDialogVisible = false
                                    when (target) {
                                        BackupExportTarget.KOTATSU -> onExportKotatsuBackupClick()
                                        BackupExportTarget.MIHON -> onExportMihonBackupClick()
                                        BackupExportTarget.ANIYOMI -> onExportAniyomiBackupClick()
                                        BackupExportTarget.USAGI -> onExportUsagiBackupClick()
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Text(
                                text = stringResource(target.summaryRes),
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            if (index != exportTargets.lastIndex) {
                                HorizontalDivider()
                            }
                        }
                    }
                },
                confirmButton = {},
                dismissButton = {
                    SettingsDialogActionButton(
                        text = stringResource(android.R.string.cancel),
                        onClick = { isExportTypeDialogVisible = false },
                    )
                },
            )
        }
        if (isImportTypeDialogVisible) {
            SettingsAlertDialog(
                onDismissRequest = { isImportTypeDialogVisible = false },
                title = stringResource(R.string.import_backup_choose_source_app),
                text = {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        BackupImportTarget.entries.forEachIndexed { index, target ->
                            SettingsDialogActionButton(
                                text = stringResource(target.titleRes),
                                onClick = {
                                    isImportTypeDialogVisible = false
                                    onImportExternalBackupClick(target.externalApp)
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Text(
                                text = stringResource(target.summaryRes),
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            if (index != BackupImportTarget.entries.lastIndex) {
                                HorizontalDivider()
                            }
                        }
                    }
                },
                confirmButton = {},
                dismissButton = {
                    SettingsDialogActionButton(
                        text = stringResource(android.R.string.cancel),
                        onClick = { isImportTypeDialogVisible = false },
                    )
                },
            )
        }
        selectedRemoteBackup?.let { backup ->
            SettingsAlertDialog(
                onDismissRequest = { selectedRemoteBackup = null },
                title = backup.title,
                text = { Text(text = backup.summary) },
                confirmButton = {
                    SettingsDialogActionButton(
                        text = stringResource(R.string.restore_backup),
                        onClick = {
                            selectedRemoteBackup = null
                            pendingRestoreRemoteBackup = backup
                        },
                        enabled = backup.restoreStatus != WebDavRemoteBackupRestoreStatus.UNRESTORABLE,
                    )
                },
                dismissButton = {
                    SettingsDialogActionButton(
                        text = stringResource(R.string.delete),
                        onClick = {
                            selectedRemoteBackup = null
                            onWebDavDeleteRemoteBackupClick(backup.file)
                        },
                    )
                    SettingsDialogActionButton(
                        text = stringResource(android.R.string.cancel),
                        onClick = { selectedRemoteBackup = null },
                    )
                },
            )
        }
        if (isRestoreLatestModeDialogVisible) {
            WebDavRestoreModeDialog(
                onDismissRequest = { isRestoreLatestModeDialogVisible = false },
                onModeSelected = { mode ->
                    isRestoreLatestModeDialogVisible = false
                    onWebDavRestoreNowClick(mode)
                },
            )
        }
        pendingRestoreRemoteBackup?.let { backup ->
            WebDavRestoreModeDialog(
                otherEditionTitle = backup.otherEditionTitle,
                onDismissRequest = { pendingRestoreRemoteBackup = null },
                onModeSelected = { mode ->
                    pendingRestoreRemoteBackup = null
                    onWebDavRestoreRemoteBackupClick(backup.file, mode)
                },
            )
        }
        if (isClearRemoteBackupsConfirmVisible) {
            SettingsAlertDialog(
                onDismissRequest = { isClearRemoteBackupsConfirmVisible = false },
                title = stringResource(R.string.webdav_remote_backups_clear),
                text = { Text(text = stringResource(R.string.webdav_remote_backups_clear_confirm)) },
                confirmButton = {
                    SettingsDialogActionButton(
                        text = stringResource(R.string.clear),
                        onClick = {
                            isClearRemoteBackupsConfirmVisible = false
                            onWebDavClearRemoteBackupsClick()
                        },
                    )
                },
                dismissButton = {
                    SettingsDialogActionButton(
                        text = stringResource(android.R.string.cancel),
                        onClick = { isClearRemoteBackupsConfirmVisible = false },
                    )
                },
            )
        }
        pendingRemoteSwitch?.let { method ->
            val isWebDav = method == AutoSyncMethod.WEBDAV
            SettingsAlertDialog(
                onDismissRequest = { pendingRemoteSwitch = null },
                title = stringResource(
                    if (isWebDav) {
                        R.string.sync_backend_switch_webdav_title
                    } else {
                        R.string.sync_backend_switch_google_drive_title
                    },
                ),
                text = {
                    Text(
                        text = stringResource(
                            if (isWebDav) {
                                R.string.sync_backend_switch_webdav_confirm
                            } else {
                                R.string.sync_backend_switch_google_drive_confirm
                            },
                        ),
                    )
                },
                confirmButton = {
                    SettingsDialogActionButton(
                        text = stringResource(R.string.enable),
                        onClick = {
                            pendingRemoteSwitch = null
                            onAutoSyncMethodChange(method)
                        },
                    )
                },
                dismissButton = {
                    SettingsDialogActionButton(
                        text = stringResource(android.R.string.cancel),
                        onClick = { pendingRemoteSwitch = null },
                    )
                },
            )
        }
    }
}

internal const val AUTO_SYNC_METHOD_SEARCH_KEY = "auto_sync_method"

@get:StringRes
private val AutoSyncMethod.titleRes: Int
    get() = when (this) {
        AutoSyncMethod.OFF -> R.string.auto_sync_method_off
        AutoSyncMethod.LOCAL_DIRECTORY -> R.string.auto_sync_method_local
        AutoSyncMethod.GOOGLE_DRIVE -> R.string.auto_sync_method_google_drive
        AutoSyncMethod.WEBDAV -> R.string.auto_sync_method_webdav
    }

@get:StringRes
private val AutoSyncMethod.summaryRes: Int
    get() = when (this) {
        AutoSyncMethod.OFF -> R.string.auto_sync_method_off_summary
        AutoSyncMethod.LOCAL_DIRECTORY -> R.string.auto_sync_method_local_summary
        AutoSyncMethod.GOOGLE_DRIVE -> R.string.auto_sync_method_google_drive_summary
        AutoSyncMethod.WEBDAV -> R.string.auto_sync_method_webdav_summary
    }

private fun AutoSyncMethod.replacesRemoteOf(current: AutoSyncMethod) =
    (this == AutoSyncMethod.WEBDAV && current == AutoSyncMethod.GOOGLE_DRIVE) ||
        (this == AutoSyncMethod.GOOGLE_DRIVE && current == AutoSyncMethod.WEBDAV)

@Composable
private fun AutoSyncMethodExplanation() {
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        AutoSyncMethod.entries.filter { it != AutoSyncMethod.OFF }.forEach { method ->
            Text(
                text = stringResource(
                    R.string.inline_preference_pattern,
                    stringResource(method.titleRes),
                    stringResource(method.summaryRes),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun BackupDirectoryPreference(state: BackupsSettingsUiState, onClick: () -> Unit) {
    SettingsActionPreference(
        title = stringResource(R.string.backups_output_directory),
        summary = state.backupOutputSummary,
        iconRes = if (state.isBackupOutputInvalid) R.drawable.ic_alert_outline else R.drawable.ic_folder_file,
        onClick = onClick,
    )
}

/** Pure has no anime library to export and ships without the Aniyomi export service. */
internal fun backupExportTargets(isPure: Boolean = EditionProfile.isPure): List<BackupExportTarget> =
    BackupExportTarget.entries.filter { !isPure || it != BackupExportTarget.ANIYOMI }

internal enum class BackupExportTarget(
    @StringRes val titleRes: Int,
    @StringRes val summaryRes: Int,
) {
    KOTATSU(R.string.export_kotatsu_backup, R.string.export_kotatsu_backup_summary),
    MIHON(R.string.export_mihon_backup, R.string.export_mihon_backup_summary),
    ANIYOMI(R.string.export_aniyomi_backup, R.string.export_aniyomi_backup_summary),
    USAGI(R.string.export_usagi_backup, R.string.export_usagi_backup_summary),
}

private enum class BackupImportTarget(
    @StringRes val titleRes: Int,
    @StringRes val summaryRes: Int,
    val externalApp: ExternalBackupApp,
) {
    MIHON(
        R.string.import_backup_mihon_family,
        R.string.import_backup_mihon_family_summary,
        ExternalBackupApp.MIHON,
    ),
    ANIYOMI(
        R.string.import_backup_aniyomi_family,
        R.string.import_backup_aniyomi_family_summary,
        ExternalBackupApp.ANIYOMI,
    ),
    VENERA(
        R.string.import_backup_venera,
        R.string.import_backup_venera_summary,
        ExternalBackupApp.VENERA,
    ),
    USAGI(
        R.string.import_backup_usagi,
        R.string.import_backup_usagi_summary,
        ExternalBackupApp.USAGI,
    ),
}

@Composable
private fun WebDavRestoreModeDialog(
    onDismissRequest: () -> Unit,
    onModeSelected: (ManualWebDavRestoreMode) -> Unit,
    otherEditionTitle: String? = null,
) {
    SettingsAlertDialog(
        onDismissRequest = onDismissRequest,
        title = stringResource(R.string.webdav_restore_mode_title),
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = if (otherEditionTitle == null) {
                        stringResource(R.string.webdav_restore_mode_summary)
                    } else {
                        stringResource(R.string.backup_other_edition_note, otherEditionTitle)
                    },
                )
                HorizontalDivider()
                if (otherEditionTitle == null) {
                    SettingsDialogActionButton(
                        text = stringResource(R.string.webdav_restore_mode_replace),
                        onClick = { onModeSelected(ManualWebDavRestoreMode.SNAPSHOT_REPLACE) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                SettingsDialogActionButton(
                    text = stringResource(R.string.webdav_restore_mode_merge),
                    onClick = { onModeSelected(ManualWebDavRestoreMode.MERGE) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {},
        dismissButton = {
            SettingsDialogActionButton(
                text = stringResource(android.R.string.cancel),
                onClick = onDismissRequest,
            )
        },
    )
}
