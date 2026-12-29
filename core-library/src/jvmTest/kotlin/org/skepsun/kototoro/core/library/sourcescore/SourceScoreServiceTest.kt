package org.skepsun.kototoro.core.library.sourcescore

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.sourcescore.SourceScoreApi
import org.skepsun.kototoro.sourcescore.data.SourceProbeEntity
import org.skepsun.kototoro.sourcescore.data.SourceScoreDao
import org.skepsun.kototoro.sourcescore.data.SourceScoreEntity
import org.skepsun.kototoro.sourcescore.domain.CommunitySourceScores
import org.skepsun.kototoro.sourcescore.domain.SourceMedium
import org.skepsun.kototoro.sourcescore.domain.SourceScoreKey
import org.skepsun.kototoro.sourcescore.domain.SourceScoreRegion
import org.skepsun.kototoro.sourcescore.domain.SourceScoreSyncError
import org.skepsun.kototoro.sourcescore.domain.SourceScoring
import java.io.IOException
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The degradation table of the design (4.8), row by row, and the schedule of 4.7. */
class SourceScoreServiceTest {

    private val db = Room.inMemoryDatabaseBuilder<MangaDatabase>()
        .setDriver(BundledSQLiteDriver()).setQueryCoroutineContext(Dispatchers.IO).build()
    private val store = object : SourceScoreStateStore {
        var value: String? = null
        override fun read() = value
        override fun write(value: String?): Boolean {
            this.value = value
            return true
        }
    }
    private var now = 1_798_416_000_000L
    private var switches = SourceScoreSwitches(download = true, region = SourceScoreRegion.CN)
    private var body: String? = null
    private var status = HttpStatusCode.OK
    private var onRequest: suspend () -> Unit = {}
    private val etags = mutableListOf<String?>()

    /** Stands between the service and the table, to fail or to act while something is written. */
    private var isDiskBroken = false
    private var onReplace = {}
    private var onFindAll: suspend () -> Unit = {}
    private val scoreDao = object : SourceScoreDao by db.getSourceScoreDao() {
        override suspend fun clear() {
            if (isDiskBroken) throw IOException("disk")
            db.getSourceScoreDao().clear()
        }

        override suspend fun replaceAll(rows: List<SourceScoreEntity>) {
            db.getSourceScoreDao().replaceAll(rows)
            onReplace()
        }

        override suspend fun findAll(): List<SourceScoreEntity> {
            onFindAll()
            return db.getSourceScoreDao().findAll()
        }
    }

    private val service = SourceScoreService(
        probes = db.getSourceProbeDao(),
        scores = scoreDao,
        api = SourceScoreApi(HttpClient(MockEngine { request ->
            etags += request.headers[HttpHeaders.IfNoneMatch]
            onRequest()
            val text = body ?: throw IOException("unreachable")
            respond(text, status, headersOf(HttpHeaders.ETag, "W/\"1\""))
        }), "https://score.example"),
        stateStore = store,
        switches = { switches },
        nowMillis = { now },
    )

    @AfterTest
    fun close() = db.close()

    private fun snapshot(sources: String = entry("A"), schema: Int = 1, region: String = switches.region.name) =
        """{"schema":$schema,"algo":1,"region":"$region","generated_at":${now / 1000},"window_days":30,
        "priors":{"manga":{"st":0.6}},"sources":[$sources]}"""

    private fun entry(id: String, medium: String = "manga", st: Double = 0.9) =
        """{"id":"$id","m":"$medium","st":$st,"pop":0.5,"n":100,"nr":10,"ch":0.0,"ops":[null,0.9,null,null]}"""

    private suspend fun rank(source: String = "A2") = service.board().rank(source, SourceMedium.MANGA, false).rank

    private suspend fun download() {
        body = snapshot(entry("A2") + "," + entry("B2", st = 0.2))
        assertEquals(SourceScoreSyncResult.UPDATED, service.sync())
    }

    @Test
    fun `turned off - no request, no cache, local scores only`() = runBlocking {
        db.getSourceProbeDao().accumulate(listOf(
            SourceProbeEntity(SourceScoring.dayOf(now), "B2", "manga", "details", false, 50, 0, 0, 0, ""),
        ))
        val local = rank("B2")
        download()
        switches = SourceScoreSwitches()
        assertNull(service.community(), "off counts at once, before the cache is gone")
        assertEquals(SourceScoreSyncResult.DISABLED, service.sync(force = true))
        assertEquals(1, etags.size)
        assertEquals(0, db.getSourceScoreDao().count())
        assertNull(store.value)
        assertEquals(local, rank("B2"))
        assertEquals(SourceScoring.DEFAULT_PRIOR, rank("A2"), 1e-9)
    }

    @Test
    fun `turned off during the download - the answer is dropped`() = runBlocking {
        body = snapshot()
        onRequest = { switches = SourceScoreSwitches() }
        assertEquals(SourceScoreSyncResult.DISABLED, service.sync())
        assertEquals(0, db.getSourceScoreDao().count())
    }

    @Test
    fun `never downloaded - every source ranks the same`() = runBlocking {
        assertNull(service.community())
        assertEquals(SourceScoreSyncResult.FAILED, service.sync())
        assertNull(service.community())
        assertEquals(rank("A2"), rank("B2"))
        assertEquals(SourceScoreSyncError.NETWORK, service.state().lastError)
    }

    @Test
    fun `unreachable - the old snapshot fades and is gone after 30 days`() = runBlocking {
        val none = rank()
        download()
        val fresh = rank()
        body = null
        now += 15 * DAY
        assertEquals(SourceScoreSyncResult.FAILED, service.sync())
        assertNotNull(service.community())
        assertEquals(fresh, rank(), 1e-9, "nothing local to outweigh it yet")
        now += 16 * DAY
        assertEquals(SourceScoreSyncResult.FAILED, service.sync())
        assertEquals(none, rank(), "as if turned off")
        assertEquals(2, db.getSourceScoreDao().count())
    }

    @Test
    fun `an empty snapshot is a cold start, not an error`() = runBlocking {
        val none = rank()
        body = snapshot(sources = "")
        assertEquals(SourceScoreSyncResult.UPDATED, service.sync())
        assertEquals(none, rank())
        assertNull(service.state().lastError)
    }

    @Test
    fun `a newer schema, broken JSON and server errors keep the old snapshot`() = runBlocking {
        download()
        val stored = db.getSourceScoreDao().findAll()
        val cases = listOf(
            Triple(snapshot(schema = 2), HttpStatusCode.OK, SourceScoreSyncError.UNSUPPORTED_SCHEMA),
            Triple("<html>login</html>", HttpStatusCode.OK, SourceScoreSyncError.MALFORMED),
            // Valid JSON of the right schema that is still not a snapshot.
            Triple("""{"schema":1,"sources":[{"id":"A"}]}""", HttpStatusCode.OK, SourceScoreSyncError.MALFORMED),
            Triple("", HttpStatusCode.ServiceUnavailable, SourceScoreSyncError.HTTP),
        )
        for ((text, code, error) in cases) {
            body = text
            status = code
            assertEquals(SourceScoreSyncResult.FAILED, service.sync(force = true), text)
            assertEquals(error, service.state().lastError)
            assertEquals("W/\"1\"", service.state().etag)
            assertEquals(stored, db.getSourceScoreDao().findAll())
        }
    }

    @Test
    fun `checks daily, sends the ETag and accepts 304`() = runBlocking {
        download()
        now += DAY - 1
        assertEquals(SourceScoreSyncResult.NOT_DUE, service.sync())
        now += 1
        status = HttpStatusCode.NotModified
        body = ""
        assertEquals(SourceScoreSyncResult.NOT_MODIFIED, service.sync())
        assertEquals(SourceScoreSyncResult.NOT_DUE, service.sync())
        assertEquals(listOf(null, "W/\"1\""), etags)
        assertEquals(2, service.community()!!.sources.size)
    }

    @Test
    fun `failures wait 1, 2, 4 hours and at most a day`() = runBlocking {
        val waits = List(7) {
            assertEquals(SourceScoreSyncResult.FAILED, service.sync())
            val wait = service.state().nextAttemptAt - now
            now += wait - 1
            assertEquals(SourceScoreSyncResult.NOT_DUE, service.sync())
            now += 1
            wait / HOUR
        }
        assertEquals(listOf<Long>(1, 2, 4, 8, 16, 24, 24), waits)
        download()
        assertEquals(0, service.state().failures)
    }

    @Test
    fun `a clock set back does not stop the checks`() = runBlocking {
        download()
        now -= 40 * DAY
        assertEquals(SourceScoreSyncResult.UPDATED, service.sync())
    }

    @Test
    fun `another region, or rows that went missing, are downloaded without the ETag`() = runBlocking {
        download()
        switches = switches.copy(region = SourceScoreRegion.EU)
        assertNull(service.community(), "the old region's scores are gone at once")
        body = snapshot(entry("A2"))
        assertEquals(SourceScoreSyncResult.UPDATED, service.sync())
        assertEquals("EU", service.state().region)
        db.getSourceScoreDao().clear()
        assertEquals(SourceScoreSyncResult.UPDATED, service.sync(force = true))
        assertEquals(listOf<String?>(null, null, null), etags)
    }

    @Test
    fun `a failed removal stays pending, shows nothing and asks for nothing until it is done`() = runBlocking {
        download()
        switches = switches.copy(download = false)
        isDiskBroken = true
        assertEquals(SourceScoreSyncResult.CLEANUP_PENDING, service.sync())
        assertTrue(service.isCleanupPending())
        assertEquals(2, db.getSourceScoreDao().count(), "still there, and said so")
        assertNull(service.community())
        // Turned on again before the rows are gone: they do not come back, and nothing is downloaded over them.
        switches = switches.copy(download = true)
        assertNull(service.community())
        assertEquals(SourceScoreSyncResult.CLEANUP_PENDING, service.sync(force = true))
        assertTrue(service.isCleanupPending())
        switches = switches.copy(download = false)
        isDiskBroken = false
        assertEquals(SourceScoreSyncResult.DISABLED, service.sync())
        assertFalse(service.isCleanupPending())
        assertEquals(0, db.getSourceScoreDao().count())
        assertEquals(1, etags.size, "none of this asked the server")
    }

    @Test
    fun `a removal that was only noted is found again`() = runBlocking {
        download()
        service.markCleanupPending()
        assertFalse(service.isCleanupPending(), "nothing to remove while scores are on")
        assertNotNull(service.community())
        switches = switches.copy(download = false)
        service.markCleanupPending()
        assertTrue(service.isCleanupPending())
        assertEquals(SourceScoreSyncResult.DISABLED, service.sync())
        assertFalse(service.isCleanupPending())
    }

    @Test
    fun `off and on again before the removal - it is done first, then downloaded anew`() = runBlocking {
        download()
        switches = switches.copy(download = false)
        service.markCleanupPending()
        switches = switches.copy(download = true)
        assertTrue(service.isCleanupPending())
        assertNull(service.community())
        var storedAtRequest = -1
        onRequest = { storedAtRequest = db.getSourceScoreDao().count() }
        assertEquals(SourceScoreSyncResult.UPDATED, service.sync())
        assertEquals(0, storedAtRequest)
        assertEquals(listOf<String?>(null, null), etags, "nothing is left that an ETag could stand for")
        assertFalse(service.isCleanupPending())
        assertEquals(2, service.community()!!.sources.size)
    }

    @Test
    fun `off and on again during a request - its answer is dropped and the old rows go`() = runBlocking {
        download()
        val offAndOn = {
            switches = switches.copy(download = false)
            service.markCleanupPending()
            switches = switches.copy(download = true)
        }
        body = snapshot(entry("LATE"))
        onRequest = { offAndOn() }
        assertEquals(SourceScoreSyncResult.SUPERSEDED, service.sync(force = true))
        assertEquals(0, db.getSourceScoreDao().count())
        assertNull(service.community())
        assertFalse(service.isCleanupPending())

        // The same while the rows are being written: the state written after them must not hide the removal.
        onRequest = {}
        onReplace = offAndOn
        assertEquals(SourceScoreSyncResult.SUPERSEDED, service.sync(force = true))
        assertEquals(0, db.getSourceScoreDao().count())
        assertNull(store.value)

        onReplace = {}
        assertEquals(SourceScoreSyncResult.UPDATED, service.sync(force = true))
        assertNotNull(service.community())
    }

    @Test
    fun `a page that reads during a download gets one snapshot, never rows of another`() = runBlocking {
        fun generation(st: Double, nr: Int) = snapshot(entry("A2", st = st).replace("\"nr\":10", "\"nr\":$nr"))
        fun describe(scores: CommunitySourceScores?) = scores?.let {
            val entry = it.sources.values.single()
            Triple(it.generatedAt, entry.stability, entry.regionSamples)
        }
        body = generation(0.9, 10)
        service.sync()
        val old = Triple(now / 1000, 0.9, 10)
        assertEquals(old, describe(service.community()))

        now += DAY
        body = generation(0.2, 40)
        val new = Triple(now / 1000, 0.2, 40)
        // The page has read the state and is about to read the rows when the download comes in.
        val isReading = CompletableDeferred<Unit>()
        val goOn = CompletableDeferred<Unit>()
        onFindAll = {
            isReading.complete(Unit)
            goOn.await()
        }
        val page = async(Dispatchers.Default) { service.community() }
        isReading.await()
        val answered = CompletableDeferred<Unit>()
        onRequest = { answered.complete(Unit) }
        val sync = async(Dispatchers.Default) { service.sync() }
        answered.await()
        assertNull(withTimeoutOrNull(200) { sync.await() }, "the new rows wait for the reader")
        goOn.complete(Unit)
        assertEquals(old, describe(page.await()))
        assertEquals(SourceScoreSyncResult.UPDATED, sync.await())
        assertEquals(new, describe(service.community()))
    }

    @Test
    fun `a page does not wait for the server`() = runBlocking {
        download()
        val answer = CompletableDeferred<Unit>()
        val isAsked = CompletableDeferred<Unit>()
        onRequest = {
            isAsked.complete(Unit)
            answer.await()
        }
        val sync = async(Dispatchers.Default) { service.sync(force = true) }
        isAsked.await()
        assertNotNull(withTimeoutOrNull(5_000) { service.community() })
        answer.complete(Unit)
        assertEquals(SourceScoreSyncResult.UPDATED, sync.await())
    }

    @Test
    fun `rows the state does not describe are not shown`() = runBlocking {
        download()
        val before = store.value
        now += DAY
        download()
        assertNotNull(service.community())
        // The process ended after the rows were replaced and before the state was.
        store.value = before
        assertNull(service.community())
    }

    @Test
    fun `turned off while the rows are written - they go again`() = runBlocking {
        body = snapshot()
        onReplace = { switches = SourceScoreSwitches() }
        assertEquals(SourceScoreSyncResult.DISABLED, service.sync())
        assertEquals(0, db.getSourceScoreDao().count())
        assertNull(store.value)
    }

    @Test
    fun `an answer for a region the reader has left is dropped`() = runBlocking {
        download()
        val stored = db.getSourceScoreDao().findAll()
        body = snapshot(entry("LATE"))
        onRequest = { switches = switches.copy(region = SourceScoreRegion.EU) }
        assertEquals(SourceScoreSyncResult.SUPERSEDED, service.sync(force = true))
        assertEquals(stored, db.getSourceScoreDao().findAll())
        assertNull(service.community())
    }

    @Test
    fun `a snapshot of another region than the one asked for is refused`() = runBlocking {
        body = snapshot(region = "EU")
        assertEquals(SourceScoreSyncResult.FAILED, service.sync())
        assertEquals(SourceScoreSyncError.MALFORMED, service.state().lastError)
        assertEquals(0, db.getSourceScoreDao().count())
    }

    @Test
    fun `region samples belong to one medium of a source`() = runBlocking {
        body = snapshot(entry("A2") + "," + entry("A2", medium = "novel").replace("\"nr\":10", "\"nr\":40"))
        service.sync()
        val sources = service.community()!!.sources
        assertEquals(10, sources.getValue(SourceScoreKey("A2", SourceMedium.MANGA)).regionSamples)
        assertEquals(40, sources.getValue(SourceScoreKey("A2", SourceMedium.NOVEL)).regionSamples)
    }

    @Test
    fun `rows that break the rules are left out`() = runBlocking {
        body = snapshot(listOf(entry("A2"), entry("A2", st = 0.1), entry("JSON_X"), entry("A2", "audio"), entry("B2", st = 7.0)).joinToString(","))
        service.sync()
        val rows = db.getSourceScoreDao().findAll().associateBy { it.source }
        assertEquals(setOf("A2", "B2"), rows.keys)
        assertEquals(0.9, rows.getValue("A2").stability)
        assertEquals(1.0, rows.getValue("B2").stability)
    }

    private companion object {
        const val HOUR = 60 * 60 * 1000L
        const val DAY = 24 * HOUR
    }
}
