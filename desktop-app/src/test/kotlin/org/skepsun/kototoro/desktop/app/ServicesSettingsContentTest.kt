package org.skepsun.kototoro.desktop.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.ui.settings.SourceScoreServicesState
import org.skepsun.kototoro.core.ui.settings.SourceScoreFirstUploadUiState
import org.skepsun.kototoro.core.ui.settings.SourceScoreLastSuccessUiState
import org.skepsun.kototoro.core.ui.settings.SourceScorePendingUiState
import org.skepsun.kototoro.core.ui.settings.SourceScoreTodayUiState
import org.skepsun.kototoro.sourcescore.domain.SourceScorePendingUploadState
import org.skepsun.kototoro.core.ui.settings.ServicesSettingsAction
import org.skepsun.kototoro.core.ui.settings.ServicesSettingsContent
import org.skepsun.kototoro.core.ui.settings.ServicesSettingsUiState

/** The services page Android and desktop now share: the switch writes, Android's optional rows and the split row. */
@OptIn(ExperimentalTestApi::class)
class ServicesSettingsContentTest {
    private val windowsState = ServicesSettingsUiState(
        suggestionsEnabled = false,
        relatedContent = true,
        statsEnabled = true,
        readingTimeEstimation = true,
    )

    @Test
    fun scoreDownloadAndConsentAreIndependentAtNarrowAndWideWidths() {
        for (width in listOf(360, 900)) runDesktopComposeUiTest(width = width, height = 660) {
            var scores by mutableStateOf(SourceScoreServicesState(false, false, "CN", "China"))
            var consentRequested = false
            setContent {
                DesktopTheme {
                    ServicesSettingsContent(
                        state = windowsState.copy(sourceScore = scores),
                        onSuggestionsClick = {},
                        onRelatedContentChange = {},
                        onStatsClick = {},
                        onStatsEnabledChange = {},
                        onReadingTimeChange = {},
                        onSourceScoreDownloadChange = { scores = scores.copy(downloadEnabled = it) },
                        onSourceScoreUploadChange = { consentRequested = it },
                    )
                }
            }
            onNodeWithTag("services-source-score-adult").performScrollTo().assertIsNotEnabled()
            onNodeWithTag("services-source-score-download").performScrollTo().performClick()
            runOnIdle {
                assertEquals(true, scores.downloadEnabled)
                assertEquals(false, consentRequested)
            }
            onNodeWithTag("services-source-score-upload").performScrollTo().performClick()
            runOnIdle {
                assertEquals(true, consentRequested)
                assertEquals(false, scores.uploadEnabled)
            }
        }
    }

    @Test
    fun `rows write host state and Android-only rows follow their slots`() =
        runDesktopComposeUiTest(width = 760, height = 900) {
            var state by mutableStateOf(windowsState)
            var suggestionsClicks = 0
            var statsClicks = 0
            var discordClicks = 0
            setContent {
                DesktopTheme {
                    ServicesSettingsContent(
                        state = state,
                        onSuggestionsClick = { suggestionsClicks++ },
                        onRelatedContentChange = { state = state.copy(relatedContent = it) },
                        onStatsClick = { statsClicks++ },
                        onStatsEnabledChange = { state = state.copy(statsEnabled = it) },
                        onReadingTimeChange = { state = state.copy(readingTimeEstimation = it) },
                        discordSettings = ServicesSettingsAction("Discord RPC", "show presence") { discordClicks++ },
                    )
                }
            }
            onNodeWithTag("services-settings-content").assertExists()
            // Windows has no browse-tracking carousel, so its two rows (and the nested one) are not drawn.
            onNodeWithTag("services-browse-tracking").assertDoesNotExist()
            onNodeWithTag("services-browse-more-tracking").assertDoesNotExist()

            onNodeWithTag("services-suggestions").performClick()
            runOnIdle { assertEquals(1, suggestionsClicks) }

            onNodeWithTag("services-related-manga").performClick()
            runOnIdle { assertEquals(false, state.relatedContent) }

            // Android's split row: the switch alone flips recording, the label opens the statistics screen.
            onNodeWithTag("services-stats-enabled").performClick()
            runOnIdle { assertEquals(false, state.statsEnabled) }
            onNodeWithTag("services-stats-open").performClick()
            runOnIdle { assertEquals(1, statsClicks) }

            onNodeWithTag("services-reading-time").performScrollTo().performClick()
            runOnIdle { assertEquals(false, state.readingTimeEstimation) }

            onNodeWithTag("services-discord").performScrollTo().performClick()
            runOnIdle { assertEquals(1, discordClicks) }
        }

    @Test
    fun `Android's browse-tracking pair appears when the host supplies it`() =
        runDesktopComposeUiTest(width = 760, height = 900) {
            var state by mutableStateOf(windowsState.copy(browseTracking = true, browseMoreTracking = true))
            setContent {
                DesktopTheme {
                    ServicesSettingsContent(
                        state = state,
                        onSuggestionsClick = {},
                        onRelatedContentChange = { state = state.copy(relatedContent = it) },
                        onStatsClick = {},
                        onStatsEnabledChange = { state = state.copy(statsEnabled = it) },
                        onReadingTimeChange = { state = state.copy(readingTimeEstimation = it) },
                        onBrowseTrackingChange = { state = state.copy(browseTracking = it) },
                        onBrowseMoreTrackingChange = { state = state.copy(browseMoreTracking = it) },
                    )
                }
            }
            onNodeWithTag("services-browse-tracking").assertExists()
            onNodeWithTag("services-browse-more-tracking").assertExists()
            // Discord is a host action; without it there is no row.
            onNodeWithTag("services-discord").assertDoesNotExist()

            onNodeWithTag("services-browse-more-tracking").performClick()
            runOnIdle { assertEquals(false, state.browseMoreTracking) }
            onNodeWithTag("services-browse-tracking").performClick()
            runOnIdle { assertEquals(false, state.browseTracking) }
            // The nested row only exists while its parent switch is on.
            onNodeWithTag("services-browse-more-tracking").assertDoesNotExist()
        }

    @Test
    fun `a disabled page disables its rows`() =
        runDesktopComposeUiTest(width = 760, height = 900) {
            setContent {
                DesktopTheme {
                    ServicesSettingsContent(
                        state = windowsState,
                        onSuggestionsClick = {},
                        onRelatedContentChange = {},
                        onStatsClick = {},
                        onStatsEnabledChange = {},
                        onReadingTimeChange = {},
                        enabled = false,
                    )
                }
            }
            onNodeWithTag("services-suggestions").assertIsNotEnabled()
            onNodeWithTag("services-related-manga").assertIsNotEnabled()
            onNodeWithTag("services-stats-enabled").assertIsNotEnabled()
            onNodeWithTag("services-reading-time").performScrollTo().assertIsNotEnabled()
        }

    @Test
    fun `source score statistics rows appear with local counts and pending states`() =
        runDesktopComposeUiTest(width = 760, height = 1400) {
            val scores = SourceScoreServicesState(
                downloadEnabled = true,
                adultEnabled = false,
                regionId = "CN",
                regionLabel = "China",
                uploadEnabled = true,
                uploadStatus = "Last uploaded 2026-12-28 12:00",
                today = SourceScoreTodayUiState(
                    localPeriod = "2026-12-28 08:00 – 2026-12-29 08:00",
                    localRequests = 12,
                    shareableRequests = 5,
                ),
                pending = SourceScorePendingUiState(
                    state = SourceScorePendingUploadState.PENDING,
                    requests = 7,
                    days = 1,
                    settledDays = 3,
                ),
                firstUpload = SourceScoreFirstUploadUiState(
                    localTime = "2026-12-29 08:00",
                    passed = false,
                ),
                lastSuccess = SourceScoreLastSuccessUiState(
                    localTime = "2026-12-28 12:00",
                    requests = null,
                ),
            )
            setContent {
                DesktopTheme {
                    ServicesSettingsContent(
                        state = windowsState.copy(sourceScore = scores),
                        onSuggestionsClick = {},
                        onRelatedContentChange = {},
                        onStatsClick = {},
                        onStatsEnabledChange = {},
                        onReadingTimeChange = {},
                    )
                }
            }
            onNodeWithTag("services-source-score-today").performScrollTo().assertExists()
            onNodeWithTag("services-source-score-pending").performScrollTo().assertExists()
            onNodeWithTag("services-source-score-first-upload").performScrollTo().assertExists()
            onNodeWithTag("services-source-score-last-success").performScrollTo().assertExists()
            onNodeWithTag("services-source-score-upload-preview").performScrollTo().assertExists()
        }
}
