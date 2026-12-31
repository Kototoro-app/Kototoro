package org.skepsun.kototoro.core.lnreader

import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.exceptions.CloudFlareProtectedException
import org.skepsun.kototoro.core.exceptions.InteractiveActionRequiredException
import org.skepsun.kototoro.core.model.ContentSource
import org.skepsun.kototoro.lnreader.InMemoryLNReaderStorage
import org.skepsun.kototoro.lnreader.LNReaderHttpRequest
import org.skepsun.kototoro.lnreader.LNReaderHttpResponse
import org.skepsun.kototoro.lnreader.LNReaderJsException
import org.skepsun.kototoro.lnreader.LNReaderPluginContext
import org.skepsun.kototoro.lnreader.LNReaderNovelDetails
import org.skepsun.kototoro.lnreader.LNReaderChapter
import org.skepsun.kototoro.lnreader.LNReaderChapterCatalogueException
import org.skepsun.kototoro.lnreader.collectLNReaderChapterPages
import org.skepsun.kototoro.parsers.model.ContentSource as ParserContentSource

/** Android's side of the shared LNReader runtime: OkHttp tagging, cancellation, and Cloudflare failures. */
class LNReaderAndroidPlatformTest {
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
    fun `requests carry the authoritative source tag`() = runBlocking {
        server.enqueue(MockResponse().setBody("ok"))
        val source = ContentSource("LNREADER_TEST")
        var capturedSource: ParserContentSource? = null
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                capturedSource = chain.request().tag(ParserContentSource::class.java)
                chain.proceed(chain.request())
            }
            .build()
        val response = OkHttpLNReaderHttp(client, source).execute(
            LNReaderHttpRequest(server.url("chapter").toString(), "GET", emptyList(), null),
        )
        assertEquals(200, response.status)
        assertEquals("ok", response.body.decodeToString())
        assertSame(source, capturedSource)
    }

    @Test
    fun `cancelled requests propagate cancellation`() {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val http = OkHttpLNReaderHttp(OkHttpClient(), ContentSource("LNREADER_TEST"))
        assertThrows(TimeoutCancellationException::class.java) {
            runBlocking {
                withTimeout(500) {
                    http.execute(LNReaderHttpRequest(server.url("slow").toString(), "GET", emptyList(), null))
                }
            }
        }
    }

    @Test
    fun `cloudflare 403 becomes a browser verification exception`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(403).setHeader("cf-ray", "abc-FRA").setBody("Forbidden"))
        val source = ContentSource("LNREADER_TEST")
        val http = OkHttpLNReaderHttp(OkHttpClient(), source)
        val request = LNReaderHttpRequest(server.url("ajax").toString(), "POST", emptyList(), "a=1".encodeToByteArray())
        val response = http.execute(request)
        assertEquals(403, response.status)
        val challenge = http.challengeFor(request, response)
        assertTrue(challenge is CloudFlareProtectedException)
        assertEquals(request.url, (challenge as CloudFlareProtectedException).originalUrl)
        assertEquals("POST", challenge.method)
        assertEquals("a=1", challenge.body)
        val plain = LNReaderHttpResponse(403, "Forbidden", request.url, emptyList(), ByteArray(0))
        assertEquals(null, http.challengeFor(request, plain))
    }

    @Test
    fun `a fatal interceptor exception ends the plugin call even when caught`() {
        val protectedException = CloudFlareProtectedException(
            url = server.url("challenge").toString(),
            source = ContentSource("LNREADER_TEST"),
            headers = okhttp3.Headers.Builder().build(),
        )
        val client = OkHttpClient.Builder()
            .addInterceptor { throw protectedException }
            .build()
        val plugin = """
            "use strict";
            Object.defineProperty(exports, "__esModule", { value: true });
            var fetch_1 = require("@libs/fetch");
            class Guarded {
                constructor() { this.id = "guarded"; this.name = "Guarded"; this.site = "https://guarded.example/"; this.version = "1.0.0"; }
                async popularNovels() {
                    try { await (0, fetch_1.fetchText)("https://guarded.example/list"); } catch (e) {}
                    return [{ name: "Swallowed", path: "x" }];
                }
                async searchNovels() { return []; }
                async parseNovel(path) { return { path, name: path, chapters: [] }; }
                async parseChapter() { return ""; }
            }
            exports.default = new Guarded();
        """.trimIndent()
        val http = OkHttpLNReaderHttp(client, ContentSource("LNREADER_TEST"))
        val wrapped = RuntimeException("wrapper", protectedException)
        assertSame(protectedException, http.fatalOf(protectedException))
        assertSame(protectedException, http.fatalOf(wrapped))

        // Drive LNReaderPluginContext with a minimal engine stub: quickjs-kt's Android AAR has no host JVM binary,
        // while the full JS engine path is covered by :source-lnreader:jvmTest on quickjs-kt-jvm.
        val engine = object : org.skepsun.kototoro.lnreader.LNReaderJsEngine {
            private val functions = HashMap<String, (List<String?>) -> String?>()
            private var settled = false
            override fun defineFunction(name: String, body: (List<String?>) -> String?) {
                functions[name] = body
            }
            override suspend fun evaluate(script: String, fileName: String): String? = when (fileName) {
                "<popularNovels>" -> {
                    functions["__nativeFetchStart"]?.invoke(listOf("0", "https://guarded.example/list", null, null))
                    null
                }
                "<check>" -> if (settled) """{"success":true,"data":[{"name":"Swallowed","path":"x"}]}""" else null
                "<fetch-settle>" -> {
                    // Simulate the plugin catching the failed fetch and ignoring it.
                    functions["__nativeFetchTake"]?.invoke(listOf("0"))
                    settled = true
                    null
                }
                else -> null
            }
            override fun close() = Unit
        }
        val error = assertThrows(CloudFlareProtectedException::class.java) {
            runBlocking {
                val context = LNReaderPluginContext.load(
                    engine, "", "TEST_PLUGIN", http, InMemoryLNReaderStorage(),
                )
                try {
                    context.popularNovels(1)
                } finally {
                    context.close()
                }
            }
        }
        assertSame(protectedException, error)
        assertFalse(server.requestCount > 0)
    }

    @Test
    fun `a challenge while paging chapters ends the call instead of being retried`() = runBlocking {
        val challenge = CloudFlareProtectedException(
            url = "https://paged.example/", source = ContentSource("LNREADER_TEST"), headers = okhttp3.Headers.Builder().build(),
        )
        val attempts = mutableListOf<String>()
        val error = assertThrows(CloudFlareProtectedException::class.java) {
            runBlocking {
                collectLNReaderChapterPages(LNReaderNovelDetails("Novel", "novel", totalPages = 3), rethrowPlatformFatal = ::rethrowLNReaderFatal, pause = {}) { page ->
                    attempts += page
                    // As the shared runtime reports it: the challenge as the cause of the plugin call's failure.
                    if (page == "2") throw IllegalStateException("parsePage failed", challenge)
                    listOf(LNReaderChapter("chapter $page", "chapter/$page"))
                }
            }
        }
        assertSame(challenge, error)
        assertEquals(listOf("1", "2"), attempts)
    }

    @Test
    fun `ordinary page failures are retried without reporting incomplete catalogue as success`() = runBlocking {
        val attempts = mutableListOf<String>()
        val pauses = mutableListOf<Long>()
        val failure = assertThrows(LNReaderChapterCatalogueException::class.java) {
            runBlocking {
                collectLNReaderChapterPages(LNReaderNovelDetails("Novel", "novel", totalPages = 3), pause = { pauses += it }) { page ->
                    attempts += page
                    if (page == "2") throw java.io.IOException("offline")
                    listOf(LNReaderChapter("chapter $page", "chapter/$page"))
                }
            }
        }
        assertTrue(failure.message.orEmpty().contains("2/3"))
        assertEquals(listOf("1", "2", "2", "2"), attempts)
        assertEquals(listOf(300L, 1000L, 2000L), pauses)
    }

    @Test
    fun `post api cloudflare challenge rewrites to interactive chapter browser url`() {
        val source = ContentSource("LNREADER_TEST")
        val cf = CloudFlareProtectedException(
            url = "https://fenrirealm.com/api/read-token",
            source = source,
            headers = okhttp3.Headers.Builder().add("User-Agent", "TestUA/1.0").build(),
            method = "POST",
            originalUrl = "https://fenrirealm.com/api/read-token",
        )
        val chapterUrl = "https://fenrirealm.com/series/absolute-regression/1"
        val rewritten = rewriteChapterVerificationError(cf, source, chapterUrl)
        assertTrue(rewritten is InteractiveActionRequiredException)
        rewritten as InteractiveActionRequiredException
        assertEquals(chapterUrl, rewritten.url)
        assertEquals("TestUA/1.0", rewritten.userAgent)
        assertSame(source, rewritten.source)
        assertTrue(rewritten.bypassAdBlock)
    }

    @Test
    fun `browser verification js error rewrites to interactive chapter browser url`() {
        val source = ContentSource("LNREADER_TEST")
        val error = LNReaderJsException(
            "parseChapter failed: Fenrir Realm requires browser verification (Cloudflare Turnstile).",
        )
        val chapterUrl = "https://fenrirealm.com/series/absolute-regression/1"
        val rewritten = rewriteChapterVerificationError(error, source, chapterUrl)
        assertTrue(rewritten is InteractiveActionRequiredException)
        assertEquals(chapterUrl, (rewritten as InteractiveActionRequiredException).url)
        assertTrue(rewritten.bypassAdBlock)
    }

    @Test
    fun `get chapter cloudflare challenge and ordinary errors are unchanged`() {
        val source = ContentSource("LNREADER_TEST")
        val chapterUrl = "https://example.com/chapter-1"
        val getCf = CloudFlareProtectedException(
            url = chapterUrl,
            source = source,
            headers = okhttp3.Headers.Builder().build(),
            method = "GET",
            originalUrl = chapterUrl,
        )
        assertSame(getCf, rewriteChapterVerificationError(getCf, source, chapterUrl))

        val ordinary = LNReaderJsException("parseChapter failed: Chapter not found")
        assertSame(ordinary, rewriteChapterVerificationError(ordinary, source, chapterUrl))
    }
}
