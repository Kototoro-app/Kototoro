package org.skepsun.kototoro.video.player

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.ParserException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.parsers.model.ContentExternalTrack

@OptIn(UnstableApi::class)
class PlaybackMediaSourceTest {

    @Test
    fun `DASH video and standalone audio sources use separate headers and are merged`() {
        val firstAudioUrl = "https://audio.example.test/audio.m4a?token=first"
        val secondAudioUrl = "https://audio.example.test/alternate.m4a"
        val firstAudioUri = mockk<Uri>()
        val secondAudioUri = mockk<Uri>()
        mockkStatic(Uri::class)
        try {
            every { Uri.parse(firstAudioUrl) } returns firstAudioUri
            every { Uri.parse(secondAudioUrl) } returns secondAudioUri
            val videoUri = mockk<Uri>()
            val videoHeaders = mapOf("Referer" to "https://video.example.test", "Cookie" to "video=1")
            val audioHeaders = mapOf("Referer" to "https://audio.example.test", "User-Agent" to "Audio client")
            val request = PlaybackRequest(
                requestId = "video",
                uri = videoUri,
                mediaKind = PlaybackMediaKind.DASH,
                headers = videoHeaders,
                externalAudio = listOf(
                    ContentExternalTrack(firstAudioUrl, "", audioHeaders + ("Host" to "override.invalid")),
                    ContentExternalTrack(secondAudioUrl, "ja"),
                ),
            )
            val calls = mutableListOf<Pair<MediaItem, Map<String, String>>>()
            val primaryPreparation = AniyomiLoopbackDashPreparation(request.requestId)
            val probeItems = mutableListOf<String>()
            val result = buildPlaybackMediaSource(request, { error("No subtitles requested") }) { item, headers ->
                if (primaryPreparation.ownsMediaItem(item.mediaId)) {
                    primaryPreparation.markQualifyingManifest()
                    probeItems += item.mediaId
                }
                calls += item to headers
                mockk<MediaSource> { every { mediaItem } returns item }
            }

            val merged = assertInstanceOf(MergingMediaSource::class.java, result)
            assertEquals(listOf(videoHeaders, audioHeaders, videoHeaders), calls.map { it.second })
            val (video, firstAudio, secondAudio) = calls.map { it.first }
            assertSame(videoUri, video.localConfiguration!!.uri)
            assertEquals(MimeTypes.APPLICATION_MPD, video.localConfiguration!!.mimeType)
            assertSame(firstAudioUri, firstAudio.localConfiguration!!.uri)
            assertSame(secondAudioUri, secondAudio.localConfiguration!!.uri)
            assertNull(firstAudio.localConfiguration!!.mimeType)
            assertSame(video, merged.mediaItem)
            assertEquals(listOf(request.requestId), probeItems)
            assertTrue(
                primaryPreparation.hasNoPlayableTracks(
                    request.requestId, merged.mediaItem.mediaId, Player.STATE_READY, false, false,
                ),
            )
            assertFalse(
                primaryPreparation.hasNoPlayableTracks(
                    request.requestId, merged.mediaItem.mediaId, Player.STATE_READY, false, true,
                ),
            )
        } finally {
            unmockkStatic(Uri::class)
        }
    }

    @Test
    fun `a manifest with no external tracks uses just its primary source`() {
        val request = PlaybackRequest("video", mockk(), PlaybackMediaKind.DASH)
        val primary = mockk<MediaSource>()
        val result = buildPlaybackMediaSource(request, { error("No subtitles requested") }) { _, _ -> primary }

        assertSame(primary, result)
    }

    @Test
    fun `withPlaybackInterceptor attaches plugin interceptor to requests and responses`() {
        val baseClient = OkHttpClient()
        assertSame(baseClient, baseClient.withPlaybackInterceptor(null))

        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("URI=\"key.bin\""))
            server.start()

            val interceptor = Interceptor { chain ->
                val req = chain.request().newBuilder()
                    .header("Referer", "https://provider.example/")
                    .build()
                val res = chain.proceed(req)
                val rewritten = res.body.string().replace("URI=\"key.bin\"", "URI=\"https://cdn.example/key.bin\"")
                res.newBuilder()
                    .body(rewritten.toResponseBody("application/vnd.apple.mpegurl".toMediaType()))
                    .build()
            }

            val client = baseClient.withPlaybackInterceptor(interceptor)
            val responseBody = client.newCall(Request.Builder().url(server.url("/playlist")).build())
                .execute()
                .use { it.body.string() }

            val recorded = server.takeRequest()
            assertEquals("https://provider.example/", recorded.getHeader("Referer"))
            assertEquals("URI=\"https://cdn.example/key.bin\"", responseBody)
        }
    }

    @Test
    fun `mergePlaybackTrackHeaders inherits primary video headers and lets track headers override`() {
        val primary = mapOf(
            "Referer" to "https://embed.example/",
            "User-Agent" to "PrimaryAgent",
            "Host" to "ignored.invalid",
        )
        assertEquals(
            mapOf("Referer" to "https://embed.example/", "User-Agent" to "PrimaryAgent"),
            mergePlaybackTrackHeaders(primary, emptyMap()),
        )
        assertEquals(
            mapOf("Referer" to "https://embed.example/", "User-Agent" to "PrimaryAgent"),
            mergePlaybackTrackHeaders(primary, null),
        )
        assertEquals(
            mapOf(
                "User-Agent" to "PrimaryAgent",
                "referer" to "https://sub.example/",
                "Origin" to "https://sub.example",
            ),
            mergePlaybackTrackHeaders(
                primary,
                mapOf(
                    "referer" to "https://sub.example/",
                    "Origin" to "https://sub.example",
                    "Content-Length" to "123",
                ),
            ),
        )
    }

    @Test
    fun `mergePlaybackTrackHeaders inherits credentials only for same host and keeps explicit track headers`() {
        val primary = mapOf(
            "Referer" to "https://embed.example/",
            "Origin" to "https://embed.example",
            "User-Agent" to "PrimaryAgent",
            "Cookie" to "session=secret",
            "Authorization" to "Bearer video-token",
            "Proxy-Authorization" to "Basic proxy-secret",
        )
        // Cross-host subtitle must not receive primary credentials, but keeps Referer/Origin/User-Agent.
        assertEquals(
            mapOf(
                "Referer" to "https://embed.example/",
                "Origin" to "https://embed.example",
                "User-Agent" to "PrimaryAgent",
            ),
            mergePlaybackTrackHeaders(
                primaryHeaders = primary,
                trackHeaders = emptyMap(),
                primaryUrl = "https://video.example/stream/master.m3u8",
                trackUrl = "https://subs.other.example/track.ass",
            ),
        )
        // Same-host subtitle inherits credentials too.
        assertEquals(
            primary,
            mergePlaybackTrackHeaders(
                primaryHeaders = primary,
                trackHeaders = null,
                primaryUrl = "https://VIDEO.EXAMPLE/stream/master.m3u8",
                trackUrl = "https://video.example/subs/track.ass",
            ),
        )
        // Explicit credentials on a cross-host subtitle track are preserved.
        assertEquals(
            mapOf(
                "Referer" to "https://embed.example/",
                "Origin" to "https://embed.example",
                "User-Agent" to "PrimaryAgent",
                "Cookie" to "sub=ok",
                "Authorization" to "Bearer sub-token",
            ),
            mergePlaybackTrackHeaders(
                primaryHeaders = primary,
                trackHeaders = mapOf("Cookie" to "sub=ok", "Authorization" to "Bearer sub-token"),
                primaryUrl = "https://video.example/stream/master.m3u8",
                trackUrl = "https://subs.other.example/track.ass",
            ),
        )
    }

    @Test
    fun `FaultTolerantSubtitleDataSource converts IO failure into empty EOF and reports once`() {
        val delegate = mockk<DataSource>(relaxed = true)
        val uri = mockk<Uri>()
        val spec = DataSpec(uri)
        every { delegate.open(spec) } throws IOException("HTTP 404")

        val failures = mutableListOf<Throwable>()
        val source = FaultTolerantSubtitleDataSource(
            delegate = delegate,
            onFailure = { failures += it },
            maxTransientRetries = 0,
            retryDelayMs = 0L,
        )

        assertEquals(0L, source.open(spec))
        assertEquals(C.RESULT_END_OF_INPUT, source.read(ByteArray(16), 0, 16))
        assertEquals(1, failures.size)
        source.close()
    }

    @Test
    fun `FaultTolerantSubtitleDataSource rethrows cancellation without reporting failure`() {
        val delegate = mockk<DataSource>(relaxed = true)
        val uri = mockk<Uri>()
        val spec = DataSpec(uri)
        every { delegate.open(spec) } throws InterruptedIOException("cancelled")

        val failures = mutableListOf<Throwable>()
        val source = FaultTolerantSubtitleDataSource(
            delegate = delegate,
            onFailure = { failures += it },
            retryDelayMs = 0L,
        )

        assertThrows(InterruptedIOException::class.java) { source.open(spec) }
        assertEquals(0, failures.size)

        // Also verify cancellation during read() is rethrown without reporting failure.
        val readDelegate = mockk<DataSource>(relaxed = true)
        every { readDelegate.open(spec) } returns 16L
        every { readDelegate.read(any(), any(), any()) } throws InterruptedIOException("cancelled mid-read")
        val readSource = FaultTolerantSubtitleDataSource(readDelegate, { failures += it }, retryDelayMs = 0L)
        assertEquals(16L, readSource.open(spec))
        assertThrows(InterruptedIOException::class.java) { readSource.read(ByteArray(16), 0, 16) }
        assertEquals(0, failures.size)
    }

    @Test
    fun `FaultTolerantSubtitleDataSource retries transient IO errors before succeeding`() {
        val delegate = mockk<DataSource>(relaxed = true)
        val uri = mockk<Uri>()
        val spec = DataSpec(uri)
        var attempts = 0
        every { delegate.open(spec) } answers {
            if (attempts++ < 2) throw SocketTimeoutException("transient timeout")
            42L
        }

        val failures = mutableListOf<Throwable>()
        val source = FaultTolerantSubtitleDataSource(
            delegate = delegate,
            onFailure = { failures += it },
            maxTransientRetries = 2,
            retryDelayMs = 0L,
        )

        assertEquals(42L, source.open(spec))
        assertEquals(3, attempts)
        assertEquals(0, failures.size)
    }

    @Test
    fun `unresponsive subtitle server delays open by a single bounded attempt`() {
        withSubtitleServer(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)) { server, spec ->
            val failures = mutableListOf<Throwable>()
            val source = subtitleSource(OkHttpClient().forSubtitleLoading(), failures)

            val startedAt = System.nanoTime()
            assertEquals(0L, source.open(spec))
            val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)
            source.close()

            assertTrue(elapsedMs < 10_000, "open took ${elapsedMs}ms")
            assertEquals(1, server.requestCount)
            assertEquals(1, failures.size)
        }
    }

    @Test
    fun `slow but responsive subtitle server is still used`() {
        withSubtitleServer(MockResponse().setBody("WEBVTT").setHeadersDelay(2, TimeUnit.SECONDS)) { _, spec ->
            val failures = mutableListOf<Throwable>()
            val source = subtitleSource(OkHttpClient().forSubtitleLoading(), failures)

            assertEquals(6L, source.open(spec))
            source.close()
            assertEquals(0, failures.size)
        }
    }

    @Test
    fun `OkHttp call timeout is reported as a failure rather than a cancellation`() {
        withSubtitleServer(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)) { _, spec ->
            val failures = mutableListOf<Throwable>()
            val client = OkHttpClient().forSubtitleLoading(readTimeoutMs = 5_000, callTimeoutMs = 300)
            val source = subtitleSource(client, failures, retryWindowMs = 0L)

            assertEquals(0L, source.open(spec))
            source.close()
            assertEquals(1, failures.size)
        }
    }

    @Test
    fun `interrupting a wrapped open is a cancellation without retry or failure report`() {
        withSubtitleServer(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)) { server, spec ->
            val failures = mutableListOf<Throwable>()
            val source = subtitleSource(OkHttpClient().forSubtitleLoading(), failures)
            var thrown: Throwable? = null
            var interruptFlagAfterOpen = true
            val loader = thread {
                thrown = runCatching { source.open(spec) }.exceptionOrNull()
                interruptFlagAfterOpen = Thread.currentThread().isInterrupted
            }

            server.takeRequest(5, TimeUnit.SECONDS)
            loader.interrupt()
            loader.join(5_000)

            assertFalse(loader.isAlive)
            val error = assertInstanceOf(HttpDataSource.HttpDataSourceException::class.java, thrown)
            assertInstanceOf(InterruptedIOException::class.java, error.cause)
            // The real wrapping leaves no interrupt flag behind: only the cause chain identifies it.
            assertFalse(interruptFlagAfterOpen)
            assertEquals(1, server.requestCount)
            assertEquals(0, failures.size)
        }
    }

    @Test
    fun `subtitle timeouts do not change the video client`() {
        val video = OkHttpClient.Builder().readTimeout(60, TimeUnit.SECONDS).build()
        val subtitle = video.forSubtitleLoading()

        assertEquals(60_000, video.readTimeoutMillis)
        assertEquals(0, video.callTimeoutMillis)
        assertEquals(6_000, subtitle.readTimeoutMillis)
        assertFalse(video.dispatcher === subtitle.dispatcher)
    }

    private fun withSubtitleServer(response: MockResponse, block: (MockWebServer, DataSpec) -> Unit) {
        MockWebServer().use { server ->
            repeat(3) { server.enqueue(response) }
            server.start()
            val url = server.url("/track.vtt").toString()
            val uri = mockk<Uri> { every { this@mockk.toString() } returns url }
            block(server, DataSpec(uri))
        }
    }

    private fun subtitleSource(
        client: OkHttpClient,
        failures: MutableList<Throwable>,
        retryWindowMs: Long? = null,
    ): FaultTolerantSubtitleDataSource {
        val delegate = OkHttpDataSource.Factory(client).createDataSource()
        return if (retryWindowMs == null) {
            FaultTolerantSubtitleDataSource(delegate, { failures += it })
        } else {
            FaultTolerantSubtitleDataSource(delegate, { failures += it }, retryWindowMs = retryWindowMs)
        }
    }

    @Test
    fun `FaultTolerantSubtitleExtractor does not re-emit seekMap or endTracks after init succeeds`() {
        val delegate = mockk<Extractor>(relaxed = true)
        val output = mockk<ExtractorOutput>(relaxed = true)
        val input = mockk<ExtractorInput>(relaxed = true)
        val position = PositionHolder()
        every { delegate.read(input, position) } throws ParserException.createForMalformedContainer("bad vtt", null)

        val failures = mutableListOf<Throwable>()
        val extractor = FaultTolerantSubtitleExtractor(delegate) { failures += it }
        extractor.init(output)

        assertEquals(Extractor.RESULT_END_OF_INPUT, extractor.read(input, position))
        assertEquals(Extractor.RESULT_END_OF_INPUT, extractor.read(input, position))
        assertEquals(1, failures.size)
        verify(exactly = 0) { output.seekMap(any<SeekMap.Unseekable>()) }
        verify(exactly = 0) { output.endTracks() }
    }

    @Test
    fun `FaultTolerantSubtitleExtractor emits Unseekable and endTracks only when init itself fails`() {
        val delegate = mockk<Extractor>(relaxed = true)
        val output = mockk<ExtractorOutput>(relaxed = true)
        val input = mockk<ExtractorInput>(relaxed = true)
        val position = PositionHolder()
        every { delegate.init(output) } throws IllegalStateException("init boom")

        val failures = mutableListOf<Throwable>()
        val extractor = FaultTolerantSubtitleExtractor(delegate) { failures += it }
        extractor.init(output)

        assertEquals(Extractor.RESULT_END_OF_INPUT, extractor.read(input, position))
        assertEquals(1, failures.size)
        verify(exactly = 1) { output.seekMap(any<SeekMap.Unseekable>()) }
        verify(exactly = 1) { output.endTracks() }
    }

    @Test
    fun `resolvePlaybackSubtitleTrackId strips MergingMediaSource child prefix for external subtitles`() {
        val externalId = "subtitle:a63d36b0-cf09-3f54-ad91-cf676a712fff"
        val externalIds = setOf(externalId)

        assertEquals(externalId, resolvePlaybackSubtitleTrackId("2:$externalId", externalIds))
        assertEquals(externalId, resolvePlaybackSubtitleTrackId(externalId, externalIds))
        assertEquals("embedded:1", resolvePlaybackSubtitleTrackId("embedded:1", externalIds))
        assertNull(resolvePlaybackSubtitleTrackId("   ", externalIds))
        assertNull(resolvePlaybackSubtitleTrackId(null, externalIds))
    }

    @Test
    fun `sanitizeUrlForLog strips query parameters and fragments`() {
        assertEquals(
            "https://sub.example/path/track.ass",
            sanitizeUrlForLog("https://sub.example/path/track.ass?token=secret#frag"),
        )
        assertEquals("<empty>", sanitizeUrlForLog(null))
    }
}
