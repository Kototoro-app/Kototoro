package org.skepsun.kototoro.mihon.compat

import io.mockk.every
import io.mockk.mockk
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.exceptions.CloudFlareBlockedException
import org.skepsun.kototoro.core.exceptions.CloudFlareProtectedException
import org.skepsun.kototoro.core.model.TestContentSource
import org.skepsun.kototoro.core.network.CloudflareHostCooldown
import org.skepsun.kototoro.core.network.cloudflare.ClearanceSolver
import org.skepsun.kototoro.core.network.webview.CloudflareSolveCoordinator

class KotoNetworkHelperClearanceVerifyTest {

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
    fun `successful mihon clearance retry returns response`() {
        server.enqueue(MockResponse().setResponseCode(200).setBody("manga-list"))
        val helper = newHelper()
        val request = Request.Builder().url(server.url("/browse")).build()
        val error = challengeError(request)
        var resultCode = -1

        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                helper.resolveWithClearanceAndVerify(
                    chain = chain,
                    request = chain.request(),
                    error = error,
                    solver = ClearanceSolver { true },
                    coordinator = CloudflareSolveCoordinator(CloudflareHostCooldown()),
                )
            }
            .build()

        client.newCall(request).execute().use { response ->
            resultCode = response.code
            assertEquals("manga-list", response.body.string())
        }
        assertEquals(200, resultCode)
    }

    @Test
    fun `still protected retry throws CloudFlareProtectedException instead of returning challenge html`() {
        server.enqueue(
            MockResponse()
                .setResponseCode(403)
                .addHeader("server", "cloudflare")
                .addHeader("cf-mitigated", "challenge")
                .setBody("<html><head><title>Just a moment...</title></head></html>"),
        )
        val helper = newHelper()
        val request = Request.Builder().url(server.url("/browse")).build()
        val error = challengeError(request)

        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                helper.resolveWithClearanceAndVerify(
                    chain = chain,
                    request = chain.request(),
                    error = error,
                    solver = ClearanceSolver { true },
                    coordinator = CloudflareSolveCoordinator(CloudflareHostCooldown()),
                )
            }
            .build()

        assertThrows(CloudFlareProtectedException::class.java) {
            client.newCall(request).execute()
        }
    }

    @Test
    fun `blocked retry throws CloudFlareBlockedException`() {
        server.enqueue(
            MockResponse()
                .setResponseCode(403)
                .addHeader("server", "cloudflare")
                .setBody("<h2 data-translate=\"blocked_why_headline\">Sorry, you have been blocked</h2>"),
        )
        val helper = newHelper()
        val request = Request.Builder().url(server.url("/browse")).build()
        val error = challengeError(request)

        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                helper.resolveWithClearanceAndVerify(
                    chain = chain,
                    request = chain.request(),
                    error = error,
                    solver = ClearanceSolver { true },
                    coordinator = CloudflareSolveCoordinator(CloudflareHostCooldown()),
                )
            }
            .build()

        assertThrows(CloudFlareBlockedException::class.java) {
            client.newCall(request).execute()
        }
    }

    @Test
    fun `failed solve surfaces CloudFlareProtectedException cleanly`() {
        val helper = newHelper()
        val request = Request.Builder().url(server.url("/browse")).build()
        val error = challengeError(request)

        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                helper.resolveWithClearanceAndVerify(
                    chain = chain,
                    request = chain.request(),
                    error = error,
                    solver = ClearanceSolver { false },
                    coordinator = CloudflareSolveCoordinator(CloudflareHostCooldown()),
                )
            }
            .build()

        assertThrows(CloudFlareProtectedException::class.java) {
            client.newCall(request).execute()
        }
        assertEquals(0, server.requestCount)
    }

    private fun newHelper(): KotoNetworkHelper {
        val cookieJar = object : CookieJar {
            override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) = Unit
            override fun loadForRequest(url: HttpUrl): List<Cookie> = emptyList()
        }
        return KotoNetworkHelper(
            baseClient = OkHttpClient(),
            cookieJar = cookieJar,
            defaultUserAgent = "Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36 Chrome/158.0.0.0 Mobile Safari/537.36",
            settings = mockk(relaxed = true),
        )
    }

    private fun challengeError(request: Request) = CloudFlareProtectedException(
        url = request.url.toString(),
        source = TestContentSource,
        headers = Headers.headersOf("User-Agent", "test-ua"),
        originalUrl = request.url.toString(),
    )
}
