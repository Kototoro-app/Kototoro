package org.skepsun.kototoro.settings

import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.skepsun.kototoro.core.library.sourcescore.SourceScoreService
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.ui.BaseViewModel
import org.skepsun.kototoro.core.util.ext.call
import org.skepsun.kototoro.sourcescore.SourceScoreControl
import org.skepsun.kototoro.sourcescore.domain.SourceScoreRegion
import org.skepsun.kototoro.sourcescore.domain.SourceScoreSyncState
import java.io.IOException
import javax.inject.Inject

@HiltViewModel
class SourceScoreSettingsViewModel @Inject constructor(
    private val settings: AppSettings,
    private val service: SourceScoreService,
    private val control: SourceScoreControl,
) : BaseViewModel() {

    private val _syncState = MutableStateFlow(readState())
    val syncState: StateFlow<SourceScoreSyncState> = _syncState.asStateFlow()

    init {
        launchJob(Dispatchers.IO) {
            settings.observe(
                AppSettings.KEY_SOURCE_SCORE_SYNC_STATE,
                AppSettings.KEY_SOURCE_SCORE_DOWNLOAD,
                AppSettings.KEY_SOURCE_SCORE_REGION,
                AppSettings.KEY_SOURCE_SCORE_ADULT,
            ).collect {
                _syncState.value = readState()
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

    fun clearLocalStats() {
        launchJob(Dispatchers.IO) {
            if (!control.clearLocalStats()) errorEvent.call(IOException("The source statistics could not be removed yet"))
        }
    }

    /** The work itself goes on without this page; only the status line waits for it here. */
    private fun refreshStateAfter(work: Job) {
        launchJob(Dispatchers.IO) {
            work.join()
            _syncState.value = readState()
        }
    }

    private fun readState() = runCatching { service.state() }.getOrDefault(SourceScoreSyncState())
}
