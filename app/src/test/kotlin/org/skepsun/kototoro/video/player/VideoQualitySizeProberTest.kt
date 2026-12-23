package org.skepsun.kototoro.video.player

import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.video.domain.VideoCandidate

class VideoQualitySizeProberTest {

    @Test
    fun `every candidate is reported, with a title hint as estimate and null as unknown`() = runBlocking<Unit> {
        val server = MockWebServer()
        server.enqueue(MockResponse().setHeader("Content-Length", "2048"))
        server.start()
        val sizes = mutableMapOf<String, MeasuredVideoSize?>()
        try {
            fun stream(title: String, url: String) = VideoCandidate(url, title, null, null)
            VideoQualitySizeProber(OkHttpClient()).measureEach(
                listOf(
                    stream(" direct 1 GB ", server.url("/movie.mp4").toString()),
                    stream("hosted 700 MB", "http://localhost:1/video"),
                    stream("hosted", "http://localhost:1/video"),
                    stream("dash 700 MB", "https://cdn.test/video.mpd"),
                ),
                mockk(),
            ) { title, size -> sizes[title] = size }
        } finally {
            server.close()
        }
        assertEquals(
            mapOf(
                "direct 1 GB" to MeasuredVideoSize(2048L, isEstimated = false),
                "hosted 700 MB" to MeasuredVideoSize(700L * 1024 * 1024, isEstimated = true),
                "hosted" to null,
                "dash 700 MB" to null,
            ),
            sizes,
        )
    }
}
