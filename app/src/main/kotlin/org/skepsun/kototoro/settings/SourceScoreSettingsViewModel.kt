package org.skepsun.kototoro.settings

import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.skepsun.kototoro.core.library.sourcescore.SourceScoreService
import org.skepsun.kototoro.core.library.sourcescore.SourceScoreUploadPreview
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.ui.BaseViewModel
import org.skepsun.kototoro.core.util.ext.call
import org.skepsun.kototoro.sourcescore.SourceScoreControl
import org.skepsun.kototoro.sourcescore.SourceScoreFeature
import org.skepsun.kototoro.sourcescore.SourceScoreUploadBlocker
import org.skepsun.kototoro.sourcescore.SourceScoreUploadError
import org.skepsun.kototoro.sourcescore.domain.SourceScoreDays
import org.skepsun.kototoro.sourcescore.domain.SourceScoreRegion
import org.skepsun.kototoro.sourcescore.domain.SourceScoreSyncState
import org.skepsun.kototoro.sourcescore.domain.SourceScoreUploadState
import java.io.IOException
import javax.inject.Inject

sealed interface SourceScoreUploadDialog {
    data object EnableExplanation : SourceScoreUploadDialog
    data class Preview(
        val json: String?,
        val isLoading: Boolean = false,
        /** First full UTC day expected to be uploadable, shown when there is nothing pending yet. */
        val expectedStartDay: String? = null,
        /** True when metadata or the key store failed temporarily; distinct from an empty pending list. */
        val failed: Boolean = false,
    ) : SourceScoreUploadDialog
    data object DisableConfirm : SourceScoreUploadDialog
    data class WithdrawPending(val days: Int) : SourceScoreUploadDialog
    data object KeyUnavailable : SourceScoreUploadDialog
}

@HiltViewModel
class SourceScoreSettingsViewModel @Inject constructor(
    private val settings: AppSettings,
    private val service: SourceScoreService,
    private val control: SourceScoreControl,
) : BaseViewModel() {

    private val _syncState = MutableStateFlow(readState())
    val syncState: StateFlow<SourceScoreSyncState> = _syncState.asStateFlow()

    private val _uploadState = MutableStateFlow(readUploadState())
    val uploadState: StateFlow<SourceScoreUploadState> = _uploadState.asStateFlow()

    private val _dialog = MutableStateFlow<SourceScoreUploadDialog?>(null)
    val dialog: StateFlow<SourceScoreUploadDialog?> = _dialog.asStateFlow()

    private val _uploadError = MutableStateFlow<SourceScoreUploadError?>(null)
    val uploadError: StateFlow<SourceScoreUploadError?> = _uploadError.asStateFlow()

    init {
        launchJob(Dispatchers.IO) {
            settings.observe(
                AppSettings.KEY_SOURCE_SCORE_SYNC_STATE,
                AppSettings.KEY_SOURCE_SCORE_DOWNLOAD,
                AppSettings.KEY_SOURCE_SCORE_REGION,
                AppSettings.KEY_SOURCE_SCORE_ADULT,
                AppSettings.KEY_SOURCE_SCORE_UPLOAD,
                AppSettings.KEY_SOURCE_SCORE_UPLOAD_SINCE,
                AppSettings.KEY_SOURCE_SCORE_UPLOAD_STATE,
            ).collect {
                _syncState.value = readState()
                _uploadState.value = readUploadState()
            }
        }
    }

    /** Entering the settings page refreshes the board and asks for a background sync when enabled. */
    fun onPageOpened() = refreshStateAfter(control.onPageOpened())

    fun setDownloadEnabled(enabled: Boolean) = refreshStateAfter(control.setDownloadEnabled(enabled))

    fun setAdultEnabled(enabled: Boolean) = refreshStateAfter(control.setAdultEnabled(enabled))

    fun setRegion(regionId: String) {
        val region = SourceScoreRegion.of(regionId) ?: return
        refreshStateAfter(control.setRegion(region) ?: return)
    }

    /** The upload switch only asks first; the preference changes after the explanation or disable confirmation. */
    fun onUploadSwitchChanged(enabled: Boolean) {
        if (!SourceScoreFeature.isAvailable) return
        if (enabled) {
            launchJob(Dispatchers.IO) {
                _dialog.value = when (control.uploadEnableBlocker()) {
                    SourceScoreUploadBlocker.NONE -> SourceScoreUploadDialog.EnableExplanation
                    SourceScoreUploadBlocker.WITHDRAW_PENDING ->
                        SourceScoreUploadDialog.WithdrawPending(control.pendingWithdrawDays().size)
                    SourceScoreUploadBlocker.PURE,
                    SourceScoreUploadBlocker.KEY_UNAVAILABLE -> SourceScoreUploadDialog.KeyUnavailable
                }
            }
        } else {
            _dialog.value = SourceScoreUploadDialog.DisableConfirm
        }
    }

    /**
     * Shows the exact pending body after upload is on; before enabling or before a completed authorized UTC day it
     * says so and names the earliest UTC day that could be uploaded.
     */
    fun showUploadPreview() {
        val enabled = runCatching { settings.isSourceScoreUploadEnabled }.getOrDefault(false)
        val expectedDay = runCatching {
            val day = if (enabled) {
                settings.sourceScoreUploadSince.takeIf { it > 0 }
            } else {
                SourceScoreDays.today(System.currentTimeMillis()) + 1
            }
            day?.let(SourceScoreDays::format)
        }.getOrNull()
        if (!enabled) {
            _dialog.value = SourceScoreUploadDialog.Preview(
                json = null,
                isLoading = false,
                expectedStartDay = expectedDay,
            )
            return
        }
        _dialog.value = SourceScoreUploadDialog.Preview(json = null, isLoading = true, expectedStartDay = expectedDay)
        launchJob(Dispatchers.IO) {
            val preview = control.previewNextUpload()
            if (_dialog.value is SourceScoreUploadDialog.Preview) {
                _dialog.value = when (preview) {
                    is SourceScoreUploadPreview.Ready -> SourceScoreUploadDialog.Preview(
                        json = preview.body,
                        isLoading = false,
                        expectedStartDay = expectedDay,
                    )
                    SourceScoreUploadPreview.Empty -> SourceScoreUploadDialog.Preview(
                        json = null,
                        isLoading = false,
                        expectedStartDay = expectedDay,
                    )
                    is SourceScoreUploadPreview.TransientError -> SourceScoreUploadDialog.Preview(
                        json = null,
                        isLoading = false,
                        expectedStartDay = expectedDay,
                        failed = true,
                    )
                }
            }
        }
    }

    fun confirmUploadEnabled() {
        _dialog.value = null
        refreshAfter(control.setUploadEnabled(enabled = true))
    }

    fun confirmUploadDisabled(withdraw: Boolean) {
        _dialog.value = null
        refreshAfter(control.setUploadEnabled(enabled = false, withdraw = withdraw))
    }

    fun dismissUploadDialog() {
        _dialog.value = null
    }

    fun dismissUploadError() {
        _uploadError.value = null
    }

    fun clearLocalStats() {
        launchJob(Dispatchers.IO) {
            if (!control.clearLocalStats()) errorEvent.call(IOException("The source statistics could not be removed yet"))
        }
    }

    /** The work itself goes on without this page; only the status line waits for it here. */
    private fun refreshAfter(work: Job) {
        launchJob(Dispatchers.IO) {
            work.join()
            _syncState.value = readState()
            _uploadState.value = readUploadState()
            control.consumeUploadFailure()?.let { _uploadError.value = it }
        }
    }

    private fun refreshStateAfter(work: Job) = refreshAfter(work)

    private fun readState() = runCatching { service.state() }.getOrDefault(SourceScoreSyncState())

    private fun readUploadState(): SourceScoreUploadState {
        val state = runCatching { service.uploadState() }.getOrDefault(SourceScoreUploadState())
        val today = SourceScoreDays.today(System.currentTimeMillis())
        val minDay = today - 7L
        // Same window rule as SourceScoreService.pendingWithdrawDays: a temporary clock rollback keeps future days
        // pending and visible instead of hiding them from the settings page.
        return state.copy(withdrawDays = state.withdrawDays.filterTo(LinkedHashSet()) { it >= minDay })
    }
}
