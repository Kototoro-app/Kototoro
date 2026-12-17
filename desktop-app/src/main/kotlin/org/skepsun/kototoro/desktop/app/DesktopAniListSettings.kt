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
import kotlinx.coroutines.launch
import org.skepsun.kototoro.core.ui.settings.SettingsGroup
import org.skepsun.kototoro.core.ui.settings.SettingsRowDivider
import org.skepsun.kototoro.core.ui.settings.SettingsSectionHeader
import org.skepsun.kototoro.core.ui.settings.SettingsValueRow

@Composable
internal fun DesktopAniListSettings(account: DesktopAniListAccount, enabled: Boolean) {
    val state by account.ui.collectAsState()
    val scope = rememberCoroutineScope()
    var connect by remember { mutableStateOf(false) }
    var disconnect by remember { mutableStateOf(false) }
    var token by remember { mutableStateOf("") }
    LaunchedEffect(account) { account.restore() }
    SettingsSectionHeader(desktopText("anilist.accountSection"))
    SettingsGroup {
        SettingsValueRow("AniList", desktopText(when (state.failure) {
            DesktopAniListAccount.Failure.CREDENTIAL_STORE -> "anilist.credentialFailure"
            DesktopAniListAccount.Failure.CONNECTION -> "anilist.connectionFailure"
            null -> if (state.busy) "anilist.connecting" else "anilist.credentialDetail"
        }), state.name ?: desktopText("anilist.notConnected"), enabled && !state.busy,
            { connect = true }, testTag = "anilist-account-open")
        if (state.name != null) {
            SettingsRowDivider()
            SettingsValueRow(desktopText("anilist.disconnect"), null, null,
                enabled && !state.busy, { disconnect = true }, testTag = "anilist-account-disconnect")
        }
    }
    if (connect) {
        val dismiss = { token = ""; connect = false }
        AlertDialog(
            onDismissRequest = dismiss,
            title = { Text(desktopText("anilist.connect")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(desktopText("anilist.tokenHint"))
                    OutlinedTextField(
                        value = token, onValueChange = { if (it.length <= 2048) token = it },
                        label = { Text(desktopText("anilist.token")) }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth().testTag("anilist-token"),
                    )
                }
            },
            confirmButton = {
                TextButton(enabled = token.isNotBlank(), onClick = {
                    val value = token
                    dismiss()
                    scope.launch { account.connect(value) }
                }) { Text(desktopText("anilist.connect")) }
            },
            dismissButton = { TextButton(onClick = dismiss) { Text(desktopText("anilist.cancel")) } },
        )
    }
    if (disconnect) {
        AlertDialog(
            onDismissRequest = { disconnect = false },
            title = { Text(desktopText("anilist.disconnect")) },
            text = { Text(desktopText("anilist.disconnectHint")) },
            confirmButton = {
                TextButton(onClick = {
                    disconnect = false
                    scope.launch { account.disconnect() }
                }) { Text(desktopText("anilist.disconnect")) }
            },
            dismissButton = { TextButton(onClick = { disconnect = false }) { Text(desktopText("anilist.cancel")) } },
        )
    }
}
