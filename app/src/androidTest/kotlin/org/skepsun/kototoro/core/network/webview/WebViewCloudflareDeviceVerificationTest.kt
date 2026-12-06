package org.skepsun.kototoro.core.network.webview

import android.app.Activity
import android.webkit.CookieManager
import android.webkit.WebView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.skepsun.kototoro.browser.BrowserActivity
import org.skepsun.kototoro.browser.BrowserCallback
import org.skepsun.kototoro.browser.BrowserClient
import org.skepsun.kototoro.core.model.TestContentSource
import org.skepsun.kototoro.core.nav.AppRouter
import org.skepsun.kototoro.core.network.cookies.MutableCookieJar
import org.skepsun.kototoro.core.network.webview.adblock.AdBlock
import org.skepsun.kototoro.core.network.webview.adblock.RulesList
import org.skepsun.kototoro.core.parser.ContentRepository
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.parsers.network.CloudFlareHelper
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject

@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
class WebViewCloudflareDeviceVerificationTest {

    @get:Rule
    var hiltRule = HiltAndroidRule(this)

    @Inject
    lateinit var clearanceSolver: WebViewClearanceSolver

    @Inject
    lateinit var cookieJar: MutableCookieJar

    @Inject
    lateinit var adBlock: AdBlock

    @Inject
    lateinit var settings: AppSettings

    @Inject
    lateinit var contentRepositoryFactory: dagger.Lazy<ContentRepository.Factory>

    private var server: LocalChallengeServer? = null
    private var previousAdBlockSetting = false

    @Before
    fun setUp() {
        hiltRule.inject()
        AdBlock.invalidateRules()
        runBlocking(Dispatchers.IO) {
            contentRepositoryFactory.get()
        }
        previousAdBlockSetting = settings.isAdBlockEnabled
        clearLocalhostCookies()
    }

    @After
    fun tearDown() {
        AdBlock.invalidateRules()
        settings.isAdBlockEnabled = previousAdBlockSetting
        server?.close()
        server = null
        clearLocalhostCookies()
    }

    @Test
    fun webViewClearanceSolverPassesManagedChallengeAndPersistsClearance() = runBlocking {
        val localServer = LocalChallengeServer { _, headers ->
            val hasSolvedCookie = headers["cookie"]?.contains("cf_clearance=device_verified_ok") == true
            if (!hasSolvedCookie) {
                HttpResponseSpec(
                    statusLine = "403 Forbidden",
                    headers = mapOf(
                        "Server" to "cloudflare",
                        "cf-mitigated" to "challenge",
                    ),
                    body = """
                        <!doctype html>
                        <html>
                        <head><title>Just a moment...</title></head>
                        <body>
                            <div id="challenge-running">Checking...</div>
                            <script>
                                setTimeout(function() {
                                    document.cookie = "cf_clearance=device_verified_ok; path=/";
                                    window.location.reload();
                                }, 150);
                            </script>
                        </body>
                        </html>
                    """.trimIndent(),
                )
            } else {
                HttpResponseSpec(
                    statusLine = "200 OK",
                    body = "<!doctype html><html><head><title>Manga Home</title></head><body><main>OK</main></body></html>",
                )
            }
        }
        server = localServer
        val url = "http://127.0.0.1:${localServer.port}/manga"

        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setCookie(url, "cf_clearance=stale_rejected; path=/")
            flush()
        }

        val solved = clearanceSolver.solve(Request.Builder().url(url).build())

        assertTrue("Expected WebViewClearanceSolver to solve simulated managed challenge", solved)
        val storedCookie = CloudFlareHelper.getClearanceCookie(cookieJar, url)
        assertEquals("device_verified_ok", storedCookie)
    }

    @Test
    fun webViewClearanceSolverHandlesChallengeRedirectBeforeClearanceArrives() = runBlocking {
        val localServer = LocalChallengeServer { path, headers ->
            val hasSolvedCookie = headers["cookie"]?.contains("cf_clearance=redirect_verified_ok") == true
            when {
                hasSolvedCookie -> HttpResponseSpec(
                    statusLine = "200 OK",
                    body = "<!doctype html><html><head><title>Manga Home</title></head><body>OK</body></html>",
                )
                path.startsWith("/challenge-step") -> HttpResponseSpec(
                    statusLine = "403 Forbidden",
                    headers = mapOf(
                        "Server" to "cloudflare",
                        "cf-mitigated" to "challenge",
                    ),
                    body = """
                        <!doctype html>
                        <html>
                        <head><title>Just a moment...</title></head>
                        <body>
                            <div id="challenge-running">Checking...</div>
                            <script>
                                setTimeout(function() {
                                    document.cookie = "cf_clearance=redirect_verified_ok; path=/";
                                    window.location.replace("/manga");
                                }, 150);
                            </script>
                        </body>
                        </html>
                    """.trimIndent(),
                )
                else -> HttpResponseSpec(
                    statusLine = "403 Forbidden",
                    headers = mapOf(
                        "Server" to "cloudflare",
                        "cf-mitigated" to "challenge",
                    ),
                    body = """
                        <!doctype html>
                        <html>
                        <head><title>Just a moment...</title></head>
                        <body>
                            <div id="challenge-running">Redirecting...</div>
                            <script>window.location.replace("/challenge-step");</script>
                        </body>
                        </html>
                    """.trimIndent(),
                )
            }
        }
        server = localServer
        val url = "http://127.0.0.1:${localServer.port}/manga"

        val solved = clearanceSolver.solve(Request.Builder().url(url).build())

        assertTrue("Expected solver to survive challenge redirect and collect clearance", solved)
        assertEquals("redirect_verified_ok", CloudFlareHelper.getClearanceCookie(cookieJar, url))
    }

    @Test
    fun webViewClearanceSolverFailsFastOnInteractiveCheckboxInsteadOfWaitingFull30s() = runBlocking {
        val localServer = LocalChallengeServer { _, _ ->
            HttpResponseSpec(
                statusLine = "403 Forbidden",
                headers = mapOf(
                    "Server" to "cloudflare",
                    "cf-mitigated" to "challenge",
                ),
                body = """
                    <!doctype html>
                    <html>
                    <head><title>Just a moment...</title></head>
                    <body>
                        <div id="challenge-stage">
                            <iframe title="Widget containing a Cloudflare security challenge" src="about:blank"></iframe>
                        </div>
                    </body>
                    </html>
                """.trimIndent(),
            )
        }
        server = localServer
        val url = "http://127.0.0.1:${localServer.port}/checkbox"

        val startMs = System.currentTimeMillis()
        val solved = clearanceSolver.solve(Request.Builder().url(url).build())
        val elapsedMs = System.currentTimeMillis() - startMs

        assertFalse("Interactive checkbox challenge must not report solved", solved)
        assertTrue(
            "Expected fail-fast well before 30s timeout, took ${elapsedMs}ms",
            elapsedMs < 18_000L,
        )
    }

    @Test
    fun browserActivityClearsStaleClearanceAndAutoFinishesOnFreshClearance() {
        val localServer = LocalChallengeServer { _, _ ->
            HttpResponseSpec(
                statusLine = "200 OK",
                body = """
                    <!doctype html>
                    <html>
                    <head><title>Just a moment...</title></head>
                    <body>
                        <div id="challenge-stage">Verifying</div>
                        <script>
                            setTimeout(function() {
                                document.cookie = "cf_clearance=manual_solved_device; path=/";
                                document.title = "Verified";
                            }, 350);
                        </script>
                    </body>
                    </html>
                """.trimIndent(),
            )
        }
        server = localServer
        val url = "http://127.0.0.1:${localServer.port}/manual"

        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setCookie(url, "cf_clearance=stale_rejected_manual; path=/")
            flush()
        }

        val intent = AppRouter.browserIntent(
            context = ApplicationProvider.getApplicationContext(),
            url = url,
            source = TestContentSource,
            title = "Verify",
        ).apply {
            putExtra(AppRouter.KEY_SUCCESS_COOKIE_URL, url)
            putExtra(AppRouter.KEY_SUCCESS_COOKIE_NAME, CF_CLEARANCE_COOKIE)
        }

        val startMs = System.currentTimeMillis()
        val scenario = ActivityScenario.launchActivityForResult<BrowserActivity>(intent)
        try {
            val result = scenario.result
            val elapsedMs = System.currentTimeMillis() - startMs
            assertEquals(Activity.RESULT_OK, result.resultCode)
            assertTrue("Expected BrowserActivity to auto-finish quickly, took ${elapsedMs}ms", elapsedMs < 15_000L)
            val cookieValue = CloudFlareHelper.getClearanceCookie(cookieJar, url)
            assertEquals("manual_solved_device", cookieValue)
        } finally {
            scenario.close()
        }
    }

    @Test
    fun browserClientAndIndexedRulesListHandleHeavyTrafficWithoutStallingBackgroundOrMainThread() = runBlocking {
        val list = RulesList()
        repeat(25_000) { idx ->
            list.add("||ad-slot-$idx.invalid^")
            list.add("example-$idx.invalid##.banner")
        }
        repeat(5_000) { idx ->
            list.add("/ads/unit-$idx/*")
        }
        list.add("||ads.blocked-device-test.invalid^")
        list.trimToSize()

        AdBlock.setRulesForTest(ApplicationProvider.getApplicationContext(), list)
        settings.isAdBlockEnabled = true

        val dummyCallback = object : BrowserCallback {
            override fun onLoadingStateChanged(isLoading: Boolean) = Unit
            override fun onPageFinished(webView: WebView, url: String) = Unit
            override fun onTitleChanged(title: CharSequence, subtitle: CharSequence?) = Unit
            override fun onHistoryChanged() = Unit
        }
        val client = BrowserClient(dummyCallback, adBlock, bypassAdBlock = false)

        var dummyWebView: WebView? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            dummyWebView = WebView(ApplicationProvider.getApplicationContext())
        }
        val webView = requireNotNull(dummyWebView)
        try {
            val startMs = System.currentTimeMillis()
            val blockedResponses = withContext(Dispatchers.Default) {
                var blocked = 0
                repeat(300) {
                    val miss = client.shouldInterceptRequest(
                        webView,
                        "https://manhwaread.com/chapter/1/page-1.webp",
                    )
                    assertNull(miss)
                    val hit = client.shouldInterceptRequest(
                        webView,
                        "https://cdn.ads.blocked-device-test.invalid/script.js",
                    )
                    assertNotNull(hit)
                    blocked++
                }
                blocked
            }
            val elapsedMs = System.currentTimeMillis() - startMs
            assertEquals(300, blockedResponses)
            assertTrue("Expected 600 AdBlock lookups on device < 3s, took ${elapsedMs}ms", elapsedMs < 3_000L)

            val bypassClient = BrowserClient(dummyCallback, adBlock, bypassAdBlock = true)
            withContext(Dispatchers.Default) {
                assertNull(
                    bypassClient.shouldInterceptRequest(
                        webView,
                        "https://cdn.ads.blocked-device-test.invalid/script.js",
                    ),
                )
            }
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                webView.destroy()
            }
        }
    }

    private fun clearLocalhostCookies() {
        runCatching {
            cookieJar.removeCookies("http://127.0.0.1/".toHttpUrl()) { true }
            CookieManager.getInstance().flush()
        }
    }

    private data class HttpResponseSpec(
        val statusLine: String,
        val headers: Map<String, String> = emptyMap(),
        val body: String,
    )

    private class LocalChallengeServer(
        private val handler: (path: String, headers: Map<String, String>) -> HttpResponseSpec,
    ) : AutoCloseable {
        private val running = AtomicBoolean(true)
        private val serverSocket = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        private val executor = Executors.newCachedThreadPool()
        val port: Int = serverSocket.localPort

        init {
            executor.execute {
                while (running.get()) {
                    val socket = runCatching { serverSocket.accept() }.getOrNull() ?: break
                    executor.execute {
                        socket.use { client ->
                            val reader = BufferedReader(InputStreamReader(client.getInputStream(), StandardCharsets.UTF_8))
                            val requestLine = reader.readLine() ?: return@use
                            val path = requestLine.split(" ").getOrNull(1) ?: "/"
                            val headers = HashMap<String, String>()
                            while (true) {
                                val line = reader.readLine() ?: break
                                if (line.isEmpty()) break
                                val colon = line.indexOf(':')
                                if (colon > 0) {
                                    headers[line.substring(0, colon).trim().lowercase()] =
                                        line.substring(colon + 1).trim()
                                }
                            }
                            val spec = handler(path, headers)
                            val bodyBytes = spec.body.toByteArray(StandardCharsets.UTF_8)
                            val responseText = buildString {
                                append("HTTP/1.1 ").append(spec.statusLine).append("\r\n")
                                append("Content-Type: text/html; charset=utf-8\r\n")
                                append("Content-Length: ").append(bodyBytes.size).append("\r\n")
                                append("Connection: close\r\n")
                                spec.headers.forEach { (k, v) ->
                                    append(k).append(": ").append(v).append("\r\n")
                                }
                                append("\r\n")
                            }
                            val out = client.getOutputStream()
                            out.write(responseText.toByteArray(StandardCharsets.US_ASCII))
                            out.write(bodyBytes)
                            out.flush()
                        }
                    }
                }
            }
        }

        override fun close() {
            running.set(false)
            runCatching { serverSocket.close() }
            executor.shutdownNow()
        }
    }
}
