package org.skepsun.kototoro.core.library.sourcescore

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.extensions.SourceNsfwOverrideSet
import org.skepsun.kototoro.sourcescore.SourceScoreApi
import org.skepsun.kototoro.sourcescore.data.SourceProbeEntity
import org.skepsun.kototoro.sourcescore.domain.LatencyHistogram
import org.skepsun.kototoro.sourcescore.domain.SourceOp
import org.skepsun.kototoro.sourcescore.domain.SourceProbeEvent
import org.skepsun.kototoro.sourcescore.domain.SourceProbeOutcome
import org.skepsun.kototoro.sourcescore.domain.SourceScorePendingUploadState
import org.skepsun.kototoro.sourcescore.domain.SourceScoreRegion
import org.skepsun.kototoro.sourcescore.domain.SourceScoreUploadStatistics

class SourceScoreStatisticsServiceTest {

    private class MemoryStore : SourceScoreStateStore {
        var value: String? = null
        override fun read(): String? = value
        override fun write(value: String?): Boolean {
            this.value = value
            return true
        }
    }

    private val db = Room.inMemoryDatabaseBuilder<MangaDatabase>()
        .setDriver(BundledSQLiteDriver()).setQueryCoroutineContext(Dispatchers.IO).build()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val syncStore = MemoryStore()
    private val uploadStore = MemoryStore()
    private var switches = SourceScoreSwitches(upload = true, region = SourceScoreRegion.APAC)
    private var uploadSince = DAY_NUMBER
    private var now = DAY_NUMBER * DAY + 12 * HOUR
    private val engine = MockEngine { request ->
        error("local statistics must not use the network, but requested ${request.url}")
    }
    private val client = HttpClient(engine)
    private val api = SourceScoreApi(client, "https://fixture.invalid", nowMillis = { now })
    private val recorder = SourceProbeRecorder(
        dao = db.getSourceProbeDao(),
        scope = scope,
        nsfwOverrides = { SourceNsfwOverrideSet() },
        flushIntervalMillis = 60_000,
        nowMillis = { now },
    )
    private val service = SourceScoreService(
        probes = db.getSourceProbeDao(),
        scores = db.getSourceScoreDao(),
        api = api,
        stateStore = syncStore,
        switches = { switches },
        nowMillis = { now },
        uploadStateStore = uploadStore,
        uploadSinceDay = { uploadSince },
        uploadKeyStore = UnavailableSourceScoreUploadKeyStore,
        random = Random(1),
        probeRecorder = recorder,
    )

    @AfterTest
    fun close() {
        scope.cancel()
        client.close()
        db.close()
    }

    private fun probe(
        day: Long,
        source: String = "SITE",
        medium: String = "manga",
        op: String = "details",
        adult: Boolean = false,
        ok: Int = 10,
        fail: Int = 1,
        empty: Int = 0,
        challenge: Int = 0,
    ) = SourceProbeEntity(
        day = day,
        source = source,
        medium = medium,
        op = op,
        isAdult = adult,
        ok = ok,
        fail = fail,
        empty = empty,
        challenge = challenge,
        latencyHistogram = LatencyHistogram().encode(),
    )

    private suspend fun insert(vararg rows: SourceProbeEntity) {
        db.getSourceProbeDao().accumulate(rows.toList())
    }

    private suspend fun awaitStats(expectedToday: Long): SourceScoreUploadStatistics = withTimeout(3_000) {
        var current = service.uploadStatistics(now)
        while (current.today.localRequests != expectedToday) {
            delay(10)
            current = service.uploadStatistics(now)
        }
        current
    }

    private suspend fun awaitChange(previous: Long) = withTimeout(3_000) {
        recorder.changes.first { it > previous }
    }

    @Test
    fun `live recorder counts unflushed requests once and never uses the network`() = runBlocking {
        val change = recorder.changes.value
        recorder.record(SourceProbeEvent("SITE", "MANGA", SourceOp.DETAILS, SourceProbeOutcome.OK, 80))
        recorder.record(SourceProbeEvent("SITE", "MANGA", SourceOp.DETAILS, SourceProbeOutcome.EMPTY))
        recorder.record(SourceProbeEvent("SITE", "MANGA", SourceOp.DETAILS, SourceProbeOutcome.FAIL))
        recorder.record(SourceProbeEvent("SITE", "MANGA", SourceOp.DETAILS, SourceProbeOutcome.CHALLENGE))
        awaitChange(change)

        val live = awaitStats(4)
        assertEquals(4, live.today.localRequests, "empty is part of ok and is not counted twice")
        assertEquals(4, live.today.shareableRequests)
        assertEquals(1, live.today.local.empty)
        assertEquals(SourceScorePendingUploadState.UNSETTLED, live.pending.state)
        assertEquals((DAY_NUMBER + 1) * DAY, live.firstUploadAt)
        assertFalse(live.firstUploadAtPassed)
        assertTrue(db.getSourceProbeDao().findSince(0).isEmpty(), "the recorder has not flushed yet")
        assertTrue(engine.requestHistory.isEmpty())

        val beforeFlush = recorder.changes.value
        recorder.flush()
        awaitChange(beforeFlush)
        val flushed = awaitStats(4)
        assertEquals(4, flushed.today.localRequests, "moving from memory to the database must not duplicate counts")
        assertEquals(4, flushed.today.shareableRequests)
        val row = db.getSourceProbeDao().findSince(0).single()
        assertEquals(2, row.ok)
        assertEquals(1, row.fail)
        assertEquals(1, row.empty)
        assertEquals(1, row.challenge)
        assertEquals(4, row.ok + row.fail + row.challenge)
        assertTrue(engine.requestHistory.isEmpty())

        val beforeClear = recorder.changes.value
        assertTrue(recorder.clear())
        awaitChange(beforeClear)
        val cleared = awaitStats(0)
        assertEquals(0, cleared.today.localRequests)
        assertEquals(SourceScorePendingUploadState.UNSETTLED, cleared.pending.state)
        assertTrue(db.getSourceProbeDao().findSince(0).isEmpty())
        assertTrue(engine.requestHistory.isEmpty())
    }

    @Test
    fun `statistics cross two UTC midnights settle the first authorized day and stay local`() = runBlocking {
        now = DAY_NUMBER * DAY + 23 * HOUR + 59 * 60_000L
        uploadSince = DAY_NUMBER + 1
        insert(probe(DAY_NUMBER, source = "BEFORE_AUTH", ok = 50, fail = 0))
        val before = service.uploadStatistics(now)
        assertEquals(50, before.today.localRequests)
        assertEquals(0, before.today.shareableRequests, "today is before the authorized start day")
        assertEquals(SourceScorePendingUploadState.UNSETTLED, before.pending.state)
        assertEquals((DAY_NUMBER + 2) * DAY, before.firstUploadAt)
        assertFalse(before.firstUploadAtPassed)

        now = (DAY_NUMBER + 1) * DAY
        insert(probe(DAY_NUMBER + 1, source = "FIRST_DAY", ok = 4, fail = 2, empty = 1, challenge = 1))
        val firstDay = service.uploadStatistics(now)
        assertEquals(7, firstDay.today.localRequests)
        assertEquals(7, firstDay.today.shareableRequests)
        assertEquals(SourceScorePendingUploadState.UNSETTLED, firstDay.pending.state)
        assertEquals(0, firstDay.pending.requests)
        assertEquals((DAY_NUMBER + 2) * DAY, firstDay.firstUploadAt)
        assertFalse(firstDay.firstUploadAtPassed)

        now = (DAY_NUMBER + 2) * DAY
        insert(probe(DAY_NUMBER + 2, source = "SECOND_DAY", ok = 9, fail = 0))
        val settled = service.uploadStatistics(now)
        assertEquals(9, settled.today.localRequests)
        assertEquals(9, settled.today.shareableRequests)
        assertEquals(SourceScorePendingUploadState.PENDING, settled.pending.state)
        assertEquals(7, settled.pending.requests)
        assertEquals(1, settled.pending.days)
        assertEquals(1, settled.pending.settledDays)
        assertTrue(settled.firstUploadAtPassed, "the first authorized day has ended")

        switches = switches.copy(upload = false)
        val disabled = service.uploadStatistics(now)
        assertEquals(9, disabled.today.localRequests, "local counting continues while upload is off")
        assertEquals(0, disabled.today.shareableRequests)
        assertEquals(SourceScorePendingUploadState.DISABLED, disabled.pending.state)
        assertNull(disabled.firstUploadAt)
        assertTrue(engine.requestHistory.isEmpty())
    }

    @Test
    fun `unreadable local upload state is reported as an error not an empty result`() = runBlocking {
        uploadSince = DAY_NUMBER - 2
        insert(probe(DAY_NUMBER - 1, source = "SITE", ok = 5, fail = 0))
        uploadStore.value = "not valid json"
        val stats = service.uploadStatistics(now)
        assertEquals("state_unreadable", stats.error)
        assertEquals("state_unreadable", stats.pending.error)
        assertEquals(SourceScorePendingUploadState.ERROR, stats.pending.state)
        assertEquals(0, stats.today.localRequests)
        assertTrue(engine.requestHistory.isEmpty())
    }

    @Test
    fun `old state with uploaded day and no request count stays compatible`() = runBlocking {
        uploadSince = DAY_NUMBER - 2
        insert(
            probe(DAY_NUMBER - 1, source = "UPLOADED", ok = 10, fail = 0),
            probe(DAY_NUMBER - 2, source = "MISSING", ok = 3, fail = 2),
        )
        uploadStore.value = """{"uploaded_days":[${DAY_NUMBER - 1}],"last_upload_at":1800000000000}"""
        val stats = service.uploadStatistics(now)
        assertEquals(1_800_000_000_000L, stats.lastUploadAt)
        assertNull(stats.lastUploadRequests)
        assertEquals(SourceScorePendingUploadState.PENDING, stats.pending.state)
        assertEquals(5, stats.pending.requests)
        assertEquals(1, stats.pending.days)
        assertEquals(2, stats.pending.settledDays)
        assertTrue(engine.requestHistory.isEmpty())
    }

    private companion object {
        const val DAY_NUMBER = 20_000L
        const val HOUR = 60 * 60 * 1000L
        const val DAY = 24 * HOUR
    }
}
