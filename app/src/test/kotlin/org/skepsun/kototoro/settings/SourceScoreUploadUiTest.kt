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
import org.skepsun.kototoro.sourcescore.domain.SourceScoreSyncState
import org.skepsun.kototoro.sourcescore.domain.SourceScoreUploadState

@OptIn(ExperimentalCoroutinesApi::class)
class SourceScoreUploadUiTest {

    private val dispatcher = UnconfinedTestDispatcher()
    private var uploadEnabled = false
    private var uploadSince = 0L
    private var blocker = SourceScoreUploadBlocker.NONE
    private var pendingDays = emptySet<Long>()
    private var previewJson: String? = null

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
