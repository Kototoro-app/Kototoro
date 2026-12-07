package org.skepsun.kototoro.desktop.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.skepsun.kototoro.core.ui.buttons.Button
import org.skepsun.kototoro.core.ui.buttons.OutlinedButton
import org.skepsun.kototoro.core.ui.markdown.MarkdownText
import org.skepsun.kototoro.core.ui.progress.LinearProgressIndicator
import org.skepsun.kototoro.core.ui.settings.SettingsGroup
import org.skepsun.kototoro.core.ui.settings.SettingsGroupRow
import org.skepsun.kototoro.core.ui.settings.SettingsInfoRow
import org.skepsun.kototoro.core.ui.settings.SettingsRowDivider
import org.skepsun.kototoro.core.ui.settings.SettingsSectionHeader
import org.skepsun.kototoro.core.ui.settings.SettingsSwitchRow
import org.skepsun.kototoro.desktop.runtime.DesktopUpdateChannel

/**
 * Android's "about and update" screen for the Windows package: what this copy is, a check against the release
 * channel, and the download / restart-and-install flow. The package swaps itself after the window closes, so the
 * last button is labelled as a restart, not as an install that finishes here.
 */
@Composable
internal fun DesktopAppUpdateSection(
    controller: DesktopController,
    state: DesktopAppState,
    enabled: Boolean,
    onExitRequest: () -> Unit,
    /** False when the section sits under a breadcrumb that already names it (the inline "more" entry). */
    showTitle: Boolean = true,
) {
    val update = state.update
    val settings = update.settings
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (showTitle) SettingsSectionHeader(desktopText("more.about"))
        SettingsGroup(Modifier.testTag("settings-app-update")) {
            SettingsInfoRow(
                title = desktopText("update.version", update.version.versionName.ifEmpty { "—" }),
                summary = null,
                modifier = Modifier.testTag("app-update-version"),
            )
            SettingsRowDivider()
            if (org.skepsun.kototoro.desktop.runtime.DesktopUpdateTarget.current() == null) {
                SettingsInfoRow(desktopText("update.platformUnavailable"), null,
                    Modifier.testTag("app-update-unavailable"))
                return@SettingsGroup
            }
            if (!update.supported) {
                SettingsInfoRow(desktopText("update.unsupported"), null)
                SettingsRowDivider()
            }
            // Android's allow_unstable_updates: a stable copy may follow the nightly repository; a nightly one cannot
            // go back, so the switch is only shown as a locked "on".
            SettingsSwitchRow(
                title = AndroidStrings["allow_unstable_updates"],
                summary = AndroidStrings["allow_unstable_updates_summary"],
                checked = update.updateChannel == DesktopUpdateChannel.NIGHTLY,
                enabled = enabled && update.unstableEditable && !update.installing && update.progress == null,
                onCheckedChange = { controller.appUpdateSettings(settings.copy(unstable = it)) },
                testTag = "app-update-unstable",
            )
            val available = update.available
            val downloaded = update.downloaded
            SettingsRowDivider()
            UpdateContentRow {
                OutlinedButton({ controller.checkAppUpdate() }, enabled = enabled && !update.checking && !update.installing,
                    modifier = Modifier.testTag("app-update-check")) {
                    Text(if (update.checking) desktopText("update.checking") else desktopText("update.checkNow"))
                }
                if (available != null) {
                    Text(desktopText("update.available", available.version.text),
                        style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("app-update-available"))
                }
                Spacer(Modifier.weight(1f))
                // Android's about screen also opens the changelog from here; the page lists every published version.
                OutlinedButton({ controller.showChangelog() }, enabled = enabled && !update.installing,
                    modifier = Modifier.testTag("app-update-changelog")) { Text(AndroidStrings["changelog"]) }
            }
            // Android's UpdateDescription: the package size, then the release's own Markdown notes.
            if (available != null) {
                val release = available.available
                SettingsRowDivider()
                UpdateContentRow {
                    Text(desktopText("update.size", desktopCacheSize(available.sizeBytes)),
                        fontSize = 12.sp, color = Muted, modifier = Modifier.testTag("app-update-size"))
                    desktopReleaseDate(release.publishedAt)?.let { date ->
                        Text(desktopText("update.published", date), fontSize = 12.sp, color = Muted,
                            modifier = Modifier.testTag("app-update-published"))
                    }
                }
                if (release.notes.isNotBlank()) {
                    SettingsGroupRow {
                        Surface(shape = RoundedCornerShape(12.dp), tonalElevation = 1.dp,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)
                                .testTag("app-update-notes")) {
                            MarkdownText(release.notes,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState())
                                    .padding(12.dp))
                        }
                    }
                }
            }
            if (available != null && downloaded == null) {
                val progress = update.progress
                SettingsRowDivider()
                if (progress == null) {
                    UpdateContentRow {
                        OutlinedButton({ controller.downloadAppUpdate() }, enabled = enabled && !update.installing,
                            modifier = Modifier.testTag("app-update-download")) { Text(desktopText("update.download")) }
                    }
                } else {
                    UpdateContentColumn {
                        LinearProgressIndicator(progress = { progress.toFloat() }, modifier = Modifier.fillMaxWidth()
                            .testTag("app-update-progress"))
                        Text(desktopText("update.downloadingPercent", (progress * 100).toInt()), fontSize = 12.sp,
                            color = Muted)
                    }
                }
            }
            if (downloaded != null) {
                SettingsRowDivider()
                UpdateContentColumn {
                    Text(desktopText("update.downloaded", downloaded.release.version.text),
                        style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("app-update-downloaded"))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button({ controller.installAppUpdate(onExitRequest) }, enabled = enabled && update.supported,
                            modifier = Modifier.testTag("app-update-install")) { Text(desktopText("update.install")) }
                        OutlinedButton({ controller.discardAppUpdate() }, enabled = enabled && !update.installing,
                            modifier = Modifier.testTag("app-update-discard")) { Text(desktopText("update.discard")) }
                    }
                }
            }
            update.error?.let {
                SettingsRowDivider()
                UpdateContentColumn {
                    Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp,
                        modifier = Modifier.testTag("app-update-error"))
                }
            }
            SettingsRowDivider()
            SettingsSwitchRow(
                title = desktopText("update.autoCheck"),
                summary = desktopText("update.autoCheckDetail", UPDATE_CHECK_INTERVAL_HOURS.toInt()),
                checked = settings.autoCheck,
                enabled = enabled,
                onCheckedChange = { controller.appUpdateSettings(settings.copy(autoCheck = it)) },
                testTag = "app-update-auto-check",
            )
            SettingsRowDivider()
            SettingsSwitchRow(
                title = desktopText("update.autoDownload"),
                summary = desktopText("update.autoDownloadDetail"),
                checked = settings.autoDownload,
                enabled = enabled && settings.autoCheck,
                onCheckedChange = { controller.appUpdateSettings(settings.copy(autoDownload = it)) },
                testTag = "app-update-auto-download",
            )
            SettingsRowDivider()
            SettingsSwitchRow(
                title = desktopText("update.installOnExit"),
                summary = desktopText("update.installOnExitDetail"),
                checked = settings.installOnExit,
                enabled = enabled && settings.autoDownload,
                onCheckedChange = { controller.appUpdateSettings(settings.copy(installOnExit = it)) },
                testTag = "app-update-install-on-exit",
            )
        }
    }
}

/** A block of controls inside the update group, on the row rhythm every settings row uses. */
@Composable
private fun UpdateContentRow(content: @Composable RowScope.() -> Unit) {
    SettingsGroupRow {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            content = content,
        )
    }
}

@Composable
private fun UpdateContentColumn(content: @Composable ColumnScope.() -> Unit) {
    SettingsGroupRow {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            content = content,
        )
    }
}

/**
 * GitHub's `published_at` as a plain date, in the reader's own zone. A missing or unreadable stamp yields null rather
 * than a made-up day, and a payload that only looks like a date keeps its date part.
 */
internal fun desktopReleaseDate(publishedAt: String?): String? {
    val text = publishedAt?.trim().orEmpty()
    if (text.isEmpty()) return null
    return runCatching { java.time.OffsetDateTime.parse(text).toLocalDate().toString() }
        .recoverCatching {
            java.time.Instant.parse(text).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString()
        }
        .getOrElse { text.substringBefore('T').takeIf { it.isNotEmpty() } }
}
