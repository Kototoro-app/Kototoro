package org.skepsun.kototoro.lnreader

import org.skepsun.kototoro.core.source.SourceDetailsFetchMode
import org.skepsun.kototoro.core.source.SourceFilter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class LNReaderSourceRuntimeTest {
    private val metadata = LNReaderPluginMetadata.extractFromCode(FIXTURE_PLUGIN, "fallback")!!
    private val plugin = LNReaderInstalledPlugin(metadata.sourceId, metadata.name, FIXTURE_PLUGIN)
    private val http = FakeHttp(FIXTURE_PAGES)
    private val storage = InMemoryLNReaderStorage()
    private val runtime = LNReaderSourceRuntime(::createTestEngine, http, storage, { listOf(plugin) })

    @Test
    fun metadataAndIdsFollowAndroid() {
        assertEquals("fixture.novels", metadata.id)
        assertEquals("Fixture Novels", metadata.name)
        assertEquals(FIXTURE_SITE, metadata.site)
        assertEquals("1.2.3", metadata.version)
        // String.hashCode of the site, as an unsigned hex number.
        assertEquals("JSON_LNREADER_" + LNReaderIds.javaHashCode(FIXTURE_SITE).toUInt().toString(16).uppercase(), plugin.id)
        assertEquals(96354, LNReaderIds.javaHashCode("abc"))
        assertEquals(LNReaderIds.javaHashCode("novel/first").toLong() and 0x7FFFFFFF, LNReaderIds.contentId("novel/first"))
        val stored = metadata.copy(name = "Catalog Name").withMetadataHeader(FIXTURE_PLUGIN)
        assertEquals("Catalog Name", LNReaderPluginMetadata.extractFromCode(stored, "x")?.name)
    }

    @Test
    fun repositoryIndexParses() {
        val plugins = LNReaderRepositoryIndex.parse(
            """[{"id":"a","name":"A","site":"https://a.example/","lang":"English","version":"1.0.1",
               "url":"https://cdn.example/a.js","iconUrl":"https://cdn.example/a.png"},{"id":"","url":"x"}]""",
        )
        assertEquals(1, plugins.size)
        assertEquals("JSON_LNREADER_" + LNReaderIds.javaHashCode("https://a.example/").toUInt().toString(16).uppercase(),
            plugins.single().sourceId)
        assertTrue(LNReaderRepositoryIndex.compareVersions("1.0.10", "1.0.9") > 0)
        assertEquals(0, LNReaderRepositoryIndex.compareVersions("1.0", "1.0.0"))
    }

    @Test
    fun listsSearchesAndReadsThroughThePlugin() = runBlockingTest {
        val list = runtime.getList(plugin.id, 0, null, null)
        assertEquals(listOf("First Tale", "Second Tale"), list.map { it.title })
        val first = list.first()
        assertEquals("novel/first", first.url)
        assertEquals("${FIXTURE_SITE}novel/first", first.publicUrl)
        assertEquals(LNReaderIds.contentId("novel/first"), first.id)
        assertEquals("https://img.example/1.jpg", first.coverUrl)
        // @libs/storage persists between calls.
        runtime.getList(plugin.id, 0, null, null)
        assertTrue(storage.get(plugin.id, "visits")!!.contains("\"value\":2"))

        val options = runtime.getFilterOptions(plugin.id)
        val fantasy = options.tagGroups.single().tags.first { it.title == "Fantasy" }
        assertEquals("genre::fantasy", fantasy.key)
        val filtered = runtime.getList(plugin.id, 1, null, SourceFilter(tags = setOf(fantasy)))
        assertEquals(listOf("Dragon Road"), filtered.map { it.title })

        val found = runtime.getList(plugin.id, 0, null, SourceFilter(query = "tale & co"))
        assertEquals("novel/found", found.single().url)
        val search = http.requests.last { it.url.endsWith("/search") }
        assertEquals("POST", search.method)
        assertEquals("q=tale+%26+co&page=1", search.body!!.decodeToString())

        val details = runtime.getDetails(first, SourceDetailsFetchMode.FORCE_REFRESH)
        assertEquals("First Tale", details.title)
        assertEquals("Ann Author", details.authors.single())
        assertEquals(setOf("Fantasy", "Drama"), details.tags.map { it.title }.toSet())
        assertEquals("https://img.example/1-large.jpg", details.coverUrl)
        val chapters = assertNotNull(details.chapters)
        assertEquals(listOf("Chapter One", "Chapter Two"), chapters.map { it.title })
        assertEquals("novel/first|||novel/first/1", chapters.first().url)
        assertEquals(LNReaderIds.chapterId("novel/first/2", 1), chapters[1].id)

        val text = assertNotNull(runtime.getChapterContent(chapters.first(), null)).html
        assertTrue(text.contains("It was a dark night."))
        assertFalse(text.contains("BUY"))

        val paged = runtime.getDetails(list[1], SourceDetailsFetchMode.FORCE_REFRESH)
        assertEquals(listOf("S1", "S2"), paged.chapters?.map { it.title })
        assertEquals(mapOf("Referer" to FIXTURE_SITE), runtime.imageHeaders(plugin.id))
    }

    @Test
    fun pluginErrorsSurfaceAsFailures() = runBlockingTest {
        val broken = LNReaderInstalledPlugin("JSON_LNREADER_BROKEN", "Broken",
            "exports.default = { id: 'broken', popularNovels: async function() { throw new Error('boom'); } };")
        val failing = LNReaderSourceRuntime(::createTestEngine, http, storage, { listOf(broken) })
        val error = runCatching { failing.getList(broken.id, 0, null, null) }.exceptionOrNull()
        assertTrue(error is LNReaderJsException && error.message.orEmpty().contains("boom"), "got $error")
    }
}
