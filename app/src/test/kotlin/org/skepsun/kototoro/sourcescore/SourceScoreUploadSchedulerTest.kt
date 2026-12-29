package org.skepsun.kototoro.sourcescore

import androidx.work.ExistingWorkPolicy
import androidx.work.WorkManager
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeFalse
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.core.library.sourcescore.SourceScoreService
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.sourcescore.domain.SourceScoreDays
import org.skepsun.kototoro.sourcescore.domain.SourceScoreUploadState

class SourceScoreUploadSchedulerTest {

    private val hour = 60 * 60 * 1000L
    private val day = 24 * hour
    private val today = SourceScoreDays.parse("2026-12-28")!!
    private val now = today * day + 12 * hour

    private fun scheduler(upload: Boolean, state: SourceScoreUploadState): SourceScoreWorker.Scheduler {
        val settings = mockk<AppSettings>(relaxed = true) {
            every { isSourceScoreUploadEnabled } returns upload
            every { isSourceScoreDownloadEnabled } returns false
        }
        val service = mockk<SourceScoreService>(relaxed = true) {
            every { uploadState() } returns state
            every { hasWithdrawalPending(any()) } returns state.withdrawDays.isNotEmpty()
        }
        return SourceScoreWorker.Scheduler(mockk<WorkManager>(relaxed = true), settings, service)
    }

    @Test
    fun `nothing is scheduled while upload is off with no withdrawal`() {
        assertNull(scheduler(upload = false, state = SourceScoreUploadState()).nextUploadDelayMillis(now))
    }

    @Test
    fun `queued withdrawals run at once or at their recorded retry`() {
        val queued = SourceScoreUploadState(withdrawDays = setOf(today - 1), nextAttemptAt = 0L)
        assertEquals(0L, scheduler(upload = false, state = queued).nextUploadDelayMillis(now))
        val later = queued.copy(nextAttemptAt = now + 5_000L)
        assertEquals(5_000L, scheduler(upload = false, state = later).nextUploadDelayMillis(now))
        val past = queued.copy(nextAttemptAt = now - 5_000L)
        assertEquals(0L, scheduler(upload = false, state = past).nextUploadDelayMillis(now))
    }

    @Test
    fun `upload waits for backoff or the six-hour spacing before the daily window`() {
        val backoff = SourceScoreUploadState(nextAttemptAt = now + 2 * hour)
        assertEquals(2 * hour, scheduler(upload = true, state = backoff).nextUploadDelayMillis(now))

        val recent = SourceScoreUploadState(lastUploadAt = now - 2 * hour)
        assertEquals(4 * hour, scheduler(upload = true, state = recent).nextUploadDelayMillis(now))

        val submitted = SourceScoreUploadState(lastSubmittedAt = now - 2 * hour)
        assertEquals(4 * hour, scheduler(upload = true, state = submitted).nextUploadDelayMillis(now))
    }

    @Test
    fun `withdrawals also respect the six-hour pseudonym spacing`() {
        val queued = SourceScoreUploadState(
            withdrawDays = setOf(today - 1),
            lastSubmittedAt = now - 2 * hour,
        )
        assertEquals(4 * hour, scheduler(upload = false, state = queued).nextUploadDelayMillis(now))
    }

    @Test
    fun `switching upload schedules upload and withdraw separately`() {
        assumeFalse(EditionProfile.isPure, "upload is disabled in Pure")
        val workManager = mockk<WorkManager>(relaxed = true)
        val settings = mockk<AppSettings>(relaxed = true) {
            every { isSourceScoreUploadEnabled } returns true
            every { isSourceScoreDownloadEnabled } returns false
        }
        val service = mockk<SourceScoreService>(relaxed = true) {
            every { uploadState() } returns SourceScoreUploadState()
            every { hasWithdrawalPending(any()) } returns false
        }
        val scheduler = SourceScoreWorker.Scheduler(workManager, settings, service)
        scheduler.onUploadSwitched()
        verify(exactly = 1) { workManager.cancelUniqueWork("source_score_withdraw") }
        verify(exactly = 1) {
            workManager.enqueueUniqueWork(
                "source_score_upload",
                ExistingWorkPolicy.REPLACE,
                any<androidx.work.OneTimeWorkRequest>(),
            )
        }
        scheduler.cancelUpload()
        verify(exactly = 1) { workManager.cancelUniqueWork("source_score_upload") }
    }

    @Test
    fun `an upload with no pending retry is placed after the next UTC midnight with a random 1-12 hour offset`() {
        val delay = scheduler(upload = true, state = SourceScoreUploadState()).nextUploadDelayMillis(now)
        assertTrue(delay != null && delay in (12 * hour + hour) until 24 * hour, "delay=$delay")
    }
}
