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
    var username by remember { mutableStateOf("") }
    val tag = if (account.site.id == 3) "mal" else account.site.name.lowercase()
    LaunchedEffect(account) { account.restore() }
    SettingsSectionHeader(account.text("anilist.accountSection"))
    SettingsGroup {
        SettingsValueRow(account.site.title, account.text(when (state.failure) {
            DesktopAniListAccount.Failure.CREDENTIAL_STORE -> "anilist.credentialFailure"
            DesktopAniListAccount.Failure.CONNECTION -> "anilist.connectionFailure"
            null -> if (state.busy) "anilist.connecting" else "anilist.credentialDetail"
        }), state.name ?: account.text("anilist.notConnected"), enabled && !state.busy,
            { connect = true }, testTag = "$tag-account-open")
        if (state.name != null) {
            SettingsRowDivider()
            SettingsValueRow(account.text("anilist.disconnect"), null, null,
                enabled && !state.busy, { disconnect = true }, testTag = "$tag-account-disconnect")
        }
    }
    if (connect) {
        val dismiss = { username = ""; token = ""; connect = false }
        AlertDialog(
            onDismissRequest = dismiss,
            title = { Text(account.text("anilist.connect")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(account.text(if (account.acceptsPassword) "tracker.kitsu.passwordHint" else "anilist.tokenHint"))
                    if (account.acceptsPassword) {
                        OutlinedTextField(
                            value = username, onValueChange = { username = it.take(320) },
                            label = { Text(desktopText("tracker.kitsu.username")) }, singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    OutlinedTextField(
                        value = token, onValueChange = { if (it.length <= 2048) token = it },
                        label = { Text(account.text(if (account.acceptsPassword) "tracker.kitsu.password" else "anilist.token")) }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth().testTag("$tag-token"),
                    )
                }
            },
            confirmButton = {
                TextButton(enabled = token.isNotBlank() && (!account.acceptsPassword || username.isNotBlank()), onClick = {
                    val value = token
                    val name = username
                    dismiss()
                    scope.launch {
                        if (account.acceptsPassword) account.connectCredentials(name, value) else account.connect(value)
                    }
                }) { Text(account.text("anilist.connect")) }
            },
            dismissButton = { TextButton(onClick = dismiss) { Text(account.text("anilist.cancel")) } },
        )
    }
    if (disconnect) {
        AlertDialog(
            onDismissRequest = { disconnect = false },
            title = { Text(account.text("anilist.disconnect")) },
            text = { Text(account.text("anilist.disconnectHint")) },
            confirmButton = {
                TextButton(onClick = {
                    disconnect = false
                    scope.launch { account.disconnect() }
                }) { Text(account.text("anilist.disconnect")) }
            },
            dismissButton = { TextButton(onClick = { disconnect = false }) { Text(account.text("anilist.cancel")) } },
        )
    }
}
