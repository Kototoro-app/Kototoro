package org.skepsun.kototoro.cloudstream.runtime

import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.network.CloudFlareInterceptor
import org.skepsun.kototoro.core.network.CloudflareHostCooldown
import org.skepsun.kototoro.core.network.CommonHeaders
import org.skepsun.kototoro.core.network.cloudflare.ClearanceSolver
import org.skepsun.kototoro.core.network.webview.CloudflareSolveCoordinator
import org.skepsun.kototoro.core.network.webview.WebViewExecutor
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.CloudflareStrategy

class CloudstreamCloudflareInterceptorTest {

    private lateinit var server: MockWebServer

    @OptIn(ExperimentalCoroutinesApi::class)
    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        server = MockWebServer()
        server.start()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @AfterEach
    fun tearDown() {
        server.shutdown()
        Dispatchers.resetMain()
    }

    @Test
    fun `resolveEffectiveUserAgent keeps request user agent or uses sanitized fallback`() {
        val interceptor = CloudstreamCloudflareInterceptor(
            webViewExecutor = mockk<WebViewExecutor>(relaxed = true),
            userAgentProvider = { FALLBACK_UA },
        )

        val requestWithUa = Request.Builder()
            .url("https://animepahe.pw/api?m=airing")
            .header(CommonHeaders.USER_AGENT, DESKTOP_UA)
            .build()
        val requestWithoutUa = Request.Builder()
            .url("https://animepahe.pw/api?m=airing")
            .build()

        assertEquals(DESKTOP_UA, interceptor.resolveEffectiveUserAgent(requestWithUa))
        assertEquals(FALLBACK_UA, interceptor.resolveEffectiveUserAgent(requestWithoutUa))
    }

    @Test
    fun `global solver and retried request share identical user agent without wv drift`() {
        server.enqueue(
            MockResponse()
                .setResponseCode(403)
                .addHeader("server", "cloudflare")
                .addHeader("cf-mitigated", "challenge")
                .setBody("<html><head><title>Just a moment...</title></head></html>"),
        )
        server.enqueue(MockResponse().setResponseCode(200).setBody("{\"data\":[]}"))

        var solverSawUserAgent: String? = null
        val fakeSolver = ClearanceSolver { request ->
            solverSawUserAgent = request.header(CommonHeaders.USER_AGENT)
            true
        }
        val settings = mockk<AppSettings>(relaxed = true) {
            every { cloudflareStrategy } returns CloudflareStrategy.MANUAL
        }
        val csInterceptor = CloudstreamCloudflareInterceptor(
            webViewExecutor = mockk<WebViewExecutor>(relaxed = true),
            settings = settings,
            solveCoordinator = CloudflareSolveCoordinator(CloudflareHostCooldown()),
            clearanceSolver = fakeSolver,
            userAgentProvider = { FALLBACK_UA },
        )

        val client = OkHttpClient.Builder()
            .addInterceptor(csInterceptor)
            .addInterceptor(CloudFlareInterceptor(settings = settings))
            .build()

        val request = Request.Builder()
            .url(server.url("/api?m=airing&page=1"))
            .header(CommonHeaders.USER_AGENT, DESKTOP_UA)
            .build()

        client.newCall(request).execute().use { response ->
            assertEquals(200, response.code)
        }

        val initialSent = server.takeRequest()
        val retrySent = server.takeRequest()
        assertEquals(DESKTOP_UA, initialSent.getHeader(CommonHeaders.USER_AGENT))
        assertEquals(DESKTOP_UA, solverSawUserAgent)
        assertEquals(solverSawUserAgent, retrySent.getHeader(CommonHeaders.USER_AGENT))
    }

    private companion object {
        const val DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/149.0.0.0 Safari/537.36"
        const val FALLBACK_UA =
            "Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36 Chrome/158.0.0.0 Mobile Safari/537.36"
    }
}
