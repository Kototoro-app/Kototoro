package org.skepsun.kototoro.legado.host

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.skepsun.kototoro.core.javascript.RhinoJavaScriptEngine
import org.skepsun.kototoro.core.model.jsonsource.LegadoSourceCatalog
import org.skepsun.kototoro.core.source.SourceDetailsFetchMode
import org.skepsun.kototoro.core.source.SourceFilter
import org.skepsun.kototoro.core.source.SourceHostSettings
import org.skepsun.kototoro.core.source.SourcePreferenceUpdateStatus
import org.skepsun.kototoro.core.source.SourceContent
import org.skepsun.kototoro.core.source.SourcePreferenceEdit
import org.skepsun.kototoro.core.source.SourcePreferenceListener
import org.skepsun.kototoro.core.source.SourcePreferenceValue
import org.skepsun.kototoro.core.source.SourcePreferences
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * The host as iOS assembles it: sources published as a file by another process, requests through a real OkHttp
 * client (here against a local server), scripts in the sandboxed Rhino context.
 */
class LegadoHostSourceRuntimeTest {
    @TempDir lateinit var directory: Path
    private val server = MockWebServer()
    private val agents = ConcurrentLinkedQueue<String>()
    private val cookies = ConcurrentHashMap<String, List<Cookie>>()
    private val jar = object : CookieJar {
        override fun loadForRequest(url: HttpUrl) = cookies[url.host].orEmpty()
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            this@LegadoHostSourceRuntimeTest.cookies.merge(url.host, cookies) { old, new -> old + new }
        }
    }

    @BeforeEach
    fun start() {
        val pages = mapOf(
            "/search?q=%E5%B0%8F%E8%AF%B4" to """<div class="book"><a href="/book/1">搜索结果</a></div>""",
            "/latest?p=1" to """<div class="book"><a href="/book/2">最新小说</a></div>""",
            "/rank" to """<div class="book"><a href="/book/3">排行小说</a></div>""",
            "/book/1" to """<div class="intro">简介</div><a class="toc" href="/toc">目录</a>""",
            "/toc" to """<li class="chapter"><a href="/chapter/1">第一章</a></li><a class="next" href="/toc2">下页</a>""",
            "/toc2" to """<li class="chapter"><a href="/chapter/2">第二章</a></li>""",
            "/chapter/1" to """<div class="content">第一段</div><a class="next" href="/chapter/1?page=2">下页</a>""",
            "/chapter/1?page=2" to """<div class="content">第二段</div><a class="next" href="/chapter/2">下一章</a>""",
            "/manga/book/1" to """<div class="intro">漫画简介</div><a class="toc" href="/manga/toc">目录</a>""",
            "/manga/toc" to """<li class="chapter"><a href="/manga/chapter/1">第一话</a></li>""",
            "/manga/chapter/1" to """<div class="content"><img data-original="/img/1.jpg"><img src="/img/2.jpg"></div>""",
        )
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                agents += request.getHeader("User-Agent").orEmpty()
                val page = pages[request.path] ?: return MockResponse().setResponseCode(404).setBody("missing")
                return MockResponse().addHeader("Content-Type", "text/html; charset=utf-8").setBody(page)
            }
        }
        server.start()
    }

    @AfterEach
    fun stop() = server.shutdown()

    @Test
    fun `published sources browse, search and read through the shared client`() = runBlocking {
        val site = server.url("/").toString().removeSuffix("/")
        val catalog = """[
            {"bookSourceName":"本地书源","bookSourceUrl":"$site","searchUrl":"/search?q={{key}}",
             "exploreUrl":"最新::/latest?p={{page}}\n排行::/rank",
             "ruleSearch":{"bookList":"class.book","name":"tag.a@text","bookUrl":"tag.a@href"},
             "ruleExplore":{"bookList":"class.book","name":"tag.a@text","bookUrl":"tag.a@href"},
             "ruleBookInfo":{"intro":"class.intro@text","tocUrl":"class.toc@href"},
             "ruleToc":{"chapterList":"class.chapter","chapterName":"tag.a@text","chapterUrl":"tag.a@href","nextTocUrl":"class.next@href"},
             "ruleContent":{"content":"class.content@html","nextContentUrl":"class.next@href"}},
            {"bookSourceName":"Audio","bookSourceUrl":"https://audio.test","bookSourceType":1}
        ]"""
        val imported = requireNotNull(LegadoSourceCatalog.read(catalog))
        assertEquals(1, imported.skipped)
        val file = directory.resolve(LegadoSourceFile.RELATIVE_PATH)
        val sources = LegadoSourceFile(file)
        assertEquals(emptyList<LegadoHostSource>(), sources.sources())
        LegadoSourceFile.write(file, imported.sources)

        val client = OkHttpClient.Builder().cookieJar(jar).build()
        val agent = "Kototoro-Test-Agent"
        val platform = LegadoHostScriptPlatform(client, directory.resolve("legado"), MemoryPreferences.stores(),
            userAgent = { agent }, platformName = "iOS")
        val variables = LegadoHostVariableStore(platform.store("legado_source_store"))
        val runtime = LegadoHostSourceRuntime(
            sources = { sources.sources() },
            createEngine = { RhinoJavaScriptEngine(platform) },
            createExecutor = { legadoHostExecutor(client, it.config, variables, { agent }, "iOS") },
            variableStore = variables,
            categoryGroupTitle = { "分类" },
            cookieJar = jar,
            browserUserAgent = { agent },
        )

        val id = imported.sources.single().id
        assertEquals(listOf(id), runtime.getSources().map { it.name })
        assertEquals(mapOf(id to "本地书源"), sources.titles())
        val group = runtime.getFilterOptions(id).tagGroups.single()
        assertEquals("分类", group.title)
        assertEquals(listOf("最新", "排行"), group.tags.map { it.title })
        assertEquals(listOf("最新小说"), runtime.getList(id, 0, null, null).map { it.title })
        assertEquals(listOf("排行小说"),
            runtime.getList(id, 0, null, SourceFilter(tags = setOf(group.tags.last()))).map { it.title })

        val work = runtime.getList(id, 0, null, SourceFilter(query = "小说")).single()
        val details = runtime.getDetails(work, SourceDetailsFetchMode.FORCE_REFRESH)
        val chapters = requireNotNull(details.chapters)
        assertEquals("简介", details.description)
        assertEquals(listOf("第一章", "第二章"), chapters.map { it.title })
        assertEquals("第一段\n第二段", runtime.getChapterContent(chapters[0], chapters[1].url)?.html)
        assertTrue(agents.all { it == agent }, agents.toString())

        // Browser verification: the source's own site and agent, and the clearance lands in the shared jar.
        val session = runtime.browserSession(id)
        assertEquals(site, session.url)
        assertEquals(agent, session.userAgent)
        assertEquals(1, runtime.importCookies(id, "$site/", listOf("cf_clearance=ok; Path=/")))
        assertEquals("ok", cookies[server.hostName]?.single()?.value)

        // A removal published by the app reaches the running host without reopening it.
        Thread.sleep(5)
        LegadoSourceFile.write(file, emptyList())
        assertEquals(emptyList<String>(), runtime.getSources().map { it.name })
    }

    @Test
    fun `a moved source is read at its new address with the chosen agent, under its old identity`() = runBlocking {
        val old = "http://old.example"
        val sent = java.util.Collections.synchronizedList(mutableListOf<okhttp3.Request>())
        val pages = mapOf(
            "/latest" to """<div class="book"><a href="https://new.example/book/1">小说</a><img src="/1.jpg"></div>""",
            "/api" to """ok""",
            "/book/1" to """<p class="intro">简介</p><li class="chapter"><a href="https://new.example/c/1">第一章</a></li>""",
            "/c/1" to """<div class="content">正文</div>""",
        )
        val client = OkHttpClient.Builder().cookieJar(jar).addInterceptor { chain ->
            val request = chain.request()
            sent += request
            check(request.url.host == "new.example") { "old address: ${request.url}" }
            okhttp3.Response.Builder().request(request).protocol(okhttp3.Protocol.HTTP_1_1).code(200).message("OK")
                .body(okhttp3.ResponseBody.create(null, pages.getValue(request.url.encodedPath))).build()
        }.build()
        val stored = requireNotNull(LegadoSourceCatalog.read("""[{"bookSourceName":"搬家书源","bookSourceUrl":"$old#tag",
            "header":"{\"User-Agent\":\"Rule/1\",\"X-Own\":\"kept\"}",
            "exploreUrl":"<js>java.ajax('$old/api') == 'ok' ? '最新::$old/latest' : ''</js>",
            "ruleExplore":{"bookList":"class.book","name":"tag.a@text","bookUrl":"tag.a@href","coverUrl":"tag.img@src"},
            "ruleBookInfo":{"intro":"class.intro@text"},
            "ruleToc":{"chapterList":"class.chapter","chapterName":"tag.a@text","chapterUrl":"tag.a@href"},
            "ruleContent":{"content":"class.content@text"}}]""")).sources.single()
        val source = requireNotNull(LegadoHostSourceRuntime.source(stored))
        val platform = LegadoHostScriptPlatform(client, directory.resolve("legado"), MemoryPreferences.stores(), platformName = "iOS")
        val overrides = LegadoHostOverrides(SourceHostSettings.over(MemoryPreferences()))
        val runtime = LegadoHostSourceRuntime(
            sources = { listOf(source) },
            createEngine = { RhinoJavaScriptEngine(platform.forSource(it, overrides)) },
            createExecutor = { legadoHostExecutor(overrides.client(client, it), it.config, null, { "Default/1" }, "iOS") },
            cookieJar = jar,
            overrides = overrides,
        )
        val screen = runtime.getPreferences(source.id)
        assertEquals(listOf("host:user_agent", "host:domain"), screen.nodes.takeLast(2).map { it.id })
        suspend fun set(node: String, value: String) =
            runtime.updatePreference(source.id, screen.revision, node, SourcePreferenceValue.Text(value)).status
        assertEquals(SourcePreferenceUpdateStatus.REJECTED, set("host:domain", "http://new.example"))
        assertEquals(SourcePreferenceUpdateStatus.ACCEPTED, set("host:domain", "new.example"))
        assertEquals(SourcePreferenceUpdateStatus.ACCEPTED, set("host:user_agent", "Chosen/1"))
        runtime.importCookies(source.id, "https://new.example/", listOf("cf_clearance=ok; Path=/"))

        val work = runtime.getList(source.id, 0, null, null).single()
        assertEquals("$old/book/1", work.url)
        assertEquals("https://new.example/1.jpg", work.coverUrl)
        val details = runtime.getDetails(work, SourceDetailsFetchMode.FORCE_REFRESH)
        val chapter = requireNotNull(details.chapters).single()
        assertEquals("$old/c/1", chapter.url)
        assertEquals("正文", runtime.getChapterContent(chapter, null)?.html)
        assertEquals(setOf("Chosen/1"), sent.map { it.header("User-Agent") }.toSet())
        assertTrue(sent.any { it.url.encodedPath == "/api" })
        val page = sent.last()
        assertEquals("kept", page.header("X-Own"))
        assertTrue(page.header("Cookie").orEmpty().contains("cf_clearance=ok"), page.headers.toString())
        val session = runtime.browserSession(source.id)
        assertEquals("https://new.example#tag" to "Chosen/1", session.url to session.userAgent)

        set("host:domain", "")
        set("host:user_agent", "")
        assertEquals("$old#tag" to "Rule/1", runtime.browserSession(source.id).let { it.url to it.userAgent })
    }

    @Test
    fun `scripts stay inside the sandbox`() {
        val platform = LegadoHostScriptPlatform(OkHttpClient(), directory, MemoryPreferences.stores(), platformName = "iOS")
        val engine = RhinoJavaScriptEngine(platform)
        try {
            val scripts = org.skepsun.kototoro.core.javascript.JavaScriptContext()
            assertEquals("x-y", engine.evaluate("String(new Packages.java.lang.StringBuilder('x').append('-y'))", scripts))
            listOf(
                "Packages.java.lang.Runtime.getRuntime().exec('true')",
                "new Packages.java.io.File('/').list()",
                "java.getClass().getClassLoader()",
            ).forEach { escape ->
                assertEquals("blocked", engine.evaluate("try { $escape; 'ran' } catch (e) { 'blocked' }", scripts), escape)
            }
        } finally {
            engine.dispose()
        }
    }

    @Test
    fun `image sources read chapters as manga pages`() = runBlocking {
        val site = server.url("/").toString().removeSuffix("/")
        val catalog = """[
            {"bookSourceName":"本地漫画","bookSourceUrl":"$site/manga","bookSourceType":2,
             "ruleBookInfo":{"intro":"class.intro@text","tocUrl":"class.toc@href"},
             "ruleToc":{"chapterList":"class.chapter","chapterName":"tag.a@text","chapterUrl":"tag.a@href"},
             "ruleContent":{"content":"class.content@html"}},
            {"bookSourceName":"Audio","bookSourceUrl":"https://audio.test","bookSourceType":1}
        ]"""
        // Desktop keeps its text-only catalog; iOS enables image sources, as Android runs them.
        assertEquals(2, requireNotNull(LegadoSourceCatalog.read(catalog)).skipped)
        val imported = requireNotNull(LegadoSourceCatalog.read(catalog, includeManga = true))
        assertEquals(1, imported.skipped)
        val stored = imported.sources.single()
        assertEquals(LegadoSourceCatalog.sourceId("$site/manga", 2), stored.id)
        assertTrue(stored.id.startsWith("JSON_LEGADO_M_"))
        val file = directory.resolve(LegadoSourceFile.RELATIVE_PATH)
        LegadoSourceFile.write(file, imported.sources)

        val client = OkHttpClient.Builder().cookieJar(jar).build()
        val agent = "Kototoro-Test-Agent"
        val platform = LegadoHostScriptPlatform(client, directory.resolve("legado"), MemoryPreferences.stores(),
            userAgent = { agent }, platformName = "iOS")
        val variables = LegadoHostVariableStore(platform.store("legado_source_store"))
        val runtime = LegadoHostSourceRuntime(
            sources = { LegadoSourceFile(file).sources() },
            createEngine = { RhinoJavaScriptEngine(platform) },
            createExecutor = { legadoHostExecutor(client, it.config, variables, { agent }, "iOS") },
            variableStore = variables,
            cookieJar = jar,
            browserUserAgent = { agent },
        )
        val sources = runtime.getSources()
        assertEquals(listOf("MANGA"), sources.map { it.contentType })
        val work = SourceContent(
            id = 1, title = "本地漫画", altTitles = emptySet(), url = "$site/manga/book/1", publicUrl = "",
            rating = 0f, contentRating = null, coverUrl = null, tags = emptySet(), state = null,
            authors = emptySet(), source = sources.single(), largeCoverUrl = null, description = null,
        )
        val details = runtime.getDetails(work, SourceDetailsFetchMode.FORCE_REFRESH)
        assertEquals("漫画简介", details.description)
        val chapter = details.chapters!!.single()
        val pages = runtime.getPages(chapter, null)
        assertEquals(listOf("$site/img/1.jpg", "$site/img/2.jpg"), pages.map { it.url })
        assertTrue(runtime.getChapterContent(chapter, null)!!.html.contains("$site/img/1.jpg"))
    }

    @Test
    fun `startBrowserAwait wait extends Rhino deadline instead of triggering timeout`() {
        val previous = LegadoSandboxRhino.timeoutMillis
        LegadoSandboxRhino.timeoutMillis = 250L
        try {
            val context = LegadoSandboxRhino.enterContext()
            try {
                val result = LegadoSandboxRhino.extendDeadlineForBlockingWait {
                    Thread.sleep(400L)
                    "done"
                }
                assertEquals("done", result)
                // Deadline was shifted forward by the blocking wait, so real instruction observation stays alive.
                val sum = context.evaluateString(
                    context.initStandardObjects(),
                    "var s = 0; for (var i = 0; i < 5000; i++) s += i; s;",
                    "<deadline>",
                    1,
                    null,
                )
                assertEquals(12_497_500.0, (sum as Number).toDouble())
            } finally {
                org.mozilla.javascript.Context.exit()
            }
        } finally {
            LegadoSandboxRhino.timeoutMillis = previous
        }
    }
}

/** Script variables: one map per store name, nothing on disk. */
internal class MemoryPreferences : SourcePreferences {
    private val values = ConcurrentHashMap<String, SourcePreferenceValue>()
    override fun snapshot(): Map<String, SourcePreferenceValue> = HashMap(values)
    override fun edit(edit: SourcePreferenceEdit): Boolean {
        if (edit.clear) values.clear()
        edit.changes.forEach { (key, value) -> if (value == null) values.remove(key) else values[key] = value }
        return true
    }
    override fun addListener(listener: SourcePreferenceListener) = Unit
    override fun removeListener(listener: SourcePreferenceListener) = Unit

    companion object {
        fun stores(): (String) -> SourcePreferences {
            val byName = ConcurrentHashMap<String, MemoryPreferences>()
            return { name -> byName.getOrPut(name, ::MemoryPreferences) }
        }
    }
}
