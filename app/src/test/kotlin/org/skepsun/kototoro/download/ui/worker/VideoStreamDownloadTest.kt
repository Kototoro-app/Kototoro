package org.skepsun.kototoro.download.ui.worker

import com.hippo.unifile.UniFile
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.jsoup.HttpStatusException
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.skepsun.kototoro.core.network.RateLimitInterceptor
import org.skepsun.kototoro.download.domain.DownloadByteProgress
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.Collections
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

class VideoStreamDownloadTest {

    @TempDir
    lateinit var tempDir: File

    private val server = MockWebServer()
    private val client = OkHttpClient.Builder().addInterceptor(RateLimitInterceptor()).build()
    private val video = Random(1).nextBytes(1_000_003)
    private val chunk = 100_000
    private val policy = RangedDownloadPolicy(
        minBytes = 300_000,
        chunkBytes = chunk,
        limits = { DownloadWindowLimits(concurrency = 3, maxPending = 5, readAheadBytes = 200_000) },
        retryDelayMs = 1,
    )
    private val requests = Collections.synchronizedList(mutableListOf<RecordedRequest>())
    private val updates = Collections.synchronizedList(mutableListOf<DownloadByteProgress>())
    private val file by lazy { File(tempDir, "episode.mp4.part") }

    /** Overrides the answer to one request; null serves the video as a well-behaved server would. */
    private var answer: (RecordedRequest) -> MockResponse? = { null }
    private var etag: String? = "\"v1\""

    @BeforeEach
    fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                return answer(request) ?: serve(request)
            }
        }
        server.start()
    }

    @AfterEach
    fun tearDown() = server.shutdown()

    /** Slow enough for the first range request to be answered while the first connection reads the head. */
    private fun MockResponse.slowly() = throttleBody(20_000, 10, TimeUnit.MILLISECONDS)

    private fun full(content: ByteArray = video) = MockResponse()
        .setHeader("Accept-Ranges", "bytes")
        .apply { etag?.let { setHeader("ETag", it) } }
        .setBody(Buffer().write(content))

    private fun serve(request: RecordedRequest, content: ByteArray = video): MockResponse {
        val range = request.getHeader("Range") ?: return full(content).slowly()
        if (request.getHeader("If-Range").let { it != null && it != etag }) return full(content)
        val (from, to) = range.removePrefix("bytes=").split('-')
        val first = from.toInt()
        if (first >= content.size) return MockResponse().setResponseCode(416)
        val isOpenEnded = to.isEmpty()
        val last = to.toIntOrNull()?.coerceAtMost(content.lastIndex) ?: content.lastIndex
        return full(content.copyOfRange(first, last + 1))
            .setResponseCode(206)
            .setHeader("Content-Range", "bytes $first-$last/${content.size}")
            .apply { if (isOpenEnded) slowly() }
    }

    private suspend fun download(
        ranged: RangedDownloadPolicy? = policy,
        file: UniFile = requireNotNull(UniFile.fromFile(this.file)),
    ) = downloadVideoStream(
        client = client,
        request = Request.Builder().url(server.url("/episode.mp4")).header("Referer", "https://a.example/").build(),
        outputFile = file,
        ranged = ranged,
    ) { updates += it }

    private fun ranges() = requests.toList().map { it.getHeader("Range") }

    private fun assertComplete(expected: ByteArray = video) {
        assertArrayEquals(expected, file.readBytes())
        assertEquals(DownloadByteProgress(expected.size.toLong(), expected.size.toLong()), updates.last())
    }

    /** Never backwards, never beyond the size. */
    private fun assertProgressIsSane(all: List<DownloadByteProgress> = updates.toList()) {
        val bytes = all.map { it.downloadedBytes }
        assertEquals(bytes.sorted(), bytes)
        assertTrue(all.all { it.totalBytes == video.size.toLong() && it.downloadedBytes <= video.size }, "$all")
    }

    @Test
    fun `progress moves while a chunk is still loading`() = runBlocking {
        val large = policy.copy(chunkBytes = 300_000)
        answer = {
            if (it.getHeader("Range") == null) null else serve(it).throttleBody(50_000, 30, TimeUnit.MILLISECONDS)
        }

        download(large.copy(progressStepBytes = 50_000))

        assertComplete()
        assertProgressIsSane()
        val steps = updates.map { it.downloadedBytes }.zipWithNext { a, b -> b - a }
        // Several connections may add a step each between two reports.
        assertTrue(steps.max() < 300_000, "$steps")
    }

    @Test
    fun `a connection that finishes the head first is left alone`() = runBlocking {
        answer = { request ->
            if (request.getHeader("Range") != null) serve(request).setHeadersDelay(5, TimeUnit.SECONDS) else full()
        }

        withTimeout(4_000) { download() }

        assertComplete()
        assertProgressIsSane()
        // The range request may be cancelled before it even reaches the server.
        assertTrue(requests.size <= 2, "${ranges()}")
    }

    @Test
    fun `a head that breaks after the chunks started is continued by one stream`() = runBlocking {
        answer = { request ->
            if (request.getHeader("Range") == null) {
                full().throttleBody(20_000, 50, TimeUnit.MILLISECONDS)
                    .setBody(Buffer().write(video, 0, 100_000)).setHeader("Content-Length", video.size)
                    .setSocketPolicy(SocketPolicy.DISCONNECT_AT_END)
            } else {
                null
            }
        }

        download()

        assertComplete()
        assertProgressIsSane()
        assertEquals("bytes=100000-", ranges().last())
        assertEquals("\"v1\"", requests.last().getHeader("If-Range"))
    }

    @Test
    fun `progress never goes back unless the file starts over`() = runBlocking {
        val seen = mutableListOf<Long>()
        val progress = VideoStreamProgress { seen += it.downloadedBytes }
        for (bytes in listOf(10L, 50, 30, 60, 200)) progress.report(DownloadByteProgress(bytes, 100))
        progress.restart()
        progress.report(DownloadByteProgress(5, 100))
        assertEquals(listOf<Long>(10, 50, 50, 60, 100, 5), seen)
    }

    @Test
    fun `a large file is fetched in chunks and written in order`() = runBlocking {
        val active = AtomicInteger()
        val peak = AtomicInteger()
        answer = { request ->
            peak.accumulateAndGet(active.incrementAndGet(), ::maxOf)
            // Even chunks are late, so they finish out of order.
            Thread.sleep(if (request.getHeader("Range")?.contains("=${4 * chunk}-") == true) 150 else 10)
            active.decrementAndGet()
            null
        }

        download()

        assertComplete()
        assertEquals(10, requests.size)
        assertNull(requests.first().getHeader("Range"))
        assertTrue(peak.get() in 2..3, "peak=$peak")
        requests.drop(1).forEach {
            assertEquals("\"v1\"", it.getHeader("If-Range"))
            assertEquals("https://a.example/", it.getHeader("Referer"))
        }
        assertProgressIsSane()
    }

    @Test
    fun `an existing prefix is continued in chunks`() = runBlocking {
        file.writeBytes(video.copyOf(123_456))

        download()

        assertComplete()
        assertEquals("bytes=123456-", ranges().first())
        assertTrue(ranges().contains("bytes=323456-423455"))
    }

    @Test
    fun `unsuitable answers keep one connection`() = runBlocking {
        val cases = mapOf<String, (MockResponse) -> MockResponse>(
            "no validator" to { it.removeHeader("ETag") },
            "weak validator" to { it.setHeader("ETag", "W/\"v1\"") },
            "no range support" to { it.removeHeader("Accept-Ranges") },
            "ranges refused" to { it.setHeader("Accept-Ranges", "none") },
            "encoded" to { it.setHeader("Content-Encoding", "br") },
            "unknown length" to { it.setChunkedBody(Buffer().write(video), 8192) },
        )
        for ((name, change) in cases) {
            file.writeBytes(ByteArray(0))
            requests.clear()
            answer = { change(full()) }

            download()

            assertArrayEquals(video, file.readBytes(), name)
            assertEquals(1, requests.size, name)
        }
    }

    @Test
    fun `small files and disabled ranges keep one connection`() = runBlocking {
        download(policy.copy(minBytes = video.size + 1L))
        assertComplete()
        assertEquals(1, requests.size)

        file.writeBytes(ByteArray(0))
        download(ranged = null)
        assertComplete()
        assertEquals(2, requests.size)
    }

    @Test
    fun `a wrong first range answer goes on with the open response`() = runBlocking {
        val cases = mapOf<String, (RecordedRequest) -> MockResponse>(
            "range ignored" to { full() },
            "other range" to { serve(it).setHeader("Content-Range", "bytes 0-99999/${video.size}") },
            "other size" to { serve(it).setHeader("Content-Range", "bytes 200000-299999/${video.size + 1}") },
            "unknown size" to { serve(it).setHeader("Content-Range", "bytes 200000-299999/*") },
            "short body" to { serve(it).setBody("short") },
            "other version" to { serve(it).setHeader("ETag", "\"v2\"") },
            "no validator" to { serve(it).removeHeader("ETag") },
            "encoded" to { serve(it).setHeader("Content-Encoding", "gzip") },
            "forbidden" to { MockResponse().setResponseCode(403) },
            "rate limited" to { MockResponse().setResponseCode(429).setHeader("Retry-After", "60") },
        )
        for ((name, wrong) in cases) {
            file.writeBytes(ByteArray(0))
            requests.clear()
            answer = { if (it.getHeader("Range") != null) wrong(it) else null }

            withTimeout(10_000) { download() }

            assertArrayEquals(video, file.readBytes(), name)
            assertEquals(listOf(null, "bytes=200000-299999"), ranges(), name)
        }
    }

    @Test
    fun `a refused later chunk falls back to one stream after the written prefix`() = runBlocking {
        for (code in listOf(403, 503, 429)) {
            file.writeBytes(ByteArray(0))
            requests.clear()
            answer = { request ->
                val range = request.getHeader("Range")
                if (range?.startsWith("bytes=500000-") == true && !range.endsWith("-")) {
                    MockResponse().setResponseCode(code).setHeader("Retry-After", "1")
                } else {
                    null
                }
            }
            val startedAt = System.nanoTime()

            download()

            assertComplete()
            assertProgressIsSane()
            updates.clear()
            assertEquals("bytes=500000-", ranges().last(), "HTTP $code")
            assertEquals("\"v1\"", requests.last().getHeader("If-Range"))
            if (code == 429) {
                assertTrue(System.nanoTime() - startedAt >= TimeUnit.MILLISECONDS.toNanos(900), "Retry-After ignored")
            }
        }
    }

    @Test
    fun `a broken chunk is requested once more`() = runBlocking {
        val failures = AtomicInteger()
        answer = { request ->
            if (request.getHeader("Range")?.startsWith("bytes=300000-") == true && failures.getAndIncrement() == 0) {
                serve(request).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)
            } else {
                null
            }
        }

        download()

        assertComplete()
        assertEquals(2, ranges().count { it == "bytes=300000-399999" })
        assertEquals(11, requests.size)
        assertProgressIsSane()
    }

    @Test
    fun `a first chunk that breaks is requested again and holds no connection`() = runBlocking {
        val failures = AtomicInteger()
        answer = { request ->
            if (request.getHeader("Range") == "bytes=200000-299999" && failures.getAndIncrement() == 0) {
                serve(request).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)
            } else {
                null
            }
        }

        download()

        assertComplete()
        assertProgressIsSane()
        assertEquals(2, ranges().count { it == "bytes=200000-299999" })
        assertEquals(0, client.dispatcher.runningCallsCount())
        assertEquals(client.connectionPool.connectionCount(), client.connectionPool.idleConnectionCount())
    }

    @Test
    fun `the answer to the first range request is released once its chunk is read`() = runBlocking {
        val events = Collections.synchronizedList(mutableListOf<String>())
        val listening = client.newBuilder().eventListener(object : EventListener() {
            override fun callStart(call: Call) {
                events += "start ${call.request().header("Range")}"
            }

            override fun callEnd(call: Call) {
                events += "end ${call.request().header("Range")}"
            }

            override fun canceled(call: Call) {
                events += "cancel ${call.request().header("Range")}"
            }
        }).build()

        downloadVideoStream(
            listening, Request.Builder().url(server.url("/episode.mp4")).build(),
            requireNotNull(UniFile.fromFile(file)), policy,
        ) { updates += it }

        assertComplete()
        assertTrue(events.indexOf("end bytes=200000-299999") < events.indexOf("start bytes=900000-999999"), "$events")
        assertTrue("cancel bytes=200000-299999" !in events, "$events")
    }

    @Test
    fun `storage that cannot empty the file ends the download`() {
        val answers = listOf<(RecordedRequest) -> MockResponse>(
            { MockResponse().setResponseCode(416) },
            { full().removeHeader("ETag") },
        )
        for (wrong in answers) {
            requests.clear()
            answer = wrong
            val stuck = mockk<UniFile> {
                every { length() } returns 5000L
                every { openOutputStream(any()) } answers { ByteArrayOutputStream() }
            }

            val error = runCatching { runBlocking { withTimeout(10_000) { download(file = stuck) } } }.exceptionOrNull()

            assertTrue(error is IOException, "$error")
            assertEquals(1, requests.size)
        }
    }

    @Test
    fun `the download starts over only once`() {
        answer = { MockResponse().setResponseCode(416) }
        val lengths = ArrayDeque(listOf(5000L, 0L))
        val lying = mockk<UniFile> {
            every { length() } answers { lengths.removeFirstOrNull() ?: 5000L }
            every { openOutputStream(any()) } answers { ByteArrayOutputStream() }
        }

        val error = runCatching { runBlocking { withTimeout(10_000) { download(file = lying) } } }.exceptionOrNull()

        assertTrue(error is IOException, "$error")
        assertEquals(2, requests.size)
    }

    @Test
    fun `a file replaced on the server is downloaded anew and never mixed`() = runBlocking {
        val replacement = Random(2).nextBytes(video.size)
        var isReplaced = false
        answer = { request ->
            if (request.getHeader("Range")?.startsWith("bytes=400000-") == true) {
                isReplaced = true
                etag = "\"v2\""
            }
            if (isReplaced) serve(request, replacement) else null
        }

        download()

        assertComplete(replacement)
    }

    @Test
    fun `an interrupted chunked download leaves a prefix that can be resumed`() = runBlocking {
        val release = CompletableFuture<Unit>()
        answer = { request ->
            if (request.getHeader("Range")?.startsWith("bytes=400000-") == true) release.get(10, TimeUnit.SECONDS)
            null
        }
        val job = launch(Dispatchers.Default) { download() }
        withTimeout(10_000) {
            while (file.length() != 400_000L) delay(5)
        }
        withTimeout(5_000) { job.cancelAndJoin() }
        release.complete(Unit)
        assertArrayEquals(video.copyOf(400_000), file.readBytes())

        answer = { null }
        requests.clear()
        download()

        assertComplete()
        assertEquals("bytes=400000-", ranges().first())
    }

    @Test
    fun `cancelling stops a stalled single stream`() = runBlocking {
        answer = { full().throttleBody(200_000, 30, TimeUnit.SECONDS) }
        val job = launch(Dispatchers.Default) { download(ranged = null) }
        withTimeout(10_000) {
            while (updates.lastOrNull()?.downloadedBytes.let { it == null || it < 0 }) delay(5)
        }
        withTimeout(5_000) { job.cancelAndJoin() }

        assertTrue(job.isCancelled)
        assertArrayEquals(video.copyOf(file.length().toInt()), file.readBytes())
    }

    @Test
    fun `resuming restarts when the server ignores or rejects the range`() = runBlocking {
        file.writeBytes(ByteArray(5000) { 7 })
        answer = { if (it.getHeader("Range") != null) full().removeHeader("ETag") else null }
        download()
        assertComplete()

        file.writeBytes(video + ByteArray(10))
        answer = { null }
        download()
        assertComplete()

        file.writeBytes(ByteArray(5000) { 7 })
        answer = {
            if (it.getHeader("Range") == "bytes=5000-") serve(it).setHeader("Content-Range", "bytes 0-1/2") else null
        }
        download()
        assertComplete()
    }

    @Test
    fun `an http error is reported and keeps the partial file`() {
        file.writeBytes(video.copyOf(5000))
        answer = { MockResponse().setResponseCode(503) }

        val error = runCatching { runBlocking { download() } }.exceptionOrNull()

        assertTrue(error is HttpStatusException, "$error")
        assertArrayEquals(video.copyOf(5000), file.readBytes())
    }

    @Test
    fun `content range is parsed strictly`() {
        assertEquals(ContentRange(0, 99, 5_000_000_000), parseContentRange("bytes 0-99/5000000000"))
        listOf(null, "", "bytes 0-99/*", "bytes */100", "items 0-9/10", "bytes 0-9/10, 2-3/10").forEach {
            assertNull(parseContentRange(it), "$it")
        }
    }
}
