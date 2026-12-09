package org.skepsun.kototoro.settings.compose

import org.skepsun.kototoro.core.ui.settings.SettingsSearchLazyReveal
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.prefs.TrackerDownloadStrategy
import org.skepsun.kototoro.core.ui.compose.KototoroSnackbarHost
import androidx.compose.ui.res.pluralStringResource
import org.skepsun.kototoro.settings.tracker.WebhookTestState
import org.skepsun.kototoro.tracker.domain.PERSISTENT_FAILURE_COUNT

data class TrackerSettingsUiState(
    val isTrackerEnabled: Boolean,
    val isTrackerWifiOnly: Boolean,
    val trackerFrequencyFactor: Float,
    val trackSources: Set<String>,
    val isTrackerSkipCompleted: Boolean,
    val isTrackerSkipNotStarted: Boolean = false,
    val isTrackerSkipUnread: Boolean = false,
    val isTrackerMarkDuplicatesRead: Boolean,
    /** Tracked works that keep failing their checks; their row opens the check log. */
    val failingCount: Int = 0,
    val categoriesSummary: String,
    val isCategoriesEnabled: Boolean,
    val notificationsSummary: String,
    val trackerDownloadStrategy: TrackerDownloadStrategy,
    val isDozeIgnoreVisible: Boolean,
    val isTrackerWebhookEnabled: Boolean = false,
    val trackerWebhookUrl: String = "",
    val isTrackerWebhookUrlInvalid: Boolean = false,
    val webhookTestState: WebhookTestState = WebhookTestState.Idle,
)

@Composable
fun TrackerSettingsScreen(
    trackingTitle: String,
    debugTitle: String,
    state: TrackerSettingsUiState,
    snackbarHostState: SnackbarHostState,
    frequencyOptions: List<SettingsChoiceOption<Float>>,
    trackSourcesOptions: List<SettingsChoiceOption<String>>,
    downloadStrategyOptions: List<SettingsChoiceOption<TrackerDownloadStrategy>>,
    emptyTrackSourcesText: String,
    onTrackerEnabledChange: (Boolean) -> Unit,
    onTrackerWifiOnlyChange: (Boolean) -> Unit,
    onTrackerFrequencyChange: (Float) -> Unit,
    onTrackSourcesChange: (Set<String>) -> Unit,
    onTrackerSkipCompletedChange: (Boolean) -> Unit,
    onTrackerSkipNotStartedChange: (Boolean) -> Unit,
    onTrackerSkipUnreadChange: (Boolean) -> Unit,
    onTrackerMarkDuplicatesReadChange: (Boolean) -> Unit,
    onTrackCategoriesClick: () -> Unit,
    onNotificationsSettingsClick: () -> Unit,
    onTrackerDownloadStrategyChange: (TrackerDownloadStrategy) -> Unit,
    onTrackerDebugClick: () -> Unit,
    onIgnoreDozeClick: () -> Unit,
    onTrackerWarningClick: () -> Unit,
    onTrackerWebhookEnabledChange: (Boolean) -> Unit,
    onTrackerWebhookUrlChange: (String) -> Unit,
    onTrackerWebhookSendTestClick: () -> Unit,
) {
    Scaffold(
        snackbarHost = {
            KototoroSnackbarHost(hostState = snackbarHostState)
        },
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
    ) { innerPadding ->
        val listState = rememberSaveable(saver = LazyListState.Saver) { LazyListState(0, 0) }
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
            item(key = "tracking") {
                SettingsPreferenceGroup(title = trackingTitle) {
                    item {
                        SettingsSwitchPreference(
                            title = stringResource(R.string.check_new_chapters_title),
                            iconRes = R.drawable.ic_updated,
                            checked = state.isTrackerEnabled,
                            onCheckedChange = onTrackerEnabledChange,
                        )
                    }
                    item {
                        SettingsSwitchPreference(
                            title = stringResource(R.string.only_using_wifi),
                            iconRes = R.drawable.ic_wifi,
                            checked = state.isTrackerWifiOnly,
                            summary = stringResource(R.string.tracker_wifi_only_summary),
                            enabled = state.isTrackerEnabled,
                            onCheckedChange = onTrackerWifiOnlyChange,
                        )
                    }
                    item {
                        SettingsChoicePreference(
                            title = stringResource(R.string.frequency_of_check),
                            iconRes = R.drawable.ic_schedule,
                            value = state.trackerFrequencyFactor,
                            options = frequencyOptions,
                            enabled = state.isTrackerEnabled,
                            onValueChange = onTrackerFrequencyChange,
                        )
                    }
                    item {
                        SettingsMultiChoicePreference(
                            title = stringResource(R.string.track_sources),
                            iconRes = R.drawable.ic_manga_source,
                            values = state.trackSources,
                            options = trackSourcesOptions,
                            emptySelectionText = emptyTrackSourcesText,
                            enabled = state.isTrackerEnabled,
                            onValueChange = onTrackSourcesChange,
                        )
                    }
                    item {
                        SettingsSwitchPreference(
                            title = stringResource(R.string.tracker_skip_completed),
                            iconRes = R.drawable.ic_check,
                            checked = state.isTrackerSkipCompleted,
                            summary = stringResource(R.string.tracker_skip_completed_summary),
                            enabled = state.isTrackerEnabled,
                            onCheckedChange = onTrackerSkipCompletedChange,
                        )
                    }
                    item {
                        SettingsSwitchPreference(
                            title = stringResource(R.string.tracker_skip_not_started),
                            iconRes = R.drawable.ic_check,
                            checked = state.isTrackerSkipNotStarted,
                            summary = stringResource(R.string.tracker_skip_not_started_summary),
                            enabled = state.isTrackerEnabled,
                            onCheckedChange = onTrackerSkipNotStartedChange,
                        )
                    }
                    item {
                        SettingsSwitchPreference(
                            title = stringResource(R.string.tracker_skip_unread),
                            iconRes = R.drawable.ic_check,
                            checked = state.isTrackerSkipUnread,
                            summary = stringResource(R.string.tracker_skip_unread_summary),
                            enabled = state.isTrackerEnabled,
                            onCheckedChange = onTrackerSkipUnreadChange,
                        )
                    }
                    item {
                        SettingsSwitchPreference(
                            title = stringResource(R.string.tracker_mark_duplicates_read),
                            iconRes = R.drawable.ic_check,
                            checked = state.isTrackerMarkDuplicatesRead,
                            summary = stringResource(R.string.tracker_mark_duplicates_read_summary),
                            enabled = state.isTrackerEnabled,
                            onCheckedChange = onTrackerMarkDuplicatesReadChange,
                        )
                    }
                    item {
                        SettingsActionPreference(
                            title = stringResource(R.string.favourites_categories),
                            iconRes = R.drawable.ic_select_group,
                            summary = state.categoriesSummary,
                            enabled = state.isCategoriesEnabled,
                            onClick = onTrackCategoriesClick,
                        )
                    }
                    item {
                        SettingsActionPreference(
                            title = stringResource(R.string.notifications_settings),
                            iconRes = R.drawable.ic_notification,
                            summary = state.notificationsSummary,
                            enabled = state.isTrackerEnabled,
                            onClick = onNotificationsSettingsClick,
                        )
                    }
                    item {
                        SettingsChoicePreference(
                            title = stringResource(R.string.download_new_chapters),
                            iconRes = R.drawable.ic_download,
                            value = state.trackerDownloadStrategy,
                            options = downloadStrategyOptions,
                            enabled = state.isTrackerEnabled,
                            onValueChange = onTrackerDownloadStrategyChange,
                        )
                    }
                }
            }
            item(key = "webhook") {
                SettingsPreferenceGroup(title = stringResource(R.string.tracker_webhook_group_title)) {
                    item {
                        SettingsSwitchPreference(
                            title = stringResource(R.string.tracker_webhook_title),
                            iconRes = R.drawable.ic_notification,
                            checked = state.isTrackerWebhookEnabled,
                            summary = stringResource(R.string.tracker_webhook_summary),
                            enabled = state.isTrackerEnabled,
                            onCheckedChange = onTrackerWebhookEnabledChange,
                        )
                    }
                    item {
                        SettingsTextInputPreference(
                            title = stringResource(R.string.tracker_webhook_url),
                            value = state.trackerWebhookUrl,
                            summary = if (state.isTrackerWebhookUrlInvalid) {
                                stringResource(R.string.tracker_webhook_url_invalid)
                            } else {
                                stringResource(R.string.tracker_webhook_url_summary)
                            },
                            placeholder = "https://discord.com/api/webhooks/",
                            enabled = state.isTrackerEnabled && state.isTrackerWebhookEnabled,
                            onValueChange = onTrackerWebhookUrlChange,
                        )
                    }
                    item {
                        SettingsActionPreference(
                            title = stringResource(R.string.tracker_webhook_send_test),
                            iconRes = R.drawable.ic_send,
                            summary = when (val test = state.webhookTestState) {
                                WebhookTestState.Idle -> stringResource(R.string.tracker_webhook_send_test_summary)
                                WebhookTestState.Sending -> stringResource(R.string.tracker_webhook_test_sending)
                                WebhookTestState.Success -> stringResource(R.string.tracker_webhook_test_success)
                                WebhookTestState.InvalidUrl -> stringResource(R.string.tracker_webhook_url_invalid)
                                WebhookTestState.NetworkError -> stringResource(R.string.tracker_webhook_test_network_error)
                                is WebhookTestState.HttpError -> stringResource(
                                    R.string.tracker_webhook_test_http_error,
                                    test.code,
                                )
                            },
                            enabled = state.isTrackerEnabled &&
                                state.isTrackerWebhookEnabled &&
                                state.trackerWebhookUrl.isNotBlank() &&
                                !state.isTrackerWebhookUrlInvalid &&
                                state.webhookTestState != WebhookTestState.Sending,
                            onClick = onTrackerWebhookSendTestClick,
                        )
                    }
                }
            }
            item(key = "debug") {
                SettingsPreferenceGroup(title = debugTitle) {
                    if (state.failingCount > 0) {
                        item {
                            SettingsActionPreference(
                                title = stringResource(R.string.tracker_failing_titles),
                                iconRes = R.drawable.ic_alert_outline,
                                summary = pluralStringResource(
                                    R.plurals.tracker_failing_titles_summary,
                                    state.failingCount,
                                    state.failingCount,
                                    PERSISTENT_FAILURE_COUNT,
                                ),
                                enabled = state.isTrackerEnabled,
                                onClick = onTrackerDebugClick,
                            )
                        }
                    }
                    item {
                        SettingsActionPreference(
                            title = stringResource(R.string.tracker_debug_info),
                            iconRes = R.drawable.ic_code,
                            summary = stringResource(R.string.tracker_debug_info_summary),
                            enabled = state.isTrackerEnabled,
                            onClick = onTrackerDebugClick,
                        )
                    }
                    if (state.isDozeIgnoreVisible) {
                        item {
                            SettingsActionPreference(
                                title = stringResource(R.string.disable_battery_optimization),
                                iconRes = R.drawable.ic_battery_outline,
                                summary = stringResource(R.string.disable_battery_optimization_summary),
                                enabled = state.isTrackerEnabled,
                                onClick = onIgnoreDozeClick,
                            )
                        }
                    }
                    item {
                        SettingsActionPreference(
                            title = stringResource(R.string.read_more),
                            summary = stringResource(R.string.tracker_warning),
                            iconRes = R.drawable.ic_info_outline,
                            onClick = onTrackerWarningClick,
                        )
                    }
                }
            }
        }
    }
}
