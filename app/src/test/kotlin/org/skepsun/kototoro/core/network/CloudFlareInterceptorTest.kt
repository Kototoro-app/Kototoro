package org.skepsun.kototoro.core.network

import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.exceptions.CloudFlareBlockedException
import org.skepsun.kototoro.core.exceptions.CloudFlareProtectedException
import org.skepsun.kototoro.core.model.TestContentSource
import org.skepsun.kototoro.core.network.cloudflare.ClearanceSolver
import org.skepsun.kototoro.core.network.webview.CloudflareSolveCoordinator
import org.skepsun.kototoro.core.network.webview.WebViewExecutor
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.CloudflareStrategy

class CloudFlareInterceptorTest {

    private lateinit var server: MockWebServer

    @BeforeEach
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @AfterEach
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `successful clearance solve returns ok response`() {
        server.enqueue(challengeResponse())
        server.enqueue(MockResponse().setResponseCode(200).setBody("ok"))

        val client = buildClient(ClearanceSolver { true })
        client.newCall(Request.Builder().url(server.url("/page")).build()).execute().use { response ->
            assertEquals(200, response.code)
            assertEquals("ok", response.body.string())
        }
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `retried response still challenged throws CloudFlareProtectedException`() {
        server.enqueue(challengeResponse())
        server.enqueue(challengeResponse())

        val client = buildClient(ClearanceSolver { true })
        assertThrows(CloudFlareProtectedException::class.java) {
            client.newCall(Request.Builder().url(server.url("/page")).build()).execute()
        }
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `retried response returning cloudflare 1020 block throws CloudFlareBlockedException`() {
        server.enqueue(challengeResponse())
        server.enqueue(blockedResponse())

        val client = buildClient(ClearanceSolver { true })
        assertThrows(CloudFlareBlockedException::class.java) {
            client.newCall(Request.Builder().url(server.url("/page")).build()).execute()
        }
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `failed clearance solve throws CloudFlareProtectedException without retrying`() {
        server.enqueue(challengeResponse())

        val client = buildClient(ClearanceSolver { false })
        assertThrows(CloudFlareProtectedException::class.java) {
            client.newCall(Request.Builder().url(server.url("/page")).build()).execute()
        }
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `policy allowCaptchaResponse returns still-challenged retry response and notifies callback`() {
        server.enqueue(challengeResponse())
        server.enqueue(challengeResponse())
        var captured: CloudFlareProtectedException? = null
        val policy = CloudFlareHandlingPolicy(
            allowCaptchaResponse = true,
            allowBrowserTransport = true,
            onCaptchaDetected = { captured = it },
        )

        val client = buildClient(ClearanceSolver { true })
        val request = Request.Builder()
            .url(server.url("/page"))
            .tag(CloudFlareHandlingPolicy::class.java, policy)
            .build()
        client.newCall(request).execute().use { response ->
            assertEquals(403, response.code)
        }
        assertNotNull(captured)
    }

    @Test
    fun `transport failure with allowCaptchaResponse returns original challenged response and notifies callback`() {
        server.enqueue(challengeResponse())
        var captured: CloudFlareProtectedException? = null
        val settings = mockk<AppSettings>(relaxed = true) {
            every { cloudflareStrategy } returns CloudflareStrategy.TRANSPORT
        }
        val executor = mockk<WebViewExecutor>(relaxed = true) {
            coEvery {
                fetchWithBrowserContext(any(), any(), any(), any(), any(), any(), any(), any(), any())
            } throws IllegalStateException("webview failed")
        }
        val client = OkHttpClient.Builder()
            .addInterceptor(
                CloudFlareInterceptor(
                    webViewExecutor = dagger.Lazy<WebViewExecutor> { executor },
                    settings = settings,
                ),
            )
            .build()
        val policy = CloudFlareHandlingPolicy(
            allowCaptchaResponse = true,
            allowBrowserTransport = true,
            onCaptchaDetected = { captured = it },
        )
        val request = Request.Builder()
            .url(server.url("/page"))
            .tag(org.skepsun.kototoro.parsers.model.ContentSource::class.java, TestContentSource)
            .tag(CloudFlareHandlingPolicy::class.java, policy)
            .build()

        client.newCall(request).execute().use { response ->
            assertEquals(403, response.code)
            assertEquals("<html><head><title>Just a moment...</title></head></html>", response.body.string())
        }
        assertNotNull(captured)
    }

    @Test
    fun `missing clearanceSolver with allowCaptchaResponse returns original challenged response and notifies callback`() {
        server.enqueue(challengeResponse())
        var captured: CloudFlareProtectedException? = null
        val settings = mockk<AppSettings>(relaxed = true) {
            every { cloudflareStrategy } returns CloudflareStrategy.MIHON
        }
        val client = OkHttpClient.Builder()
            .addInterceptor(CloudFlareInterceptor(settings = settings, clearanceSolver = null))
            .build()
        val policy = CloudFlareHandlingPolicy(
            allowCaptchaResponse = true,
            allowBrowserTransport = true,
            onCaptchaDetected = { captured = it },
        )
        val request = Request.Builder()
            .url(server.url("/page"))
            .tag(CloudFlareHandlingPolicy::class.java, policy)
            .build()

        client.newCall(request).execute().use { response ->
            assertEquals(403, response.code)
        }
        assertNotNull(captured)
    }

    private fun buildClient(solver: ClearanceSolver): OkHttpClient {
        val settings = mockk<AppSettings>(relaxed = true) {
            every { cloudflareStrategy } returns CloudflareStrategy.MIHON
        }
        return OkHttpClient.Builder()
            .addInterceptor(
                CloudFlareInterceptor(
                    settings = settings,
                    clearanceSolver = solver,
                    solveCoordinator = CloudflareSolveCoordinator(CloudflareHostCooldown()),
                ),
            )
            .build()
    }

    private fun challengeResponse() = MockResponse()
        .setResponseCode(403)
        .addHeader("server", "cloudflare")
        .addHeader("cf-mitigated", "challenge")
        .setBody("<html><head><title>Just a moment...</title></head></html>")

    private fun blockedResponse() = MockResponse()
        .setResponseCode(403)
        .addHeader("server", "cloudflare")
        .setBody(
            """
            <html>
                <head><title>Attention Required! | Cloudflare</title></head>
                <body><h2 data-translate="blocked_why_headline">Sorry, you have been blocked</h2></body>
            </html>
            """.trimIndent(),
        )
}
