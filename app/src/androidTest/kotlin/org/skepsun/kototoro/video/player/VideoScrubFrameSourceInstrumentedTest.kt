package org.skepsun.kototoro.video.player

import android.graphics.Color
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import fi.iki.elonen.NanoHTTPD
import java.util.concurrent.atomic.AtomicInteger
import okhttp3.OkHttpClient
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.skepsun.kototoro.core.network.CloudFlareHandlingPolicy
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.parsers.network.GZipOptions
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VideoScrubFrameSourceInstrumentedTest {
    @Test
    fun authorizedProgressiveRangeDecodesTargetFrameAndUnsupportedStreamDoesNotProbe() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val bytes = instrumentation.context.assets.open("video/scrub-colors.mp4").use { it.readBytes() }
        val requests = AtomicInteger()
        val server = object : NanoHTTPD("127.0.0.1", 0) {
            override fun serve(session: IHTTPSession): Response {
                requests.incrementAndGet()
                if (session.headers["authorization"] != "Bearer fixture") {
                    return newFixedLengthResponse(Response.Status.FORBIDDEN, "text/plain", "")
                }
                val match = Regex("bytes=(\\d+)-(\\d+)").matchEntire(session.headers["range"].orEmpty())
                    ?: return newFixedLengthResponse(Response.Status.BAD_REQUEST, "text/plain", "")
                val start = match.groupValues[1].toInt()
                val end = minOf(match.groupValues[2].toInt(), bytes.lastIndex)
                return newFixedLengthResponse(
                    Response.Status.PARTIAL_CONTENT, "video/mp4",
                    bytes.inputStream(start, end - start + 1), (end - start + 1).toLong(),
                ).apply {
                    addHeader("Content-Range", "bytes $start-$end/${bytes.size}")
                    addHeader("ETag", "\"fixture\"")
                }
            }
        }
        try {
            server.start()
            val request = PlaybackRequest("synthetic", Uri.parse("http://127.0.0.1:${server.listeningPort}/video.mp4"),
                PlaybackMediaKind.PROGRESSIVE, mapOf("Authorization" to "Bearer fixture"))
            val client = OkHttpClient()
            requireNotNull(createVideoScrubFrameSource(context, request, client)).use { source ->
                val bitmap = requireNotNull(source.getFrame(10_000))
                val pixel = bitmap.getPixel(bitmap.width / 2, bitmap.height / 2)
                assertTrue("Blue frame at 10s, not a generic poster", Color.blue(pixel) > 180 && Color.red(pixel) < 80)
                assertTrue(bitmap.width <= 320 && bitmap.height <= 180)
            }
            assertTrue(requests.get() > 0)
            // The playback URI can be the registered built-in cache URL. Its known origin
            // must retain the original authorization and ContentSource request policy, not
            // perform a second plugin lookup or ask the cache proxy to fetch unbounded data.
            val fixtureSource = object : ContentSource {
                override val name = "fixture"
                override val locale = "en"
                override val contentType = ContentType.VIDEO
            }
            val tagged = AtomicInteger()
            val originClient = client.newBuilder().addInterceptor { chain ->
                val probe = chain.request()
                assertSame(fixtureSource, probe.tag(ContentSource::class.java))
                assertTrue(requireNotNull(probe.tag(GZipOptions::class.java)).skip)
                assertTrue(!requireNotNull(probe.tag(CloudFlareHandlingPolicy::class.java)).allowBrowserTransport)
                tagged.incrementAndGet()
                chain.proceed(probe)
            }.build()
            val cachedRequest = request.copy(
                uri = Uri.parse("http://127.0.0.1:1/video/fixture-cache"),
                headers = emptyMap(),
                scrubPreviewOrigin = VideoScrubPreviewOrigin(request.uri, request.headers, fixtureSource),
            )
            requireNotNull(createVideoScrubFrameSource(context, cachedRequest, originClient)).use { source ->
                val bitmap = requireNotNull(source.getFrame(6_000))
                val pixel = bitmap.getPixel(bitmap.width / 2, bitmap.height / 2)
                assertTrue("Green frame from the authorized registered origin", Color.green(pixel) > 180 && Color.red(pixel) < 80)
            }
            assertTrue(tagged.get() > 0)
            val prior = requests.get()
            assertNull(createVideoScrubFrameSource(context, request.copy(mediaKind = PlaybackMediaKind.HLS), client))
            assertTrue("HLS fallback does not request preview", requests.get() == prior)
        } finally {
            server.stop()
        }
    }
}
