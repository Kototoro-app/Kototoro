package org.skepsun.kototoro.core.library.sourcescore

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import java.io.IOException
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.sourcescore.SourceScoreApi
import org.skepsun.kototoro.sourcescore.data.SourceProbeEntity
import org.skepsun.kototoro.sourcescore.data.SourceProbeDao
import org.skepsun.kototoro.sourcescore.domain.LatencyHistogram
import org.skepsun.kototoro.sourcescore.domain.SourceScorePendingUploadState
import org.skepsun.kototoro.sourcescore.domain.SourceScoreDays
import org.skepsun.kototoro.sourcescore.domain.SourceScoreRegion
import org.skepsun.kototoro.sourcescore.domain.SourceScoreUploadState

class SourceScoreUploadTest {

    private class MemoryStore : SourceScoreStateStore {
        var value: String? = null
        var failWrites = false
        override fun read() = value
        override fun write(value: String?): Boolean {
            if (failWrites) return false
            this.value = value
            return true
        }
    }

    private data class Post(val body: ByteArray, val nonce: String?, val at: Long)

    private data class PostReply(
        val status: HttpStatusCode,
        val body: String = """{"accepted":1,"dropped":{"source":0,"duplicate":0,"zero":0}}""",
        val headers: io.ktor.http.Headers = headersOf(HttpHeaders.ContentType, "application/json"),
    )

    private val db = Room.inMemoryDatabaseBuilder<MangaDatabase>()
        .setDriver(BundledSQLiteDriver()).setQueryCoroutineContext(Dispatchers.IO).build()
    private val syncStore = MemoryStore()
    private val uploadStore = MemoryStore()
    private val secret = ByteArray(32) { it.toByte() }
    private var storedKey: ByteArray? = secret.copyOf()
    private var keyAvailable = true
    private var keyStateOverride: SourceScoreUploadKeyState? = null
    private var keyCreations = 0
    private var keyDeletions = 0
    private val keyStore = object : SourceScoreUploadKeyStore {
        override fun isAvailable() = keyAvailable
        override fun read(): SourceScoreUploadKeyState {
            keyStateOverride?.let { return it }
            if (!keyAvailable) return SourceScoreUploadKeyState.NotFound
            return storedKey?.let { SourceScoreUploadKeyState.Present(it.copyOf()) }
                ?: SourceScoreUploadKeyState.NotFound
        }
        override fun readOrNull(): ByteArray? = (read() as? SourceScoreUploadKeyState.Present)?.key
        override fun getOrCreate(): ByteArray? {
            keyCreations++
            if (!keyAvailable) return null
            when (val state = read()) {
                is SourceScoreUploadKeyState.Present -> return state.key.copyOf()
                SourceScoreUploadKeyState.TransientUnavailable,
                SourceScoreUploadKeyState.Corrupted -> return null
                SourceScoreUploadKeyState.NotFound -> Unit
            }
            return ByteArray(32) { (it + 7).toByte() }.also { storedKey = it }
        }
        override fun delete() {
            keyDeletions++
            storedKey = null
            keyStateOverride = null
        }
    }

    private val day27 = SourceScoreDays.parse("2026-12-27")!!
    private val today = SourceScoreDays.parse("2026-12-28")!!
    private var now = today * DAY + 12 * HOUR
    private var uploadSince = day27
    private var switches = SourceScoreSwitches(upload = true, adult = false, region = SourceScoreRegion.APAC)
    private val adultSources = mutableSetOf<String>()
    private var metaBits = 0
    private var metaChecks = 0
    private var metaBodyBytes = 65536
    private var metaRows = 256
    private var metaSources = 128
    private var metaUploadFromOffset = -3L
    private var metaUploadToOffset = -1L
    private var metaWithdrawFromOffset = -7L
    private var metaWithdrawToOffset = -1L
    private var nextMetaFailure: Triple<HttpStatusCode, String, String?>? = null
    private val posts = mutableListOf<Post>()
    private val replies = ArrayDeque<PostReply>()
    private var onMeta: (Int) -> Unit = {}
    private var onPost: (Int) -> Unit = {}
    private var metaOverride: String? = null

    private fun metaJson(): String {
        val day = SourceScoreDays.today(now)
        fun f(offset: Long) = SourceScoreDays.format(day + offset)
        return """{"v":1,"schema":1,"algo":1,"pow_bits":$metaBits,"today":"${f(0)}",
            "upload_days":{"from":"${f(metaUploadFromOffset)}","to":"${f(metaUploadToOffset)}"},
            "withdraw_days":{"from":"${f(metaWithdrawFromOffset)}","to":"${f(metaWithdrawToOffset)}"},
            "limits":{"body_bytes":$metaBodyBytes,"rows":$metaRows,"sources":$metaSources,"writes_per_day":4}}"""
    }

    private val api = SourceScoreApi(
        HttpClient(MockEngine { request ->
            when (request.url.encodedPath) {
                "/v1/meta" -> {
                    metaChecks++
                    onMeta(metaChecks)
                    nextMetaFailure?.let { (status, body, retry) ->
                        nextMetaFailure = null
                        val headers = if (retry != null) {
                            headersOf(
                                HttpHeaders.ContentType to listOf("application/json"),
                                HttpHeaders.RetryAfter to listOf(retry),
                            )
                        } else {
                            headersOf(HttpHeaders.ContentType, "application/json")
                        }
                        respond(body, status, headers)
                    } ?: respond(
                        metaOverride ?: metaJson(),
                        HttpStatusCode.OK,
                        headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }
                "/v1/sources/probes" -> {
                    val body = request.body.toByteArray()
                    val nonce = request.headers[SourceScoreApi.HEADER_POW]
                    posts += Post(body, nonce, now)
                    onPost(posts.size)
                    val reply = replies.removeFirstOrNull() ?: PostReply(HttpStatusCode.Accepted)
                    respond(reply.body, reply.status, reply.headers)
                }
                else -> respond("", HttpStatusCode.NotFound)
            }
        }),
        "https://score.example",
        nowMillis = { now },
    )

    private var onFindSince: (suspend (Long) -> Unit)? = null
    private val probeDao = object : SourceProbeDao by db.getSourceProbeDao() {
        override suspend fun findSince(fromDay: Long): List<SourceProbeEntity> {
            onFindSince?.invoke(fromDay)
            return db.getSourceProbeDao().findSince(fromDay)
        }
    }

    private val service = SourceScoreService(
        probes = probeDao,
        scores = db.getSourceScoreDao(),
        api = api,
        stateStore = syncStore,
        switches = { switches },
        nowMillis = { now },
        uploadStateStore = uploadStore,
        uploadSinceDay = { uploadSince },
        uploadKeyStore = keyStore,
        currentAdultSource = { it in adultSources },
        random = Random(1),
    )

    @AfterTest
    fun close() = db.close()

    private fun histogram(vararg counts: Int) =
        LatencyHistogram(List(12) { counts.getOrElse(it) { 0 } }).encode()

    private fun probe(
        day: Long,
        source: String = "MIKAN",
        medium: String = "manga",
        op: String = "details",
        adult: Boolean = false,
        ok: Int = 10,
        fail: Int = 1,
        empty: Int = 0,
        challenge: Int = 0,
        histogram: String = histogram(10),
    ) = SourceProbeEntity(day, source, medium, op, adult, ok, fail, empty, challenge, histogram)

    private suspend fun insert(vararg rows: SourceProbeEntity) {
        db.getSourceProbeDao().accumulate(rows.toList())
    }

    private fun probes(json: String) =
        Json.parseToJsonElement(json).jsonObject.getValue("probes").jsonArray

    private fun dayOf(json: String) =
        Json.parseToJsonElement(json).jsonObject.getValue("day").jsonPrimitive.content

    private suspend fun previewJson(): String? = when (val preview = service.previewNextUpload()) {
        is SourceScoreUploadPreview.Ready -> preview.body
        SourceScoreUploadPreview.Empty -> null
        is SourceScoreUploadPreview.TransientError -> error("preview failed: ${preview.error}")
    }

    @Test
    fun `preview is byte for byte the body that upload sends`() = runBlocking {
        insert(probe(day27))
        val preview = previewJson()
        val expected = """{"v":1,"day":"2026-12-27","rid":"5efd4d807409546f360b6be5223ee5cb","region":"APAC","probes":[""" +
            """{"source":"MIKAN","medium":"manga","op":"details","ok":10,"fail":1,"empty":0,"challenge":0,"p50_ms":50,"p90_ms":90}]}"""
        assertEquals(expected, preview)
        assertEquals(SourceScoreUploadResult.UPLOADED, service.uploadOnce())
        assertEquals(1, posts.size)
        assertContentEquals(expected.encodeToByteArray(), posts.single().body)
        assertEquals(day27, service.uploadState().uploadedDays.single())
        assertNull(previewJson(), "the uploaded day is not offered again")
    }

    @Test
    fun `enabling at UTC 2359 never uploads the old day and starts with the next full day`() = runBlocking {
        // Enabled at 23:59 on day27: uploadSince is day28, so day27 is never offered on day28.
        uploadSince = day27 + 1
        insert(probe(day27, source = "BEFORE_AUTH"))
        assertNull(previewJson())
        assertEquals(SourceScoreUploadResult.NO_DATA, service.uploadOnce())
        assertTrue(posts.isEmpty())
        // On day29 only day28 (authorized after enabling) is uploadable.
        now += DAY
        insert(probe(day27 + 1, source = "AFTER_AUTH"))
        val preview = assertNotNull(previewJson())
        assertTrue("AFTER_AUTH" in preview)
        assertFalse("BEFORE_AUTH" in preview)
        assertEquals(SourceScoreDays.format(day27 + 1), dayOf(preview))
        assertEquals(SourceScoreUploadResult.UPLOADED, service.uploadOnce())
        assertFalse("BEFORE_AUTH" in posts.single().body.decodeToString())
        assertTrue("AFTER_AUTH" in posts.single().body.decodeToString())
    }

    @Test
    fun `never uploads days before uploadSince, the current day or older than three days`() = runBlocking {
        uploadSince = today - 2
        insert(
            probe(today - 4, source = "TOO_OLD"),
            probe(today - 3, source = "BEFORE_SINCE"),
            probe(today - 2, source = "OLDEST_ALLOWED"),
            probe(today - 1, source = "NEWER"),
            probe(today, source = "INCOMPLETE"),
        )
        val first = assertNotNull(previewJson())
        assertEquals(SourceScoreDays.format(today - 2), dayOf(first))
        assertTrue("OLDEST_ALLOWED" in first)
        assertFalse("BEFORE_SINCE" in first)
        assertFalse("TOO_OLD" in first)
        assertFalse("INCOMPLETE" in first)

        assertEquals(SourceScoreUploadResult.UPLOADED, service.uploadOnce())
        assertTrue("OLDEST_ALLOWED" in posts.single().body.decodeToString())
        now += 6 * HOUR
        assertEquals(SourceScoreUploadResult.UPLOADED, service.uploadOnce())
        assertEquals(SourceScoreDays.format(today - 1), dayOf(posts[1].body.decodeToString()))
        assertTrue("NEWER" in posts[1].body.decodeToString())
        assertNull(previewJson())
        assertTrue(posts.none { "BEFORE_SINCE" in it.body.decodeToString() || "INCOMPLETE" in it.body.decodeToString() })
    }

    @Test
    fun `uploads one day at a time and waits six hours before the next`() = runBlocking {
        uploadSince = today - 3
        insert(probe(today - 2, source = "FIRST"), probe(today - 1, source = "SECOND"))
        assertEquals(SourceScoreUploadResult.UPLOADED, service.uploadOnce())
        assertEquals(1, posts.size)
        assertEquals(SourceScoreDays.format(today - 2), dayOf(posts[0].body.decodeToString()))
        assertEquals(SourceScoreUploadResult.NOT_DUE, service.uploadOnce())
        assertEquals(1, posts.size)
        now += 6 * HOUR - 1
        assertEquals(SourceScoreUploadResult.NOT_DUE, service.uploadOnce())
        assertEquals(1, posts.size)
        now += 1
        assertEquals(SourceScoreUploadResult.UPLOADED, service.uploadOnce())
        assertEquals(2, posts.size)
        assertEquals(SourceScoreDays.format(today - 1), dayOf(posts[1].body.decodeToString()))
        now += 6 * HOUR
        assertEquals(SourceScoreUploadResult.NO_DATA, service.uploadOnce())
    }

    @Test
    fun `filtered adult rows are left out until the adult switch is on`() = runBlocking {
        insert(probe(day27, source = "SAFE"), probe(day27, source = "HENTAI_1", medium = "video", adult = true))
        switches = switches.copy(adult = false)
        val withoutAdult = assertNotNull(previewJson())
        assertTrue("SAFE" in withoutAdult)
        assertFalse("HENTAI_1" in withoutAdult)
        switches = switches.copy(adult = true)
        val withAdult = assertNotNull(previewJson())
        assertTrue("SAFE" in withAdult)
        assertTrue("HENTAI_1" in withAdult)
        assertTrue("\"adult\":true" in withAdult)
    }

    @Test
    fun `a later NSFW override is unioned with the recorded flag for filtering and JSON`() = runBlocking {
        insert(probe(day27, source = "SAFE"))
        // Yesterday the source was not adult; today the reader marked it NSFW.
        adultSources += "SAFE"
        switches = switches.copy(adult = false)
        assertNull(previewJson(), "a newly adult source must not be uploaded with adult off")
        assertEquals(SourceScoreUploadResult.NO_DATA, service.uploadOnce())
        assertTrue(posts.isEmpty())
        switches = switches.copy(adult = true)
        val json = assertNotNull(previewJson())
        assertTrue("\"adult\":true" in json)
        assertTrue("SAFE" in json)
        // A recorded adult row stays adult even without any current override.
        adultSources.clear()
        insert(probe(day27, source = "HENTAI_2", medium = "video", adult = true))
        val withRecorded = assertNotNull(previewJson())
        assertTrue("HENTAI_2" in withRecorded)
        assertTrue("HENTAI_2\",\"medium\":\"video\",\"op\":\"details\",\"adult\":true" in withRecorded)
    }

    @Test
    fun `counts are clamped to 500 before rendering JSON`() = runBlocking {
        insert(
            probe(
                day27,
                source = "SAFE",
                op = "details",
                ok = 501,
                fail = 1000,
                empty = 999,
                challenge = 777,
            ),
            probe(
                day27,
                source = "SAFE",
                op = "search",
                ok = 10,
                fail = 0,
                empty = 999,
                challenge = 0,
            ),
        )
        switches = switches.copy(adult = true)
        val json = assertNotNull(previewJson())
        val rows = probes(json).associateBy { it.jsonObject.getValue("op").jsonPrimitive.content }
        val details = rows.getValue("details").jsonObject
        assertEquals(500, details.getValue("ok").jsonPrimitive.int)
        assertEquals(500, details.getValue("fail").jsonPrimitive.int)
        assertEquals(500, details.getValue("empty").jsonPrimitive.int)
        assertEquals(500, details.getValue("challenge").jsonPrimitive.int)
        val search = rows.getValue("search").jsonObject
        assertEquals(10, search.getValue("empty").jsonPrimitive.int, "empty is capped at the post-clamp ok count")
        assertEquals(SourceScoreUploadResult.UPLOADED, service.uploadOnce())
        val sent = probes(posts.single().body.decodeToString())
            .associateBy { it.jsonObject.getValue("op").jsonPrimitive.content }
        assertEquals(500, sent.getValue("details").jsonObject.getValue("ok").jsonPrimitive.int)
        assertEquals(10, sent.getValue("search").jsonObject.getValue("empty").jsonPrimitive.int)
    }

    @Test
    fun `turns adult off during a 403 refresh and never sends the old body again`() = runBlocking {
        switches = switches.copy(adult = true)
        insert(probe(day27, source = "ADULT", adult = true))
        replies += PostReply(HttpStatusCode.Forbidden, """{"error":"pow_invalid"}""")
        onPost = { count ->
            if (count == 1) {
                switches = switches.copy(adult = false)
                service.invalidateUploadAuthorization()
            }
        }
        assertEquals(SourceScoreUploadResult.CANCELLED, service.uploadOnce())
        assertEquals(1, posts.size)
        assertTrue(service.uploadState().uploadedDays.isEmpty())
        assertTrue(service.uploadState().discardedDays.isEmpty())
        assertEquals(2, metaChecks)
    }

    @Test
    fun `revoking authorization while the final probe query is suspended prevents the POST`() = runBlocking {
        insert(probe(day27))
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var calls = 0
        onFindSince = { _ ->
            calls++
            if (calls == 2) {
                entered.complete(Unit)
                release.await()
            }
        }
        var result: SourceScoreUploadResult? = null
        val job = launch(Dispatchers.Default) {
            result = service.uploadOnce()
        }
        entered.await()
        service.invalidateUploadAuthorization()
        release.complete(Unit)
        job.join()
        assertEquals(SourceScoreUploadResult.CANCELLED, result)
        assertTrue(posts.isEmpty())
    }

    @Test
    fun `turning adult off while the final probe query is suspended cancels the prepared adult batch`() = runBlocking {
        switches = switches.copy(adult = true)
        insert(probe(day27, source = "SAFE"), probe(day27, source = "ADULT", adult = true))
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var calls = 0
        onFindSince = { _ ->
            calls++
            if (calls == 2) {
                entered.complete(Unit)
                release.await()
            }
        }
        var result: SourceScoreUploadResult? = null
        val job = launch(Dispatchers.Default) {
            result = service.uploadOnce()
        }
        entered.await()
        switches = switches.copy(adult = false)
        service.invalidateUploadAuthorization()
        release.complete(Unit)
        job.join()
        assertEquals(SourceScoreUploadResult.CANCELLED, result)
        assertTrue(posts.isEmpty())
    }

    @Test
    fun `a later NSFW override invalidates a preview prepared before it and the final body marks adult true`() = runBlocking {
        insert(probe(day27, source = "SAFE"))
        switches = switches.copy(adult = true)
        val before = assertNotNull(previewJson())
        assertFalse("\"adult\":true" in before)
        adultSources += "SAFE"
        val after = assertNotNull(previewJson())
        assertTrue("\"adult\":true" in after)
        assertEquals(SourceScoreUploadResult.UPLOADED, service.uploadOnce())
        assertTrue("\"adult\":true" in posts.single().body.decodeToString())
    }

    @Test
    fun `turns upload off while meta is in flight and sends nothing`() = runBlocking {
        insert(probe(day27))
        onMeta = { count ->
            if (count == 1) {
                switches = switches.copy(upload = false)
                service.invalidateUploadAuthorization()
            }
        }
        assertEquals(SourceScoreUploadResult.CANCELLED, service.uploadOnce())
        assertTrue(posts.isEmpty())
    }

    @Test
    fun `turns adult off while meta is in flight and sends nothing`() = runBlocking {
        insert(probe(day27, source = "SAFE"))
        switches = switches.copy(adult = true)
        onMeta = { count ->
            if (count == 1) {
                switches = switches.copy(adult = false)
                service.invalidateUploadAuthorization()
            }
        }
        assertEquals(SourceScoreUploadResult.CANCELLED, service.uploadOnce())
        assertTrue(posts.isEmpty())
    }

    @Test
    fun `metadata cached for five minutes is refreshed on a 403 and the nonce computed once more`() = runBlocking {
        insert(probe(day27))
        replies += PostReply(HttpStatusCode.Forbidden, """{"error":"pow_invalid"}""")
        onPost = { count -> if (count == 1) metaBits = 4 }
        // Initial metadata (bits 0) is fetched once, then a refreshed /v1/meta (bits 4) after the 403.
        assertEquals(SourceScoreUploadResult.UPLOADED, service.uploadOnce())
        assertEquals(2, metaChecks)
        assertEquals(2, posts.size)
        assertContentEquals(posts[0].body, posts[1].body)
        assertEquals("0", posts[0].nonce)
        val nonce = assertNotNull(posts[1].nonce)
        assertTrue(
            SourceScoreCrypto.verify("2026-12-27", "5efd4d807409546f360b6be5223ee5cb", posts[1].body, nonce, 4),
        )
        assertEquals(day27, service.uploadState().uploadedDays.single())
    }

    @Test
    fun `a second 403 discards the day instead of retrying again`() = runBlocking {
        insert(probe(day27))
        replies += PostReply(HttpStatusCode.Forbidden, """{"error":"pow_required"}""")
        replies += PostReply(HttpStatusCode.Forbidden, """{"error":"pow_invalid"}""")
        onPost = { count -> if (count == 1) metaBits = 4 }
        assertEquals(SourceScoreUploadResult.DISCARDED, service.uploadOnce())
        assertEquals(2, posts.size)
        assertEquals(2, metaChecks)
        assertTrue(day27 in service.uploadState().discardedDays)
        assertTrue(service.uploadState().uploadedDays.isEmpty())
        assertNull(previewJson())
    }

    @Test
    fun `400, 413, 415 and 422 discard the day without a retry`() = runBlocking {
        val statuses = listOf(
            HttpStatusCode.BadRequest,
            HttpStatusCode.PayloadTooLarge,
            HttpStatusCode.UnsupportedMediaType,
            HttpStatusCode.UnprocessableEntity,
        )
        val errors = listOf("bad_probe", "body_too_large", "unsupported_encoding", "too_many_rows")
        for ((index, status) in statuses.withIndex()) {
            uploadStore.value = null
            db.getSourceProbeDao().clear()
            insert(probe(today - 1, source = "SRC$index"))
            replies += PostReply(status, """{"error":"${errors[index]}"}""")
            assertEquals(SourceScoreUploadResult.DISCARDED, service.uploadOnce())
            assertTrue(today - 1 in service.uploadState().discardedDays)
            assertNull(previewJson())
        }
        assertEquals(4, posts.size)
    }

    @Test
    fun `429 obeys Retry-After and retries the same day`() = runBlocking {
        insert(probe(day27))
        replies += PostReply(
            HttpStatusCode.TooManyRequests,
            """{"error":"rate_limited","retry_after":21600}""",
            headersOf(
                HttpHeaders.ContentType to listOf("application/json"),
                HttpHeaders.RetryAfter to listOf("21600"),
            ),
        )
        assertEquals(SourceScoreUploadResult.RATE_LIMITED, service.uploadOnce())
        assertEquals(1, posts.size)
        assertEquals(now + 21_600_000L, service.uploadState().nextAttemptAt)
        assertEquals("rate_limited", service.uploadState().lastError)
        assertEquals(SourceScoreUploadResult.NOT_DUE, service.uploadOnce())
        assertEquals(1, posts.size)
        now = service.uploadState().nextAttemptAt - 1
        assertEquals(SourceScoreUploadResult.NOT_DUE, service.uploadOnce())
        now += 1
        assertEquals(SourceScoreUploadResult.UPLOADED, service.uploadOnce())
        assertEquals(2, posts.size)
        assertContentEquals(posts[0].body, posts[1].body)
    }

    @Test
    fun `503 honors Retry-After and otherwise uses the six-hour floor from response time`() = runBlocking {
        insert(probe(day27))
        replies += PostReply(
            HttpStatusCode.ServiceUnavailable,
            """{"error":"busy","retry_after":300}""",
            headersOf(
                HttpHeaders.ContentType to listOf("application/json"),
                HttpHeaders.RetryAfter to listOf("300"),
            ),
        )
        onPost = { count -> if (count == 1) now += 5_000L }
        assertEquals(SourceScoreUploadResult.FAILED, service.uploadOnce())
        val received = now
        assertEquals(received + 6 * HOUR, service.uploadState().nextAttemptAt)
        assertTrue(service.uploadState().lastSubmittedAt > 0)
        now = service.uploadState().nextAttemptAt
        replies += PostReply(HttpStatusCode.ServiceUnavailable, """{"error":"busy"}""")
        assertEquals(SourceScoreUploadResult.FAILED, service.uploadOnce())
        assertEquals(now + 6 * HOUR, service.uploadState().nextAttemptAt)
        now = service.uploadState().nextAttemptAt
        replies += PostReply(HttpStatusCode.ServiceUnavailable, """{"error":"busy"}""")
        assertEquals(SourceScoreUploadResult.FAILED, service.uploadOnce())
        assertEquals(now + 6 * HOUR, service.uploadState().nextAttemptAt)
    }

    @Test
    fun `Retry-After longer than 24 hours is preserved and still blocks the next attempt`() = runBlocking {
        insert(probe(day27))
        replies += PostReply(
            HttpStatusCode.TooManyRequests,
            """{"error":"rate_limited","retry_after":100000}""",
            headersOf(
                HttpHeaders.ContentType to listOf("application/json"),
                HttpHeaders.RetryAfter to listOf("100000"),
            ),
        )
        assertEquals(SourceScoreUploadResult.RATE_LIMITED, service.uploadOnce())
        val expected = now + 100_000_000L
        assertEquals(expected, service.uploadState().nextAttemptAt)
        now = expected - 1
        assertEquals(SourceScoreUploadResult.NOT_DUE, service.uploadOnce())
        assertEquals(1, posts.size)
    }

    @Test
    fun `meta failures keep their Retry-After and are not ignored above 24 hours`() = runBlocking {
        insert(probe(day27))
        nextMetaFailure = Triple(
            HttpStatusCode.TooManyRequests,
            """{"error":"rate_limited","retry_after":7200}""",
            "7200",
        )
        assertEquals(SourceScoreUploadResult.RATE_LIMITED, service.uploadOnce())
        assertTrue(posts.isEmpty())
        assertEquals(now + 7_200_000L, service.uploadState().nextAttemptAt)
        assertEquals("meta_rate_limited", service.uploadState().lastError)

        uploadStore.value = null
        now += DAY
        nextMetaFailure = Triple(
            HttpStatusCode.ServiceUnavailable,
            """{"error":"busy","retry_after":90000}""",
            "90000",
        )
        assertEquals(SourceScoreUploadResult.FAILED, service.uploadOnce())
        assertEquals(now + 90_000_000L, service.uploadState().nextAttemptAt)
        assertEquals("meta_503", service.uploadState().lastError)
        now = service.uploadState().nextAttemptAt - 1
        assertEquals(SourceScoreUploadResult.NOT_DUE, service.uploadOnce())
        assertTrue(posts.isEmpty())
    }

    @Test
    fun `server upload window and limits intersect with the local ones`() = runBlocking {
        insert(
            probe(day27, source = "AA"),
            probe(day27, source = "BB"),
            probe(day27, source = "CC"),
        )
        metaRows = 2
        val limited = assertNotNull(previewJson())
        assertEquals(2, probes(limited).size)
        now += 6 * 60 * 1000L // let the API's five-minute meta cache expire
        metaRows = 256
        metaUploadToOffset = -2L
        assertNull(previewJson(), "the server window excludes yesterday")
        assertEquals(SourceScoreUploadResult.NO_DATA, service.uploadOnce())
        now += 6 * 60 * 1000L
        metaUploadToOffset = -1L
        metaBodyBytes = 4096
        val rows = (0 until 100).map { probe(day27, source = "SRC%03d".format(it)) }
        insert(*rows.toTypedArray())
        val limitedBody = assertNotNull(previewJson())
        assertTrue(limitedBody.encodeToByteArray().size <= 4096)
        assertTrue(probes(limitedBody).size < 100)
    }

    @Test
    fun `preview and upload are rebuilt when midnight, region, key or buckets change`() = runBlocking {
        uploadSince = today - 3
        insert(probe(today - 3, source = "OLDEST"), probe(today - 2, source = "NEXT"))
        val beforeMidnight = assertNotNull(previewJson())
        assertEquals(SourceScoreDays.format(today - 3), dayOf(beforeMidnight))
        now += DAY
        val afterMidnight = assertNotNull(previewJson())
        assertEquals(SourceScoreDays.format(today - 2), dayOf(afterMidnight))
        assertNotEquals(beforeMidnight, afterMidnight)

        switches = switches.copy(region = SourceScoreRegion.APAC)
        val apac = assertNotNull(previewJson())
        assertTrue("\"region\":\"APAC\"" in apac)
        switches = switches.copy(region = SourceScoreRegion.EU)
        val eu = assertNotNull(previewJson())
        assertTrue("\"region\":\"EU\"" in eu)
        assertNotEquals(apac, eu)
        assertEquals(SourceScoreUploadResult.UPLOADED, service.uploadOnce())
        assertContentEquals(eu.encodeToByteArray(), posts.single().body)

        // Key rotation invalidates the cached preview and pseudonym.
        switches = switches.copy(region = SourceScoreRegion.APAC, upload = true)
        db.getSourceProbeDao().clear()
        now = today * DAY + 12 * HOUR
        uploadStore.value = null
        insert(probe(today - 1, source = "KEYED"))
        val oldKeyJson = assertNotNull(previewJson())
        val oldRid = Json.parseToJsonElement(oldKeyJson).jsonObject.getValue("rid").jsonPrimitive.content
        storedKey = ByteArray(32) { (it + 99).toByte() }
        val newKeyJson = assertNotNull(previewJson())
        val newRid = Json.parseToJsonElement(newKeyJson).jsonObject.getValue("rid").jsonPrimitive.content
        assertNotEquals(oldRid, newRid)
        assertEquals(SourceScoreCrypto.rid(storedKey!!, SourceScoreDays.format(today - 1)), newRid)

        // Clearing the buckets invalidates the preview and leaves nothing to send.
        db.getSourceProbeDao().clear()
        assertNull(previewJson())
        assertEquals(SourceScoreUploadResult.NO_DATA, service.uploadOnce())
        assertEquals(1, posts.size)
    }

    @Test
    fun `rows landing after a preview invalidate the cached batch instead of sending the old body`() = runBlocking {
        insert(probe(day27, source = "EARLY"))
        val before = assertNotNull(previewJson())
        insert(probe(day27, source = "LATE"))
        val after = assertNotNull(previewJson())
        assertNotEquals(before, after)
        assertTrue("LATE" in after)
        assertEquals(SourceScoreUploadResult.UPLOADED, service.uploadOnce())
        assertContentEquals(after.encodeToByteArray(), posts.single().body)
    }

    @Test
    fun `GLOBAL region is normalized to OTHER in the upload body`() = runBlocking {
        insert(probe(day27))
        switches = switches.copy(region = SourceScoreRegion.GLOBAL)
        val json = assertNotNull(previewJson())
        assertTrue("\"region\":\"OTHER\"" in json)
        assertEquals(SourceScoreUploadResult.UPLOADED, service.uploadOnce())
        assertTrue("\"region\":\"OTHER\"" in posts.single().body.decodeToString())
    }

    @Test
    fun `truncates at 256 rows and keeps the clamped body within 64 KiB`() = runBlocking {
        uploadSince = today - 3
        val rows = buildList {
            for (i in 0 until 100) {
                for (op in listOf("search", "details", "chapters")) {
                    add(probe(today - 1, source = "SRC%03d".format(i), op = op))
                }
            }
        }
        insert(*rows.toTypedArray())
        val json = assertNotNull(previewJson())
        assertEquals(256, probes(json).size)
        assertTrue(json.encodeToByteArray().size <= 65_536)
        assertTrue(probes(json).map { it.jsonObject.getValue("source").jsonPrimitive.content }.toSet().size <= 128)
    }

    @Test
    fun `truncates at 128 distinct sources`() = runBlocking {
        uploadSince = today - 3
        val rows = (0 until 300).map { probe(today - 1, source = "SRC%03d".format(it)) }
        insert(*rows.toTypedArray())
        val json = assertNotNull(previewJson())
        val items = probes(json)
        assertEquals(128, items.size)
        assertEquals(128, items.map { it.jsonObject.getValue("source").jsonPrimitive.content }.toSet().size)
        assertTrue(json.encodeToByteArray().size <= 65_536)
    }

    @Test
    fun `truncates at 64 KiB without exceeding promised counts`() = runBlocking {
        uploadSince = today - 3
        switches = switches.copy(adult = true)
        val longId = "CLOUDSTREAM_" + "a".repeat(80)
        val lastBucket = histogram(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 10)
        val rows = buildList {
            for (i in 0 until 128) {
                val source = longId.dropLast(3) + "%03d".format(i % 1000)
                for (op in listOf("details", "content")) {
                    add(
                        probe(
                            today - 1,
                            source = source,
                            medium = "video",
                            op = op,
                            adult = true,
                            ok = 500,
                            fail = 500,
                            empty = 500,
                            challenge = 500,
                            histogram = lastBucket,
                        ),
                    )
                }
            }
        }
        insert(*rows.toTypedArray())
        val json = assertNotNull(previewJson())
        val bytes = json.encodeToByteArray()
        assertTrue(bytes.size <= 65_536, "body was ${bytes.size} bytes")
        val items = probes(json)
        assertTrue(items.size in 1 until 257, "rows=${items.size}")
        assertTrue(items.map { it.jsonObject.getValue("source").jsonPrimitive.content }.toSet().size <= 128)
        assertTrue(items.all { item ->
            val obj = item.jsonObject
            obj.getValue("ok").jsonPrimitive.int <= 500 &&
                obj.getValue("fail").jsonPrimitive.int <= 500 &&
                obj.getValue("empty").jsonPrimitive.int <= obj.getValue("ok").jsonPrimitive.int &&
                obj.getValue("challenge").jsonPrimitive.int <= 500
        })
    }

    @Test
    fun `withdrawal queues the last seven days, spaces them, and deletes the key when done`() = runBlocking {
        metaBits = 2
        uploadStore.value = SourceScoreUploadState(
            uploadedDays = setOf(today - 8, today - 7, today - 5, today - 1),
        ).encode()
        switches = switches.copy(upload = false)
        service.disableUpload(withdraw = true)
        assertEquals(setOf(today - 7, today - 5, today - 1), service.uploadState().withdrawDays)
        assertNotNull(storedKey, "the key stays while withdrawals are pending")
        assertEquals(0, keyDeletions)

        var steps = 0
        val withdrawnDays = mutableListOf<Long>()
        while (service.uploadState().withdrawDays.isNotEmpty() && steps++ < 10) {
            now = maxOf(now, service.uploadState().nextAttemptAt)
            assertEquals(SourceScoreUploadResult.WITHDRAWN, service.withdrawOnce())
            val last = posts.last()
            val body = last.body.decodeToString()
            val day = SourceScoreDays.parse(dayOf(body))!!
            withdrawnDays += day
            assertTrue("\"probes\":[]" in body)
            val rid = Json.parseToJsonElement(body).jsonObject.getValue("rid").jsonPrimitive.content
            assertEquals(SourceScoreCrypto.rid(secret, SourceScoreDays.format(day)), rid)
            assertTrue(
                SourceScoreCrypto.verify(
                    SourceScoreDays.format(day),
                    rid,
                    last.body,
                    assertNotNull(last.nonce),
                    metaBits,
                ),
            )
        }
        assertEquals(3, withdrawnDays.size)
        assertEquals(listOf(today - 7, today - 5, today - 1), withdrawnDays)
        assertTrue(service.uploadState().withdrawDays.isEmpty())
        assertNull(storedKey, "the key is destroyed after the last day")
        assertTrue(keyDeletions >= 1)
        assertEquals(3, posts.size)
        val rids = posts.map { body ->
            Json.parseToJsonElement(body.body.decodeToString()).jsonObject.getValue("rid").jsonPrimitive.content
        }
        assertEquals(3, rids.toSet().size)
        for (i in 1 until posts.size) {
            assertTrue(posts[i].at - posts[i - 1].at >= 6 * HOUR)
        }
        assertEquals(
            SourceScoreCrypto.rid(secret, SourceScoreDays.format(today - 7)),
            rids[0],
        )
        assertEquals(SourceScoreUploadResult.NO_DATA, service.withdrawOnce())
    }

    @Test
    fun `withdrawal obeys server date window and keeps days outside it queued`() = runBlocking {
        uploadStore.value = SourceScoreUploadState(withdrawDays = setOf(today - 2, today - 1)).encode()
        switches = switches.copy(upload = false)
        metaWithdrawFromOffset = -1L
        metaWithdrawToOffset = -1L
        assertEquals(SourceScoreUploadResult.WITHDRAWN, service.withdrawOnce())
        assertTrue(today - 2 in service.uploadState().withdrawDays)
        assertEquals(SourceScoreDays.format(today - 1), dayOf(posts.single().body.decodeToString()))
    }

    @Test
    fun `turning upload off without withdrawing deletes the key and queue at once`() = runBlocking {
        uploadStore.value = SourceScoreUploadState(
            uploadedDays = setOf(today - 1),
            withdrawDays = setOf(today - 2),
        ).encode()
        switches = switches.copy(upload = false)
        service.disableUpload(withdraw = false)
        assertNull(storedKey)
        assertEquals(1, keyDeletions)
        assertEquals(SourceScoreUploadState(), service.uploadState())
        assertEquals(SourceScoreUploadResult.NO_DATA, service.withdrawOnce())
        assertTrue(posts.isEmpty())
    }

    @Test
    fun `days older than seven days are dropped and the key destroyed once nothing withdrawable remains`() = runBlocking {
        uploadStore.value = SourceScoreUploadState(
            withdrawDays = setOf(today - 8),
        ).encode()
        switches = switches.copy(upload = false)
        assertEquals(SourceScoreUploadResult.NO_DATA, service.withdrawOnce())
        assertNull(storedKey)
        assertEquals(SourceScoreUploadState(), service.uploadState())
        assertTrue(posts.isEmpty())
    }

    @Test
    fun `first withdrawal after an ordinary upload waits six hours`() = runBlocking {
        insert(probe(day27))
        assertEquals(SourceScoreUploadResult.UPLOADED, service.uploadOnce())
        switches = switches.copy(upload = false)
        service.disableUpload(withdraw = true)
        val queued = service.uploadState()
        assertEquals(setOf(day27), queued.withdrawDays)
        assertTrue(queued.nextAttemptAt >= now + 6 * HOUR)
        assertEquals(SourceScoreUploadResult.NOT_DUE, service.withdrawOnce())
        now = queued.nextAttemptAt
        assertEquals(SourceScoreUploadResult.WITHDRAWN, service.withdrawOnce())
        assertEquals(2, posts.size)
    }

    @Test
    fun `withdrawal 429 and 503 keep the queue and back off`() = runBlocking {
        uploadStore.value = SourceScoreUploadState(withdrawDays = setOf(today - 1)).encode()
        switches = switches.copy(upload = false)
        replies += PostReply(
            HttpStatusCode.TooManyRequests,
            """{"error":"rate_limited","retry_after":21600}""",
            headersOf(
                HttpHeaders.ContentType to listOf("application/json"),
                HttpHeaders.RetryAfter to listOf("21600"),
            ),
        )
        assertEquals(SourceScoreUploadResult.RATE_LIMITED, service.withdrawOnce())
        assertEquals(setOf(today - 1), service.uploadState().withdrawDays)
        assertNotNull(storedKey)
        assertEquals(now + 6 * HOUR, service.uploadState().nextAttemptAt)
        now = service.uploadState().nextAttemptAt
        replies += PostReply(HttpStatusCode.ServiceUnavailable, """{"error":"busy"}""")
        assertEquals(SourceScoreUploadResult.FAILED, service.withdrawOnce())
        assertEquals(setOf(today - 1), service.uploadState().withdrawDays)
        assertNotNull(storedKey)
        assertEquals(now + 6 * HOUR, service.uploadState().nextAttemptAt)
        now = service.uploadState().nextAttemptAt
        assertEquals(SourceScoreUploadResult.WITHDRAWN, service.withdrawOnce())
    }

    @Test
    fun `a refused withdrawal keeps its day and key until withdrawn or expired`() = runBlocking {
        uploadStore.value = SourceScoreUploadState(withdrawDays = setOf(today - 1)).encode()
        switches = switches.copy(upload = false)
        replies += PostReply(HttpStatusCode.BadRequest, """{"error":"bad_probe"}""")
        assertEquals(SourceScoreUploadResult.WITHDRAW_REJECTED, service.withdrawOnce())
        assertEquals(setOf(today - 1), service.uploadState().withdrawDays)
        assertNotNull(storedKey)
        assertEquals(0, keyDeletions)
        assertEquals("withdraw_rejected", service.uploadState().lastError)
        assertTrue(service.uploadState().nextAttemptAt >= now + 6 * HOUR)
    }

    @Test
    fun `missing key during withdrawal keeps the queue and backs off instead of destroying it`() = runBlocking {
        storedKey = null
        uploadStore.value = SourceScoreUploadState(withdrawDays = setOf(today - 1)).encode()
        switches = switches.copy(upload = false)
        assertEquals(SourceScoreUploadResult.KEY_UNAVAILABLE, service.withdrawOnce())
        assertEquals(setOf(today - 1), service.uploadState().withdrawDays)
        assertEquals("key_missing", service.uploadState().lastError)
        assertTrue(service.uploadState().nextAttemptAt > now)
        assertTrue(posts.isEmpty())
    }

    @Test
    fun `transient keystore failure keeps the key and queue and retries later`() = runBlocking {
        uploadStore.value = SourceScoreUploadState(withdrawDays = setOf(today - 1)).encode()
        switches = switches.copy(upload = false)
        keyStateOverride = SourceScoreUploadKeyState.TransientUnavailable
        assertEquals(SourceScoreUploadResult.KEY_UNAVAILABLE, service.withdrawOnce())
        assertEquals(setOf(today - 1), service.uploadState().withdrawDays)
        assertNotNull(storedKey)
        assertEquals(0, keyDeletions)
        assertEquals("key_temporary", service.uploadState().lastError)
        assertTrue(service.uploadState().nextAttemptAt > now)
        keyStateOverride = null
        now = service.uploadState().nextAttemptAt
        assertEquals(SourceScoreUploadResult.WITHDRAWN, service.withdrawOnce())
    }

    @Test
    fun `corrupted key with upload history is never overwritten`() = runBlocking {
        uploadStore.value = SourceScoreUploadState(uploadedDays = setOf(today - 1)).encode()
        uploadSince = today - 2
        insert(probe(today - 2, source = "PENDING"))
        keyStateOverride = SourceScoreUploadKeyState.Corrupted
        assertEquals(SourceScoreUploadResult.KEY_UNAVAILABLE, service.uploadOnce())
        assertEquals(0, keyCreations)
        assertEquals(0, keyDeletions)
        assertEquals(secret.copyOf().toList(), storedKey?.toList())
        assertEquals("key_corrupted", service.uploadState().lastError)
        assertFalse(service.prepareUpload())
        assertEquals(0, keyDeletions)
        assertTrue(service.uploadState().uploadedDays.contains(today - 1))
    }

    @Test
    fun `corrupted key without history can be recreated only by an explicit enable`() = runBlocking {
        storedKey = null
        keyStateOverride = SourceScoreUploadKeyState.Corrupted
        assertTrue(service.prepareUpload())
        assertTrue(keyDeletions >= 1)
        assertNotNull(storedKey)
    }

    @Test
    fun `a missing key with upload history is not silently created`() = runBlocking {
        storedKey = null
        uploadStore.value = SourceScoreUploadState(uploadedDays = setOf(today - 2)).encode()
        assertFalse(service.prepareUpload())
        assertEquals(0, keyCreations)
        insert(probe(day27))
        assertEquals(SourceScoreUploadResult.KEY_UNAVAILABLE, service.uploadOnce())
        assertEquals(0, keyCreations)
    }

    @Test
    fun `an unavailable key store refuses upload and never invents or stores a key`() = runBlocking {
        keyAvailable = false
        storedKey = null
        insert(probe(day27))
        assertFalse(service.isUploadKeyAvailable())
        assertFalse(service.prepareUpload())
        assertNull(storedKey)
        assertTrue(service.previewNextUpload() is SourceScoreUploadPreview.TransientError)
        assertEquals(SourceScoreUploadResult.KEY_UNAVAILABLE, service.uploadOnce())
        assertTrue(posts.isEmpty())
        assertNull(storedKey)
    }

    @Test
    fun `a failed upload POST is withdrawn conservatively after its response was lost`() = runBlocking {
        insert(probe(day27))
        replies += PostReply(HttpStatusCode.InternalServerError, """{"error":"busy"}""")
        assertEquals(SourceScoreUploadResult.FAILED, service.uploadOnce())
        assertEquals(setOf(day27), service.uploadState().attemptedDays)
        assertTrue(service.uploadState().lastSubmittedAt > 0)
        switches = switches.copy(upload = false)
        assertTrue(service.disableUpload(withdraw = true))
        assertTrue(day27 in service.uploadState().withdrawDays)
        assertNotNull(storedKey)
        now = maxOf(now, service.uploadState().nextAttemptAt)
        assertEquals(SourceScoreUploadResult.WITHDRAWN, service.withdrawOnce())
        assertEquals(2, posts.size)
        assertTrue("\"probes\":[]" in posts[1].body.decodeToString())
        assertTrue(service.uploadState().attemptedDays.isEmpty())
    }

    @Test
    fun `a failed pre-POST persistence aborts the request without marking the day attempted`() = runBlocking {
        insert(probe(day27))
        uploadStore.failWrites = true
        assertEquals(SourceScoreUploadResult.PERSIST_FAILED, service.uploadOnce())
        assertTrue(posts.isEmpty())
        assertTrue(service.uploadState().attemptedDays.isEmpty())
        assertTrue(service.uploadState().lastSubmittedAt == 0L)
    }

    @Test
    fun `a pending withdrawal intent blocks upload post admission until it clears`() = runBlocking {
        insert(probe(day27))
        service.setUploadWithdrawIntentPending(true)
        assertEquals(SourceScoreUploadResult.CANCELLED, service.uploadOnce())
        assertTrue(posts.isEmpty())

        service.setUploadWithdrawIntentPending(false)
        assertEquals(SourceScoreUploadResult.UPLOADED, service.uploadOnce())
        assertEquals(1, posts.size)
    }

    @Test
    fun `a failed disable commit keeps the key and does not wipe withdrawal intent`() = runBlocking {
        uploadStore.value = SourceScoreUploadState(uploadedDays = setOf(day27)).encode()
        switches = switches.copy(upload = false)
        uploadStore.failWrites = true
        assertFalse(service.disableUpload(withdraw = true))
        assertNotNull(storedKey)
        assertEquals(0, keyDeletions)
        assertEquals(setOf(day27), service.uploadState().uploadedDays)
    }

    @Test
    fun `disabling with withdrawal preserves a long Retry-After instead of shortening it`() = runBlocking {
        val retryUntil = now + 48 * HOUR
        uploadStore.value = SourceScoreUploadState(
            uploadedDays = setOf(day27),
            nextAttemptAt = retryUntil,
        ).encode()
        switches = switches.copy(upload = false)
        assertTrue(service.disableUpload(withdraw = true))
        assertEquals(retryUntil, service.uploadState().nextAttemptAt)
        assertEquals(setOf(day27), service.uploadState().withdrawDays)
    }

    @Test
    fun `a clock set backwards does not skip the six-hour submission spacing`() = runBlocking {
        uploadStore.value = SourceScoreUploadState(lastSubmittedAt = now + HOUR).encode()
        insert(probe(day27))
        assertEquals(SourceScoreUploadResult.NOT_DUE, service.uploadOnce())
        assertTrue(posts.isEmpty())
    }

    @Test
    fun `a 403 refreshed meta that shrinks the server window discards the stale batch without a second POST`() = runBlocking {
        insert(probe(day27))
        replies += PostReply(HttpStatusCode.Forbidden, """{"error":"pow_invalid"}""")
        onMeta = { count -> if (count == 2) metaUploadToOffset = -2L }
        assertEquals(SourceScoreUploadResult.NO_DATA, service.uploadOnce())
        assertEquals(1, posts.size)
        assertEquals(2, metaChecks)
        assertTrue(service.uploadState().uploadedDays.isEmpty())
        assertTrue(service.uploadState().discardedDays.isEmpty())
        assertTrue(service.uploadState().attemptedDays.isEmpty())
    }

    @Test
    fun `a 403 refreshed meta with tighter row limits rebuilds the batch from the same snapshot rules`() = runBlocking {
        insert(probe(day27, source = "AA"), probe(day27, source = "BB"))
        replies += PostReply(HttpStatusCode.Forbidden, """{"error":"pow_invalid"}""")
        onMeta = { count -> if (count == 2) metaRows = 1 }
        assertEquals(SourceScoreUploadResult.UPLOADED, service.uploadOnce())
        assertEquals(2, posts.size)
        assertEquals(2, metaChecks)
        assertEquals(2, probes(posts[0].body.decodeToString()).size)
        assertEquals(1, probes(posts[1].body.decodeToString()).size)
    }

    @Test
    fun `invalid calendar dates in meta are rejected as malformed`() = runBlocking {
        insert(probe(day27))
        metaOverride = metaJson().replace("\"today\":\"2026-12-28\"", "\"today\":\"2026-02-30\"")
        assertTrue(service.previewNextUpload() is SourceScoreUploadPreview.TransientError)
        assertEquals(SourceScoreUploadResult.FAILED, service.uploadOnce())
        assertTrue(posts.isEmpty())
        assertEquals("meta_malformed", service.uploadState().lastError)
    }

    @Test
    fun `a queued withdrawal outside the server window waits for the meta cache instead of busy looping`() = runBlocking {
        uploadStore.value = SourceScoreUploadState(withdrawDays = setOf(today - 1)).encode()
        switches = switches.copy(upload = false)
        metaWithdrawFromOffset = -4L
        metaWithdrawToOffset = -2L
        assertEquals(SourceScoreUploadResult.NOT_DUE, service.withdrawOnce())
        assertTrue(posts.isEmpty())
        assertTrue(service.uploadState().nextAttemptAt >= now + SourceScoreApi.META_CACHE_MILLIS)
        assertEquals(setOf(today - 1), service.uploadState().withdrawDays)
    }

    @Test
    fun `a permanent rejection of a retry never erases an earlier unknown submission`() = runBlocking {
        insert(probe(day27, source = "RETRY"))
        replies += PostReply(HttpStatusCode.InternalServerError, """{"error":"busy"}""")
        assertEquals(SourceScoreUploadResult.FAILED, service.uploadOnce())
        assertEquals(setOf(day27), service.uploadState().attemptedDays)
        now += 6 * HOUR
        replies += PostReply(HttpStatusCode.BadRequest, """{"error":"bad_probe"}""")
        assertEquals(SourceScoreUploadResult.DISCARDED, service.uploadOnce())
        assertTrue(day27 in service.uploadState().attemptedDays, "the earlier unknown POST stays withdrawable")
        assertTrue(day27 in service.uploadState().discardedDays)
        switches = switches.copy(upload = false)
        assertTrue(service.disableUpload(withdraw = true))
        assertTrue(day27 in service.uploadState().withdrawDays)
        assertNotNull(storedKey)
        assertEquals(0, keyDeletions)
    }

    @Test
    fun `a stale 403 refresh that drops a retried day keeps the earlier unknown submission and key`() = runBlocking {
        insert(probe(day27, source = "RETRY"))
        replies += PostReply(HttpStatusCode.InternalServerError, """{"error":"busy"}""")
        assertEquals(SourceScoreUploadResult.FAILED, service.uploadOnce())
        assertEquals(setOf(day27), service.uploadState().attemptedDays)
        now += 6 * HOUR
        replies += PostReply(HttpStatusCode.Forbidden, """{"error":"pow_invalid"}""")
        onMeta = { count -> if (count == 3) metaUploadToOffset = -2L }
        assertEquals(SourceScoreUploadResult.NO_DATA, service.uploadOnce())
        assertTrue(day27 in service.uploadState().attemptedDays)
        assertTrue(service.uploadState().discardedDays.isEmpty())
        switches = switches.copy(upload = false)
        assertTrue(service.disableUpload(withdraw = true))
        assertTrue(day27 in service.uploadState().withdrawDays)
        assertNotNull(storedKey)
        assertEquals(0, keyDeletions)
    }

    @Test
    fun `a 403 refresh that selects another previously attempted day keeps that day's unknown submission`() = runBlocking {
        val day26 = today - 2
        uploadSince = day26
        uploadStore.value = SourceScoreUploadState(attemptedDays = setOf(day27)).encode()
        insert(probe(day26, source = "OLD"), probe(day27, source = "NEW"))
        replies += PostReply(HttpStatusCode.Forbidden, """{"error":"pow_invalid"}""")
        replies += PostReply(HttpStatusCode.BadRequest, """{"error":"bad_probe"}""")
        onMeta = { count -> if (count == 2) metaUploadFromOffset = -1L }

        assertEquals(SourceScoreUploadResult.DISCARDED, service.uploadOnce())
        assertEquals(2, posts.size)
        assertEquals(day26, SourceScoreDays.parse(dayOf(posts[0].body.decodeToString())))
        assertEquals(day27, SourceScoreDays.parse(dayOf(posts[1].body.decodeToString())))
        assertEquals(2, metaChecks)
        assertTrue(day27 in service.uploadState().attemptedDays, "the earlier unknown day B must stay withdrawable")
        assertTrue(day26 !in service.uploadState().attemptedDays, "day A was only newly attempted in this round")

        switches = switches.copy(upload = false)
        assertTrue(service.disableUpload(withdraw = true))
        assertTrue(day27 in service.uploadState().withdrawDays)
        assertNotNull(storedKey)
        assertEquals(0, keyDeletions)
    }

    @Test
    fun `a long Retry-After survives ordinary disable and reopening with a fresh key`() = runBlocking {
        insert(probe(day27))
        nextMetaFailure = Triple(
            HttpStatusCode.TooManyRequests,
            """{"error":"rate_limited","retry_after":172800}""",
            "172800",
        )
        assertEquals(SourceScoreUploadResult.RATE_LIMITED, service.uploadOnce())
        val retryUntil = now + 172_800_000L
        assertEquals(retryUntil, service.uploadState().nextAttemptAt)
        switches = switches.copy(upload = false)
        assertTrue(service.disableUpload(withdraw = false))
        assertNull(storedKey)
        val cleared = service.uploadState()
        assertTrue(cleared.uploadedDays.isEmpty() && cleared.attemptedDays.isEmpty() && cleared.withdrawDays.isEmpty())
        assertEquals(retryUntil, cleared.nextAttemptAt)
        // Throttle-only state is not upload history: reopening may create a fresh key, but the backoff still applies.
        assertTrue(service.prepareUpload())
        assertNotNull(storedKey)
        assertEquals(retryUntil, service.uploadState().nextAttemptAt)
        switches = switches.copy(upload = true)
        uploadSince = today - 1
        assertEquals(SourceScoreUploadResult.NOT_DUE, service.uploadOnce())
        assertTrue(posts.isEmpty())
        assertEquals(retryUntil, service.uploadState().nextAttemptAt)
    }

    @Test
    fun `a long Retry-After survives an empty-queue disable and withdrawal`() = runBlocking {
        val retryUntil = now + 48 * HOUR
        val submittedAt = now - HOUR
        uploadStore.value = SourceScoreUploadState(
            uploadedDays = setOf(today - 8),
            lastSubmittedAt = submittedAt,
            lastSubmittedDay = today - 1,
            nextAttemptAt = retryUntil,
        ).encode()
        switches = switches.copy(upload = false)
        assertTrue(service.disableUpload(withdraw = true))
        assertNull(storedKey)
        val cleared = service.uploadState()
        assertTrue(cleared.uploadedDays.isEmpty() && cleared.attemptedDays.isEmpty() && cleared.withdrawDays.isEmpty())
        assertEquals(retryUntil, cleared.nextAttemptAt)
        assertEquals(submittedAt, cleared.lastSubmittedAt)
    }

    @Test
    fun `completing the last withdrawal keeps still-valid throttle timestamps and destroys the key`() = runBlocking {
        uploadStore.value = SourceScoreUploadState(withdrawDays = setOf(today - 1)).encode()
        switches = switches.copy(upload = false)
        val retryUntil = now + 48 * HOUR
        onPost = { _ ->
            val current = SourceScoreUploadState.decode(uploadStore.value)
            uploadStore.value = current.copy(nextAttemptAt = retryUntil).encode()
        }
        assertEquals(SourceScoreUploadResult.WITHDRAWN, service.withdrawOnce())
        assertNull(storedKey)
        val remaining = service.uploadState()
        assertTrue(remaining.withdrawDays.isEmpty() && remaining.attemptedDays.isEmpty() && remaining.uploadedDays.isEmpty())
        assertEquals(retryUntil, remaining.nextAttemptAt)
        assertTrue(remaining.lastSubmittedAt > 0)
    }

    @Test
    fun `every persistence failure is reported as PERSIST_FAILED`() = runBlocking {
        insert(probe(day27))
        uploadStore.failWrites = true
        nextMetaFailure = Triple(
            HttpStatusCode.TooManyRequests,
            """{"error":"rate_limited","retry_after":60}""",
            "60",
        )
        assertEquals(SourceScoreUploadResult.PERSIST_FAILED, service.uploadOnce())

        uploadStore.value = SourceScoreUploadState(withdrawDays = setOf(today - 1)).encode()
        switches = switches.copy(upload = false)
        keyStateOverride = SourceScoreUploadKeyState.TransientUnavailable
        assertEquals(SourceScoreUploadResult.PERSIST_FAILED, service.withdrawOnce())

        keyStateOverride = null
        metaWithdrawFromOffset = -4L
        metaWithdrawToOffset = -2L
        now += SourceScoreApi.META_CACHE_MILLIS + 1
        assertEquals(SourceScoreUploadResult.PERSIST_FAILED, service.withdrawOnce())
    }

    @Test
    fun `a probe DAO failure is reported as a transient preview error instead of empty`() = runBlocking {
        insert(probe(day27))
        onFindSince = { throw IOException("disk") }
        val preview = service.previewNextUpload()
        assertTrue(preview is SourceScoreUploadPreview.TransientError)
        assertEquals("probe_storage", (preview as SourceScoreUploadPreview.TransientError).error)
        assertEquals(SourceScoreUploadResult.FAILED, service.uploadOnce())
        assertEquals("probe_storage", service.uploadState().lastError)
        assertTrue(posts.isEmpty())
    }

    @Test
    fun `a clock rollback preserves future withdrawal days and only discards expired ones`() = runBlocking {
        uploadStore.value = SourceScoreUploadState(withdrawDays = setOf(today - 8, today + 2)).encode()
        switches = switches.copy(upload = false)
        assertEquals(SourceScoreUploadResult.NOT_DUE, service.withdrawOnce())
        assertNotNull(storedKey)
        assertEquals(0, keyDeletions)
        val queued = service.uploadState()
        assertEquals(setOf(today + 2), queued.withdrawDays)
        assertTrue(queued.nextAttemptAt >= (today + 3) * DAY)
        assertTrue(posts.isEmpty())
        now = (today + 3) * DAY
        assertEquals(SourceScoreUploadResult.WITHDRAWN, service.withdrawOnce())
        assertNull(storedKey)
        assertTrue(service.uploadState().withdrawDays.isEmpty())
    }

    @Test
    fun `successful upload records the truncated batch request count and clears pending`() = runBlocking {
        metaRows = 1
        insert(
            // Clamped to 500 + 500 + 500 = 1500 requests in the single row.
            probe(
                day27,
                source = "SAFE",
                op = "details",
                ok = 501,
                fail = 1000,
                empty = 999,
                challenge = 777,
            ),
            probe(day27, source = "SAFE", op = "search", ok = 10, fail = 0, empty = 999, challenge = 0),
            probe(day27, source = "ADULT", medium = "video", op = "content", adult = true, ok = 7, fail = 0, empty = 0, challenge = 0),
            probe(day27, source = "JSON_LOCAL", op = "details", ok = 9, fail = 0, empty = 0, challenge = 0),
        )
        val before = service.uploadStatistics(now)
        assertEquals(SourceScorePendingUploadState.PENDING, before.pending.state)
        // Raw eligible requests before upload caps/truncation: 501+1000+777 + 10 = 2288.
        assertEquals(2288, before.pending.requests)
        assertEquals(1, before.pending.days)
        val preview = assertNotNull(previewJson())
        val previewRows = probes(preview)
        assertEquals(1, previewRows.size)
        val previewRequestCount = previewRows.sumOf { item ->
            val obj = item.jsonObject
            obj.getValue("ok").jsonPrimitive.int.toLong() +
                obj.getValue("fail").jsonPrimitive.int +
                obj.getValue("challenge").jsonPrimitive.int
        }
        assertEquals(1500L, previewRequestCount)

        assertEquals(SourceScoreUploadResult.UPLOADED, service.uploadOnce())
        val sentBody = posts.single().body.decodeToString()
        assertEquals(preview, sentBody, "the preview remains the exact accepted body")
        val after = service.uploadStatistics(now)
        assertEquals(now, after.lastUploadAt)
        assertEquals(1500L, after.lastUploadRequests)
        assertEquals(SourceScorePendingUploadState.EMPTY, after.pending.state)
        assertEquals(0, after.pending.requests)
        assertEquals(1, after.pending.settledDays)
        assertNull(previewJson(), "the uploaded day is no longer offered")
    }

    @Test
    fun `failed upload keeps pending and previous success while retry records the final batch`() = runBlocking {
        insert(probe(day27, source = "FIRST", ok = 4, fail = 2, empty = 0, challenge = 1))
        assertEquals(SourceScoreUploadResult.UPLOADED, service.uploadOnce())
        val firstAt = now
        assertEquals(7L, service.uploadState().lastUploadRequests)

        now += DAY
        insert(probe(today, source = "SECOND", ok = 5, fail = 1, empty = 0, challenge = 1))
        val pendingBefore = service.uploadStatistics(now)
        assertEquals(SourceScorePendingUploadState.PENDING, pendingBefore.pending.state)
        assertEquals(7, pendingBefore.pending.requests)
        val preview = assertNotNull(previewJson())
        replies += PostReply(HttpStatusCode.ServiceUnavailable, """{"error":"busy"}""")
        assertEquals(SourceScoreUploadResult.FAILED, service.uploadOnce())

        val failed = service.uploadStatistics(now)
        assertEquals(firstAt, failed.lastUploadAt)
        assertEquals(7L, failed.lastUploadRequests)
        assertEquals(SourceScorePendingUploadState.PENDING, failed.pending.state)
        assertEquals(7, failed.pending.requests)
        assertEquals(preview, previewJson(), "a retry offers the same final batch")

        now = service.uploadState().nextAttemptAt
        replies += PostReply(HttpStatusCode.Accepted)
        assertEquals(SourceScoreUploadResult.UPLOADED, service.uploadOnce())
        val retried = posts.last().body.decodeToString()
        assertEquals(preview, retried)
        val after = service.uploadStatistics(now)
        assertEquals(now, after.lastUploadAt)
        assertTrue(firstAt < after.lastUploadAt)
        assertEquals(7L, after.lastUploadRequests)
        assertEquals(SourceScorePendingUploadState.EMPTY, after.pending.state)
        assertEquals(0, after.pending.requests)
    }

    @Test
    fun `older upload state preserves success time and leaves request count unknown`() = runBlocking {
        uploadStore.value = """{"uploaded_days":[$day27],"last_upload_at":1800000000000}"""
        val stats = service.uploadStatistics(now)
        assertEquals(1_800_000_000_000L, stats.lastUploadAt)
        assertNull(stats.lastUploadRequests, "old records did not store a request count and must not be shown as 0")
        assertEquals(SourceScorePendingUploadState.EMPTY, stats.pending.state)
    }

    @Test
    fun `statistics surface probe storage failures instead of an empty state`() = runBlocking {
        insert(probe(day27))
        onFindSince = { throw IOException("disk") }
        val stats = service.uploadStatistics(now)
        assertEquals(SourceScorePendingUploadState.ERROR, stats.pending.state)
        assertEquals("probe_storage", stats.error)
        assertEquals("probe_storage", stats.pending.error)
        assertEquals(0, stats.today.localRequests)
    }

    @Test
    fun `discarded day is excluded from pending and never replaces a previous success`() = runBlocking {
        insert(probe(day27, source = "FIRST", ok = 4, fail = 1, empty = 0, challenge = 0))
        assertEquals(SourceScoreUploadResult.UPLOADED, service.uploadOnce())
        val firstAt = now
        now += DAY
        insert(probe(today, source = "BAD", ok = 6, fail = 0, empty = 0, challenge = 0))
        assertEquals(SourceScorePendingUploadState.PENDING, service.uploadStatistics(now).pending.state)
        replies += PostReply(HttpStatusCode.BadRequest, """{"error":"bad_probe"}""")
        assertEquals(SourceScoreUploadResult.DISCARDED, service.uploadOnce())
        val stats = service.uploadStatistics(now)
        assertEquals(firstAt, stats.lastUploadAt)
        assertEquals(5L, stats.lastUploadRequests)
        assertEquals(SourceScorePendingUploadState.EMPTY, stats.pending.state)
        assertEquals(0, stats.pending.requests)
        assertTrue(today in service.uploadState().discardedDays)
    }

    private companion object {
        const val HOUR = 60 * 60 * 1000L
        const val DAY = 24 * HOUR
    }
}
