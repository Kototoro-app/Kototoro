package org.skepsun.kototoro.sourcescore

import android.content.Context
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeFalse
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.core.library.sourcescore.SourceScoreService
import org.skepsun.kototoro.core.library.sourcescore.SourceScoreStateStore
import org.skepsun.kototoro.core.library.sourcescore.SourceScoreSwitches
import org.skepsun.kototoro.core.library.sourcescore.SourceScoreUploadKeyState
import org.skepsun.kototoro.core.library.sourcescore.SourceScoreUploadKeyStore
import org.skepsun.kototoro.sourcescore.data.SourceScoreDao
import org.skepsun.kototoro.sourcescore.domain.SourceScoreDays
import org.skepsun.kototoro.sourcescore.domain.SourceScoreRegion
import org.skepsun.kototoro.sourcescore.domain.SourceScoreUploadState

class SourceScoreUploadWorkerTest {

    private class FailingUploadStore(initial: String? = null) : SourceScoreStateStore {
        var value: String? = initial
        var failWrites = true
        override fun read() = value
        override fun write(value: String?): Boolean = writeUpload(false, 0L, value)
        override fun writeUpload(enabled: Boolean, since: Long, state: String?): Boolean {
            if (failWrites) return false
            value = state
            return true
        }
    }

    private val today = SourceScoreDays.parse("2026-12-28")!!
    private val day27 = SourceScoreDays.parse("2026-12-27")!!
    private val now = today * DAY + 12 * HOUR

    private val secret = ByteArray(32) { it.toByte() }
    private val keyStore = object : SourceScoreUploadKeyStore {
        @Volatile
        var present: ByteArray? = secret.copyOf()
        override fun isAvailable() = true
        override fun read() = present?.let { SourceScoreUploadKeyState.Present(it.copyOf()) }
            ?: SourceScoreUploadKeyState.NotFound
        override fun getOrCreate() = present?.copyOf()
        override fun delete() {
            present = null
        }
    }

    private fun workerParams(withdraw: Boolean): WorkerParameters = mockk(relaxed = true) {
        every { id } returns UUID.randomUUID()
        every { inputData } returns workDataOf(SourceScoreUploadWorker.KEY_WITHDRAW to withdraw)
        every { runAttemptCount } returns 0
    }

    private fun worker(
        service: SourceScoreService,
        scheduler: SourceScoreWorker.Scheduler,
        withdraw: Boolean,
    ) = SourceScoreUploadWorker(mockk<Context>(relaxed = true), workerParams(withdraw), service, scheduler)

    @Test
    fun `a failing withdrawal store returns retry without zero-delay rescheduling`() = runBlocking {
        assumeFalse(EditionProfile.isPure, "worker is disabled in Pure")
        val store = FailingUploadStore(SourceScoreUploadState(withdrawDays = setOf(day27)).encode())
        val api = mockk<SourceScoreApi>()
        coEvery { api.meta(any()) } returns SourceScoreMetaResponse.Ok(
            SourceScoreMeta(
                powBits = 0,
                today = "2026-12-28",
                uploadFrom = "2026-12-25",
                uploadTo = "2026-12-27",
                withdrawFrom = "2026-12-21",
                withdrawTo = "2026-12-27",
                limits = SourceScoreLimits(bodyBytes = 65_536, rows = 256, sources = 128, writesPerDay = 4),
            ),
        )
        val stateStore = object : SourceScoreStateStore {
            override fun read(): String? = null
            override fun write(value: String?): Boolean = true
        }
        val service = SourceScoreService(
            probes = MemoryProbeDao(),
            scores = mockk<SourceScoreDao>(relaxed = true),
            api = api,
            stateStore = stateStore,
            switches = { SourceScoreSwitches(upload = false, region = SourceScoreRegion.APAC) },
            nowMillis = { now },
            uploadStateStore = store,
            uploadSinceDay = { day27 },
            uploadKeyStore = keyStore,
        )
        val scheduler = mockk<SourceScoreWorker.Scheduler>(relaxed = true)

        val result = worker(service, scheduler, withdraw = true).doWork()

        assertEquals(androidx.work.ListenableWorker.Result.retry(), result)
        coVerify(exactly = 0) { api.postProbes(any(), any()) }
        verify(exactly = 0) { scheduler.enqueueWithdrawAfterRun() }
        verify(exactly = 0) { scheduler.enqueueUploadAfterRun() }
    }

    @Test
    fun `a failing upload meta persistence returns retry without zero-delay rescheduling`() = runBlocking {
        assumeFalse(EditionProfile.isPure, "worker is disabled in Pure")
        val store = FailingUploadStore()
        val api = mockk<SourceScoreApi>()
        coEvery { api.meta(any()) } returns SourceScoreMetaResponse.HttpError(429, 3600)
        val stateStore = object : SourceScoreStateStore {
            override fun read(): String? = null
            override fun write(value: String?): Boolean = true
        }
        val service = SourceScoreService(
            probes = MemoryProbeDao(),
            scores = mockk<SourceScoreDao>(relaxed = true),
            api = api,
            stateStore = stateStore,
            switches = { SourceScoreSwitches(upload = true, region = SourceScoreRegion.APAC) },
            nowMillis = { now },
            uploadStateStore = store,
            uploadSinceDay = { day27 },
            uploadKeyStore = keyStore,
        )
        val scheduler = mockk<SourceScoreWorker.Scheduler>(relaxed = true)

        val result = worker(service, scheduler, withdraw = false).doWork()

        assertEquals(androidx.work.ListenableWorker.Result.retry(), result)
        assertTrue(store.value == null)
        coVerify(exactly = 0) { api.postProbes(any(), any()) }
        verify(exactly = 0) { scheduler.enqueueWithdrawAfterRun() }
        verify(exactly = 0) { scheduler.enqueueUploadAfterRun() }
    }

    private companion object {
        const val HOUR = 60 * 60 * 1000L
        const val DAY = 24 * HOUR
    }
}
