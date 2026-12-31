package org.skepsun.kototoro.core.ui.settings

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import org.skepsun.kototoro.core.ui.text.uiString
import org.skepsun.kototoro.sourcescore.domain.SourceScorePendingUploadState

/**
 * The services page Android's `ServicesSettingsScreen` and desktop's `DesktopServicesPage` now share.
 *
 * Every row is a preference the host already stores; the shared page only projects the current values and forwards the
 * edits. Android's browse-tracking pair is nullable because Windows has no browse-tracking carousel yet — a switch that
 * gates nothing would be worse than a missing row — and its Discord door arrives as an optional action for the same
 * reason. The suggestions and statistics rows keep Android's "enabled"/"disabled" wording: when a switch is the only
 * value on the row, the row's summary says which way it is set.
 */
data class ServicesSettingsUiState(
    val suggestionsEnabled: Boolean,
    val relatedContent: Boolean,
    val statsEnabled: Boolean,
    val readingTimeEstimation: Boolean,
    val browseTracking: Boolean? = null,
    val browseMoreTracking: Boolean = false,
    /** Gap dividers in chapter lists; null on hosts whose chapter lists do not draw them, which hides the row. */
    val missingChapterIndicators: Boolean? = null,
    /** Community ratings and comments; null on hosts that do not have them yet, which hides the rows. */
    val community: CommunityServicesState? = null,
    /** Public source scores and local probe statistics; null on hosts that do not have them yet. */
    val sourceScore: SourceScoreServicesState? = null,
)

data class SourceScoreRegionOption(val id: String, val label: String)

data class SourceScoreServicesState(
    val downloadEnabled: Boolean,
    val adultEnabled: Boolean,
    val regionId: String,
    val regionLabel: String,
    val regionOptions: List<SourceScoreRegionOption> = emptyList(),
    val status: String? = null,
    val canClearLocalStats: Boolean = true,
    /** `source_score_upload`: voluntarily upload anonymous daily availability counts. */
    val uploadEnabled: Boolean = false,
    /** Upload/withdrawal summary shown under the upload switch when there is something to say. */
    val uploadStatus: String? = null,
    /** Today's UTC request counts, with the local-time range already formatted by the host. */
    val today: SourceScoreTodayUiState? = null,
    /** Settled pending upload counts after filters, local upload window and uploaded/discarded state. */
    val pending: SourceScorePendingUiState? = null,
    /** Earliest possible upload time in local time; not a guaranteed send time. */
    val firstUpload: SourceScoreFirstUploadUiState? = null,
    /** Last accepted upload time and the request count of its final truncated batch (null = old unknown). */
    val lastSuccess: SourceScoreLastSuccessUiState? = null,
)

data class SourceScoreTodayUiState(
    /** Device-local time range of the current UTC period, formatted by the host. */
    val localPeriod: String,
    val localRequests: Long,
    val shareableRequests: Long,
    val failed: Boolean = false,
)

data class SourceScorePendingUiState(
    val state: SourceScorePendingUploadState,
    val requests: Long = 0,
    val days: Int = 0,
    val settledDays: Int = 0,
)

data class SourceScoreFirstUploadUiState(
    /** Device-local formatted time. */
    val localTime: String,
    val passed: Boolean,
)

data class SourceScoreLastSuccessUiState(
    /** Device-local formatted time. */
    val localTime: String,
    /** Final accepted batch request count; null when older local state did not record it. */
    val requests: Long?,
)

data class CommunityServicesState(
    val enabled: Boolean,
    val nsfwRatings: Boolean,
    /** `community_share_sources`: name the source a rating or comment was made on. */
    val shareSources: Boolean = true,
)

/** Android's icons for the same rows; desktop passes none because its settings pages have no leading artwork. */
data class ServicesSettingsRowIcons(
    val suggestions: Painter? = null,
    val browseTracking: Painter? = null,
    val browseMoreTracking: Painter? = null,
    val relatedContent: Painter? = null,
    val stats: Painter? = null,
    val readingTime: Painter? = null,
    val discord: Painter? = null,
)

/** Android's extra door to the Discord RPC page; hosts without that screen leave it out. */
data class ServicesSettingsAction(
    val title: String,
    val summary: String?,
    val onClick: () -> Unit,
)

@Composable
fun ServicesSettingsContent(
    state: ServicesSettingsUiState,
    onSuggestionsClick: () -> Unit,
    onRelatedContentChange: (Boolean) -> Unit,
    onStatsClick: () -> Unit,
    onStatsEnabledChange: (Boolean) -> Unit,
    onReadingTimeChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    /** Space a floating top bar takes; the rows scroll beneath it. */
    contentPadding: PaddingValues = PaddingValues(0.dp),
    enabled: Boolean = true,
    icons: ServicesSettingsRowIcons = ServicesSettingsRowIcons(),
    onBrowseTrackingChange: (Boolean) -> Unit = {},
    onBrowseMoreTrackingChange: (Boolean) -> Unit = {},
    onMissingChapterIndicatorsChange: (Boolean) -> Unit = {},
    discordSettings: ServicesSettingsAction? = null,
    onCommunityChange: (Boolean) -> Unit = {},
    onCommunityNsfwChange: (Boolean) -> Unit = {},
    onCommunityShareSourcesChange: (Boolean) -> Unit = {},
    onCommunityRecoveryKeyClick: () -> Unit = {},
    onCommunityNicknameClick: (() -> Unit)? = null,
    onSourceScoreDownloadChange: (Boolean) -> Unit = {},
    onSourceScoreAdultChange: (Boolean) -> Unit = {},
    onSourceScoreRegionChange: (String) -> Unit = {},
    onSourceScoreClearStatsClick: () -> Unit = {},
    onSourceScoreUploadChange: (Boolean) -> Unit = {},
    onSourceScoreUploadPreviewClick: () -> Unit = {},
) {
    @Composable
    fun onOff(value: Boolean): String = if (value) uiString("enabled") else uiString("disabled")
    var showRegionDialog by remember { mutableStateOf(false) }
    val sourceScoreState = state.sourceScore
    if (showRegionDialog && sourceScoreState != null && sourceScoreState.regionOptions.isNotEmpty()) {
        PreferenceChoiceDialog(
            title = uiString("source_score_region"),
            selected = sourceScoreState.regionId,
            options = sourceScoreState.regionOptions.map { PreferenceChoice(it.id, it.label) },
            onSelect = onSourceScoreRegionChange,
            onDismiss = { showRegionDialog = false },
            enabled = enabled,
            tagPrefix = "services-source-score-region",
        )
    }
    Column(
        modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(contentPadding).testTag("services-settings-content"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SettingsSectionHeader(uiString("services"))
        SettingsGroup {
            SettingsValueRow(uiString("suggestions"), onOff(state.suggestionsEnabled), null, enabled,
                onSuggestionsClick, testTag = "services-suggestions",
                leadingIcon = icons.suggestions)
            if (state.browseTracking != null) {
                SettingsRowDivider()
                SettingsSwitchRow(uiString("browse_tracking_recommendations"),
                    uiString("browse_tracking_recommendations_summary"),
                    state.browseTracking, enabled, onBrowseTrackingChange,
                    testTag = "services-browse-tracking", leadingIcon = icons.browseTracking)
                if (state.browseTracking) {
                    SettingsRowDivider()
                    SettingsSwitchRow(uiString("browse_more_tracking_recommendations"),
                        uiString("browse_more_tracking_recommendations_summary"),
                        state.browseMoreTracking, enabled, onBrowseMoreTrackingChange,
                        testTag = "services-browse-more-tracking",
                        leadingIcon = icons.browseMoreTracking)
                }
            }
            SettingsRowDivider()
            SettingsSwitchRow(uiString("related_manga"), uiString("related_manga_summary"),
                state.relatedContent, enabled, onRelatedContentChange,
                testTag = "services-related-manga", leadingIcon = icons.relatedContent)
            if (state.missingChapterIndicators != null) {
                SettingsRowDivider()
                SettingsSwitchRow(uiString("missing_chapter_indicators"),
                    uiString("missing_chapter_indicators_summary"),
                    state.missingChapterIndicators, enabled, onMissingChapterIndicatorsChange,
                    testTag = "services-missing-chapters")
            }
            SettingsRowDivider()
            // Android's split preference: the label opens the statistics screen, the switch turns recording on or off.
            SettingsSplitSwitchRow(uiString("reading_stats"), onOff(state.statsEnabled),
                state.statsEnabled, enabled, onStatsClick, onStatsEnabledChange,
                testTag = "services-stats-open", switchTag = "services-stats-enabled",
                leadingIcon = icons.stats)
            SettingsRowDivider()
            SettingsSwitchRow(uiString("reading_time_estimation"),
                uiString("reading_time_estimation_summary"), state.readingTimeEstimation, enabled,
                onReadingTimeChange, testTag = "services-reading-time",
                leadingIcon = icons.readingTime)
            if (discordSettings != null) {
                SettingsRowDivider()
                SettingsValueRow(discordSettings.title, discordSettings.summary, null, enabled,
                    discordSettings.onClick, testTag = "services-discord",
                    leadingIcon = icons.discord)
            }
        }
        val sourceScore = state.sourceScore
        if (sourceScore != null) {
            SettingsSectionHeader(uiString("source_score"))
            SettingsGroup {
                SettingsSwitchRow(
                    uiString("source_score_download"),
                    uiString("source_score_download_summary"),
                    sourceScore.downloadEnabled,
                    enabled,
                    onSourceScoreDownloadChange,
                    testTag = "services-source-score-download",
                )
                SettingsRowDivider()
                SettingsSwitchRow(
                    uiString("source_score_adult"),
                    uiString("source_score_adult_summary"),
                    sourceScore.adultEnabled,
                    enabled && sourceScore.downloadEnabled,
                    onSourceScoreAdultChange,
                    testTag = "services-source-score-adult",
                )
                SettingsRowDivider()
                SettingsValueRow(
                    uiString("source_score_region"),
                    uiString("source_score_region_summary"),
                    sourceScore.regionLabel,
                    enabled && sourceScore.downloadEnabled,
                    { showRegionDialog = true },
                    testTag = "services-source-score-region",
                )
                SettingsRowDivider()
                SettingsGroupRow {
                    Column(
                        Modifier.fillMaxWidth()
                            .testTag("services-source-score-status")
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = uiString("source_score_status"),
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = sourceScore.status ?: uiString("source_score_status_not_downloaded"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                SettingsRowDivider()
                SettingsSwitchRow(
                    uiString("source_score_upload"),
                    uiString("source_score_upload_summary"),
                    sourceScore.uploadEnabled,
                    enabled,
                    onSourceScoreUploadChange,
                    testTag = "services-source-score-upload",
                )
                if (sourceScore.uploadStatus != null) {
                    SettingsRowDivider()
                    SettingsGroupRow {
                        Column(
                            Modifier.fillMaxWidth()
                                .testTag("services-source-score-upload-status")
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = uiString("source_score_upload_status"),
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = sourceScore.uploadStatus,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                sourceScore.today?.let { today ->
                    SettingsRowDivider()
                    SettingsGroupRow {
                        Column(
                            Modifier.fillMaxWidth()
                                .testTag("services-source-score-today")
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = uiString("source_score_today"),
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = if (today.failed) {
                                    uiString("source_score_today_error")
                                } else {
                                    uiString(
                                        "source_score_today_summary",
                                        today.localPeriod,
                                        today.localRequests,
                                        today.shareableRequests,
                                    )
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                sourceScore.pending?.let { pending ->
                    SettingsRowDivider()
                    val summary = when (pending.state) {
                        SourceScorePendingUploadState.DISABLED -> uiString("source_score_pending_disabled")
                        SourceScorePendingUploadState.UNSETTLED -> uiString("source_score_pending_unsettled")
                        SourceScorePendingUploadState.EMPTY -> uiString("source_score_pending_empty")
                        SourceScorePendingUploadState.PENDING -> uiString(
                            "source_score_pending_count",
                            pending.requests,
                            pending.days,
                            pending.settledDays,
                        )
                        SourceScorePendingUploadState.ERROR -> uiString("source_score_pending_error")
                    }
                    SettingsGroupRow {
                        Column(
                            Modifier.fillMaxWidth()
                                .testTag("services-source-score-pending")
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = uiString("source_score_pending"),
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = summary,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                sourceScore.firstUpload?.let { first ->
                    SettingsRowDivider()
                    SettingsGroupRow {
                        Column(
                            Modifier.fillMaxWidth()
                                .testTag("services-source-score-first-upload")
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = uiString("source_score_first_upload"),
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = if (first.passed) {
                                    uiString("source_score_first_upload_passed", first.localTime)
                                } else {
                                    uiString("source_score_first_upload_future", first.localTime)
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                sourceScore.lastSuccess?.let { last ->
                    SettingsRowDivider()
                    SettingsGroupRow {
                        Column(
                            Modifier.fillMaxWidth()
                                .testTag("services-source-score-last-success")
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = uiString("source_score_last_success"),
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = last.requests?.let { requests ->
                                    uiString("source_score_last_success_count", last.localTime, requests)
                                } ?: uiString("source_score_last_success_unknown", last.localTime),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                SettingsRowDivider()
                SettingsValueRow(
                    uiString("source_score_upload_view_pending"),
                    null,
                    null,
                    enabled,
                    onSourceScoreUploadPreviewClick,
                    testTag = "services-source-score-upload-preview",
                )
                SettingsRowDivider()
                SettingsValueRow(
                    uiString("source_score_clear_stats"),
                    uiString("source_score_clear_stats_summary"),
                    null,
                    enabled && sourceScore.canClearLocalStats,
                    onSourceScoreClearStatsClick,
                    testTag = "services-source-score-clear",
                )
            }
        }
        val community = state.community
        if (community != null) {
            SettingsSectionHeader(uiString("community"))
            SettingsGroup {
                // Turning it on asks first: the host shows what becomes public and sets up the identity.
                SettingsSwitchRow(uiString("community_enabled"), uiString("community_enabled_summary"),
                    community.enabled, enabled, onCommunityChange, testTag = "services-community")
                if (community.enabled) {
                    SettingsRowDivider()
                    SettingsSwitchRow(uiString("community_nsfw_ratings"), uiString("community_nsfw_ratings_summary"),
                        community.nsfwRatings, enabled, onCommunityNsfwChange, testTag = "services-community-nsfw")
                    SettingsRowDivider()
                    SettingsSwitchRow(uiString("community_share_sources"), uiString("community_share_sources_summary"),
                        community.shareSources, enabled, onCommunityShareSourcesChange,
                        testTag = "services-community-share-sources")
                    SettingsRowDivider()
                    SettingsValueRow(uiString("community_recovery_key"), uiString("community_recovery_key_summary"), null,
                        enabled, onCommunityRecoveryKeyClick, testTag = "services-community-recovery-key")
                    if (onCommunityNicknameClick != null) {
                        SettingsRowDivider()
                        SettingsValueRow(uiString("community_nickname"), uiString("community_nickname_summary"), null,
                            enabled, onCommunityNicknameClick, testTag = "services-community-nickname")
                    }
                }
            }
        }
    }
}
