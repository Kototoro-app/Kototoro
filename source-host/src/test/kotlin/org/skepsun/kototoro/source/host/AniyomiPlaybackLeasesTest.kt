package org.skepsun.kototoro.source.host

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.source.SourceExternalTrack
import org.skepsun.kototoro.core.source.SourcePage
import org.skepsun.kototoro.core.source.SourceRef
import java.io.Closeable
import java.io.IOException

class AniyomiPlaybackLeasesTest {
    @Test
    fun `one extension generation shares server and independent leases pin it until last release`() {
        val log = mutableListOf<String>()
        val x = Any()
        val otherGeneration = Any()
        val server = Server(log, "a", 12000)
        val replacement = Server(log, "b", 13000)
        AniyomiPlaybackLeases().use { leases ->
            val (first, port) = leases.open(x, { Closeable { log += "unpin-a" } }, { server })
            assertEquals(12000, port)
            val (second, reusedPort) = leases.open(x, { error("duplicate pin") }, { error("duplicate server") })
            assertEquals(port, reusedPort)
            val (newGeneration, newPort) = leases.open(otherGeneration, { Closeable { log += "unpin-b" } }, { replacement })
            assertEquals(13000, newPort)
            val consumer = requireNotNull(leases.retain(first))
            assertNotEquals(first, consumer)
            assertTrue(leases.release(first))
            assertFalse(leases.release(first))
            assertNull(leases.retain(first))
            assertTrue(leases.release(second))
            assertEquals(listOf("start-a", "start-b"), log)
            assertTrue(leases.release(consumer))
            assertEquals(listOf("start-a", "start-b", "stop-a", "unpin-a"), log)
            assertTrue(leases.release(newGeneration))
        }
        assertEquals(listOf("start-a", "start-b", "stop-a", "unpin-a", "stop-b", "unpin-b"), log)
    }

    @Test
    fun `unavailable and failed proxies never keep registry pinned`() {
        val log = mutableListOf<String>()
        val x = Any()
        AniyomiPlaybackLeases().use { leases ->
            fun pin() = Closeable { log += "unpin" }
            assertThrows(IOException::class.java) { leases.open(x, ::pin) { null } }
            val server = Server(log, "a", -1)
            assertThrows(IOException::class.java) { leases.open(x, ::pin) { server } }
            val (_, port) = leases.open(x, ::pin) { Server(log, "b", 12000) }
            assertEquals(12000, port)
        }
        assertEquals(listOf("unpin", "start-a", "stop-a", "unpin", "start-b", "stop-b", "unpin"), log)
    }

    @Test
    fun `only exact placeholder origin and applicable tracks are rewritten`() {
        val untouched = listOf(
            "https://localhost:1/a", "http://localhost:12/a", "http://localhost.invalid:1/a",
            "http://localhost:1@different.invalid/a", "http://127.0.0.1:1/a", "https://test.invalid/a?x=http://localhost:1/",
        )
        val headers = mapOf("Referer" to "https://test.invalid/")
        val page = SourcePage(1L, "http://localhost:1/a%2Fb?c=a%20b#t", null, SourceRef("ANIYOMI_1","en","VIDEO"),
            headers = headers, externalSubtitleTracks = untouched.map { SourceExternalTrack(it, "en", headers) },
            externalAudioTracks = listOf(SourceExternalTrack("http://localhost:1/track", "fr", headers)))
        val replaced = page.withAniyomiLoopback("owned", 12000)
        assertEquals("http://127.0.0.1:12000/a%2Fb?c=a%20b#t", replaced.url)
        assertEquals(page.headers, replaced.headers)
        assertEquals(page.externalSubtitleTracks, replaced.externalSubtitleTracks)
        assertEquals("http://127.0.0.1:12000/track", replaced.externalAudioTracks.single().url)
        assertEquals(headers, replaced.externalAudioTracks.single().headers)
        assertEquals("owned", replaced.playbackLeaseId)
        untouched.forEach { url ->
            val direct = page.copy(url = url, externalAudioTracks = emptyList())
            assertFalse(direct.needsAniyomiLoopback())
            assertSame(direct, direct.withAniyomiLoopback("owned", 12000))
        }
    }

    @Test
    fun `unclaimed response expires without interrupting a retained stream`() {
        val log = mutableListOf<String>()
        val reaped = java.util.concurrent.CountDownLatch(1)
        AniyomiPlaybackLeases(claimTimeoutMillis = 300).use { leases ->
            val (offer, _) = leases.open(Any(), { Closeable { log += "unpin-active" } }) { Server(log, "active", 12000) }
            val active = requireNotNull(leases.retain(offer))
            val (dropped, _) = leases.open(Any(), { Closeable { reaped.countDown() } }) { Server(log, "drop", 13000) }
            assertTrue(reaped.await(5, java.util.concurrent.TimeUnit.SECONDS))
            assertFalse(leases.release(dropped))
            assertFalse(leases.release(offer))
            assertFalse("stop-active" in log)
            assertTrue(leases.release(active))
            assertTrue("stop-active" in log)
        }
    }

    private class Server(
        private val log: MutableList<String>,
        private val name: String,
        private val port: Int,
    ) : AniyomiManagedHttpServer {
        override fun startManaged() = port.also { log += "start-$name" }
        override fun stopManaged() { log += "stop-$name" }
    }
}
