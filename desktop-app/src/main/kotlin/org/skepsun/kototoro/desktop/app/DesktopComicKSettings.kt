package org.skepsun.kototoro.desktop.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.skepsun.kototoro.core.ui.settings.SettingsGroup
import org.skepsun.kototoro.core.ui.settings.SettingsRowDivider
import org.skepsun.kototoro.core.ui.settings.SettingsSectionHeader
import org.skepsun.kototoro.core.ui.settings.SettingsValueRow

@Composable
internal fun DesktopComicKSettings(account: DesktopComicKAccount, enabled: Boolean) {
    val state by account.ui.collectAsState()
    val scope = rememberCoroutineScope()
    var loginJob by remember { mutableStateOf<Job?>(null) }
    var nativeDialog by remember { mutableStateOf(false) }
    var nativeReady by remember { mutableStateOf(false) }
    var disconnectDialog by remember { mutableStateOf(false) }
    var callback by remember { mutableStateOf("") }

    LaunchedEffect(account) { account.restore() }
    SettingsSectionHeader(desktopText("tracker.comick.section"))
    SettingsGroup {
        SettingsValueRow(
            "ComicK", desktopText(when (state.failure) {
                DesktopComicKAccount.Failure.CREDENTIAL_STORE -> "anilist.credentialFailure"
                DesktopComicKAccount.Failure.CONNECTION -> "tracker.comick.connectionFailed"
                DesktopComicKAccount.Failure.CALLBACK -> "tracker.comick.callbackFailed"
                DesktopComicKAccount.Failure.BROWSER -> "tracker.comick.browserFailed"
                DesktopComicKAccount.Failure.REVOKE -> "tracker.comick.revokeFailed"
                null -> if (state.busy) "anilist.connecting" else "tracker.comick.connectHint"
            }), state.name ?: desktopText("anilist.notConnected"),
            enabled && !state.busy && loginJob?.isActive != true && !nativeDialog,
            { loginJob = scope.launch { account.connectLoopback() } },
            testTag = "comick-account-open",
        )
        if (state.busy && loginJob?.isActive == true) {
            SettingsRowDivider()
            SettingsValueRow(
                desktopText("common.cancel"), null, null, enabled,
                { loginJob?.cancel(); loginJob = null }, testTag = "comick-account-cancel",
            )
        } else if (!state.busy) {
            SettingsRowDivider()
            SettingsValueRow(
                desktopText("tracker.comick.manualConnect"), desktopText("tracker.comick.manualHint"), null,
                enabled, { nativeDialog = true }, testTag = "comick-account-manual",
            )
        }
        if (state.name != null) {
            SettingsRowDivider()
            SettingsValueRow(
                desktopText("anilist.disconnect"), null, null, enabled && !state.busy,
                { disconnectDialog = true }, testTag = "comick-account-disconnect",
            )
        }
    }
    if (nativeDialog) {
        fun dismiss() {
            nativeDialog = false
            nativeReady = false
            callback = ""
            scope.launch { account.cancelNative() }
        }
        AlertDialog(
            onDismissRequest = { dismiss() },
            title = { Text(desktopText("tracker.comick.manualConnect")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(desktopText(if (nativeReady) "tracker.comick.pasteHint" else "tracker.comick.manualHint"))
                    if (nativeReady) {
                        OutlinedTextField(
                            value = callback, onValueChange = { if (it.length <= 8192) callback = it.trim() },
                            label = { Text(desktopText("tracker.comick.callback")) },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("comick-callback"),
                        )
                    }
                }
            },
            confirmButton = {
                if (!nativeReady) {
                    TextButton(enabled = loginJob?.isActive != true, onClick = {
                        loginJob = scope.launch {
                            account.beginNative()
                            nativeReady = account.ui.value.failure == null
                        }
                    }) { Text(desktopText("tracker.comick.openBrowser")) }
                } else {
                    TextButton(
                        enabled = callback.startsWith("$NATIVE_COMICK_REDIRECT?"),
                        onClick = {
                            val submitted = callback
                            nativeDialog = false
                            nativeReady = false
                            callback = ""
                            loginJob = scope.launch { account.completeNative(submitted) }
                        },
                    ) { Text(desktopText("tracker.comick.connect")) }
                }
            },
            dismissButton = { TextButton(onClick = { dismiss() }) { Text(desktopText("common.cancel")) } },
        )
    }
    if (disconnectDialog) {
        AlertDialog(
            onDismissRequest = { disconnectDialog = false },
            title = { Text(desktopText("anilist.disconnect")) },
            text = { Text(desktopText("tracker.comick.disconnectHint")) },
            confirmButton = {
                TextButton(onClick = {
                    disconnectDialog = false
                    scope.launch { account.disconnect() }
                }) { Text(desktopText("anilist.disconnect")) }
            },
            dismissButton = { TextButton(onClick = { disconnectDialog = false }) { Text(desktopText("common.cancel")) } },
        )
    }
}
