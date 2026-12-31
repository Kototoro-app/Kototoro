package org.skepsun.kototoro.settings

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeFalse
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.core.library.sourcescore.SourceScoreService
import org.skepsun.kototoro.core.library.sourcescore.SourceScoreUploadPreview
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.sourcescore.SourceScoreControl
import org.skepsun.kototoro.sourcescore.SourceScoreUploadBlocker
import org.skepsun.kototoro.sourcescore.SourceScoreUploadError
import org.skepsun.kototoro.sourcescore.domain.SourceScoreDays
import org.skepsun.kototoro.sourcescore.domain.SourceScorePendingUploadStatistics
import org.skepsun.kototoro.sourcescore.domain.SourceScorePendingUploadState
import org.skepsun.kototoro.sourcescore.domain.SourceScoreStatisticsCalculator
import org.skepsun.kototoro.sourcescore.domain.SourceScoreSyncState
import org.skepsun.kototoro.sourcescore.domain.SourceScoreUploadState
import org.skepsun.kototoro.sourcescore.domain.SourceScoreUploadStatistics

@OptIn(ExperimentalCoroutinesApi::class)
class SourceScoreUploadUiTest {

    private val dispatcher = UnconfinedTestDispatcher()
    private var uploadEnabled = false
    private var uploadSince = 0L
    private var blocker = SourceScoreUploadBlocker.NONE
    private var pendingDays = emptySet<Long>()
    private var previewJson: String? = null
    private var statistics: SourceScoreUploadStatistics = SourceScoreStatisticsCalculator.empty(
        nowMillis = 1_800_000_000_000L,
    )

    private val settings = mockk<AppSettings>(relaxed = true) {
        every { isSourceScoreUploadEnabled } answers { uploadEnabled }
        every { sourceScoreUploadSince } answers { uploadSince }
        every { observe(*anyVararg()) } returns emptyFlow()
    }
    private val service = mockk<SourceScoreService>(relaxed = true) {
        every { state() } returns SourceScoreSyncState()
        every { uploadState() } answers {
            SourceScoreUploadState(withdrawDays = pendingDays)
        }
        coEvery { uploadStatistics(any()) } answers { statistics }
    }
    private val control = mockk<SourceScoreControl>(relaxed = true) {
        every { uploadEnableBlocker() } answers { blocker }
        every { pendingWithdrawDays() } answers { pendingDays }
        every { consumeUploadFailure() } returns null
        coEvery { previewNextUpload() } coAnswers {
            previewJson?.let { SourceScoreUploadPreview.Ready(it) } ?: SourceScoreUploadPreview.Empty
        }
    }
    private lateinit var viewModel: SourceScoreSettingsViewModel

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        viewModel = SourceScoreSettingsViewModel(settings, service, control)
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `the switch asks first according to the blocker`() = runBlocking {
        assumeFalse(EditionProfile.isPure, "upload switch is disabled in Pure")
        blocker = SourceScoreUploadBlocker.NONE
        viewModel.onUploadSwitchChanged(true)
        assertEquals(SourceScoreUploadDialog.EnableExplanation, withTimeout(5_000) { viewModel.dialog.first { it != null } })
        viewModel.dismissUploadDialog()

        blocker = SourceScoreUploadBlocker.WITHDRAW_PENDING
        pendingDays = setOf(20_000L, 20_001L)
        viewModel.onUploadSwitchChanged(true)
        assertEquals(
            SourceScoreUploadDialog.WithdrawPending(2),
            withTimeout(5_000) { viewModel.dialog.first { it != null } },
        )
        viewModel.dismissUploadDialog()

        blocker = SourceScoreUploadBlocker.KEY_UNAVAILABLE
        viewModel.onUploadSwitchChanged(true)
        assertEquals(SourceScoreUploadDialog.KeyUnavailable, withTimeout(5_000) { viewModel.dialog.first { it != null } })
        viewModel.dismissUploadDialog()

        viewModel.onUploadSwitchChanged(false)
        assertEquals(SourceScoreUploadDialog.DisableConfirm, viewModel.dialog.value)
    }

    @Test
    fun `preview before enabling is empty and names the next UTC day`() = runBlocking {
        uploadEnabled = false
        val expected = SourceScoreDays.format(SourceScoreDays.today(System.currentTimeMillis()) + 1)
        viewModel.showUploadPreview()
        val dialog = viewModel.dialog.value as SourceScoreUploadDialog.Preview
        assertNull(dialog.json)
        assertFalse(dialog.isLoading)
        assertEquals(expected, dialog.expectedStartDay)
        assertEquals(SourceScorePendingUploadState.DISABLED, dialog.state)
        coVerify(exactly = 0) { control.previewNextUpload() }
    }

    @Test
    fun `preview after enabling shows the exact pending body with its start day`() = runBlocking {
        uploadEnabled = true
        uploadSince = SourceScoreDays.parse("2026-12-29")!!
        previewJson = """{"v":1,"day":"2026-12-27","probes":[]}"""
        viewModel.showUploadPreview()
        val dialog = withTimeout(5_000) {
            viewModel.dialog.first {
                it is SourceScoreUploadDialog.Preview && !it.isLoading
            }
        } as SourceScoreUploadDialog.Preview
        assertEquals(previewJson, dialog.json)
        assertEquals("2026-12-29", dialog.expectedStartDay)
        coVerify(exactly = 1) { control.previewNextUpload() }
    }

    @Test
    fun `preview transient failure is shown as an error instead of an empty pending list`() = runBlocking {
        uploadEnabled = true
        uploadSince = SourceScoreDays.parse("2026-12-29")!!
        coEvery { control.previewNextUpload() } returns SourceScoreUploadPreview.TransientError("meta_network")
        viewModel.showUploadPreview()
        val dialog = withTimeout(5_000) {
            viewModel.dialog.first {
                it is SourceScoreUploadDialog.Preview && !it.isLoading
            }
        } as SourceScoreUploadDialog.Preview
        assertTrue(dialog.failed)
        assertNull(dialog.json)
        assertEquals(SourceScorePendingUploadState.ERROR, dialog.state)
    }

    @Test
    fun `preview empty states distinguish unsettled genuinely empty and local error`() = runBlocking {
        val today = SourceScoreDays.today(1_800_000_000_000L)
        val fixedNow = today * 86_400_000L + 12 * 3_600_000L
        uploadEnabled = true
        previewJson = null
        suspend fun openPreview(since: Long, stats: SourceScoreUploadStatistics): SourceScoreUploadDialog.Preview {
            uploadSince = since
            statistics = stats
            val vm = SourceScoreSettingsViewModel(settings, service, control) { fixedNow }
            vm.showUploadPreview()
            return withTimeout(5_000) {
                vm.dialog.first { it is SourceScoreUploadDialog.Preview && !it.isLoading }
            } as SourceScoreUploadDialog.Preview
        }
        fun statsFor(since: Long, error: String? = null) = SourceScoreStatisticsCalculator.calculate(
            nowMillis = fixedNow,
            uploadEnabled = true,
            allowAdult = false,
            uploadSinceDay = since,
            uploadState = SourceScoreUploadState(),
            rows = emptyList(),
            error = error,
        )

        val unsettled = openPreview(today + 1, statsFor(today + 1))
        assertEquals(SourceScorePendingUploadState.UNSETTLED, unsettled.state)
        assertFalse(unsettled.failed)
        assertNull(unsettled.json)
        assertEquals(false, unsettled.earliestUploadPassed)
        assertTrue(!unsettled.earliestUploadText.isNullOrBlank())

        val empty = openPreview(today - 1, statsFor(today - 1))
        assertEquals(SourceScorePendingUploadState.EMPTY, empty.state)
        assertFalse(empty.failed)
        assertNull(empty.json)

        val failed = openPreview(today - 1, statsFor(today - 1, error = "probe_storage"))
        assertEquals(SourceScorePendingUploadState.ERROR, failed.state)
        assertTrue(failed.failed)
        assertNull(failed.json)
    }

    @Test
    fun `statistics refresh on probe changes and page resume`() = runBlocking {
        val today = SourceScoreDays.today(1_800_000_000_000L)
        val fixedNow = today * 86_400_000L + 12 * 3_600_000L
        uploadEnabled = true
        uploadSince = today - 1
        val base = SourceScoreStatisticsCalculator.calculate(
            nowMillis = fixedNow,
            uploadEnabled = true,
            allowAdult = false,
            uploadSinceDay = uploadSince,
            uploadState = SourceScoreUploadState(),
            rows = emptyList(),
        )
        statistics = base
        val changes = MutableStateFlow(0L)
        every { service.probeChanges } returns changes
        val vm = SourceScoreSettingsViewModel(settings, service, control) { fixedNow }
        val first = withTimeout(5_000) { vm.statistics.first { it.generatedAt == fixedNow } }
        assertEquals(SourceScorePendingUploadState.EMPTY, first.pending.state)

        statistics = base.copy(
            pending = SourceScorePendingUploadStatistics(
                state = SourceScorePendingUploadState.PENDING,
                requests = 9,
                days = 1,
                settledDays = 1,
            ),
        )
        changes.value = 1
        val live = withTimeout(5_000) { vm.statistics.first { it.pending.state == SourceScorePendingUploadState.PENDING } }
        assertEquals(9, live.pending.requests)

        statistics = base.copy(
            pending = SourceScorePendingUploadStatistics(
                state = SourceScorePendingUploadState.EMPTY,
                settledDays = 2,
            ),
        )
        vm.onPageResumed()
        val resumed = withTimeout(5_000) {
            vm.statistics.first { it.pending.settledDays == 2 }
        }
        assertEquals(SourceScorePendingUploadState.EMPTY, resumed.pending.state)
    }

    @Test
    fun `confirming enable or disable runs the control action and closes the dialog`() = runBlocking {
        val done = Job().apply { complete() }
        every { control.setUploadEnabled(true) } returns done
        every { control.setUploadEnabled(false, true) } returns done
        viewModel.confirmUploadEnabled()
        assertNull(viewModel.dialog.value)
        verify(timeout = 5_000) { control.setUploadEnabled(true) }
        viewModel.confirmUploadDisabled(withdraw = true)
        assertNull(viewModel.dialog.value)
        verify(timeout = 5_000) { control.setUploadEnabled(false, withdraw = true) }
        assertTrue(uploadEnabled.not(), "the fake preference only changes through the control")
    }

    @Test
    fun `a failed withdrawal persistence is exposed to the settings page`() = runBlocking {
        val done = Job().apply { complete() }
        every { control.setUploadEnabled(false, true) } returns done
        every { control.consumeUploadFailure() } returns SourceScoreUploadError.WITHDRAW_NOT_SAVED
        viewModel.confirmUploadDisabled(withdraw = true)
        val error = withTimeout(5_000) { viewModel.uploadError.first { it != null } }
        assertEquals(SourceScoreUploadError.WITHDRAW_NOT_SAVED, error)
        viewModel.dismissUploadError()
        assertNull(viewModel.uploadError.value)
    }

    @Test
    fun `future withdrawal days from a clock rollback stay visible`() {
        val today = SourceScoreDays.today(System.currentTimeMillis())
        pendingDays = setOf(today - 8, today - 1, today + 2)
        viewModel = SourceScoreSettingsViewModel(settings, service, control)
        assertEquals(setOf(today - 1, today + 2), viewModel.uploadState.value.withdrawDays)
    }
}
