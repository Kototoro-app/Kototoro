package org.skepsun.kototoro.settings.userdata

import android.app.Activity
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.settings.compose.GoogleDriveSyncSettingsContent
import org.skepsun.kototoro.settings.compose.SyncSettingsUiState
import org.skepsun.kototoro.sync.google.ui.GoogleDriveSyncSettingsViewModel
import org.skepsun.kototoro.sync.google.ui.GoogleDriveSyncUiState

/** Opens the account picker and the consent screen that a sign-in asks for. */
@Composable
internal fun GoogleDriveAuthorizationEffect(viewModel: GoogleDriveSyncSettingsViewModel) {
    val authorizationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            viewModel.onAuthorizationResult(result.data)
        } else {
            viewModel.onAuthorizationFailed(result.resultCode, result.data)
        }
    }
    LaunchedEffect(viewModel.authorizationRequests, authorizationLauncher) {
        viewModel.authorizationRequests.collect { pendingIntent ->
            authorizationLauncher.launch(IntentSenderRequest.Builder(pendingIntent.intentSender).build())
        }
    }
}

@Composable
internal fun GoogleDriveSyncSection(
    viewModel: GoogleDriveSyncSettingsViewModel,
    state: GoogleDriveSyncUiState,
    isWebDavEnabled: Boolean,
) {
    GoogleDriveSyncSettingsContent(
        state = SyncSettingsUiState(
            isGoogleDriveSignedIn = state.isSignedIn,
            isGoogleDriveEnabled = state.isEnabled,
            isWebDavEnabled = isWebDavEnabled,
            googleDriveAccountSummary = state.accountName ?: state.accountEmail,
            googleDriveIntervalMinutes = state.intervalMinutes,
            isGoogleDriveWifiOnly = state.isWifiOnly,
            isGoogleDriveSyncOnStart = state.isSyncOnStart,
            googleDriveLastSyncSummary = state.lastSyncTimestamp.takeIf { it > 0L }?.let {
                DateUtils.getRelativeTimeSpanString(it).toString()
            },
            googleDriveErrorSummary = state.lastError,
            isGoogleDriveSyncing = state.isSyncing,
            googleDriveSyncStage = state.syncStage,
            isGoogleDriveSettingsSyncEnabled = state.isSettingsSyncEnabled,
            isSyncEnabledBySignIn = true,
        ),
        onGoogleDriveSignInClick = viewModel::requestSignIn,
        onGoogleDriveSignOutClick = viewModel::signOut,
        onGoogleDriveSyncNowClick = viewModel::syncNow,
        onGoogleDriveDeleteRemoteClick = viewModel::deleteRemoteData,
        onGoogleDriveImportLegacyClick = viewModel::importLegacyRemoteData,
        onGoogleDriveEnabledChange = {}, // Chosen with the sync method.
        onGoogleDriveIntervalChange = viewModel::setIntervalMinutes,
        onGoogleDriveWifiOnlyChange = viewModel::setWifiOnly,
        onGoogleDriveSyncOnStartChange = viewModel::setSyncOnStart,
        onGoogleDriveSettingsSyncEnabledChange = viewModel::setSettingsSyncEnabled,
        deletesOnlySettings = EditionProfile.isPure,
        isMethodChosenByHost = true,
    )
}
