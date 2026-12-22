package org.skepsun.kototoro.extensions.repo

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CloudstreamRepositoryIndexTest {
    private val base = "https://raw.githubusercontent.com/recloudstream/extensions/builds/repo.json"

    @Test
    fun repositoryNamesItsPluginListsResolvedAgainstItsAddress() {
        val repository = CloudstreamRepositoryIndex.repository(
            """{"name":"Official","manifestVersion":1,"pluginLists":["plugins.json"," https://cdn.example/x.json ",""]}""",
        ) { CloudstreamRepositoryIndex.resolve(base, it) }
        assertEquals("Official", repository?.name)
        assertEquals(listOf("https://raw.githubusercontent.com/recloudstream/extensions/builds/plugins.json",
            "https://cdn.example/x.json"), repository?.pluginLists)
        assertNull(CloudstreamRepositoryIndex.repository("""{"name":"x","extensions":[]}""") { it })
        assertNull(CloudstreamRepositoryIndex.repository("[]") { it })
    }

    @Test
    fun pluginListBecomesCatalogRows() {
        val list = """[
            {"url":"Fixture.cs3","status":1,"version":3,"name":"Fixture Repo","internalName":"Fixture Repo",
             "language":"en","iconUrl":"https://www.google.com/s2/favicons?domain=x.org&sz=%size%","tvTypes":["Movie"]},
            {"url":"Gone.cs3","status":0,"version":1,"name":"Gone","internalName":"Gone"},
            {"status":1,"version":1,"name":"NoUrl","internalName":"NoUrl"}
        ]"""
        assertTrue(CloudstreamRepositoryIndex.isPluginList(list))
        assertFalse(CloudstreamRepositoryIndex.isPluginList("""{"pluginLists":[]}"""))
        val rows = CloudstreamRepositoryIndex.plugins(list) {
            CloudstreamRepositoryIndex.resolve("https://example.org/builds/plugins.json", it)
        }
        assertEquals(1, rows.size)
        val row = rows.single()
        assertEquals("Fixture-Repo", row.packageName)
        assertEquals("Fixture Repo", row.name)
        assertEquals("https://example.org/builds/Fixture.cs3", row.resources.apkUrl)
        assertEquals(3L, row.versionCode)
        assertEquals("v3", row.versionName)
        assertEquals("cloudstream", row.extensionLib)
        assertEquals(listOf("en"), row.sources.map { it.language })
        assertEquals("CLOUDSTREAM", detectRepositoryKind(rows))
    }

    @Test
    fun relativeAddressesResolveLikeABrowser() {
        val list = "https://example.org/a/b/plugins.json?x=1"
        assertEquals("https://example.org/a/b/p.cs3", CloudstreamRepositoryIndex.resolve(list, "p.cs3"))
        assertEquals("https://example.org/p.cs3", CloudstreamRepositoryIndex.resolve(list, "/p.cs3"))
        assertEquals("https://cdn.example/p.cs3", CloudstreamRepositoryIndex.resolve(list, "//cdn.example/p.cs3"))
        assertEquals("http://cdn.example/p.cs3", CloudstreamRepositoryIndex.resolve(list, "http://cdn.example/p.cs3"))
        assertEquals("FixtureProvider", CloudstreamRepositoryIndex.pluginId("FixtureProvider.cs3"))
    }
}
