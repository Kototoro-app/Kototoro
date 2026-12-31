package org.skepsun.kototoro.core.library.sourcescore

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import java.util.concurrent.ConcurrentHashMap
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.source.RoutedSourceRuntime
import org.skepsun.kototoro.core.source.SourceContent
import org.skepsun.kototoro.core.source.SourceFilter
import org.skepsun.kototoro.core.source.SourceRef
import org.skepsun.kototoro.core.source.SourceRuntime
import org.skepsun.kototoro.sourcescore.SourceScoreApi
import org.skepsun.kototoro.sourcescore.domain.ProbeOrigin
import org.skepsun.kototoro.sourcescore.domain.SourceScorePendingUploadState
import org.skepsun.kototoro.sourcescore.domain.SourceScoreUploadStatistics

class SourceScoreHostStatisticsTest {

    private val db = Room.inMemoryDatabaseBuilder<MangaDatabase>()
        .setDriver(BundledSQLiteDriver()).setQueryCoroutineContext(Dispatchers.IO).build()
    private val prefs = object : ScorePreferences {
        private val values = ConcurrentHashMap<String, String>()
        override fun read(key: String) = values[key]
        override fun write(key: String, value: String?): Boolean {
            if (value == null) values.remove(key) else values[key] = value
            return true
        }
    }
    private val secret = "01".repeat(32)
    private val keys = ScoreKeyStore({ secret }, { null }, {})
    private val engine = MockEngine { request ->
        error("local host statistics must not use the network, but requested ${request.url}")
    }
    private val client = HttpClient(engine)
    private var now = DAY_NUMBER * DAY + 12 * HOUR
    private val host = SourceScoreHost(
        database = db,
        api = SourceScoreApi(client, "https://fixture.invalid", nowMillis = { now }),
        preferences = prefs,
        keys = keys,
        zone = "Asia/Shanghai",
        nowMillis = { now },
    )

    @AfterTest
    fun close() {
        host.close()
        client.close()
        db.close()
    }

    private fun emptyRuntime() = host.probing(
        object : SourceRuntime by RoutedSourceRuntime(emptyList()) {
            override suspend fun getList(
                sourceName: String,
                offset: Int,
                order: String?,
                filter: SourceFilter?,
            ): List<SourceContent> = emptyList()
        },
    ) { name ->
        when (name) {
            "ADULT" -> SourceRef("ADULT", "zh", "HENTAI_MANGA")
            else -> SourceRef(name, "zh", "MANGA")
        }
    }

    private suspend fun awaitStatistics(
        predicate: (SourceScoreUploadStatistics) -> Boolean,
    ): SourceScoreUploadStatistics = withTimeout(3_000) {
        var current = host.statistics.value
        while (!predicate(current)) {
            delay(10)
            current = host.statistics.value
        }
        current
    }

    @Test
    fun `host statistics refresh live on probes authorization rollover and clear without network`() = runBlocking {
        host.refresh()
        val initial = host.statistics.value
        assertFalse(initial.uploadEnabled)
        assertEquals(SourceScorePendingUploadState.DISABLED, initial.pending.state)
        assertNull(initial.firstUploadAt)
        assertEquals(0, initial.today.localRequests)
        assertTrue(engine.requestHistory.isEmpty())

        assertTrue(host.setUpload(true, false))
        val enabled = host.statistics.value
        assertTrue(enabled.uploadEnabled)
        assertEquals(SourceScorePendingUploadState.UNSETTLED, enabled.pending.state)
        assertEquals((DAY_NUMBER + 2) * DAY, enabled.firstUploadAt)
        assertFalse(enabled.firstUploadAtPassed)
        assertEquals(0, enabled.today.localRequests)
        assertTrue(engine.requestHistory.isEmpty())

        // The first authorized UTC day starts at the next midnight; today before it is not shareable.
        now = (DAY_NUMBER + 1) * DAY + 10 * 60_000L
        host.refreshStatistics()
        val runtime = emptyRuntime()
        withContext(ProbeOrigin.User) {
            runtime.getList("SITE", 0, null, null)
            runtime.getList("ADULT", 0, null, null)
        }
        val live = awaitStatistics { it.today.localRequests == 2L }
        assertEquals(2, live.today.localRequests)
        assertEquals(1, live.today.shareableRequests, "the adult row is local-only while adult sharing is off")
        assertEquals(SourceScorePendingUploadState.UNSETTLED, live.pending.state)
        assertEquals((DAY_NUMBER + 2) * DAY, live.firstUploadAt)
        assertFalse(live.firstUploadAtPassed)
        assertTrue(db.getSourceProbeDao().findSince(0).isEmpty(), "the probe is still in the recorder")
        assertTrue(engine.requestHistory.isEmpty())

        host.refresh()
        val flushed = host.statistics.value
        assertEquals(2, flushed.today.localRequests, "flushing must not double the live count")
        assertEquals(1, flushed.today.shareableRequests)
        assertEquals(2, db.getSourceProbeDao().findSince(0).sumOf { it.ok })
        assertTrue(engine.requestHistory.isEmpty())

        // Crossing the next midnight settles the first authorized day.
        now = (DAY_NUMBER + 2) * DAY
        host.refreshStatistics()
        val settled = host.statistics.value
        assertEquals(SourceScorePendingUploadState.PENDING, settled.pending.state)
        assertEquals(1, settled.pending.requests)
        assertEquals(1, settled.pending.days)
        assertEquals(1, settled.pending.settledDays)
        assertTrue(settled.firstUploadAtPassed)
        assertEquals(0, settled.today.localRequests)
        withContext(ProbeOrigin.User) {
            runtime.getList("SITE", 0, null, null)
        }
        val newDay = awaitStatistics { it.today.localRequests == 1L }
        assertEquals(1, newDay.today.shareableRequests)
        assertEquals(1, newDay.pending.requests, "today's request is not yet settled pending data")
        assertTrue(engine.requestHistory.isEmpty())

        assertTrue(host.clear())
        val cleared = host.statistics.value
        assertEquals(0, cleared.today.localRequests)
        assertEquals(SourceScorePendingUploadState.EMPTY, cleared.pending.state)
        assertEquals(0, cleared.pending.requests)
        assertTrue(engine.requestHistory.isEmpty())

        assertTrue(host.setUpload(false, false))
        val disabled = host.statistics.value
        assertFalse(disabled.uploadEnabled)
        assertEquals(SourceScorePendingUploadState.DISABLED, disabled.pending.state)
        assertNull(disabled.firstUploadAt)
        assertFalse(disabled.firstUploadAtPassed)
        assertTrue(engine.requestHistory.isEmpty())
    }

    private companion object {
        const val DAY_NUMBER = 20_000L
        const val HOUR = 60 * 60 * 1000L
        const val DAY = 24 * HOUR
    }
}
