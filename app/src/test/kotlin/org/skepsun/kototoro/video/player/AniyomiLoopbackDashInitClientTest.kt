package org.skepsun.kototoro.video.player

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

class AniyomiLoopbackDashInitClientTest {
    private val id = "543161ad-2757-3cb0-a2eb-df10e9c6c469"

    private fun MockWebServer.location() = AniyomiLoopbackDashLocation.parse(
        url("/$id.mpd").newBuilder().host("127.0.0.1").build().toString(),
    )!!

    private fun deadlineMs(ms: Long = 18_000) = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(ms)

    @Test
    fun `cold proxy response that passed three seconds is allowed without retrying`() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setHeadersDelay(3_700, TimeUnit.MILLISECONDS).setBody("cold init"))
            server.enqueue(MockResponse().setHeadersDelay(3_700, TimeUnit.MILLISECONDS).setBody("cold init"))
            server.start()
            val location = server.location()
            val url = location.init("video")!!
            assertNull(AniyomiLoopbackDashInitClient(location, perCallTimeoutMs = 3_000).load(url, deadlineMs()))
            assertArrayEquals("cold init".toByteArray(), AniyomiLoopbackDashInitClient(location).load(url, deadlineMs()))
            assertEquals(2, server.requestCount)
            repeat(2) { assertEquals("/$id/video/init", server.takeRequest().path) }
        }
    }

    @Test
    fun `shared budget stops a pending request and prevents another request`() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setHeadersDelay(1, TimeUnit.SECONDS).setBody("too late"))
            server.start()
            val location = server.location()
            val client = AniyomiLoopbackDashInitClient(location)
            val deadline = deadlineMs(200)
            assertNull(client.load(location.init("video")!!, deadline))
            assertNull(client.load(location.init("audio")!!, deadline))
            assertEquals(1, server.requestCount)
        }
    }

    @Test
    fun `interrupted playback abandons and cancels the outstanding call`() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setHeadersDelay(5, TimeUnit.SECONDS).setBody("too late"))
            server.start()
            val location = server.location()
            val client = AniyomiLoopbackDashInitClient(location)
            val outcome = AtomicReference<Throwable>()
            val worker = thread {
                try {
                    client.load(location.init("video")!!, deadlineMs())
                } catch (error: Throwable) {
                    outcome.set(error)
                }
            }
            assertEquals("/$id/video/init", server.takeRequest(3, TimeUnit.SECONDS)?.path)
            worker.interrupt()
            worker.join(1_000)
            assertFalse(worker.isAlive)
            assertTrue(outcome.get() is InterruptedIOException)
            assertEquals(1, server.requestCount)
        }
    }
}
