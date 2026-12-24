package org.skepsun.kototoro.lnreader

import kotlinx.serialization.json.JsonPrimitive
import org.skepsun.kototoro.core.source.SourceDetailsFetchMode
import org.skepsun.kototoro.core.source.SourceOperationUnsupportedException
import org.skepsun.kototoro.core.source.SourcePreferenceKind
import org.skepsun.kototoro.core.source.SourcePreferenceUpdateStatus
import org.skepsun.kototoro.core.source.SourcePreferenceValue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** What the host adds around a plugin: `fetchViaWebview`, redirects followed by the shared fetch, and settings. */
class LNReaderHostFeaturesTest {
    private val site = "https://host.example/"
    private val plugin = """
        "use strict";
        Object.defineProperty(exports, "__esModule", { value: true });
        var fetch_1 = require("@libs/fetch");
        var storage_1 = require("@libs/storage");
        class Host {
            constructor() {
                this.id = "host"; this.name = "Host"; this.site = "$site"; this.version = "1.0.0";
                this.pluginSettings = {
                    mirror: { label: "Mirror", type: "Select", value: "a", options: [{ label: "A", value: "a" }, { label: "B", value: "b" }] },
                    adult: { label: "Adult", type: "Switch", value: false },
                    password: { label: "Password", type: "Text", value: "" },
                    tags: { label: "Tags", type: "CheckboxGroup", value: [], options: [{ label: "X", value: "x" }, { label: "Y", value: "y" }] },
                };
            }
            async popularNovels(page) {
                if (page === 1) {
                    if (typeof fetch_1.fetchViaWebview !== 'function') return [{ name: "no webview", path: "x" }];
                    const res = await fetch_1.fetchViaWebview(this.site + "rendered", { waitForSelector: ".ready", timeoutMs: 5000, settleMs: 10 });
                    return [{ name: res.ok + ":" + res.html, path: "w" }];
                }
                if (page === 2) {
                    const res = await fetch_1.fetchApi(this.site + "old", { method: "POST", body: "a=1" });
                    return [{ name: res.url + "|" + res.redirected + "|" + (await res.text()), path: "r" }];
                }
                return [{ name: String(storage_1.storage.get("mirror")) + "," + String(storage_1.storage.get("adult")), path: "s" }];
            }
            async searchNovels() { return []; }
            async parseNovel(path) { return { path, name: path, chapters: [] }; }
            async parseChapter() { return ""; }
        }
        exports.default = new Host();
    """.trimIndent()
    private val metadata = LNReaderPluginMetadata.extractFromCode(plugin, "host")!!
    private val installed = LNReaderInstalledPlugin(metadata.sourceId, metadata.name, plugin)

    private class RedirectingHttp(private val site: String) : LNReaderHttp {
        val requests = mutableListOf<LNReaderHttpRequest>()
        override val followsRedirects = false

        override suspend fun execute(request: LNReaderHttpRequest): LNReaderHttpResponse {
            requests += request
            return when (request.url) {
                site + "old" -> LNReaderHttpResponse(302, "Found", request.url,
                    listOf("Location" to "/new?x=1", "Set-Cookie" to "hop=1; Path=/"), ByteArray(0))
                site + "new?x=1" -> LNReaderHttpResponse(200, "OK", request.url, listOf("Content-Type" to "text/plain"),
                    "landed".encodeToByteArray())
                else -> LNReaderHttpResponse(404, "Not Found", request.url, emptyList(), ByteArray(0))
            }
        }

        override fun decode(bytes: ByteArray, charset: String): String? = null
    }

    private class FakeWebView : LNReaderWebView {
        val calls = mutableListOf<List<Any?>>()
        val jars = mutableListOf<LNReaderCookieJar>()

        override fun withCookies(cookies: LNReaderCookieJar): LNReaderWebView {
            jars += cookies
            return this
        }

        override suspend fun render(url: String, waitForSelector: String?, timeoutMillis: Long, settleMillis: Long, userAgent: String?): String {
            calls += listOf(url, waitForSelector, timeoutMillis, settleMillis, userAgent)
            return "<div class=\"ready\">rendered</div>"
        }
    }

    @Test
    fun webViewFetchRendersWhereThePlatformHasOne() = runBlockingTest {
        val web = FakeWebView()
        val cookies = InMemoryLNReaderCookieJar()
        val runtime = LNReaderSourceRuntime(::createTestEngine, FakeHttp(emptyMap()), InMemoryLNReaderStorage(), { listOf(installed) },
            cookies = cookies, web = web)
        assertEquals("true:<div class=\"ready\">rendered</div>", runtime.getList(installed.id, 0, null, null).single().title)
        assertEquals(listOf<Any?>(site + "rendered", ".ready", 5000L, 10L, null), web.calls.single())
        // The page loads with that plugin's cookies only.
        assertTrue(web.jars.isNotEmpty() && web.jars.all { it === cookies.forPlugin(installed.id) })
        val without = LNReaderSourceRuntime(::createTestEngine, FakeHttp(emptyMap()), InMemoryLNReaderStorage(), { listOf(installed) })
        assertEquals("no webview", without.getList(installed.id, 0, null, null).single().title)
    }

    @Test
    fun redirectsAreFollowedWithBrowserRules() = runBlockingTest {
        val http = RedirectingHttp(site)
        val runtime = LNReaderSourceRuntime(::createTestEngine, http, InMemoryLNReaderStorage(), { listOf(installed) })
        assertEquals("${site}new?x=1|true|landed", runtime.getList(installed.id, 1, null, null).single().title)
        val hop = http.requests.single { it.url == "${site}new?x=1" }
        assertEquals("GET", hop.method)
        assertEquals(null, hop.body)
        assertTrue(hop.headers.any { it.first == "Cookie" && "hop=1" in it.second })
    }

    @Test
    fun pluginSettingsAreSourcePreferencesStoredWhereThePluginReadsThem() = runBlockingTest {
        val storage = InMemoryLNReaderStorage()
        val runtime = LNReaderSourceRuntime(::createTestEngine, FakeHttp(emptyMap()), storage, { listOf(installed) })
        val screen = runtime.getPreferences(installed.id)
        assertEquals(listOf("mirror", "adult", "password", "tags", "host:user_agent", "host:domain"), screen.nodes.map { it.id })
        assertEquals(listOf(SourcePreferenceKind.CHOICE, SourcePreferenceKind.TOGGLE, SourcePreferenceKind.TEXT,
            SourcePreferenceKind.MULTI_CHOICE), screen.nodes.take(4).map { it.kind })
        assertEquals(SourcePreferenceValue.Text("a"), screen.nodes[0].value)
        assertTrue(screen.nodes[2].isSecret)
        assertEquals("undefined,undefined", runtime.getList(installed.id, 2, null, null).single().title)

        val mirror = runtime.updatePreference(installed.id, screen.revision, "mirror", SourcePreferenceValue.Text("b"))
        assertEquals(SourcePreferenceUpdateStatus.ACCEPTED, mirror.status)
        assertEquals(SourcePreferenceValue.Text("b"), mirror.screen.nodes[0].value)
        runtime.updatePreference(installed.id, screen.revision, "adult", SourcePreferenceValue.Toggle(true))
        runtime.updatePreference(installed.id, screen.revision, "tags", SourcePreferenceValue.TextSet(setOf("y", "x")))
        assertEquals("b,true", runtime.getList(installed.id, 2, null, null).single().title)
        assertEquals(JsonPrimitive("b"), LNReaderStorageValues.read(storage, installed.id, "mirror"))
        assertTrue(storage.get(installed.id, "tags")!!.contains("[\"x\",\"y\"]"))
        assertEquals(SourcePreferenceUpdateStatus.REJECTED,
            runtime.updatePreference(installed.id, "stale", "mirror", SourcePreferenceValue.Text("a")).status)
    }

    @Test
    fun pluginsWithoutSettingsOfferOnlyTheHostRows() = runBlockingTest {
        val fixture = LNReaderPluginMetadata.extractFromCode(FIXTURE_PLUGIN, "fixture")!!
        val plain = LNReaderInstalledPlugin(fixture.sourceId, fixture.name, FIXTURE_PLUGIN)
        val runtime = LNReaderSourceRuntime(::createTestEngine, FakeHttp(FIXTURE_PAGES), InMemoryLNReaderStorage(), { listOf(plain) })
        assertEquals(listOf("host:user_agent", "host:domain"), runtime.getPreferences(plain.id).nodes.map { it.id })
        runtime.getDetails(runtime.getList(plain.id, 0, null, null).first(), SourceDetailsFetchMode.FORCE_REFRESH)
    }

    /** A site that moved: only its new address answers, with links and images naming that address. */
    @Test
    fun aMovedSiteIsReadThroughItsNewAddress() = runBlockingTest {
        val fixture = LNReaderPluginMetadata.extractFromCode(FIXTURE_PLUGIN, "fixture")!!
        val plain = LNReaderInstalledPlugin(fixture.sourceId, fixture.name, FIXTURE_PLUGIN)
        val moved = "https://new.example:8443/"
        val http = FakeHttp(FIXTURE_PAGES.entries.associate { (url, page) ->
            url.replace(FIXTURE_SITE, moved) to page.replace("https://img.example/", moved + "img/")
                .replace("href=\"novel/", "href=\"${moved}novel/").replace("The end.", "<img src=\"${FIXTURE_SITE}end.jpg\">")
        })
        val storage = InMemoryLNReaderStorage()
        val runtime = LNReaderSourceRuntime(::createTestEngine, http, storage, { listOf(plain) })
        val before = LNReaderSourceRuntime(::createTestEngine, FakeHttp(FIXTURE_PAGES), InMemoryLNReaderStorage(), { listOf(plain) })
        val revision = runtime.getPreferences(plain.id).revision
        suspend fun set(node: String, value: String) =
            runtime.updatePreference(plain.id, revision, node, SourcePreferenceValue.Text(value)).status
        assertEquals(SourcePreferenceUpdateStatus.REJECTED, set("host:domain", "http://new.example"))
        assertEquals(SourcePreferenceUpdateStatus.ACCEPTED, set("host:domain", "new.example:8443"))
        assertEquals(SourcePreferenceUpdateStatus.ACCEPTED, set("host:user_agent", "Chosen/1"))
        assertEquals("https://new.example:8443/", runtime.describe(plain.id).homepage)

        val listed = runtime.getList(plain.id, 0, null, null).first()
        assertEquals("${moved}img/1.jpg", listed.coverUrl)
        assertEquals("Chosen/1", http.requests.last().headers.single { it.first == "User-Agent" }.second)
        // The plugin sees its own address, so what it derives from a link is not the new site's.
        assertEquals("${FIXTURE_SITE}novel/first", listed.url)

        // A work saved before the move opens, and keeps the chapters its progress refers to.
        val saved = before.getList(plain.id, 0, null, null).first()
        assertEquals("novel/first", saved.url)
        val details = runtime.getDetails(saved, SourceDetailsFetchMode.FORCE_REFRESH)
        assertEquals("First Tale", details.title)
        assertEquals("${moved}novel/first", details.publicUrl)
        val chapter = before.getDetails(saved, SourceDetailsFetchMode.FORCE_REFRESH).chapters!!.first()
        assertTrue("${moved}end.jpg" in runtime.getChapterContent(chapter, null)!!.html)
        assertEquals("Chosen/1", runtime.browserSession(plain.id).userAgent)

        assertEquals(SourcePreferenceUpdateStatus.ACCEPTED, set("host:domain", ""))
        assertEquals(FIXTURE_SITE, runtime.describe(plain.id).homepage)
    }
}
