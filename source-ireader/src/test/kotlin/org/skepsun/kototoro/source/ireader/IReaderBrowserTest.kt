package org.skepsun.kototoro.source.ireader

import kotlinx.coroutines.runBlocking
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.source.SourceBrowserSession
import org.skepsun.kototoro.core.source.SourceChallengeException
import org.skepsun.kototoro.core.source.SourceContent
import org.skepsun.kototoro.core.source.SourceDetailsFetchMode
import org.skepsun.kototoro.core.source.SourceFilter
import org.skepsun.kototoro.core.source.SourceFilterChange
import org.skepsun.kototoro.core.source.SourceFilterKind
import org.skepsun.kototoro.core.source.SourceFilterValue
import org.skepsun.kototoro.core.source.SourceTriState
import org.skepsun.kototoro.source.host.IReaderJarInspector
import org.skepsun.kototoro.source.host.SourceHostPlugin
import java.nio.file.Path

/** Browser verification, IReader's browser engine, dynamic filters and inline images, on the fixture extension. */
class IReaderBrowserTest {
    private val server = MockWebServer()
    private val requests = mutableListOf<RecordedRequest>()
    private val fixture = Path.of(requireNotNull(System.getProperty("kototoro.ireader.fixture")))
    private val name = "IREADER_" + "fixture novels/en/1".fold(0L) { hash, char -> 31 * hash + char.code }.and(Long.MAX_VALUE)

    /** Cloudflare's interstitial until the clearance cookie arrives. */
    @BeforeEach
    fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                synchronized(requests) { requests += request }
                val target = requireNotNull(request.path)
                val cleared = request.getHeader("Cookie")?.contains("cf_clearance=ok") == true
                if (target.startsWith("/list?sort=Popular") && !cleared) {
                    return MockResponse().setResponseCode(403).setHeader("cf-mitigated", "challenge")
                        .setHeader("Server", "cloudflare").setBody("<title>Just a moment...</title>")
                }
                val body = when {
                    target.startsWith("/list?sort=Rising") -> "/n/rising|Rising Novel|"
                    target.startsWith("/list") -> "/n/one|Novel One|"
                    target.startsWith("/search") -> "/n/found|Found|"
                    target.startsWith("/rendered") -> "<html>plain fetch</html>"
                    target.startsWith("/details") -> "Novel One Full\nAuthor A\nA story."
                    target.startsWith("/chapters") -> "1\nc/1|Chapter 1"
                    target.startsWith("/text") -> "<p>Before <img src=\"/i/1.png\"> after</p>\nimg:https://cdn.test/2.png"
                    else -> return MockResponse().setResponseCode(404)
                }
                return MockResponse().setBody(body)
            }
        }
        server.start()
        System.setProperty("kototoro.ireader.fixture.base", server.url("/").toString().removeSuffix("/"))
    }

    @AfterEach
    fun stop() {
        server.shutdown()
        System.clearProperty("kototoro.ireader.fixture.base")
    }

    private class MemoryCookies : CookieJar {
        val cookies = mutableListOf<Cookie>()
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) { synchronized(this) { this.cookies += cookies } }
        override fun loadForRequest(url: HttpUrl) = synchronized(this) { cookies.filter { it.matches(url) } }
    }

    private class FakeBrowser(private val page: String?) : IReaderBrowserPlatform {
        val rendered = mutableListOf<Pair<String, String>>()
        override val userAgent = "KototoroTest/1.0 Safari"
        override fun render(url: String, headers: Map<String, String>, userAgent: String, selector: String?, timeoutMillis: Long) =
            page?.let { rendered += url to userAgent; IReaderRenderedPage(it) }
    }

    private fun open(browser: IReaderBrowserPlatform, cookies: CookieJar = MemoryCookies()) = IReaderHostRuntimes.open(
        listOf(SourceHostPlugin(fixture.toString(), "ireader.fixture.en", IReaderJarRegistry.sha256(fixture), 3,
            IReaderJarInspector.ECOSYSTEM)),
        OkHttpClient.Builder().cookieJar(cookies).build(), null, browser = browser,
    )

    private fun runtime(host: org.skepsun.kototoro.source.host.SourceHostRuntimes) =
        host.routes.single().runtime as IReaderSourceRuntime

    @Test
    fun `a Cloudflare challenge is reported, verified in the browser with the same agent and retried`() = runBlocking {
        val cookies = MemoryCookies()
        open(FakeBrowser(null), cookies).use { host ->
            val runtime = runtime(host)
            val challenge = assertThrows(SourceChallengeException::class.java) {
                runBlocking { runtime.getList(name, 0, null, null) }
            }
            assertEquals(server.url("/").toString().removeSuffix("/"), challenge.origin)
            // The verification opens the challenged page with the User-Agent the request carried.
            val session = runtime.browserSession(name)
            assertTrue(session.url.contains("/list?sort=Popular"), session.url)
            assertEquals("KototoroTest/1.0 Safari", session.userAgent)
            assertEquals("KototoroTest/1.0 Safari", requests.last().getHeader("User-Agent"))

            assertEquals(1, runtime.importCookies(name, session.url, listOf("cf_clearance=ok; Path=/")))
            // Browser session cookies outlive the app, as the browser keeps them.
            assertTrue(cookies.cookies.single().persistent)
            assertEquals(listOf("Novel One"), runtime.getList(name, 0, null, null).map { it.title })
            assertEquals(SourceBrowserSession(runtime.describe(name).homepage!!, "KototoroTest/1.0 Safari"),
                runtime.browserSession(name))
        }
    }

    @Test
    fun `every filter type and the third listing reach the extension`() = runBlocking {
        open(FakeBrowser(null)).use { host ->
            val runtime = runtime(host)
            assertTrue(runtime.describe(name).isDynamicFilteringSupported)
            val nodes = runtime.getDynamicFilters(name).nodes
            assertEquals(listOf("listing", "f0", "f1", "f2", "f3", "f4"), nodes.map { it.id })
            assertEquals(listOf(SourceFilterKind.SELECT, SourceFilterKind.TEXT, SourceFilterKind.HEADER,
                SourceFilterKind.SELECT, SourceFilterKind.SORT, SourceFilterKind.GROUP), nodes.map { it.kind })
            assertEquals(listOf("Popular", "Latest", "Rising"), nodes[0].values)
            assertEquals(listOf(SourceFilterKind.TRISTATE, SourceFilterKind.CHECKBOX), nodes[5].children.map { it.kind })
            assertEquals(listOf("f4.0", "f4.1"), nodes[5].children.map { it.id })

            val rising = runtime.getList(name, 0, null,
                SourceFilter(dynamicFilters = listOf(SourceFilterChange("listing", SourceFilterValue.Choice(2)))))
            assertEquals("Rising Novel", rising.single().title)

            runtime.getList(name, 1, null, SourceFilter(dynamicFilters = listOf(
                SourceFilterChange("f2", SourceFilterValue.Choice(1)),
                SourceFilterChange("f3", SourceFilterValue.Sort(1, false)),
                SourceFilterChange("f4.0", SourceFilterValue.TriState(SourceTriState.EXCLUDE)),
                SourceFilterChange("f4.1", SourceFilterValue.Toggle(true)),
            )))
            assertTrue(requests.any { it.path == "/search?q=&status=1&order=1d&action=false&short=true&page=2" },
                requests.map { it.path }.toString())
        }
    }

    @Test
    fun `IReader's browser engine renders through the platform, or fetches with the shared client`() = runBlocking {
        val work = SourceContent(0, "Work", emptySet(), "rendered-1", "rendered-1", -1f, null, null, emptySet(), null,
            emptySet(), org.skepsun.kototoro.core.source.SourceRef(name, "en", "NOVEL"))
        val browser = FakeBrowser("<html>rendered</html>")
        open(browser).use { host ->
            val details = runtime(host).getDetails(work, SourceDetailsFetchMode.ALLOW_CACHE)
            assertEquals("<html>rendered</html>", details.description)
            // The extension asked with IReader's default agent; the platform's browser identity is used instead.
            assertEquals("KototoroTest/1.0 Safari", browser.rendered.single().second)
        }
        open(FakeBrowser(null)).use { host ->
            assertEquals("<html>plain fetch</html>", runtime(host).getDetails(work, SourceDetailsFetchMode.ALLOW_CACHE).description)
            assertEquals("KototoroTest/1.0 Safari", requests.last { it.path!!.startsWith("/rendered") }.getHeader("User-Agent"))
        }
    }

    @Test
    fun `images in text pages and image pages are listed with the site as referer`() = runBlocking {
        open(FakeBrowser(null)).use { host ->
            val runtime = runtime(host)
            val details = runtime.getDetails(runtime.getList(name, 0, "UPDATED", null).let {
                it.single() }, SourceDetailsFetchMode.ALLOW_CACHE)
            val text = requireNotNull(runtime.getChapterContent(details.chapters!!.single(), null))
            val base = server.url("/").toString()
            assertEquals(listOf(base + "i/1.png", "https://cdn.test/2.png"), text.images.map { it.url })
            assertEquals(base, text.images[0].headers["Referer"])
            assertEquals("KototoroTest/1.0 Safari", text.images[1].headers["User-Agent"])
        }
    }

    @Test
    fun `concurrent challenge on another host does not leak into source B`() {
        val challenges = IReaderChallenges()
        val before = System.nanoTime()
        challenges.record("https://source-a.example/list", "UA/1.0")
        assertEquals(null, challenges.since(before, "source-b.example"))
        assertEquals(null, challenges.since(before, null))
        assertEquals("https://source-a.example/list", challenges.since(before, "source-a.example")?.url)
        assertEquals("https://source-a.example/list", challenges.since(before, "api.source-a.example")?.url)
    }

    @Test
    fun `challenges match the source's registrable domain, not only its exact host`() {
        val challenges = IReaderChallenges()
        val before = System.nanoTime()
        challenges.record("https://api.novels.example.com/list", "UA/1.0")
        // A sibling subdomain of the same site (API or CDN host beside the source's baseUrl).
        assertEquals("https://api.novels.example.com/list", challenges.since(before, "www.novels.example.com")?.url)
        // Another site on the same public suffix is not the same site.
        assertEquals(null, challenges.since(before, "other.co.uk"))
        assertEquals(false, IReaderChallenges.sameSite("a.example.co.uk", "b.other.co.uk"))
        assertEquals(true, IReaderChallenges.sameSite("a.example.co.uk", "www.example.co.uk"))
        assertEquals(false, IReaderChallenges.sameSite("10.0.0.1", "10.0.0.2"))
    }

    @Test
    fun `a call alone takes any challenge, overlapping calls only their own site's`() {
        val challenges = IReaderChallenges()
        val alone = challenges.begin()
        challenges.record("https://cdn.elsewhere.example/page", "UA/1.0")
        assertEquals("https://cdn.elsewhere.example/page", challenges.since(alone, "source.example")?.url)
        assertEquals("https://cdn.elsewhere.example/page", challenges.since(alone, null)?.url)
        challenges.end(alone)

        val a = challenges.begin()
        val b = challenges.begin()
        challenges.record("https://source-a.example/list", "UA/1.0")
        challenges.end(b)
        // B finished already, but it overlapped A: A no longer accepts a foreign site's challenge.
        assertEquals(null, challenges.since(a, "source-b.example"))
        assertEquals("https://source-a.example/list", challenges.since(a, "www.source-a.example")?.url)
        challenges.end(a)
        // A fresh call after both ended is alone again and ignores challenges recorded before it began.
        val later = challenges.begin()
        assertEquals(null, challenges.since(later, "source-a.example"))
        challenges.end(later)
    }
}
