package org.skepsun.kototoro.sourcescore

import io.ktor.client.HttpClient
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlinx.coroutines.runBlocking
import okhttp3.Cache
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.skepsun.kototoro.core.network.CloudFlareInterceptor
import org.skepsun.kototoro.core.network.CurlLoggingInterceptor
import org.skepsun.kototoro.core.network.GZipInterceptor
import org.skepsun.kototoro.core.network.RateLimitInterceptor
import org.skepsun.kototoro.core.network.createKtorOkHttpClient

class SourceScoreModuleTest {

    private class MarkerInterceptor : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response = chain.proceed(chain.request())
    }

    @Test
    fun `the default score service base url points at the configured deployment`() {
        assertEquals("https://129-225-148-40.sslip.io", SourceScoreModule.DEFAULT_BASE_URL)
    }

    @Test
    fun `the score client drops shared cache cookies and logging or challenge interceptors`() {
        val tempDir = Files.createTempDirectory("score-cache").toFile()
        try {
            val base = OkHttpClient.Builder()
                .cache(Cache(File(tempDir, "shared"), 1024 * 1024L))
                .cookieJar(object : CookieJar {
                    override fun loadForRequest(url: HttpUrl): List<Cookie> = emptyList()
                    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) = Unit
                })
                .addInterceptor(CloudFlareInterceptor())
                .addInterceptor(GZipInterceptor())
                .addInterceptor(RateLimitInterceptor())
                .addInterceptor(CurlLoggingInterceptor())
                .addInterceptor(MarkerInterceptor())
                .addNetworkInterceptor(GZipInterceptor())
                .addNetworkInterceptor(CurlLoggingInterceptor())
                .addNetworkInterceptor(MarkerInterceptor())
                .build()
            val client = SourceScoreModule.createSourceScoreOkHttpClient(base)
            assertNull(client.cache, "the score client must not reuse the shared HTTP cache")
            assertEquals(CookieJar.NO_COOKIES, client.cookieJar)
            assertFalse(client.retryOnConnectionFailure)
            assertEquals(5_000, client.connectTimeoutMillis)
            assertEquals(15_000, client.readTimeoutMillis)
            assertEquals(15_000, client.writeTimeoutMillis)
            assertEquals(15_000, client.callTimeoutMillis)
            val allInterceptors = client.interceptors + client.networkInterceptors
            assertTrue(allInterceptors.any { it is MarkerInterceptor }, "unrelated interceptors must be preserved")
            assertTrue(allInterceptors.none { it is CloudFlareInterceptor })
            assertTrue(allInterceptors.none { it is GZipInterceptor })
            assertTrue(allInterceptors.none { it is RateLimitInterceptor })
            assertTrue(allInterceptors.none { it is CurlLoggingInterceptor })
            // The base client itself is not mutated.
            assertNotNull(base.cache)
            assertTrue(base.interceptors.any { it is CloudFlareInterceptor })
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `meta is served from the HTTP cache but a forced refresh sends no-cache and reaches the server`() = runBlocking {
        val server = MockWebServer()
        val cacheDir = Files.createTempDirectory("score-http-cache").toFile()
        val client = OkHttpClient.Builder()
            .cache(Cache(File(cacheDir, "cache"), 4 * 1024 * 1024L))
            .build()
        try {
            repeat(3) {
                server.enqueue(
                    MockResponse()
                        .setResponseCode(200)
                        .setHeader("Content-Type", "application/json")
                        .setHeader("Cache-Control", "public, max-age=3600")
                        .setBody(metaJson()),
                )
            }
            server.start()
            @Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")
            val http = createKtorOkHttpClient(client)
            var now = 0L
            val api = SourceScoreApi(http, server.url("/").toString(), nowMillis = { now })
            assertEquals(18, (api.meta() as SourceScoreMetaResponse.Ok).meta.powBits)
            assertEquals(1, server.requestCount)
            assertEquals(18, (api.meta() as SourceScoreMetaResponse.Ok).meta.powBits)
            assertEquals(1, server.requestCount, "a plain meta request must reuse the cached response")
            assertNull(server.takeRequest().getHeader("Cache-Control"))

            // Past the five-minute memory cache, a fresh request still comes from the real OkHttp disk cache.
            now += 6 * 60 * 1000L
            assertEquals(18, (api.meta() as SourceScoreMetaResponse.Ok).meta.powBits)
            assertEquals(1, server.requestCount, "the HTTP cache must satisfy the request after memory expiry")

            // A 403 refresh must bypass the cached copy.
            assertEquals(18, (api.meta(forceRefresh = true) as SourceScoreMetaResponse.Ok).meta.powBits)
            assertEquals(2, server.requestCount)
            assertEquals("no-cache", server.takeRequest().getHeader("Cache-Control"))
        } finally {
            server.shutdown()
            client.cache?.close()
            cacheDir.deleteRecursively()
            client.dispatcher.executorService.shutdown()
            client.connectionPool.evictAll()
        }
    }

    private fun metaJson() = """{"v":1,"schema":1,"algo":1,"pow_bits":18,"today":"2026-12-28",
        "upload_days":{"from":"2026-12-25","to":"2026-12-27"},
        "withdraw_days":{"from":"2026-12-21","to":"2026-12-27"},
        "limits":{"body_bytes":65536,"rows":256,"sources":128,"writes_per_day":4}}"""
}
