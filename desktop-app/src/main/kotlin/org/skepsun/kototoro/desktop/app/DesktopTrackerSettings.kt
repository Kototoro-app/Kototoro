package org.skepsun.kototoro.desktop.app

import org.skepsun.kototoro.tracking.domain.TrackingTitleLanguage
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import org.skepsun.kototoro.core.ui.settings.SettingsGroup
import org.skepsun.kototoro.core.ui.settings.SettingsRowDivider
import org.skepsun.kototoro.core.ui.settings.SettingsSectionHeader
import org.skepsun.kototoro.core.ui.settings.SettingsSwitchRow
import org.skepsun.kototoro.core.ui.settings.SettingsValueRow
import org.skepsun.kototoro.settings.compose.SettingsSwitchPreference

/**
 * Android's update preferences: a switch for checking new chapters and a choice of how often to check. The frequency
 * used to be a row of chips; Android edits it through a choice dialog like every other single-value preference.
 */
@Composable
internal fun DesktopTrackerSettings(controller: DesktopController, state: DesktopAppState, enabled: Boolean) {
    val tracker = state.trackerSettings
    val twoWayProgress by controller.trackerProgressSettings.enabled.collectAsState()
    val language by controller.trackerProgressSettings.titleLanguage.collectAsState()
    var choosingLanguage by remember { mutableStateOf(false) }
    val titleOptions = TrackingTitleLanguage.entries.map { mode ->
        AndroidStrings["tracker_title_" + if (mode == TrackingTitleLanguage.ENGLISH) "en" else if (mode == TrackingTitleLanguage.CHINESE) "zh" else mode.key] to mode.key
    }
    val frequencies = desktopTrackerFrequencies()
    val active = enabled && tracker.enabled
    var choosingFrequency by remember { mutableStateOf(false) }
    Column(Modifier.widthIn(max = 760.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SettingsGroup {
            SettingsValueRow(AndroidStrings["tracker_title_language"], AndroidStrings["tracker_title_fallback"],
                titleOptions.first { it.second == language.key }.first, enabled, { choosingLanguage = true },
                testTag = "settings-tracker-title-language")
            SettingsRowDivider()
            SettingsSwitchRow(
                AndroidStrings["tracker_two_way_progress_experimental"],
                AndroidStrings["tracker_two_way_progress_experimental_summary"],
                twoWayProgress, enabled, controller.trackerProgressSettings::setEnabled,
                testTag = "settings-tracker-two-way-progress",
            )
        }
        controller.progressTrackerAccounts.forEach { account ->
            key(account.site) { DesktopAniListSettings(account, enabled) }
        }

        SettingsSectionHeader(desktopText("settings.updates"))
        SettingsGroup {
            SettingsSwitchRow(desktopText("settings.checkNewChapters"), desktopText("settings.checkNewChaptersDetail"),
                tracker.enabled, enabled, { controller.trackerSettings(tracker.copy(enabled = it)) },
                testTag = "settings-tracker-enabled")
            SettingsRowDivider()
            SettingsValueRow(desktopText("settings.checkFrequency"), null,
                frequencies.firstOrNull { it.first == tracker.frequency }?.second, active,
                { choosingFrequency = true }, testTag = "settings-tracker-frequency")
            SettingsRowDivider()
            Box(Modifier.testTag("settings-tracker-skip-completed")) {
                SettingsSwitchPreference(
                    title = AndroidStrings["tracker_skip_completed"], checked = tracker.skipCompleted,
                    summary = AndroidStrings["tracker_skip_completed_summary"], enabled = active,
                    onCheckedChange = { controller.trackerSettings(tracker.copy(skipCompleted = it)) },
                )
            }
            SettingsRowDivider()
            Box(Modifier.testTag("settings-tracker-mark-duplicates-read")) {
                SettingsSwitchPreference(
                    title = AndroidStrings["tracker_mark_duplicates_read"], checked = tracker.markDuplicatesRead,
                    summary = AndroidStrings["tracker_mark_duplicates_read_summary"], enabled = active,
                    onCheckedChange = { controller.trackerSettings(tracker.copy(markDuplicatesRead = it)) },
                )
            }
        }
    }
    if (choosingLanguage) {
        DesktopChoiceSettingsDialog(AndroidStrings["tracker_title_language"], AndroidStrings["tracker_title_fallback"],
            bodyTag = "settings-tracker-title-dialog", optionTagPrefix = "settings-tracker-title", options = titleOptions,
            selected = language.key, enabled = enabled, onPick = { controller.trackerProgressSettings.setTitleLanguage(TrackingTitleLanguage.fromKey(it)) },
            onDismiss = { choosingLanguage = false })
    }
    if (choosingFrequency) {
        DesktopChoiceSettingsDialog(
            title = desktopText("settings.checkFrequency"), summary = null, bodyTag = "settings-tracker-dialog",
            optionTagPrefix = "settings-tracker-frequency",
            options = frequencies.map { (value, label) -> label to value.toString() },
            selected = tracker.frequency.toString(), enabled = active,
            onPick = { controller.trackerSettings(tracker.copy(frequency = it.toFloat())) },
            onDismiss = { choosingFrequency = false },
        )
    }
}
