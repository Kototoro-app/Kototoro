@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package org.skepsun.kototoro.ios

import kotlinx.coroutines.runBlocking
import org.skepsun.kototoro.core.db.entity.JsonSourceEntity
import org.skepsun.kototoro.core.db.entity.JsonSourceType
import org.skepsun.kototoro.core.source.SourceChallengeException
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
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * An LNReader plugin behind Cloudflare on the iOS stack: the challenge reaches Swift as a verifiable challenge with
 * the plugin's site and the request's User-Agent, the browser's cookies land in the system cookie storage, and the
 * retry passes with them.
 */
class IosLNReaderChallengeTest {
    private val site = "https://guarded.lnreader.test/"
    private val plugin = """
        "use strict";
        Object.defineProperty(exports, "__esModule", { value: true });
        var fetch_1 = require("@libs/fetch");
        class Guarded {
            constructor() { this.id = "guarded"; this.name = "Guarded Novels"; this.site = "$site"; this.version = "1.0.0"; }
            async popularNovels(page) {
                const text = await (0, fetch_1.fetchText)(this.site + "popular?page=" + page);
                return text.split("\n").filter(Boolean).map(name => ({ name, path: "novel/" + name }));
            }
            async searchNovels() { return []; }
            async parseNovel(path) { return { path, name: path, chapters: [] }; }
            async parseChapter() { return ""; }
        }
        exports.default = new Guarded();
    """.trimIndent()

    private inner class GuardedHttp : LNReaderHttp {
        val requests = mutableListOf<LNReaderHttpRequest>()
        override val userAgent = IosLNReaderHttp.userAgent

        override suspend fun execute(request: LNReaderHttpRequest): LNReaderHttpResponse {
            requests += request
            val cookie = request.headers.lastOrNull { it.first.equals("Cookie", true) }?.second.orEmpty()
            val agent = request.headers.lastOrNull { it.first.equals("User-Agent", true) }?.second
            return if ("cf_clearance=granted" in cookie && agent == userAgent) {
                LNReaderHttpResponse(200, "OK", request.url, listOf("Content-Type" to "text/plain"), "Alpha\nBeta".encodeToByteArray())
            } else {
                LNReaderHttpResponse(403, "Forbidden", request.url, listOf("cf-mitigated" to "challenge", "cf-ray" to "1-NRT"),
                    "<title>Just a moment...</title>".encodeToByteArray())
            }
        }

        override fun decode(bytes: ByteArray, charset: String): String? = null
    }

    @Test
    fun verificationCookiesLetTheRetryThrough() = runBlocking {
        val directory = NSTemporaryDirectory() + NSUUID().UUIDString
        val files = NSFileManager.defaultManager
        check(files.createDirectoryAtPath(directory, true, null, null))
        val suite = "lnreader.test." + NSUUID().UUIDString
        val library = IosLibrary("$directory/library.db")
        try {
            val metadata = LNReaderPluginMetadata.extractFromCode(plugin, "guarded")!!
            library.database.getJsonSourceDao().insertAll(listOf(JsonSourceEntity(
                id = metadata.sourceId, name = metadata.name, type = JsonSourceType.LNREADER, config = plugin,
                enabled = true, createdAt = 0, updatedAt = 0, lastUsedAt = 0, isPinned = false, iconUrl = null,
            )))
            val http = GuardedHttp()
            val plugins = IosLNReaderPlugins(library, http, NSUserDefaults(suiteName = suite))
            val sources = IosSources(null, null, null, null, plugins)
            assertEquals(listOf(metadata.sourceId), sources.catalog().sources.filter { it.kind == "lnreader" }.map { it.name })

            val error = assertFailsWith<SourceChallengeException> { sources.list(metadata.sourceId, 0) }
            assertEquals(IosChallenge("https://guarded.lnreader.test"), IosSourceErrors.challenge(error))
            assertEquals("该站点需要通过 Cloudflare 等浏览器验证", IosSourceErrors.message(error))
            val session = sources.browserSession(metadata.sourceId)
            assertEquals(IosBrowserSession(site, http.userAgent), session)
            assertTrue(http.userAgent.contains("Safari/604.1"), http.userAgent)

            // What SourceWebBrowser hands back after the page passed (BrowserPage.setCookieLine).
            val kept = sources.importCookies(metadata.sourceId, session.url, listOf(
                "cf_clearance=granted; Domain=.lnreader.test; Path=/; Expires=Wed, 01 Jan 2031 00:00:00 GMT; Secure; HttpOnly",
            ))
            assertEquals(1, kept)
            val before = http.requests.size
            assertEquals(listOf("Alpha", "Beta"), sources.list(metadata.sourceId, 0).map { it.title })
            assertEquals(1, http.requests.size - before)
            // Persistent: a fresh jar (as after a restart) still has it, kept with this plugin only.
            val cookieStore = SystemLNReaderCookieJar(NSUserDefaults(suiteName = suite))
            assertTrue(cookieStore.forPlugin(metadata.sourceId).cookieHeader(site)!!.contains("cf_clearance=granted"))
            assertEquals(null, cookieStore.forPlugin("JSON_LNREADER_other").cookieHeader(site))
        } finally {
            library.close()
            NSUserDefaults.standardUserDefaults.removePersistentDomainForName(suite)
            files.removeItemAtPath(directory, null)
        }
    }
}
