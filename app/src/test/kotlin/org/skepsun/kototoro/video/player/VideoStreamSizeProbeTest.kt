package org.skepsun.kototoro.video.player

import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.network.CloudFlareHandlingPolicy
import org.skepsun.kototoro.parsers.model.ContentSource
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class VideoStreamSizeProbeTest {

    @Test
    fun `head content length is used without downloading the stream`() = runTest {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(200).addHeader("Content-Length", "1048576"))
        server.start()
        try {
            val size = VideoStreamSizeProbe(OkHttpClient()).probe(
                url = server.url("/movie.mp4").toString(),
                headers = mapOf("Referer" to "https://example.test/"),
            )

            assertEquals(1048576L, size)
            assertEquals(1, server.requestCount)
            val request = server.takeRequest()
            assertEquals("HEAD", request.method)
            assertEquals("https://example.test/", request.headers["Referer"])
        } finally {
            server.close()
        }
    }

    @Test
    fun `ranged get recovers the total when head is rejected`() = runTest {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(405))
        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .addHeader("Content-Range", "bytes 0-0/104857600")
                .setBody("x"),
        )
        server.start()
        try {
            val size = VideoStreamSizeProbe(OkHttpClient()).probe(server.url("/movie.mp4").toString())

            assertEquals(104857600L, size)
            assertEquals(2, server.requestCount)
            assertEquals("HEAD", server.takeRequest().method)
            val ranged = server.takeRequest()
            assertEquals("GET", ranged.method)
            assertEquals("bytes=0-0", ranged.headers["Range"])
        } finally {
            server.close()
        }
    }

    @Test
    fun `server that ignores the range still reports the full length`() = runTest {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(405))
        server.enqueue(MockResponse().setResponseCode(200).setBody("0123456789"))
        server.start()
        try {
            assertEquals(
                10L,
                VideoStreamSizeProbe(OkHttpClient()).probe(server.url("/movie.mp4").toString()),
            )
        } finally {
            server.close()
        }
    }

    @Test
    fun `a partial answer without a total has no size`() = runBlocking<Unit> {
        withServer({ request ->
            if (request.method == "HEAD") {
                MockResponse().setResponseCode(405)
            } else {
                MockResponse().setResponseCode(206).setBody("x")
            }
        }) { server ->
            assertNull(VideoStreamSizeProbe(OkHttpClient()).probe(server.url("/movie.mp4").toString()))
        }
    }

    @Test
    fun `a video sent instead of a range or a manifest is not read on`() = runBlocking<Unit> {
        val cancelled = AtomicInteger()
        val client = OkHttpClient.Builder().eventListener(object : EventListener() {
            override fun canceled(call: Call) {
                cancelled.incrementAndGet()
            }
        }).build()
        withServer({ request ->
            if (request.method == "HEAD") {
                MockResponse().setResponseCode(405)
            } else {
                MockResponse().setBody(Buffer().write(ByteArray(1_000_000)))
            }
        }) { server ->
            val url = server.url("/stream").toString()
            assertEquals(MeasuredVideoSize(1_000_000L, isEstimated = false), VideoStreamSizeProbe(client).measure(url))
        }
        assertEquals(2, cancelled.get())
    }

    @Test
    fun `cancelling does not wait for a stalled manifest`() = runBlocking<Unit> {
        withServer({
            MockResponse().setBody("#EXTM3U\n" + "#EXTINF:10,\n/a.ts\n".repeat(1000))
                .throttleBody(200, 30, TimeUnit.SECONDS)
        }) { server ->
            val job = launch(Dispatchers.Default) {
                VideoStreamSizeProbe(OkHttpClient(), callTimeoutMs = 20_000L).measure(server.url("/a.m3u8").toString())
            }
            server.takeRequest(5, TimeUnit.SECONDS)
            delay(200)
            withTimeout(3_000) { job.cancelAndJoin() }
            assertTrue(job.isCancelled)
        }
    }

    @Test
    fun `manifest urls are skipped instead of reporting the manifest size`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val probe = VideoStreamSizeProbe(OkHttpClient())
            assertNull(probe.probe(server.url("/playlist.m3u8").toString()))
            assertNull(probe.probe(server.url("/stream.mpd").toString()))
            assertNull(probe.probe("magnet:?xt=urn:btih:0123456789abcdef"))
            assertEquals(0, server.requestCount)
        } finally {
            server.close()
        }
    }

    @Test
    fun `adaptive content type is not reported as a file size`() = runTest {
        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "application/vnd.apple.mpegurl")
                .setBody("#EXTM3U"),
        )
        server.start()
        try {
            assertNull(
                VideoStreamSizeProbe(OkHttpClient()).probe(server.url("/stream").toString()),
            )
            assertEquals(1, server.requestCount)
        } finally {
            server.close()
        }
    }

    @Test
    fun `missing resource and unreachable host stay unknown`() = runTest {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(404))
        server.start()
        val missingUrl = server.url("/movie.mp4").toString()
        val unreachableUrl = server.url("/offline.mp4").toString()
        try {
            assertNull(VideoStreamSizeProbe(OkHttpClient()).probe(missingUrl))
            assertEquals(1, server.requestCount)
        } finally {
            server.close()
        }
        assertNull(VideoStreamSizeProbe(OkHttpClient(), callTimeoutMs = 2_000L).probe(unreachableUrl))
    }

    @Test
    fun `content range helper ignores unusable values`() {
        assertEquals(104857600L, totalFromContentRange("bytes 0-0/104857600"))
        assertEquals(7L, totalFromContentRange("  BYTES 0-0/7 "))
        assertNull(totalFromContentRange("bytes 0-0/*"))
        assertNull(totalFromContentRange("items 0-0/7"))
        assertNull(totalFromContentRange(null))
    }

    @Test
    fun `manifest helpers match stream descriptors only`() {
        assertTrue(looksLikeAdaptiveManifest("https://cdn.test/a/index.m3u8?token=1"))
        assertTrue(looksLikeAdaptiveManifest("https://cdn.test/a/manifest.mpd#frag"))
        assertFalse(looksLikeAdaptiveManifest("https://cdn.test/a/movie.mp4"))
        assertTrue(isAdaptiveContentType("application/x-mpegURL"))
        assertTrue(isAdaptiveContentType("application/dash+xml"))
        assertFalse(isAdaptiveContentType("video/mp4"))
        assertFalse(isAdaptiveContentType(null))
    }

    private suspend fun <T> withServer(
        respond: (RecordedRequest) -> MockResponse,
        block: suspend (MockWebServer) -> T,
    ): T {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val response = respond(request)
                // MockWebServer would send the body to HEAD as well and corrupt the reused connection.
                return if (request.method == "HEAD") MockResponse().setHeaders(response.headers) else response
            }
        }
        server.start()
        return try {
            block(server)
        } finally {
            server.close()
        }
    }

    @Test
    fun `a web page served instead of the video has no size`() = runBlocking<Unit> {
        withServer({
            MockResponse().setHeader("Content-Type", "text/html; charset=utf-8").setBody("<html>Virus scan</html>")
        }) { server ->
            assertNull(VideoStreamSizeProbe(OkHttpClient()).measure(server.url("/uc?export=download&id=1").toString()))
        }
    }

    @Test
    fun `a playlist under a generic type and url is not taken for a tiny video`() = runBlocking<Unit> {
        withServer({ request ->
            if (request.path == "/stream") {
                MockResponse().setHeader("Content-Type", "application/octet-stream")
                    .setBody("#EXTM3U\n#EXTINF:10,\n/a.ts\n#EXTINF:10,\n/b.ts\n#EXT-X-ENDLIST\n")
            } else {
                MockResponse().setHeader("Content-Length", "5000")
            }
        }) { server ->
            assertEquals(
                MeasuredVideoSize(10_000L, isEstimated = false),
                VideoStreamSizeProbe(OkHttpClient()).measure(server.url("/stream").toString()),
            )
        }
    }

    @Test
    fun `an undeclared small file keeps its exact size`() = runBlocking<Unit> {
        withServer({ MockResponse().setBody("not a manifest") }) { server ->
            assertEquals(
                MeasuredVideoSize(14L, isEstimated = false),
                VideoStreamSizeProbe(OkHttpClient()).measure(server.url("/stream").toString()),
            )
        }
    }

    @Test
    fun `requests carry the source and never open a browser`() = runBlocking<Unit> {
        val source = mockk<ContentSource>()
        val seen = mutableListOf<Pair<ContentSource?, Boolean?>>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            seen += request.tag(ContentSource::class.java) to
                request.tag(CloudFlareHandlingPolicy::class.java)?.allowBrowserTransport
            chain.proceed(request)
        }.build()
        withServer({ MockResponse().setHeader("Content-Length", "9000000") }) { server ->
            VideoStreamSizeProbe(client, source = source).measure(server.url("/stream").toString())
        }
        assertEquals(listOf<Pair<ContentSource?, Boolean?>>(source to false), seen)
    }

    @Test
    fun `dash has no size because only its manifest would be saved`() = runBlocking<Unit> {
        withServer({
            MockResponse().setHeader("Content-Type", "application/octet-stream").setBody(
                """<?xml version="1.0"?><MPD type="static" mediaPresentationDuration="PT100S"></MPD>""",
            )
        }) { server ->
            val probe = VideoStreamSizeProbe(OkHttpClient())
            var reported = 0
            val url = server.url("/play").toString()
            assertNull(probe.measure(url) { reported++ })
            val requests = server.requestCount
            assertNull(probe.measure(url, mediaKind = PlaybackMediaKind.DASH) { reported++ })
            assertNull(probe.measure(server.url("/a.mpd").toString()) { reported++ })
            assertEquals(3, reported)
            assertEquals(requests, server.requestCount, "a declared DASH stream needs no request")
        }
    }

    @Test
    fun `only an estimate is marked in the label`() {
        assertEquals("1 MB", MeasuredVideoSize(1048576L, isEstimated = false).label)
        assertEquals("~1 MB", MeasuredVideoSize(1048576L, isEstimated = true).label)
    }
}
