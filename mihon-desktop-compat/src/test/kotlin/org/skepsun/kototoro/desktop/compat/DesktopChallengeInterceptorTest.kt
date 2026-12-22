package org.skepsun.kototoro.desktop.compat

import com.sun.net.httpserver.HttpServer
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.network.cloudflare.ClearanceSolver
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicInteger

class DesktopChallengeInterceptorTest {
    private fun challenges() = DesktopBrowserChallenges(File("unused-fixture.exe"), Path.of("unused-profile"),
        { error("Ordinary HTTP errors must not start a browser") })
    private val unsolvable = ClearanceSolver { false }

    @Test
    fun `preserved SDK interceptor never receives ordinary Cloudflare errors for its server-only resolver`() {
        for (status in listOf(403, 503)) challenges().use { owner ->
            val sdk = eu.kanade.tachiyomi.network.interceptor.CloudflareInterceptor { }
            val client = OkHttpClient.Builder().addInterceptor(sdk)
                .addInterceptor(DesktopChallengeInterceptor(owner, guardSdkHandler = true, solver = unsolvable))
                .addInterceptor { chain -> Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(status).message("ordinary forbidden").header("Server", "cloudflare")
                    .body("fixture".toResponseBody()).build() }.build()
            assertSame(sdk, client.interceptors.first())
            val failure = assertThrows(IOException::class.java) {
                client.newCall(Request.Builder().url("https://fixture.invalid/").build()).execute().close()
            }
            assertEquals("Source access denied: HTTP $status", failure.message)
            assertNull(owner.pending.value)
        }
    }

    @Test
    fun `ordinary Cloudflare server error without a challenge marker does not open a browser`() {
        challenges().use { owner ->
            val solves = AtomicInteger()
            val client = OkHttpClient.Builder()
                .addInterceptor(DesktopChallengeInterceptor(owner, solver = ClearanceSolver { solves.incrementAndGet(); false }))
                .addInterceptor { chain -> Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(403).message("ordinary forbidden").header("Server", "cloudflare")
                    .body("fixture".toResponseBody()).build() }.build()
            client.newCall(Request.Builder().url("https://fixture.invalid/").build()).execute().use {
                assertEquals(403, it.code)
                assertEquals("fixture", it.body.string())
            }
            // Mihon's rule still tries the hidden solver once; the unsolved error page comes back unchanged.
            assertEquals(1, solves.get())
            assertNull(owner.pending.value)
        }
    }

    @Test
    fun `explicit challenge is solved off screen and retried without asking the user`() {
        challenges().use { owner ->
            var requests = 0
            val solved = AtomicInteger()
            val client = OkHttpClient.Builder()
                .addInterceptor(DesktopChallengeInterceptor(owner, solver = ClearanceSolver { solved.incrementAndGet(); true }))
                .addInterceptor { chain ->
                    val builder = Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    if (requests++ == 0) {
                        builder.code(403).message("challenge").header("cf-mitigated", "challenge")
                            .body("challenge".toResponseBody()).build()
                    } else {
                        builder.code(200).message("OK").body("content".toResponseBody()).build()
                    }
                }.build()
            client.newCall(Request.Builder().url("https://fixture.invalid/").build()).execute().use {
                assertEquals(200, it.code)
                assertEquals("content", it.body.string())
            }
            assertEquals(1, solved.get())
            assertEquals(2, requests)
            assertNull(owner.pending.value)
        }
    }

    @Test
    fun `an unsolved challenge outside a user action fails without opening the verification window`() {
        challenges().use { owner ->
            var requests = 0
            var challenged = true
            val solves = AtomicInteger()
            val client = OkHttpClient.Builder()
                .addInterceptor(DesktopChallengeInterceptor(owner, solver = ClearanceSolver { solves.incrementAndGet(); false }))
                .addInterceptor { chain ->
                    requests++
                    val builder = Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    if (challenged) builder.code(403).message("challenge").header("cf-mitigated", "challenge")
                        .body("challenge".toResponseBody()).build()
                    else builder.code(200).message("OK").body("content".toResponseBody()).build()
                }.build()
            // A background load (icon, cover, update check): the hidden solve is tried, then it fails quietly.
            val failure = runCatching {
                client.newCall(Request.Builder().url("https://fixture.invalid/icon.png").build()).execute()
            }.exceptionOrNull()
            assertTrue(failure is IOException, failure.toString())
            assertTrue(failure?.message?.contains("web verification") == true, failure?.message)
            assertEquals(1, solves.get())
            assertEquals(1, requests)
            assertNull(owner.pending.value, "no verification prompt may appear")
            assertFalse(owner.interactionActive)
            // Android's notification instead: the site root is listed once, however many requests it fails.
            runCatching { client.newCall(Request.Builder().url("https://fixture.invalid/cover.jpg?x=1").build()).execute() }
            assertEquals(listOf("https://fixture.invalid/"), owner.blocked.value)
            // Verified (here or anywhere): the next normal answer from that host clears it.
            challenged = false
            client.newCall(Request.Builder().url("https://fixture.invalid/list").build()).execute().close()
            assertEquals(emptyList<String>(), owner.blocked.value)
        }
    }

    @Test
    fun `a challenged POST is not replayed or sent to a browser`() {
        challenges().use { owner ->
            var requests = 0
            val client = OkHttpClient.Builder().addInterceptor(DesktopChallengeInterceptor(owner))
                .addInterceptor { chain ->
                    requests++
                    Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                        .code(403).message("challenge").header("cf-mitigated", "challenge")
                        .body("fixture".toResponseBody()).build()
                }.build()
            val failure = runCatching { client.newCall(Request.Builder().url("https://fixture.invalid/")
                .post("fixture".toRequestBody()).build()).execute() }.exceptionOrNull()
            assertTrue(failure is IOException)
            assertTrue(failure?.message?.contains("POST") == true)
            assertEquals(1, requests)
            assertNull(owner.pending.value)
        }
    }

    @Test
    fun `a Cloudflare 403 is verified even when the extension moves the SDK interceptor below ours`() {
        // keiyoushi's KeiSource moves the SDK interceptor to the end of its derived client (#1141). The shield is a
        // network interceptor, so it still sits below it and the SDK handler never reaches its server-only path.
        var challenged = true
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            val body = (if (challenged) "challenge" else "content").toByteArray()
            if (challenged) exchange.responseHeaders.add("Server", "cloudflare")
            exchange.sendResponseHeaders(if (challenged) 403 else 200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val url = "http://127.0.0.1:${server.address.port}/"
            for (solvable in listOf(true, false)) challenges().use { owner ->
                challenged = true
                val solves = AtomicInteger()
                val solver = ClearanceSolver { solves.incrementAndGet(); challenged = !solvable; solvable }
                val client = OkHttpClient.Builder()
                    .addInterceptor(DesktopChallengeInterceptor(owner, guardSdkHandler = true, solver = solver))
                    .addInterceptor(eu.kanade.tachiyomi.network.interceptor.CloudflareInterceptor { })
                    .addInterceptor { chain -> chain.proceed(chain.request().newBuilder().header("X-Source", "1").build()) }
                    .addNetworkInterceptor(SdkChallengeShield)
                    .build()
                if (solvable) {
                    client.newCall(Request.Builder().url(url).build()).execute().use {
                        assertEquals(200, it.code)
                        assertEquals("content", it.body.string())
                        assertNull(it.header(SdkChallengeShield.HIDDEN_SERVER_HEADER))
                    }
                } else {
                    val failure = assertThrows(IOException::class.java) {
                        client.newCall(Request.Builder().url(url).build()).execute().close()
                    }
                    assertEquals("Source access denied: HTTP 403", failure.message)
                    assertNull(failure.cause, "the SDK handler must not have run")
                }
                assertEquals(1, solves.get())
                assertNull(owner.pending.value)
            }
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `the shield leaves other responses alone and restore is a no-op without its header`() {
        val plain = Response.Builder().request(Request.Builder().url("https://fixture.invalid/").build())
            .protocol(Protocol.HTTP_1_1).code(404).message("missing").header("Server", "cloudflare")
            .body("x".toResponseBody()).build()
        assertSame(plain, SdkChallengeShield.restore(plain))
        assertEquals("cloudflare", plain.header("Server"))
    }
}
