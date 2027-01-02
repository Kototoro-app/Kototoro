package org.skepsun.kototoro.settings.compose

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class SyncSettingsUiStateTest {

    @Test
    fun `only a sign-in that turns a running WebDAV backup off has to be confirmed`() {
        state(isWebDavEnabled = true, isSyncEnabledBySignIn = true).isWebDavReplacedBySignIn shouldBe true
        state(isWebDavEnabled = false, isSyncEnabledBySignIn = true).isWebDavReplacedBySignIn shouldBe false
        // Desktop connects the account first and asks when the sync is switched on.
        state(isWebDavEnabled = true, isSyncEnabledBySignIn = false).isWebDavReplacedBySignIn shouldBe false
    }

    private fun state(isWebDavEnabled: Boolean, isSyncEnabledBySignIn: Boolean) = SyncSettingsUiState(
        isGoogleDriveSignedIn = false,
        isGoogleDriveEnabled = false,
        isWebDavEnabled = isWebDavEnabled,
        googleDriveAccountSummary = null,
        googleDriveIntervalMinutes = 0,
        isGoogleDriveWifiOnly = false,
        isGoogleDriveSyncOnStart = true,
        googleDriveLastSyncSummary = null,
        googleDriveErrorSummary = null,
        isGoogleDriveSyncing = false,
        isSyncEnabledBySignIn = isSyncEnabledBySignIn,
    )
}
