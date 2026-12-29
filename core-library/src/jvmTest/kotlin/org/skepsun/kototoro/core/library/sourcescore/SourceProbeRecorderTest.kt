package org.skepsun.kototoro.core.library.sourcescore

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.extensions.SourceNsfwOverrideSet
import org.skepsun.kototoro.core.source.SourceChapter
import org.skepsun.kototoro.core.source.SourcePage
import org.skepsun.kototoro.core.source.SourceRef
import org.skepsun.kototoro.core.source.SourceRuntime
import org.skepsun.kototoro.sourcescore.ProbingSourceRuntime
import org.skepsun.kototoro.sourcescore.data.SourceProbeDao
import org.skepsun.kototoro.sourcescore.data.SourceProbeEntity
import org.skepsun.kototoro.sourcescore.domain.ProbeOrigin
import org.skepsun.kototoro.sourcescore.domain.SourceOp
import org.skepsun.kototoro.sourcescore.domain.SourceProbeEvent
import org.skepsun.kototoro.sourcescore.domain.SourceProbeOutcome
import org.skepsun.kototoro.sourcescore.domain.SourceProbeOutcome.CHALLENGE
import org.skepsun.kototoro.sourcescore.domain.SourceProbeOutcome.EMPTY
import org.skepsun.kototoro.sourcescore.domain.SourceProbeOutcome.FAIL
import org.skepsun.kototoro.sourcescore.domain.SourceProbeOutcome.OK
import org.skepsun.kototoro.sourcescore.domain.SourceProbeOutcome.UNREACHABLE
import java.lang.reflect.Proxy
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class SourceProbeRecorderTest {

    private val db = Room.inMemoryDatabaseBuilder<MangaDatabase>()
        .setDriver(BundledSQLiteDriver()).setQueryCoroutineContext(Dispatchers.IO).build()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val today = 20_000L
    @Volatile private var now = today * DAY + 1000

    @AfterTest
    fun close() {
        scope.cancel()
        db.close()
    }

    private fun recorder(dao: SourceProbeDao = db.getSourceProbeDao(), flushInterval: Long = 60_000) = SourceProbeRecorder(
        dao, scope, { SourceNsfwOverrideSet(nsfw = setOf("MARKED")) }, flushInterval, { now },
    )

    private fun event(source: String = "SITE", outcome: SourceProbeOutcome = OK, latency: Long? = null, type: String = "MANGA") =
        SourceProbeEvent(source, type, SourceOp.DETAILS, outcome, latency)

    private suspend fun rows() = db.getSourceProbeDao().findSince(0)

    @Test
    fun `events add up into one row per day, source and operation`() = runBlocking {
        val recorder = recorder()
        recorder.record(event(latency = 90))
        recorder.record(event(latency = 900))
        recorder.record(event(outcome = EMPTY, latency = 950))
        recorder.record(event(outcome = FAIL, latency = 5))
        recorder.record(event(outcome = CHALLENGE))
        assertEquals(emptyList(), rows(), "nothing is written per event")
        recorder.flush()
        val row = SourceProbeEntity(today, "SITE", "manga", "details", false, 3, 1, 1, 1, "1,0,0,0,2,0,0,0,0,0,0,0")
        assertEquals(listOf(row), rows())
        recorder.record(event(latency = 90))
        recorder.flush()
        recorder.flush()
        assertEquals(row.copy(ok = 4, latencyHistogram = "2,0,0,0,2,0,0,0,0,0,0,0"), rows().single())
    }

    @Test
    fun `sources that do not take part are never stored, adult ones are marked`() = runBlocking {
        val recorder = recorder()
        listOf("JSON_X", "LOCAL", "MIHON_x").forEach { recorder.record(event(it)) }
        recorder.record(event(type = "OTHER"))
        recorder.record(event("MARKED"))
        recorder.record(event("ADULT", type = "HENTAI_NOVEL"))
        recorder.flush()
        assertEquals(listOf(Triple("ADULT", "novel", true), Triple("MARKED", "manga", true)), rows().map { Triple(it.source, it.medium, it.isAdult) })
    }

    @Test
    fun `writes by itself after the interval`() = runBlocking {
        recorder(flushInterval = 50).record(event())
        withTimeout(10_000) { while (rows().isEmpty()) delay(20) }
    }

    @Test
    fun `days older than thirty are removed once a day`() = runBlocking {
        val old = SourceProbeEntity(today - 30, "SITE", "manga", "details", false, 1, 0, 0, 0, "")
        db.getSourceProbeDao().accumulate(listOf(old, old.copy(day = today - 29)))
        val recorder = recorder()
        recorder.flush()
        assertEquals(listOf(today - 29), rows().map { it.day })
        now += DAY
        recorder.record(event())
        recorder.flush()
        assertEquals(listOf(today + 1), rows().map { it.day })
    }

    @Test
    fun `without a network no source is blamed`() = runBlocking {
        val recorder = recorder()
        repeat(20) { recorder.record(event("SITE$it", UNREACHABLE)) }
        // Its own answer proves the network, but not that it was there a moment ago.
        recorder.flush()
        assertEquals(emptyList(), rows())
        now += 6 * MINUTE
        recorder.record(event("OTHER"))
        recorder.flush()
        assertEquals(0, rows().sumOf { it.fail })
    }

    @Test
    fun `an unreachable source fails when another one answers around the same time`() = runBlocking {
        val recorder = recorder()
        recorder.record(event("BLOCKED", UNREACHABLE))
        recorder.record(event("BLOCKED"))
        recorder.flush()
        assertEquals(0, rows().sumOf { it.fail }, "a source does not vouch against itself")
        now += 4 * MINUTE
        recorder.record(event("OTHER"))
        now += 4 * MINUTE
        recorder.record(event("BLOCKED", UNREACHABLE))
        recorder.flush()
        assertEquals(2, rows().single { it.source == "BLOCKED" }.fail)
    }

    @Test
    fun `a stuck database neither blocks nor breaks the caller`() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val real = db.getSourceProbeDao()
        val stuck = object : SourceProbeDao by real {
            override suspend fun accumulate(rows: List<SourceProbeEntity>) {
                entered.complete(Unit)
                release.await()
                real.accumulate(rows)
            }
        }
        val recorder = recorder(stuck, flushInterval = 1)
        recorder.record(event())
        entered.await()
        // The consumer is stuck in the database: 256 events fit, the rest are dropped, none waits.
        repeat(10_000) { recorder.record(event()) }
        release.complete(Unit)
        recorder.flush()
        assertEquals(257, rows().single().ok)
    }

    @Test
    fun `a failed write is tried again and loses nothing`() = runBlocking {
        val real = db.getSourceProbeDao()
        var failures = 2
        val flaky = object : SourceProbeDao by real {
            override suspend fun accumulate(rows: List<SourceProbeEntity>) {
                if (failures-- > 0) error("disk full")
                real.accumulate(rows)
            }
        }
        val recorder = recorder(flaky)
        recorder.record(event())
        recorder.flush()
        recorder.record(event())
        recorder.flush()
        assertEquals(emptyList(), rows())
        recorder.flush()
        assertEquals(2, rows().single().ok)
    }

    @Test
    fun `the recorder's own failure does not replace the source's`() = runBlocking {
        val recorder = SourceProbeRecorder(db.getSourceProbeDao(), scope, nowMillis = { error("clock") })
        val siteError = IllegalStateException("site")
        val runtime = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SourceRuntime::class.java)) { _, _, _ -> throw siteError } as SourceRuntime
        val ref = SourceRef("SITE", "en", "MANGA")
        val probing = ProbingSourceRuntime(runtime, recorder, { ref })
        val thrown = withContext(ProbeOrigin.User) {
            runCatching<List<SourcePage>> { probing.getPages(SourceChapter(1, null, 1f, 0, "c", null, 0, null, ref), null) }.exceptionOrNull()
        }
        assertSame(siteError, thrown)
        recorder.record(event())
    }

    @Test
    fun `clearing also forgets what was not written yet`() = runBlocking {
        val recorder = recorder()
        recorder.record(event())
        recorder.flush()
        recorder.record(event())
        assertTrue(recorder.clear())
        recorder.flush()
        assertEquals(emptyList(), rows())
    }

    @Test
    fun `clearing also forgets who answered lately`() = runBlocking {
        val recorder = recorder()
        recorder.record(event("OTHER"))
        recorder.clear()
        recorder.record(event("BLOCKED", UNREACHABLE))
        recorder.flush()
        assertEquals(emptyList(), rows())
    }

    @Test
    fun `a failed clear says so and is made up for before anything is written`() = runBlocking {
        val real = db.getSourceProbeDao()
        var isBroken = true
        val flaky = object : SourceProbeDao by real {
            override suspend fun clear() {
                if (isBroken) error("disk")
                real.clear()
            }
        }
        val recorder = recorder(flaky)
        recorder.record(event("OLD"))
        recorder.flush()
        assertFalse(recorder.clear())
        recorder.record(event("NEW"))
        recorder.flush()
        assertEquals(listOf("OLD"), rows().map { it.source }, "nothing new next to what should be gone")
        isBroken = false
        recorder.flush()
        assertEquals(listOf("NEW"), rows().map { it.source })
    }

    @Test
    fun `the request's thread does not look up the overrides`() = runBlocking {
        val threads = java.util.concurrent.ConcurrentLinkedQueue<Thread>()
        val recorder = SourceProbeRecorder(db.getSourceProbeDao(), scope, {
            threads += Thread.currentThread()
            SourceNsfwOverrideSet()
        }, nowMillis = { now })
        recorder.record(event())
        recorder.flush()
        assertEquals(1, threads.size)
        assertFalse(Thread.currentThread() in threads)
    }

    @Test
    fun `flushing after the scope ended returns`() = runBlocking {
        val recorder = recorder()
        recorder.record(event())
        scope.cancel()
        withTimeout(10_000) {
            recorder.flush()
            recorder.record(event())
            recorder.flush()
        }
        assertTrue(rows().size <= 1)
    }

    private companion object {
        const val MINUTE = 60_000L
        const val DAY = 24 * 60 * MINUTE
    }
}
