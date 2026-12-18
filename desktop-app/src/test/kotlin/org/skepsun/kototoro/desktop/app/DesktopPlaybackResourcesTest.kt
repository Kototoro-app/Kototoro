package org.skepsun.kototoro.desktop.app

import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.source.SourcePage
import org.skepsun.kototoro.core.source.SourceRef
import com.sun.net.httpserver.HttpServer
import java.io.Closeable
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.skepsun.kototoro.desktop.player.MpvLocator
import org.skepsun.kototoro.desktop.player.MpvPlayer
import org.skepsun.kototoro.desktop.player.MpvStream
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.assertThrows

class DesktopPlaybackResourcesTest {
    @Test
    fun staleWindowTeardownOnlyReleasesItsOwnLeaseAfterClosingNativePlayer() {
        val trace = mutableListOf<String>()
        val resources = DesktopPlaybackResources()
        val first = resources.create(Closeable { trace += "lease A" }) { Closeable { trace += "player A" } }
        val second = resources.create(Closeable { trace += "lease B" }) { Closeable { trace += "player B" } }
        first.close()
        first.close()
        assertEquals(listOf("player A", "lease A"), trace)
        resources.close()
        second.close()
        assertEquals(listOf("player A", "lease A", "player B", "lease B"), trace)
    }

    @Test
    fun directWindowIsNotManagedByProxyShutdown() {
        val trace = mutableListOf<String>()
        val resources = DesktopPlaybackResources()
        val direct = resources.create(null) { Closeable { trace += "direct" } }
        resources.close()
        assertEquals(emptyList<String>(), trace)
        assertEquals(emptyMap<String, String>(), desktopManagedMpvOptions(false))
        direct.close()
        assertEquals(listOf("direct"), trace)
    }

    @Test
    fun failedConstructionAndAWindowRacingShutdownDropTheirLeases() {
        val trace = mutableListOf<String>()
        val resources = DesktopPlaybackResources()
        assertThrows<IllegalArgumentException> {
            resources.create<Closeable>(Closeable { trace += "failed" }) { throw IllegalArgumentException() }
        }
        resources.close()
        assertThrows<IllegalStateException> {
            resources.create(Closeable { trace += "late lease" }) { Closeable { trace += "late player" } }
        }
        assertEquals(listOf("failed", "late player", "late lease"), trace)
    }

    @Test
    fun shutdownStillClosesOtherWindowsIfOneNativeCloseFails() {
        val trace = mutableListOf<String>()
        val resources = DesktopPlaybackResources()
        resources.create(Closeable { trace += "lease A" }) {
            Closeable { trace += "player A"; throw IllegalArgumentException() }
        }
        resources.create(Closeable { trace += "lease B" }) { Closeable { trace += "player B" } }
        assertThrows<IllegalArgumentException> { resources.close() }
        assertEquals(listOf("player A", "lease A", "player B", "lease B"), trace)
    }

    @Test
    fun duplicateCandidatesShareTheSameResponseTokenWhileDirectStreamsHaveNone() {
        val source = SourceRef("ANIYOMI_fixture", "en", "VIDEO")
        val direct = SourcePage(1L, "https://fixture.invalid/stream", null, source)
        assertEquals(setOf("shared", "separate"), listOf(
            direct,
            direct.copy(playbackLeaseId = "shared"),
            direct.copy(playbackLeaseId = "shared"),
            direct.copy(playbackLeaseId = "separate"),
        ).desktopPlaybackLeaseIds())
    }

    @Test
    fun nativePlayerMayFinishReadingLoopbackMediaBeforeItsLeaseReleasesTheServer() {
        val library = MpvLocator.find()
        assumeTrue(library != null, "libmpv not installed")
        val data = makeWav()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/fixture.wav") { exchange ->
                exchange.responseHeaders.add("Content-Type", "audio/wav")
                exchange.sendResponseHeaders(200, data.size.toLong())
                exchange.responseBody.use { it.write(data) }
            }
            start()
        }
        val port = server.address.port
        val release = Closeable { server.stop(0) }
        try {
            DesktopPlaybackResources().use { resources ->
                val player = resources.create(release) { MpvPlayer(library!!, options = desktopManagedMpvOptions(true)) }
                player.value.load(MpvStream("http://127.0.0.1:$port/fixture.wav"))
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(12)
                while (player.value.state.value.position < .25 && System.nanoTime() < deadline) Thread.sleep(25)
                assertTrue(player.value.state.value.position >= .25, player.value.state.value.toString())
            }
            assertThrows<java.io.IOException> {
                Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 1_000) }
            }
        } finally { server.stop(0) }
    }

    private fun makeWav(): ByteArray {
        val samples = 8_000 * 5
        return ByteBuffer.allocate(44 + samples * 2).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()).putInt(36 + samples * 2).put("WAVEfmt ".toByteArray())
            putInt(16).putShort(1).putShort(1).putInt(8_000).putInt(16_000).putShort(2).putShort(16)
            put("data".toByteArray()).putInt(samples * 2)
            repeat(samples) { putShort((8_000 * Math.sin(it * 440.0 / 8_000 * Math.PI * 2)).toInt().toShort()) }
        }.array()
    }

}
