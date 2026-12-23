package org.skepsun.kototoro.lnreader

import org.skepsun.kototoro.core.source.SourceChallengeException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The browser verification round trip: a Cloudflare challenge surfaces as [SourceChallengeException] with the
 * site and User-Agent to verify with, the browser's cookies are imported, and the one retry passes with them.
 */
class LNReaderChallengeTest {
    private val metadata = LNReaderPluginMetadata.extractFromCode(FIXTURE_PLUGIN, "fixture")!!
    private val plugin = LNReaderInstalledPlugin(metadata.sourceId, metadata.name, FIXTURE_PLUGIN)

    /** Challenges every request until it carries the clearance with the User-Agent it was issued for. */
    private class ChallengeHttp(private val pages: FakeHttp) : LNReaderHttp {
        val requests = mutableListOf<LNReaderHttpRequest>()
        override val userAgent = "KototoroTest/1.0 (iPhone)"

        override suspend fun execute(request: LNReaderHttpRequest): LNReaderHttpResponse {
            requests += request
            val cookie = request.headers.lastOrNull { it.first.equals("Cookie", true) }?.second.orEmpty()
            val agent = request.headers.lastOrNull { it.first.equals("User-Agent", true) }?.second
            if ("cf_clearance=passed" !in cookie || agent != userAgent) {
                return LNReaderHttpResponse(403, "Forbidden", request.url,
                    listOf("cf-mitigated" to "challenge", "cf-ray" to "1-AMS", "Server" to "cloudflare",
                        "Set-Cookie" to "__cf_bm=bot; Path=/; Domain=.novels.example"),
                    "<title>Just a moment...</title>".encodeToByteArray())
            }
            return pages.execute(request)
        }

        override fun decode(bytes: ByteArray, charset: String): String? = null
    }

    @Test
    fun importedClearancePassesTheRetry() = runBlockingTest {
        val http = ChallengeHttp(FakeHttp(FIXTURE_PAGES))
        val cookies = InMemoryLNReaderCookieJar()
        val runtime = LNReaderSourceRuntime(::createTestEngine, http, InMemoryLNReaderStorage(), { listOf(plugin) },
            cookies = cookies)

        val challenge = assertFailsWith<SourceChallengeException> { runtime.getList(plugin.id, 0, null, null) }
        assertEquals("https://novels.example", challenge.origin)
        val session = runtime.browserSession(plugin.id)
        assertEquals(FIXTURE_SITE, session.url)
        assertEquals(http.userAgent, session.userAgent)
        // The challenge response's own cookie was kept, as a browser would.
        assertTrue(cookies.forPlugin(plugin.id).cookieHeader(FIXTURE_SITE)!!.contains("__cf_bm=bot"))

        val imported = runtime.importCookies(plugin.id, session.url,
            listOf("cf_clearance=passed; Domain=.novels.example; Path=/; Secure; HttpOnly"))
        assertEquals(1, imported)
        val before = http.requests.size
        val list = runtime.getList(plugin.id, 0, null, null)
        assertEquals(listOf("First Tale", "Second Tale"), list.map { it.title })
        val retried = http.requests.drop(before).first { it.url == "${FIXTURE_SITE}novels?page=1&genre=" }
        assertTrue(retried.headers.single { it.first == "Cookie" }.second.contains("cf_clearance=passed"))
        assertEquals(http.userAgent, retried.headers.single { it.first == "User-Agent" }.second)
        assertEquals(2, http.requests.count { it.url == "${FIXTURE_SITE}novels?page=1&genre=" })
    }

    @Test
    fun aClearanceStaysWithThePluginItWasObtainedFor() = runBlockingTest {
        val http = ChallengeHttp(FakeHttp(FIXTURE_PAGES))
        val other = LNReaderInstalledPlugin("JSON_LNREADER_other", "Other", FIXTURE_PLUGIN)
        val cookies = InMemoryLNReaderCookieJar()
        val runtime = LNReaderSourceRuntime(::createTestEngine, http, InMemoryLNReaderStorage(), { listOf(plugin, other) },
            cookies = cookies)

        assertEquals(1, runtime.importCookies(plugin.id, FIXTURE_SITE,
            listOf("cf_clearance=passed; Domain=.novels.example; Path=/; Secure; HttpOnly")))
        assertEquals(listOf("First Tale", "Second Tale"), runtime.getList(plugin.id, 0, null, null).map { it.title })
        // The same site, another plugin: it neither sends nor sees the first plugin's clearance.
        assertFailsWith<SourceChallengeException> { runtime.getList(other.id, 0, null, null) }
        assertFalse(cookies.forPlugin(other.id).cookieHeader(FIXTURE_SITE).orEmpty().contains("cf_clearance"))
        assertTrue(cookies.forPlugin(plugin.id).cookieHeader(FIXTURE_SITE)!!.contains("cf_clearance=passed"))
        // A verification page cannot hand the plugin cookies for some other site.
        assertEquals(0, runtime.importCookies(plugin.id, FIXTURE_SITE, listOf("token=x; Domain=.victim.example; Path=/")))
        assertEquals(null, cookies.forPlugin(plugin.id).cookieHeader("https://victim.example/"))
    }

    @Test
    fun onlyChallengesCount() {
        fun response(status: Int, headers: List<Pair<String, String>>, body: String = "") =
            LNReaderHttpResponse(status, "", FIXTURE_SITE, headers, body.encodeToByteArray())
        assertTrue(isCloudflareChallenge(response(403, listOf("cf-ray" to "1-AMS"))))
        assertTrue(isCloudflareChallenge(response(503, listOf("cf-mitigated" to "challenge"))))
        assertTrue(isCloudflareChallenge(response(503, listOf("Server" to "cloudflare"), "<div id=\"cf_chl_opt\">")))
        assertFalse(isCloudflareChallenge(response(503, listOf("Server" to "cloudflare"), "Service Unavailable")))
        assertFalse(isCloudflareChallenge(response(403, listOf("Server" to "nginx"))))
        assertFalse(isCloudflareChallenge(response(200, listOf("cf-mitigated" to "challenge"))))
    }

    /** An engine whose script fails right after a fetch settles, as a plugin throwing on a broken page does. */
    private class ThrowingAfterFetch(private val engine: LNReaderJsEngine) : LNReaderJsEngine by engine {
        override suspend fun evaluate(script: String, fileName: String): String? {
            if (fileName == "<fetch-settle>") throw LNReaderJsException("TypeError: cannot read the list")
            return engine.evaluate(script, fileName)
        }
    }

    @Test
    fun challengeWinsOverTheScriptErrorItCaused() = runBlockingTest {
        val http = ChallengeHttp(FakeHttp(FIXTURE_PAGES))
        val runtime = LNReaderSourceRuntime({ ThrowingAfterFetch(createTestEngine()) }, http, InMemoryLNReaderStorage(),
            { listOf(plugin) }, cookies = InMemoryLNReaderCookieJar())
        val challenge = assertFailsWith<SourceChallengeException> { runtime.getList(plugin.id, 0, null, null) }
        assertEquals("https://novels.example", challenge.origin)
    }
}

