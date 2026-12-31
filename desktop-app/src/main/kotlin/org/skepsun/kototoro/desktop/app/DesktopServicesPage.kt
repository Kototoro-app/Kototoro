package org.skepsun.kototoro.desktop.app

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.runtime.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import org.skepsun.kototoro.core.library.sourcescore.SourceScoreUploadPreview
import org.skepsun.kototoro.core.ui.settings.SourceScoreRegionOption
import org.skepsun.kototoro.core.ui.settings.SourceScoreServicesState
import org.skepsun.kototoro.core.ui.settings.SourceScoreFirstUploadUiState
import org.skepsun.kototoro.core.ui.settings.SourceScoreLastSuccessUiState
import org.skepsun.kototoro.core.ui.settings.SourceScorePendingUiState
import org.skepsun.kototoro.core.ui.settings.SourceScoreTodayUiState
import org.skepsun.kototoro.sourcescore.domain.SourceScorePendingUploadState
import org.skepsun.kototoro.sourcescore.domain.SourceScoreRegion
import java.util.Date
import org.skepsun.kototoro.community.ui.CommunitySettingsDialogs
import org.skepsun.kototoro.core.ui.settings.CommunityServicesState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import org.skepsun.kototoro.core.ui.buttons.OutlinedButton
import org.skepsun.kototoro.core.ui.settings.ServicesSettingsContent
import org.skepsun.kototoro.core.ui.settings.ServicesSettingsRowIcons
import org.skepsun.kototoro.core.ui.settings.ServicesSettingsUiState

/**
 * Desktop only projects the service switches and forwards the edits; the page itself comes from the shared
 * [ServicesSettingsContent].
 *
 * The rows follow Android's order: the recommendations entry, then 相关漫画 — which decides whether the details page
 * asks the source for related works — then 阅读统计 as a split row (the title opens the statistics screen while the
 * switch alone starts or stops recording), then 阅读时间估算, whose estimate the details page shows. Android's
 * browse-tracking pair, Discord RPC and their summaries have no Windows behaviour yet, so they are not drawn: a switch
 * that gates nothing would be worse than a missing row. The 社区 section and its onboarding, recovery-key and
 * nickname dialogs come from [DesktopCommunity].
 */
@Composable
internal fun DesktopServicesPage(controller: DesktopController, state: DesktopAppState) {
    val settings = state.services
    val scores = controller.session.scores.host
    val status by scores.state.collectAsState()
    val statistics by scores.statistics.collectAsState()
    val switches = status.settings
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf<ScoreDialog?>(null) }
    var message by remember { mutableStateOf("") }
    val active = !state.busy && !busy
    val regions = SourceScoreRegion.entries.map {
        SourceScoreRegionOption(it.name, AndroidStrings["source_score_region_${it.name.lowercase()}"])
    }
    fun runEdit(block: suspend () -> Boolean) {
        if (busy) return
        busy = true
        dialog = null
        scope.launch {
            try {
                if (!runCatching { block() }.getOrDefault(false)) {
                    message = AndroidStrings["source_score_error_storage"]
                    dialog = ScoreDialog.MESSAGE
                }
            } finally { busy = false }
        }
    }
    fun configure(download: Boolean = switches.download, adult: Boolean = switches.adult,
                  region: String = switches.region.name) = runEdit { scores.configure(download, adult, region) }
    fun date(at: Long) = java.text.DateFormat.getDateTimeInstance().format(Date(at))
    LaunchedEffect(scores) { scores.refreshStatistics() }
    val todayUi = SourceScoreTodayUiState(
        localPeriod = formatDesktopScoreLocalRange(statistics.today.startMillis, statistics.today.endMillis),
        localRequests = statistics.today.localRequests,
        shareableRequests = statistics.today.shareableRequests,
        failed = statistics.error != null,
    )
    val pendingUi = SourceScorePendingUiState(
        state = statistics.pending.state,
        requests = statistics.pending.requests,
        days = statistics.pending.days,
        settledDays = statistics.pending.settledDays,
    )
    val firstUploadUi = statistics.firstUploadAt
        ?.takeIf { statistics.uploadEnabled }
        ?.let {
            SourceScoreFirstUploadUiState(
                localTime = formatDesktopScoreLocalTime(it),
                passed = statistics.firstUploadAtPassed,
            )
        }
    val lastSuccessAt = statistics.lastUploadAt.takeIf { it > 0 } ?: status.lastUpload.takeIf { it > 0 }
    val lastSuccessUi = lastSuccessAt?.let {
        SourceScoreLastSuccessUiState(
            localTime = formatDesktopScoreLocalTime(it),
            requests = if (statistics.lastUploadAt > 0) statistics.lastUploadRequests else null,
        )
    }
    val scoreState = SourceScoreServicesState(
        downloadEnabled = switches.download,
        adultEnabled = switches.adult,
        regionId = switches.region.name,
        regionLabel = regions.first { it.id == switches.region.name }.label,
        regionOptions = regions,
        status = when {
            status.fetchError != null -> AndroidStrings["source_score_error_${status.fetchError?.name?.lowercase()}"]
            status.checkedAt > 0 -> AndroidStrings.format("source_score_status_checked", date(status.checkedAt))
            else -> AndroidStrings["source_score_status_not_downloaded"]
        },
        uploadEnabled = switches.upload,
        uploadStatus = when {
            status.remaining > 0 -> AndroidStrings.format("source_score_upload_status_withdrawing", status.remaining)
            status.uploadFailed -> AndroidStrings["source_score_error_http"]
            !switches.upload -> null
            status.lastUpload > 0 -> AndroidStrings.format("source_score_upload_status_last", date(status.lastUpload))
            else -> AndroidStrings["source_score_upload_status_waiting"]
        },
        today = todayUi,
        pending = pendingUi,
        firstUpload = firstUploadUi,
        lastSuccess = lastSuccessUi,
    )
    dialog?.let { current ->
        val dismiss = { dialog = null }
        AlertDialog(
            onDismissRequest = dismiss,
            title = { Text(AndroidStrings[when (current) {
                ScoreDialog.ENABLE -> "source_score_upload_explain_title"
                ScoreDialog.DISABLE -> "source_score_upload_disable_title"
                ScoreDialog.CLEAR -> "source_score_clear_stats"
                ScoreDialog.MESSAGE -> "source_score"
            }]) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    when (current) {
                        ScoreDialog.ENABLE -> listOf("fields", "private", "retention").forEach {
                            Text(AndroidStrings["source_score_upload_explain_$it"], Modifier.padding(bottom = 8.dp))
                        }
                        ScoreDialog.DISABLE -> Text(AndroidStrings["source_score_upload_disable_body"])
                        ScoreDialog.CLEAR -> Text(AndroidStrings["source_score_clear_stats_summary"])
                        ScoreDialog.MESSAGE -> Text(message)
                    }
                }
            },
            confirmButton = {
                when (current) {
                    ScoreDialog.ENABLE -> TextButton({ runEdit { scores.setUpload(true, false) } }) {
                        Text(AndroidStrings["source_score_upload_enable"])
                    }
                    ScoreDialog.DISABLE -> Column {
                        TextButton({ runEdit { scores.setUpload(false, true) } }) {
                            Text(AndroidStrings["source_score_upload_disable_withdraw"])
                        }
                        TextButton({ runEdit { scores.setUpload(false, false) } }) {
                            Text(AndroidStrings["source_score_upload_disable_only"])
                        }
                    }
                    ScoreDialog.CLEAR -> TextButton({ runEdit { scores.clear() } }) {
                        Text(AndroidStrings["source_score_clear_stats"])
                    }
                    ScoreDialog.MESSAGE -> TextButton(dismiss) { Text(AndroidStrings["close"]) }
                }
            },
            dismissButton = {
                if (current != ScoreDialog.MESSAGE) TextButton(dismiss) { Text(AndroidStrings["cancel"]) }
            },
        )
    }
    Column(Modifier.widthIn(max = 760.dp).fillMaxWidth()) {
        ServicesSettingsContent(
            contentPadding = androidx.compose.foundation.layout.PaddingValues(top = LocalDesktopTopInset.current),
            state = ServicesSettingsUiState(
                suggestionsEnabled = state.suggestionSettings.enabled,
                relatedContent = settings.relatedContent,
                statsEnabled = settings.statsEnabled,
                readingTimeEstimation = settings.readingTimeEstimation,
                sourceScore = scoreState,
                community = CommunityServicesState(settings.communityEnabled, settings.communityNsfwRatings,
                    settings.communityShareSources),
            ),
            onSuggestionsClick = { controller.showRecommendations() },
            onRelatedContentChange = { controller.servicesSettings(settings.copy(relatedContent = it)) },
            onStatsClick = { controller.showReadingStats() },
            onStatsEnabledChange = { controller.servicesSettings(settings.copy(statsEnabled = it)) },
            onReadingTimeChange = { controller.servicesSettings(settings.copy(readingTimeEstimation = it)) },
            enabled = active,
            // Windows had Android's suggestion artwork on this row before the page was shared; keep it.
            icons = ServicesSettingsRowIcons(suggestions = painterResource("icons/ic_suggestion.svg")),
            onSourceScoreDownloadChange = { configure(download = it) },
            onSourceScoreAdultChange = { configure(adult = it) },
            onSourceScoreRegionChange = { configure(region = it) },
            onSourceScoreClearStatsClick = { dialog = ScoreDialog.CLEAR },
            onSourceScoreUploadChange = {
                dialog = when {
                    !it -> ScoreDialog.DISABLE
                    status.remaining == 0 -> ScoreDialog.ENABLE
                    else -> {
                        message = AndroidStrings.format("source_score_upload_withdraw_pending_body", status.remaining)
                        ScoreDialog.MESSAGE
                    }
                }
            },
            onSourceScoreUploadPreviewClick = {
                runEdit {
                    message = when (val result = scores.preview()) {
                        is SourceScoreUploadPreview.Ready -> result.body
                        is SourceScoreUploadPreview.TransientError -> AndroidStrings["source_score_upload_preview_error"]
                        SourceScoreUploadPreview.Empty -> {
                            scores.refreshStatistics()
                            val stats = scores.statistics.value
                            when (stats.pending.state) {
                                SourceScorePendingUploadState.DISABLED ->
                                    AndroidStrings["source_score_upload_preview_disabled"]
                                SourceScorePendingUploadState.UNSETTLED -> when {
                                    stats.firstUploadAt == null ->
                                        AndroidStrings["source_score_upload_preview_unsettled_no_time"]
                                    stats.firstUploadAtPassed -> AndroidStrings.format(
                                        "source_score_upload_preview_unsettled_passed",
                                        formatDesktopScoreLocalTime(stats.firstUploadAt!!),
                                    )
                                    else -> AndroidStrings.format(
                                        "source_score_upload_preview_unsettled",
                                        formatDesktopScoreLocalTime(stats.firstUploadAt!!),
                                    )
                                }
                                SourceScorePendingUploadState.ERROR ->
                                    AndroidStrings["source_score_upload_preview_error"]
                                else -> AndroidStrings["source_score_upload_preview_empty_settled"]
                            }
                        }
                    }
                    dialog = ScoreDialog.MESSAGE
                    true
                }
            },
            onCommunityChange = controller.community::setEnabled,
            onCommunityNsfwChange = controller.community::setNsfwRatings,
            onCommunityShareSourcesChange = { controller.servicesSettings(settings.copy(communityShareSources = it)) },
            onCommunityRecoveryKeyClick = controller.community::showRecoveryKey,
            onCommunityNicknameClick = controller.community::showNickname,
        )
        val notice = controller.community.notice.collectAsState().value
        if (notice != null) {
            Text(notice, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = 8.dp).testTag("services-community-notice"))
            LaunchedEffect(notice) {
                delay(4_000)
                controller.community.clearNotice()
            }
        }
    }
    CommunitySettingsDialogs(controller.community.dialog.collectAsState().value, controller.community.dialogActions)
}

private enum class ScoreDialog { ENABLE, DISABLE, CLEAR, MESSAGE }

private fun formatDesktopScoreLocalTime(at: Long): String =
    java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT)
        .format(Date(at))

private fun formatDesktopScoreLocalRange(startAt: Long, endAt: Long): String {
    val format = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT)
    return "${format.format(Date(startAt))} – ${format.format(Date(endAt))}"
}
