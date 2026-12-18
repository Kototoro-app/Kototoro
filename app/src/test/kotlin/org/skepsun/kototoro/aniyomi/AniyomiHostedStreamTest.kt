package org.skepsun.kototoro.aniyomi

import eu.kanade.tachiyomi.animesource.model.AnimesPage
import eu.kanade.tachiyomi.animesource.model.HttpServer
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.ThumbnailInfo
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import okhttp3.Request
import okhttp3.Response
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AniyomiHostedStreamTest {
    @Test
    fun `only exact Aniyomi placeholder authority qualifies`() {
        val prefix = HttpServer.PLACEHOLDER_URL
        for (url in listOf(prefix, "$prefix/", "$prefix?x=1", "$prefix/a%2Fb?q=c%26d#track")) {
            assertTrue(AniyomiHostedStream.isPlaceholder(url), url)
        }
        for (url in listOf(
            "https://localhost:1/", "http://localhost:10/", "http://127.0.0.1:1/",
            "http://localhost:1@elsewhere.test/", "$prefix.evil.test/",
            "https://example.test/?url=$prefix/", "$prefix/${' '}bad",
        )) {
            assertFalse(AniyomiHostedStream.isPlaceholder(url), url)
        }
        assertTrue(AniyomiHostedStream.needsServer("https://example.test/video", listOf("$prefix/audio")))
        assertFalse(AniyomiHostedStream.needsServer("https://example.test/video", emptyList()))
    }

    @Test
    fun `real loopback listener is consumer owned and preserves raw URL parts`() {
        val server = object : HttpServer() {
            override fun serve(session: IHTTPSession): Response = newFixedLengthResponse("test stream")
        }
        val source = TestSource { server }
        assertFalse(server.isRunning())
        val lease = AniyomiHostedStream.open(source)
        val port = server.listeningPort
        try {
            assertTrue(server.isRunning())
            assertEquals(source, lease.source)
            assertEquals("http://127.0.0.1:$port/a%2Fb?q=c%26d#track",
                lease.rewrite("http://localhost:1/a%2Fb?q=c%26d#track"))
            assertEquals("https://example.test/video", lease.rewrite("https://example.test/video"))
            val connection = URL(lease.rewrite("http://localhost:1/clip")).openConnection()
            connection.connectTimeout = 2_000
            connection.readTimeout = 2_000
            assertEquals("test stream", connection.getInputStream().bufferedReader().use { it.readText() })
            assertThrows(IOException::class.java) { AniyomiHostedStream.open(source) }
        } finally {
            lease.close()
            lease.close()
        }
        assertFalse(server.isRunning())
        assertThrows(IOException::class.java) {
            Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 1_000) }
        }
    }

    @Test
    fun `official marker probes see the expected host interfaces`() {
        assertEquals(HttpServer::class.java, AnimeHttpSource::class.java.getMethod("createHttpServer").returnType)
        ThumbnailInfo::class.java.getConstructor(List::class.java, List::class.java)
        assertThrows(IOException::class.java) { AniyomiHostedStream.open(TestSource { null }) }
    }

    private class TestSource(private val factory: () -> HttpServer?) : AnimeHttpSource() {
        override val name = "Test"
        override val lang = "en"
        override val baseUrl = "https://example.test"
        override val supportsLatest = false
        override fun createHttpServer() = factory()
        override fun popularAnimeRequest(page: Int): Request = error("Unused")
        override fun popularAnimeParse(response: Response): AnimesPage = error("Unused")
        override fun searchAnimeRequest(page: Int, query: String, filters: eu.kanade.tachiyomi.animesource.model.AnimeFilterList): Request = error("Unused")
        override fun searchAnimeParse(response: Response): AnimesPage = error("Unused")
        override fun latestUpdatesRequest(page: Int): Request = error("Unused")
        override fun latestUpdatesParse(response: Response): AnimesPage = error("Unused")
        override fun animeDetailsParse(response: Response): SAnime = error("Unused")
        override fun episodeListParse(response: Response): List<SEpisode> = error("Unused")
        override fun videoListParse(response: Response): List<Video> = error("Unused")
    }
}
