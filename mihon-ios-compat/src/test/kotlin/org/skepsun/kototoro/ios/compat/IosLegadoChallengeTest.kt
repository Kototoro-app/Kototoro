package org.skepsun.kototoro.ios.compat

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
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.skepsun.kototoro.core.model.jsonsource.LegadoSourceCatalog
import org.skepsun.kototoro.core.source.SourceChallengeException
import org.skepsun.kototoro.core.source.SourceDetailsFetchMode
import org.skepsun.kototoro.core.source.SourceFilter
import org.skepsun.kototoro.legado.host.LegadoSourceFile
import org.skepsun.kototoro.source.host.FileSourcePreferenceStore
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * A Legado source behind a Cloudflare challenge, wired as iOS wires it: the Mobile API's Cloudflare interceptor on
 * the shared client (its hidden browser failing here), then what the app's verification sheet does — ask the runtime
 * for the browser session, hand the browser's cookies back — and one retry, which must now pass for the request
 * rules, `java.ajax` and the `cookie` API alike.
 */
class IosLegadoChallengeTest {
    @TempDir lateinit var directory: Path
    private val server = MockWebServer()
    private val requests = ConcurrentLinkedQueue<String>()
    private val stored = ConcurrentHashMap<String, List<Cookie>>()
    private val jar = object : CookieJar {
        override fun loadForRequest(url: HttpUrl) = stored[url.host].orEmpty()
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            stored.merge(url.host, cookies) { old, new -> old.filterNot { o -> new.any { it.name == o.name } } + new }
        }
    }

    @AfterEach
    fun stop() = server.shutdown()

    @Test
    fun `challenge, imported clearance and one retry reach the book`() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                requests += path
                val agent = request.getHeader("User-Agent").orEmpty()
                val cleared = request.getHeader("Cookie").orEmpty().contains("cf_clearance=ok") && agent == AGENT
                if (!cleared) {
                    return MockResponse().setResponseCode(403).addHeader("Server", "cloudflare")
                        .addHeader("cf-mitigated", "challenge").addHeader("Content-Type", "text/html")
                        .setBody("<title>Just a moment...</title>")
                }
                val page = when {
                    path.startsWith("/search") -> """<div class="book"><a href="/book/1">书</a></div>"""
                    path == "/book/1" -> """<div class="intro">简介</div>"""
                    path == "/guarded" -> "脚本"
                    else -> return MockResponse().setResponseCode(404)
                }
                return MockResponse().addHeader("Content-Type", "text/html; charset=utf-8").setBody(page)
            }
        }
        server.start()
        val site = server.url("/").toString().removeSuffix("/")
        val catalog = """[{"bookSourceName":"受保护书源","bookSourceUrl":"$site",
            "searchUrl":"/search?q={{key}},{\"retry\":2}",
            "ruleSearch":{"bookList":"class.book","bookUrl":"tag.a@href",
                "name":"tag.a@text@js:result + '|' + cookie.getKey('$site', 'cf_clearance')"},
            "ruleBookInfo":{"intro":"class.intro@text@js:result + '|' + java.ajax('$site/guarded')"}}]"""
        val imported = requireNotNull(LegadoSourceCatalog.read(catalog))
        LegadoSourceFile.write(directory.resolve(LegadoSourceFile.RELATIVE_PATH), imported.sources)
        val id = imported.sources.single().id

        val client = OkHttpClient.Builder().cookieJar(jar)
            .addInterceptor(CloudflareInterceptor(jar, browserFetch = { null })).build()
        FileSourcePreferenceStore(directory.resolve("prefs")).use { preferences ->
            val runtime = IosLegadoSources(client, directory, preferences, userAgent = { AGENT }).runtime
            val search = SourceFilter(query = "书")

            val failure = runCatching { runtime.getList(id, 0, null, search) }.exceptionOrNull()
            assertNotNull(failure)
            val challenge = generateSequence(failure) { it.cause }.filterIsInstance<SourceChallengeException>().firstOrNull()
            assertNotNull(challenge, failure.toString())
            // The interceptor's verdict ends the request: no executor retries replaying the challenge.
            assertEquals(1, requests.size, requests.toString())

            // What the verification sheet does on 完成: the challenged site with the request's agent, then its cookies.
            val session = runtime.browserSession(id)
            assertTrue(session.url.startsWith(site), session.url)
            assertEquals(AGENT, session.userAgent)
            assertEquals(1, runtime.importCookies(id, session.url, listOf("cf_clearance=ok; Path=/")))

            val work = runtime.getList(id, 0, null, search).single()
            assertEquals("书|ok", work.title)
            assertEquals("简介|脚本", runtime.getDetails(work, SourceDetailsFetchMode.FORCE_REFRESH).description)
            assertEquals(4, requests.size, requests.toString())
        }
    }

    private companion object {
        const val AGENT = "Mozilla/5.0 (iPhone; CPU iPhone OS 26_0 like Mac OS X) Kototoro-Test"
    }
}
