package org.skepsun.kototoro.source.ireader

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.skepsun.kototoro.core.source.RoutedSourceRuntime
import org.skepsun.kototoro.core.source.SourceInvalidArgumentException
import org.skepsun.kototoro.core.source.SourceDetailsFetchMode
import org.skepsun.kototoro.core.source.SourceFilter
import org.skepsun.kototoro.core.source.SourcePagingMode
import org.skepsun.kototoro.core.source.SourcePreferenceKind
import org.skepsun.kototoro.core.source.SourcePreferenceUpdateStatus
import org.skepsun.kototoro.core.source.SourcePreferenceValue
import org.skepsun.kototoro.core.source.SourceUnavailableException
import org.skepsun.kototoro.source.host.FileSourcePreferenceStore
import org.skepsun.kototoro.source.host.IReaderJarInspector
import org.skepsun.kototoro.source.host.SourceHostPlugin
import org.skepsun.kototoro.source.host.SourceHostPluginKey
import org.skepsun.kototoro.source.host.SourceHostRuntimes
import org.skepsun.kototoro.source.host.combineSourceHostRuntimes
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class IReaderSourceRuntimeTest {
    @TempDir lateinit var root: Path
    private val server = MockWebServer()
    private val requests = mutableListOf<String>()
    private val fixture = Path.of(requireNotNull(System.getProperty("kototoro.ireader.fixture")))

    /** IReader's own `HttpSource.generateSourceId`, reimplemented so the wire name is checked independently. */
    private val expectedName = "IREADER_" + "fixture novels/en/1".fold(0L) { hash, char -> 31 * hash + char.code }
        .and(Long.MAX_VALUE)

    @BeforeEach
    fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val target = requireNotNull(request.path)
                synchronized(requests) { requests += target }
                val body = when {
                    target.startsWith("/list?sort=Latest") -> "/n/latest|Latest Novel|https://img/l.jpg"
                    target.startsWith("/list") -> "/n/one|Novel One|https://img/1.jpg\nhttps://site/n/two|Novel Two|"
                    target.startsWith("/search?q=dragon") -> "/n/dragon|Dragon|"
                    target.startsWith("/details") -> "Novel One Full\nAuthor A\nA story."
                    target.startsWith("/chapters?key=/n/one&page=1") -> "2\nc/1|Chapter 1\nc/2|Chapter 2"
                    target.startsWith("/chapters?key=/n/one&page=2") -> "2\nc/2|Chapter 2\nc/3|Chapter 3"
                    target.startsWith("/text") -> "First <line> & more\n<p>Already HTML</p>"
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

    private fun plugin(sha256: String? = IReaderJarRegistry.sha256(fixture)) = SourceHostPlugin(
        fixture.toString(), "ireader.fixture.en", sha256, 3, IReaderJarInspector.ECOSYSTEM, "Fixture Novels", "2.3",
    )

    private fun runtimes(preferences: FileSourcePreferenceStore? = null, catalogs: Path? = null) =
        IReaderHostRuntimes.open(listOf(plugin()), OkHttpClient(), preferences, catalogs)

    private fun SourceHostRuntimes.runtime() = routes.single().runtime as IReaderSourceRuntime

    @Test
    fun `the manifest of a converted IReader extension is read without loading it`() {
        val metadata = requireNotNull(IReaderJarInspector.inspect(fixture))
        assertEquals("ireader.fixture.en", metadata.packageName)
        assertEquals(3L, metadata.versionCode)
        assertEquals("2.3", metadata.versionName)
        assertTrue(metadata.isCompatible)
        assertEquals(2.0, metadata.libVersion)
        assertEquals("Fixture Novels", metadata.displayName)
        assertEquals("ireader.fixture.en.FixtureSource", metadata.sourceClass)
        assertFalse(metadata.isNsfw)
    }

    @Test
    fun `sources keep Android's identity and browse, search, details and text work`() = runBlocking {
        runtimes().use { host ->
            val runtime = host.runtime()
            val source = runtime.getSources().single()
            assertEquals(expectedName, source.name)
            assertEquals("en", source.locale)
            assertEquals("NOVEL", source.contentType)
            assertEquals(mapOf(expectedName to "Fixture Novels"), host.titles())

            val descriptor = runtime.describe(source.name)
            assertEquals(SourcePagingMode.PAGE_INDEX, descriptor.pagingMode)
            assertEquals(setOf("POPULARITY", "UPDATED"), descriptor.sortOrders)
            assertTrue(descriptor.isChapterContentSupported)
            assertTrue(descriptor.filterCapabilities.isSearchSupported)

            val popular = runtime.getList(source.name, 0, null, null)
            assertEquals(listOf("/n/one", "https://site/n/two"), popular.map { it.url })
            // Android's id: the Java hash of the extension's key.
            assertEquals("/n/one".hashCode().toLong(), popular[0].id)
            assertTrue(requests.any { it.startsWith("/list?sort=Popular&page=1") })
            assertEquals("Latest Novel", runtime.getList(source.name, 1, "UPDATED", null).single().title)
            assertTrue(requests.any { it.startsWith("/list?sort=Latest&page=2") })
            assertEquals("Dragon", runtime.getList(source.name, 0, null, SourceFilter(query = "dragon")).single().title)

            val details = runtime.getDetails(popular[0], SourceDetailsFetchMode.ALLOW_CACHE)
            assertEquals(popular[0].id, details.id)
            assertEquals("Novel One Full", details.title)
            assertEquals(setOf("Author A"), details.authors)
            assertEquals("FINISHED", details.state)
            assertEquals(listOf("Fantasy"), details.tags.map { it.title })
            val chapters = requireNotNull(details.chapters)
            // Pages 1 and 2 merged by key, in source order, numbered by position.
            assertEquals(listOf("c/1", "c/2", "c/3"), chapters.map { it.url })
            assertEquals(listOf(1f, 2f, 3f), chapters.map { it.number })
            assertEquals("c/1".hashCode().toLong(), chapters[0].id)

            val text = requireNotNull(runtime.getChapterContent(chapters[0], null))
            assertEquals("<p>First &lt;line&gt; &amp; more</p>\n<p>Already HTML</p>", text.html)

            val refreshed = runtime.getDetails(popular[0], SourceDetailsFetchMode.CHAPTERS_REFRESH)
            assertEquals("Novel One", refreshed.title)
            assertEquals(3, refreshed.chapters?.size)
        }
    }

    @Test
    fun `relative keys resolve against an absolute work address`() {
        val source = org.skepsun.kototoro.core.source.SourceRef("IREADER_1", "en", "NOVEL")
        val chapter = IReaderModelRules.chapter(ireader.core.source.model.ChapterInfo("c/9", "Nine"), 0,
            "https://site/n/one", source)
        assertEquals("https://site/n/c/9", chapter.url)
        assertEquals("c/9".hashCode().toLong(), chapter.id)
        assertEquals("zh", IReaderModelRules.locale("cn"))
    }

    @Test
    fun `catalogued extensions start without running and persist their preferences`() = runBlocking {
        val catalogs = root.resolve("catalogs")
        val preferences = FileSourcePreferenceStore(root.resolve("prefs"))
        runtimes(preferences, catalogs).use { it.runtime().getList(expectedName, 0, null, null) }
        assertTrue(Files.list(catalogs).use { files -> files.anyMatch { it.fileName.toString().endsWith(".ireader.json") } })
        assertTrue(requests.single { it.startsWith("/list") }.endsWith("opened=1"))

        requests.clear()
        runtimes(preferences, catalogs).use { host ->
            // Registered from the catalog: nothing constructed (the constructor bumps "opened") until the first call.
            assertEquals(listOf(expectedName), host.runtime().getSources().map { it.name })
            assertTrue(requests.isEmpty())
            host.runtime().getList(expectedName, 0, null, null)
        }
        assertTrue(requests.single { it.startsWith("/list") }.endsWith("opened=2"))
    }

    @Test
    fun `a moved site is read at its new address with the chosen agent, under its old identity`() = runBlocking {
        val base = System.getProperty("kototoro.ireader.fixture.base")
        val sent = java.util.Collections.synchronizedList(mutableListOf<okhttp3.Request>())
        // Stands in for the new site: only it answers, naming itself in its pages.
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            sent += request
            check(request.url.host == "new.example") { "old address: ${request.url}" }
            val path = request.url.encodedPath
            val body = when (path) {
                "/list" -> "https://new.example/n/one|Novel One|https://new.example/1.jpg"
                "/details" -> "Novel One Full\nAuthor A\nA story."
                "/chapters" -> "1\nhttps://new.example/c/1|Chapter 1"
                else -> "Première page\nimg:$base/2.jpg"
            }
            okhttp3.Response.Builder().request(request).protocol(okhttp3.Protocol.HTTP_1_1).code(200).message("OK")
                .body(okhttp3.ResponseBody.create(null, body)).build()
        }.build()
        val store = FileSourcePreferenceStore(root.resolve("prefs"))
        IReaderHostRuntimes.open(listOf(plugin()), client, store).use { host ->
            val runtime = host.runtime()
            val revision = runtime.getPreferences(expectedName).revision
            suspend fun set(node: String, value: String) =
                runtime.updatePreference(expectedName, revision, node, SourcePreferenceValue.Text(value)).status
            assertEquals(SourcePreferenceUpdateStatus.REJECTED, set("host:domain", "http://new.example"))
            assertEquals(SourcePreferenceUpdateStatus.ACCEPTED, set("host:domain", "new.example"))
            assertEquals(SourcePreferenceUpdateStatus.ACCEPTED, set("host:user_agent", "Chosen/1"))
            assertEquals("https://new.example", runtime.describe(expectedName).homepage)

            val work = runtime.getList(expectedName, 0, null, null).single()
            assertEquals("$base/n/one", work.url)
            assertEquals("$base/n/one".hashCode().toLong(), work.id)
            assertEquals("https://new.example/1.jpg", work.coverUrl)
            val chapter = requireNotNull(runtime.getDetails(work, SourceDetailsFetchMode.ALLOW_CACHE).chapters).single()
            assertEquals("$base/c/1", chapter.url)
            val text = requireNotNull(runtime.getChapterContent(chapter, null))
            assertTrue("Première page" in text.html, text.html)
            assertEquals("https://new.example/2.jpg", text.images.single().url)
            assertEquals("https://new.example/", text.images.single().headers["Referer"])
            assertEquals("Chosen/1", text.images.single().headers["User-Agent"])
            assertEquals("Chosen/1", runtime.browserSession(expectedName).userAgent)
        }
        assertEquals(setOf("Chosen/1"), sent.map { it.header("User-Agent") }.toSet())
        assertTrue(sent.none { it.header(IReaderCallSettings.HEADER) != null })
    }

    @Test
    fun `a changed artifact is rejected and unknown names are unavailable`() = runBlocking {
        assertThrows(Exception::class.java) {
            IReaderJarRegistry(IReaderHttpClients(OkHttpClient())).use { it.load(plugin(sha256 = "0".repeat(64))) }
        }
        runtimes().use { host ->
            assertThrows(SourceUnavailableException::class.java) {
                runBlocking { host.runtime().describe("IREADER_1") }
            }
        }
    }

    @Test
    fun `installs and removals update the live runtime and combine with other plugin runtimes`() = runBlocking {
        val parserRuntime = RecordingRuntimes()
        val combined = combineSourceHostRuntimes(emptyList(), listOf(
            IReaderHostRuntimes::accepts to IReaderHostRuntimes.open(emptyList(), OkHttpClient(), null),
            { plugin: SourceHostPlugin -> !IReaderHostRuntimes.accepts(plugin) } to parserRuntime.runtimes,
        ))
        combined.use { host ->
            var published = 0
            assertTrue(requireNotNull(host.update)(listOf(plugin())) { published++ })
            assertEquals(1, published)
            val router = RoutedSourceRuntime { host.routes }
            assertEquals(expectedName, router.getSources().single { it.name.startsWith("IREADER_") }.name)
            assertEquals(listOf(expectedName), host.sources()[SourceHostPluginKey("IREADER", "ireader.fixture.en")]?.map { it.name })
            // Keyed by ecosystem too: a parser JAR of the same ID would not pick up the IReader sources.
            assertNull(host.sources()[SourceHostPluginKey("JAR", "ireader.fixture.en")])
            assertEquals(0, parserRuntime.updates)

            // A parser plugin alone goes to the parser runtime; changing both at once asks for a reopen.
            val parser = SourceHostPlugin("p.jar", "parsers")
            assertTrue(requireNotNull(host.update)(listOf(plugin(), parser)) { published++ })
            assertEquals(1, parserRuntime.updates)
            assertFalse(requireNotNull(host.update)(listOf(parser.copy(sha256 = "1".repeat(64)))) { published++ })

            assertTrue(requireNotNull(host.update)(listOf(parser)) { published++ })
            assertNull(host.sources()[SourceHostPluginKey("IREADER", "ireader.fixture.en")])
            assertFalse(host.routes.first().owns(expectedName))
        }
        assertTrue(parserRuntime.closed)
    }

    private class RecordingRuntimes {
        var updates = 0
        var closed = false
        val runtimes = SourceHostRuntimes(emptyList(), update = { _, publish -> updates++; publish(); true },
            owner = java.io.Closeable { closed = true })
    }

    @Test
    fun `preference keys read by the extension become persisted native settings`() = runBlocking {
        val preferences = FileSourcePreferenceStore(root.resolve("prefs-settings"))
        preferences.use { store ->
            runtimes(store).use { host ->
                val runtime = host.runtime()
                val screen = runtime.getPreferences(expectedName)
                assertEquals(setOf("opened", "site_tag", "adult_mode", "user_agent", "domain_override"),
                    screen.nodes.mapNotNull { it.key }.toSet())
                val adult = screen.nodes.single { it.key == "adult_mode" }
                assertEquals(SourcePreferenceKind.TOGGLE, adult.kind)
                assertEquals(false, (adult.value as SourcePreferenceValue.Toggle).value)
                val text = screen.nodes.single { it.key == "site_tag" }
                assertEquals(SourcePreferenceKind.TEXT, text.kind)
                assertEquals("Site Tag", text.title)

                val toggled = runtime.updatePreference(expectedName, screen.revision, adult.id,
                    SourcePreferenceValue.Toggle(true))
                assertEquals(SourcePreferenceUpdateStatus.ACCEPTED, toggled.status)
                assertEquals(true, (toggled.screen.nodes.single { it.key == "adult_mode" }.value
                    as SourcePreferenceValue.Toggle).value)
                assertThrows(SourceInvalidArgumentException::class.java) {
                    runBlocking {
                        runtime.updatePreference(expectedName, screen.revision, adult.id,
                            SourcePreferenceValue.Toggle(false))
                    }
                }
                val renamed = runtime.updatePreference(expectedName, toggled.screen.revision, text.id,
                    SourcePreferenceValue.Text("mirror"))
                assertEquals(SourcePreferenceUpdateStatus.ACCEPTED, renamed.status)
            }
            runtimes(store).use { host ->
                val runtime = host.runtime()
                val screen = runtime.getPreferences(expectedName)
                assertEquals(true, (screen.nodes.single { it.key == "adult_mode" }.value
                    as SourcePreferenceValue.Toggle).value)
                assertEquals("mirror", (screen.nodes.single { it.key == "site_tag" }.value
                    as SourcePreferenceValue.Text).value)
                runtime.getList(expectedName, 0, null, null)
                assertTrue(requests.last { it.startsWith("/list") }.contains("tag=mirror"))
            }
        }
    }

    @Test
    fun `extensions from another library major are rejected with a readable message`() {
        val bad = root.resolve("future-ireader.jar")
        ZipFile(fixture.toFile()).use { zip ->
            ZipOutputStream(Files.newOutputStream(bad)).use { out ->
                for (entry in zip.entries()) {
                    out.putNextEntry(ZipEntry(entry.name))
                    if (entry.name == "AndroidManifest.xml") {
                        val manifest = zip.getInputStream(entry).use { it.readBytes().decodeToString() }
                            .replace("android:versionName=\"2.3\"", "android:versionName=\"3.1\"")
                        out.write(manifest.toByteArray())
                    } else {
                        zip.getInputStream(entry).use { it.copyTo(out) }
                    }
                    out.closeEntry()
                }
            }
        }
        val failure = assertThrows(IllegalArgumentException::class.java) {
            IReaderJarRegistry(IReaderHttpClients(OkHttpClient())).use { registry ->
                registry.load(SourceHostPlugin(bad.toString(), "ireader.fixture.en", null, 3,
                    IReaderJarInspector.ECOSYSTEM, "Future", "3.1"))
            }
        }
        assertTrue(failure.message!!.contains("Incompatible lib version: 3.0 (supported: 2.0-2.0)"))
    }

    @Test
    fun `the descriptor of the fixture names its homepage`() = runBlocking {
        runtimes().use { assertNotNull(it.runtime().describe(expectedName).homepage) }
    }
}
