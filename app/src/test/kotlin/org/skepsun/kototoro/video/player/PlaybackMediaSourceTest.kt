package org.skepsun.kototoro.video.player

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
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
            val result = buildPlaybackMediaSource(request, { error("No subtitles requested") }) { item, headers ->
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
}
