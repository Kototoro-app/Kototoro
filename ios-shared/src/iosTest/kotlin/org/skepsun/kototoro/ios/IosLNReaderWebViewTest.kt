@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package org.skepsun.kototoro.ios

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.skepsun.kototoro.core.db.entity.JsonSourceEntity
import org.skepsun.kototoro.core.db.entity.JsonSourceType
import org.skepsun.kototoro.lnreader.LNReaderHttp
import org.skepsun.kototoro.lnreader.LNReaderHttpRequest
import org.skepsun.kototoro.lnreader.LNReaderHttpResponse
import org.skepsun.kototoro.lnreader.LNReaderPluginMetadata
import org.skepsun.kototoro.lnreader.SystemLNReaderCookieJar
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUUID
import platform.Foundation.NSUserDefaults
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * `fetchViaWebview` on the iOS bridge: the renderer gets the plugin's User-Agent and that plugin's cookies (no other
 * plugin's), and the cookies it hands back stay with that plugin.
 */
class IosLNReaderWebViewTest {
    private val site = "https://webview.test/"
    private val plugin = """
        "use strict";
        Object.defineProperty(exports, "__esModule", { value: true });
        var fetch_1 = require("@libs/fetch");
        class WebviewPlugin {
            constructor() { this.id = "webview"; this.name = "Webview"; this.site = "$site"; this.version = "1.0.0"; }
            async popularNovels() {
                const res = await fetch_1.fetchViaWebview(this.site + "rendered", {
                    waitForSelector: ".ready", timeoutMs: 5000, settleMs: 10,
                });
                return [{ name: res.ok + ":" + res.html, path: "novel/rendered" }];
            }
            async searchNovels() { return []; }
            async parseNovel(path) { return { path, name: path, chapters: [] }; }
            async parseChapter() { return ""; }
        }
        exports.default = new WebviewPlugin();
    """.trimIndent()

    private class FakeRenderer : IosLNReaderWebRenderer {
        var cookies: List<String> = emptyList()
        var userAgent: String? = null
        override fun render(
            url: String,
            waitForSelector: String?,
            timeoutMillis: Long,
            settleMillis: Long,
            userAgent: String?,
            cookies: List<String>,
            completion: (String?, List<String>) -> Unit,
        ): (() -> Unit)? {
            this.cookies = cookies
            this.userAgent = userAgent
            completion(
                "<html><body class=\"ready\">Rendered</body></html>",
                listOf("fromweb=1; Domain=.webview.test; Path=/"),
            )
            return null
        }
    }

    @Test
    fun rendererSharesCookiesAndUserAgentAndReturnsSetCookies() = runBlocking {
        val directory = NSTemporaryDirectory() + NSUUID().UUIDString
        val files = NSFileManager.defaultManager
        check(files.createDirectoryAtPath(directory, true, null, null))
        val suite = "lnreader.webview.test." + NSUUID().UUIDString
        val library = IosLibrary("$directory/library.db")
        val cookieStore = SystemLNReaderCookieJar(NSUserDefaults(suiteName = suite))
        val http = object : LNReaderHttp {
            override val userAgent = IosLNReaderHttp.userAgent
            override suspend fun execute(request: LNReaderHttpRequest): LNReaderHttpResponse = error("no HTTP expected")
            override fun decode(bytes: ByteArray, charset: String): String? = null
        }
        try {
            val metadata = LNReaderPluginMetadata.extractFromCode(plugin, "webview")!!
            library.database.getJsonSourceDao().insertAll(listOf(JsonSourceEntity(
                id = metadata.sourceId, name = metadata.name, type = JsonSourceType.LNREADER, config = plugin,
                enabled = true, createdAt = 0, updatedAt = 0, lastUsedAt = 0, isPinned = false, iconUrl = null,
            )))
            val jar = cookieStore.forPlugin(metadata.sourceId)
            jar.import(site, listOf("seed=1; Domain=.webview.test; Path=/"))
            // Another plugin's cookie for the same site never reaches this plugin's page.
            cookieStore.forPlugin("JSON_LNREADER_other").import(site, listOf("foreign=1; Domain=.webview.test; Path=/"))
            val renderer = FakeRenderer()
            val plugins = IosLNReaderPlugins(library, http, NSUserDefaults(suiteName = suite), renderer)
            val sources = IosSources(null, null, null, null, plugins)
            val items = sources.list(metadata.sourceId, 0)
            assertEquals(1, items.size)
            assertTrue(items.single().title.startsWith("true:"), items.single().title)
            assertTrue(renderer.cookies.any { "seed=1" in it }, renderer.cookies.toString())
            assertTrue(renderer.cookies.none { "foreign=1" in it }, renderer.cookies.toString())
            assertEquals(IosLNReaderHttp.userAgent, renderer.userAgent)
            assertTrue(jar.cookieHeader(site)!!.contains("fromweb=1"), jar.cookieHeader(site))
            assertTrue(cookieStore.forPlugin("JSON_LNREADER_other").cookieHeader(site)!!.contains("fromweb=1").not())
            // The in-app browser verifies this plugin in isolation, seeded with its own cookies only.
            assertTrue(sources.isolatesBrowser(metadata.sourceId))
            assertFalse(sources.isolatesBrowser("MIHON_1"))
            val seeded = sources.isolatedBrowserCookies(metadata.sourceId, site)
            assertTrue(seeded.any { it.startsWith("seed=1") } && seeded.none { "foreign" in it }, seeded.toString())
        } finally {
            library.close()
            NSUserDefaults.standardUserDefaults.removePersistentDomainForName(suite)
            files.removeItemAtPath(directory, null)
        }
    }

    @Test
    fun aRenderFinishingAfterAnUninstallLeavesTheReinstalledPluginsCookiesAlone() = runBlocking {
        val directory = NSTemporaryDirectory() + NSUUID().UUIDString
        val files = NSFileManager.defaultManager
        check(files.createDirectoryAtPath(directory, true, null, null))
        val suite = "lnreader.webview.late." + NSUUID().UUIDString
        val library = IosLibrary("$directory/library.db")
        val http = object : LNReaderHttp {
            override val userAgent = IosLNReaderHttp.userAgent
            override suspend fun execute(request: LNReaderHttpRequest): LNReaderHttpResponse = error("no HTTP expected")
            override fun decode(bytes: ByteArray, charset: String): String? = null
        }
        val pending = CompletableDeferred<(String?, List<String>) -> Unit>()
        val renderer = object : IosLNReaderWebRenderer {
            override fun render(
                url: String, waitForSelector: String?, timeoutMillis: Long, settleMillis: Long, userAgent: String?,
                cookies: List<String>, completion: (String?, List<String>) -> Unit,
            ): (() -> Unit)? {
                pending.complete(completion)
                return null
            }
        }
        try {
            val metadata = LNReaderPluginMetadata.extractFromCode(plugin, "webview")!!
            val entity = JsonSourceEntity(
                id = metadata.sourceId, name = metadata.name, type = JsonSourceType.LNREADER, config = plugin,
                enabled = true, createdAt = 0, updatedAt = 0, lastUsedAt = 0, isPinned = false, iconUrl = null,
            )
            val dao = library.database.getJsonSourceDao()
            dao.insertAll(listOf(entity))
            val plugins = IosLNReaderPlugins(library, http, NSUserDefaults(suiteName = suite), renderer)
            val sources = IosSources(null, null, null, null, plugins)
            val call = async(Dispatchers.Default) { runCatching { sources.list(metadata.sourceId, 0) } }
            val completion = withTimeout(10_000) { pending.await() }
            // Uninstalled and installed again while that page was still rendering.
            plugins.delete(metadata.sourceId)
            dao.insertAll(listOf(entity))
            plugins.runtime.invalidate()
            val store = SystemLNReaderCookieJar(NSUserDefaults(suiteName = suite))
            store.forPlugin(metadata.sourceId).import(site, listOf("fresh=1; Domain=.webview.test; Path=/"))
            completion("<html><body class=\"ready\">Late</body></html>", listOf("late=1; Domain=.webview.test; Path=/"))
            call.await()
            assertEquals("fresh=1", store.forPlugin(metadata.sourceId).cookieHeader(site))
        } finally {
            library.close()
            NSUserDefaults.standardUserDefaults.removePersistentDomainForName(suite)
            files.removeItemAtPath(directory, null)
        }
    }

    @Test
    fun cancellingRenderInvokesRendererCancelCallback() = runBlocking {
        var cancelled = false
        val renderer = object : IosLNReaderWebRenderer {
            override fun render(
                url: String,
                waitForSelector: String?,
                timeoutMillis: Long,
                settleMillis: Long,
                userAgent: String?,
                cookies: List<String>,
                completion: (String?, List<String>) -> Unit,
            ): (() -> Unit)? = { cancelled = true }
        }
        val webView = IosLNReaderWebView(renderer, SystemLNReaderCookieJar())
        val result = kotlinx.coroutines.withTimeoutOrNull(100) {
            webView.render("https://cancel.test/", ".never", 5_000, 0, null)
        }
        assertEquals(null, result)
        assertTrue(cancelled)
    }
}
