package org.skepsun.kototoro.settings

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import org.skepsun.kototoro.R
import org.skepsun.kototoro.community.ui.CommunityDialogActions
import org.skepsun.kototoro.community.ui.CommunitySettingsDialogs
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import org.skepsun.kototoro.community.ui.CommunitySettingsViewModel
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.observeAsState
import org.skepsun.kototoro.core.ui.settings.CommunityServicesState
import org.skepsun.kototoro.core.ui.settings.ServicesSettingsUiState
import org.skepsun.kototoro.core.ui.settings.SourceScoreFirstUploadUiState
import org.skepsun.kototoro.core.ui.settings.SourceScoreLastSuccessUiState
import org.skepsun.kototoro.core.ui.settings.SourceScorePendingUiState
import org.skepsun.kototoro.core.ui.settings.SourceScoreRegionOption
import org.skepsun.kototoro.core.ui.settings.SourceScoreServicesState
import org.skepsun.kototoro.core.ui.settings.SourceScoreTodayUiState
import org.skepsun.kototoro.sourcescore.domain.SourceScoreRegion
import org.skepsun.kototoro.sourcescore.domain.SourceScoreSyncError
import org.skepsun.kototoro.sourcescore.SourceScoreUploadError
import java.text.DateFormat
import java.util.Date
import org.skepsun.kototoro.settings.compose.ServicesSettingsScreen

@Composable
fun ServicesSettingsRoute(
    settings: AppSettings,
    onSuggestionsClick: () -> Unit,
    onStatsClick: () -> Unit,
    onDiscordSettingsClick: () -> Unit,
) {
    val suggestionsEnabled = settings.observeAsState(AppSettings.KEY_SUGGESTIONS) { isSuggestionsEnabled }.value
    val isBrowseTrackingRecommendationsEnabled =
        settings.observeAsState(AppSettings.KEY_BROWSE_TRACKING_RECOMMENDATIONS) { isBrowseTrackingRecommendationsEnabled }.value
    val isBrowseMoreTrackingRecommendationsEnabled =
        settings.observeAsState(AppSettings.KEY_BROWSE_MORE_TRACKING_RECOMMENDATIONS) {
            isBrowseMoreTrackingRecommendationsEnabled
        }.value
    val isRelatedContentEnabled =
        settings.observeAsState(AppSettings.KEY_RELATED_MANGA) { isRelatedContentEnabled }.value
    val isMissingChapterIndicatorsEnabled =
        settings.observeAsState(AppSettings.KEY_MISSING_CHAPTER_INDICATORS) { isMissingChapterIndicatorsEnabled }.value
    val isStatsEnabled = settings.observeAsState(AppSettings.KEY_STATS_ENABLED) { isStatsEnabled }.value
    val isReadingTimeEstimationEnabled =
        settings.observeAsState(AppSettings.KEY_READING_TIME) { isReadingTimeEstimationEnabled }.value
    val isCommunityEnabled = settings.observeAsState(AppSettings.KEY_COMMUNITY_ENABLED) { isCommunityEnabled }.value
    val isCommunityNsfwEnabled =
        settings.observeAsState(AppSettings.KEY_COMMUNITY_NSFW) { isCommunityNsfwRatingEnabled }.value
    val snackbarHostState = remember { SnackbarHostState() }
    val isCommunityShareSources =
        settings.observeAsState(AppSettings.KEY_COMMUNITY_SHARE_SOURCES) { isCommunityShareSourcesEnabled }.value
    val isSourceScoreDownloadEnabled =
        settings.observeAsState(AppSettings.KEY_SOURCE_SCORE_DOWNLOAD) { isSourceScoreDownloadEnabled }.value
    val isSourceScoreAdultEnabled =
        settings.observeAsState(AppSettings.KEY_SOURCE_SCORE_ADULT) { isSourceScoreAdultEnabled }.value
    val sourceScoreRegion =
        settings.observeAsState(AppSettings.KEY_SOURCE_SCORE_REGION) { sourceScoreRegion }.value
    val isSourceScoreUploadEnabled =
        settings.observeAsState(AppSettings.KEY_SOURCE_SCORE_UPLOAD) { isSourceScoreUploadEnabled }.value
    val sourceScoreViewModel = hiltViewModel<SourceScoreSettingsViewModel>()
    val sourceScoreSyncState = sourceScoreViewModel.syncState.collectAsStateWithLifecycle().value
    val sourceScoreUploadState = sourceScoreViewModel.uploadState.collectAsStateWithLifecycle().value
    val sourceScoreUploadDialog = sourceScoreViewModel.dialog.collectAsStateWithLifecycle().value
    val sourceScoreUploadError = sourceScoreViewModel.uploadError.collectAsStateWithLifecycle().value
    val sourceScoreStatistics = sourceScoreViewModel.statistics.collectAsStateWithLifecycle().value
    val communityViewModel = hiltViewModel<CommunitySettingsViewModel>()
    val communityDialog = communityViewModel.dialog.collectAsStateWithLifecycle().value
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { sourceScoreViewModel.onPageOpened() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { sourceScoreViewModel.onPageResumed() }
    LaunchedEffect(sourceScoreViewModel) {
        // Clearing the counts is the only thing on this page that reports an error.
        sourceScoreViewModel.onError.collect { event ->
            event?.consume { snackbarHostState.showSnackbar(context.getString(R.string.source_score_clear_stats_failed)) }
        }
    }
    LaunchedEffect(sourceScoreUploadError) {
        val error = sourceScoreUploadError ?: return@LaunchedEffect
        val messageRes = when (error) {
            SourceScoreUploadError.ENABLE_NOT_SAVED -> R.string.source_score_upload_error_enable_failed
            SourceScoreUploadError.DISABLE_NOT_SAVED -> R.string.source_score_upload_error_disable_failed
            SourceScoreUploadError.WITHDRAW_NOT_SAVED -> R.string.source_score_upload_error_withdraw_failed
        }
        snackbarHostState.showSnackbar(context.getString(messageRes))
        sourceScoreViewModel.dismissUploadError()
    }
    val regionLabels = SourceScoreRegion.entries.associateWith { region ->
        stringResource(
            when (region) {
                SourceScoreRegion.GLOBAL -> R.string.source_score_region_global
                SourceScoreRegion.CN -> R.string.source_score_region_cn
                SourceScoreRegion.APAC -> R.string.source_score_region_apac
                SourceScoreRegion.SOUTH_ASIA -> R.string.source_score_region_south_asia
                SourceScoreRegion.MENA -> R.string.source_score_region_mena
                SourceScoreRegion.AFRICA -> R.string.source_score_region_africa
                SourceScoreRegion.EU -> R.string.source_score_region_eu
                SourceScoreRegion.NA -> R.string.source_score_region_na
                SourceScoreRegion.LATAM -> R.string.source_score_region_latam
                SourceScoreRegion.OTHER -> R.string.source_score_region_other
            },
        )
    }
    val sourceScoreStatus = remember(sourceScoreSyncState, regionLabels) {
        buildList {
            val format = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
            if (sourceScoreSyncState.generatedAt > 0) {
                add(context.getString(R.string.source_score_status_snapshot, format.format(Date(sourceScoreSyncState.generatedAt * 1000L))))
            } else {
                add(context.getString(R.string.source_score_status_not_downloaded))
            }
            if (sourceScoreSyncState.checkedAt > 0) {
                add(context.getString(R.string.source_score_status_checked, format.format(Date(sourceScoreSyncState.checkedAt))))
            }
            sourceScoreSyncState.lastError?.let { error ->
                add(context.getString(R.string.source_score_status_error, context.getString(error.labelRes())))
            }
        }.joinToString(" · ")
    }
    val sourceScoreUploadStatus = remember(isSourceScoreUploadEnabled, sourceScoreUploadState) {
        formatSourceScoreUploadStatus(
            context = context,
            enabled = isSourceScoreUploadEnabled,
            state = sourceScoreUploadState,
        )
    }
    val sourceScoreTodayUi = remember(sourceScoreStatistics) {
        SourceScoreTodayUiState(
            localPeriod = formatSourceScoreLocalRange(
                sourceScoreStatistics.today.startMillis,
                sourceScoreStatistics.today.endMillis,
            ),
            localRequests = sourceScoreStatistics.today.localRequests,
            shareableRequests = sourceScoreStatistics.today.shareableRequests,
            failed = sourceScoreStatistics.error != null,
        )
    }
    val sourceScorePendingUi = remember(sourceScoreStatistics) {
        SourceScorePendingUiState(
            state = sourceScoreStatistics.pending.state,
            requests = sourceScoreStatistics.pending.requests,
            days = sourceScoreStatistics.pending.days,
            settledDays = sourceScoreStatistics.pending.settledDays,
        )
    }
    val sourceScoreFirstUploadUi = remember(sourceScoreStatistics) {
        sourceScoreStatistics.firstUploadAt
            ?.takeIf { sourceScoreStatistics.uploadEnabled }
            ?.let {
                SourceScoreFirstUploadUiState(
                    localTime = formatSourceScoreLocalTime(it),
                    passed = sourceScoreStatistics.firstUploadAtPassed,
                )
            }
    }
    val sourceScoreLastSuccessUi = remember(sourceScoreStatistics) {
        sourceScoreStatistics.lastUploadAt
            .takeIf { it > 0 }
            ?.let {
                SourceScoreLastSuccessUiState(
                    localTime = formatSourceScoreLocalTime(it),
                    requests = sourceScoreStatistics.lastUploadRequests,
                )
            }
    }

    ServicesSettingsScreen(
        state = ServicesSettingsUiState(
            suggestionsEnabled = suggestionsEnabled,
            relatedContent = isRelatedContentEnabled,
            missingChapterIndicators = isMissingChapterIndicatorsEnabled,
            statsEnabled = isStatsEnabled,
            readingTimeEstimation = isReadingTimeEstimationEnabled,
            browseTracking = isBrowseTrackingRecommendationsEnabled,
            browseMoreTracking = isBrowseMoreTrackingRecommendationsEnabled,
            community = CommunityServicesState(isCommunityEnabled, isCommunityNsfwEnabled, isCommunityShareSources),
            sourceScore = SourceScoreServicesState(
                downloadEnabled = isSourceScoreDownloadEnabled,
                adultEnabled = isSourceScoreAdultEnabled,
                regionId = sourceScoreRegion.name,
                regionLabel = regionLabels.getValue(sourceScoreRegion),
                regionOptions = SourceScoreRegion.entries.map { SourceScoreRegionOption(it.name, regionLabels.getValue(it)) },
                status = sourceScoreStatus,
                uploadEnabled = isSourceScoreUploadEnabled,
                uploadStatus = sourceScoreUploadStatus,
                today = sourceScoreTodayUi,
                pending = sourceScorePendingUi,
                firstUpload = sourceScoreFirstUploadUi,
                lastSuccess = sourceScoreLastSuccessUi,
            ),
        ),
        snackbarHostState = snackbarHostState,
        onSuggestionsClick = onSuggestionsClick,
        onBrowseTrackingRecommendationsChange = { settings.isBrowseTrackingRecommendationsEnabled = it },
        onBrowseMoreTrackingRecommendationsChange = { settings.isBrowseMoreTrackingRecommendationsEnabled = it },
        onRelatedContentChange = { settings.isRelatedContentEnabled = it },
        onMissingChapterIndicatorsChange = { settings.isMissingChapterIndicatorsEnabled = it },
        onStatsClick = onStatsClick,
        onStatsEnabledChange = { settings.isStatsEnabled = it },
        onReadingTimeChange = { settings.isReadingTimeEstimationEnabled = it },
        onDiscordSettingsClick = onDiscordSettingsClick,
        onCommunityChange = communityViewModel::setEnabled,
        onCommunityNsfwChange = { settings.isCommunityNsfwRatingEnabled = it },
        onCommunityShareSourcesChange = { settings.isCommunityShareSourcesEnabled = it },
        onCommunityRecoveryKeyClick = communityViewModel::showRecoveryKey,
        onCommunityNicknameClick = communityViewModel::showNickname,
        onSourceScoreDownloadChange = sourceScoreViewModel::setDownloadEnabled,
        onSourceScoreAdultChange = sourceScoreViewModel::setAdultEnabled,
        onSourceScoreRegionChange = sourceScoreViewModel::setRegion,
        onSourceScoreClearStatsClick = sourceScoreViewModel::clearLocalStats,
        onSourceScoreUploadChange = sourceScoreViewModel::onUploadSwitchChanged,
        onSourceScoreUploadPreviewClick = sourceScoreViewModel::showUploadPreview,
    )
    SourceScoreUploadDialogs(
        dialog = sourceScoreUploadDialog,
        onDismiss = sourceScoreViewModel::dismissUploadDialog,
        onShowPreview = sourceScoreViewModel::showUploadPreview,
        onEnable = sourceScoreViewModel::confirmUploadEnabled,
        onDisableOnly = { sourceScoreViewModel.confirmUploadDisabled(withdraw = false) },
        onDisableAndWithdraw = { sourceScoreViewModel.confirmUploadDisabled(withdraw = true) },
    )
    val clipboard = LocalClipboardManager.current
    CommunitySettingsDialogs(
        dialog = communityDialog,
        actions = remember(communityViewModel, clipboard) {
            object : CommunityDialogActions {
                override fun dismiss() = communityViewModel.dismiss()
                override fun createIdentity() = communityViewModel.createIdentity()
                override fun startRestore() = communityViewModel.startRestore()
                override fun restore(recoveryKey: String) = communityViewModel.restore(recoveryKey)
                override fun saveNickname(nickname: String) = communityViewModel.saveNickname(nickname)
                override fun copyRecoveryKey(key: String) {
                    clipboard.setText(AnnotatedString(key))
                    scope.launch { snackbarHostState.showSnackbar(context.getString(R.string.community_recovery_key_copied)) }
                }
            }
        },
    )
}

private fun SourceScoreSyncError.labelRes(): Int = when (this) {
    SourceScoreSyncError.NETWORK -> org.skepsun.kototoro.R.string.source_score_error_network
    SourceScoreSyncError.HTTP -> org.skepsun.kototoro.R.string.source_score_error_http
    SourceScoreSyncError.MALFORMED -> org.skepsun.kototoro.R.string.source_score_error_malformed
    SourceScoreSyncError.UNSUPPORTED_SCHEMA -> org.skepsun.kototoro.R.string.source_score_error_unsupported_schema
    SourceScoreSyncError.STORAGE -> org.skepsun.kototoro.R.string.source_score_error_storage
}

private fun formatSourceScoreLocalTime(at: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(at))

private fun formatSourceScoreLocalRange(startAt: Long, endAt: Long): String {
    val format = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
    return "${format.format(Date(startAt))} – ${format.format(Date(endAt))}"
}

internal fun formatSourceScoreUploadStatus(
    context: android.content.Context,
    enabled: Boolean,
    state: org.skepsun.kototoro.sourcescore.domain.SourceScoreUploadState,
): String? {
    val format = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
    val errorText = state.lastError?.let { sourceScoreUploadErrorText(context, it) }
    if (state.withdrawDays.isNotEmpty()) {
        val days = state.withdrawDays.size
        return if (errorText != null) {
            context.getString(R.string.source_score_upload_status_withdrawing_error, days, errorText)
        } else {
            context.getString(R.string.source_score_upload_status_withdrawing, days)
        }
    }
    if (!enabled) return null
    if (state.lastError != null) {
        val error = errorText ?: state.lastError
        val attemptAt = state.lastAttemptAt.takeIf { it > 0 } ?: state.lastUploadAt.takeIf { it > 0 }
        return if (attemptAt != null) {
            context.getString(
                R.string.source_score_upload_status_error,
                context.getString(R.string.source_score_upload_status_attempt, format.format(Date(attemptAt))),
                error,
            )
        } else {
            context.getString(R.string.source_score_upload_status_error_only, error)
        }
    }
    if (state.lastUploadAt > 0) {
        return context.getString(
            R.string.source_score_upload_status_last,
            format.format(Date(state.lastUploadAt)),
        )
    }
    if (state.lastAttemptAt > 0) {
        return context.getString(
            R.string.source_score_upload_status_attempt,
            format.format(Date(state.lastAttemptAt)),
        )
    }
    return context.getString(R.string.source_score_upload_status_waiting)
}

private fun sourceScoreUploadErrorText(context: android.content.Context, error: String): String = when (error) {
    "key_missing" -> context.getString(R.string.source_score_upload_error_key_missing)
    "key_corrupted" -> context.getString(R.string.source_score_upload_error_key_corrupted)
    "key_temporary" -> context.getString(R.string.source_score_upload_error_key_temporary)
    else -> error
}
