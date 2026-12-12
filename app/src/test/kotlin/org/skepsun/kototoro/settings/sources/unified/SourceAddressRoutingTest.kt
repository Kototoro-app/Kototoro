package org.skepsun.kototoro.settings.sources.unified

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class SourceAddressRoutingTest {

    @Test
    fun `a source configuration body decides its own kind`() {
        assertEquals(
            UnifiedSourceKind.TVBOX,
            resolveSourceKindForBody("""{"sites":[{"key":"a","api":"https://example.org/api.php/provide/vod"}]}"""),
        )
        assertEquals(
            UnifiedSourceKind.LEGADO,
            resolveSourceKindForBody("""{"bookSourceUrl":"https://x","ruleSearch":"//div"}"""),
        )
        assertEquals(
            UnifiedSourceKind.LEGADO,
            resolveSourceKindForBody("""[{"bookSourceUrl":"https://x"}]"""),
        )
    }

    @Test
    fun `a repository index is recognised by the packages it publishes`() {
        assertEquals(
            UnifiedSourceKind.MIHON,
            resolveSourceKindForBody(
                """{"packages":[{"name":"eu.kanade.tachiyomi.extension.all.mangadex","url":"a.apk"}]}""",
            ),
        )
        assertEquals(
            UnifiedSourceKind.ANIYOMI,
            resolveSourceKindForBody(
                """{"packages":[{"name":"eu.kanade.tachiyomi.animeextension.en.cr","url":"a.apk"}]}""",
            ),
        )
        assertEquals(
            UnifiedSourceKind.CLOUDSTREAM,
            resolveSourceKindForBody("""{"packages":[{"url":"https://example.org/plugin.cs3"}]}"""),
        )
        assertEquals(
            UnifiedSourceKind.JAR,
            resolveSourceKindForBody("""{"packages":[{"url":"https://example.org/parser.jar"}]}"""),
        )
    }

    @Test
    fun `a protobuf address alone cannot choose its ecosystem`() {
        assertNull(resolveSourceKindWithoutBody("https://example.org/repo/index.pb"))
        assertNull(resolveSourceKindWithoutBody("https://example.org/index.pb?token=abc"))
        // A JSON index still needs its body, and an extension file is not a source at all.
        assertNull(resolveSourceKindWithoutBody("https://example.org/index.min.json"))
        assertNull(resolveSourceKindWithoutBody("https://example.org/plugin.jar"))
        assertNull(resolveSourceKindWithoutBody(""))
    }

    @Test
    fun `an unreadable body stays unresolved instead of guessing`() {
        assertNull(resolveSourceKindForBody("""{"hello":"world"}"""))
        assertNull(resolveSourceKindForBody("<html><body>404</body></html>"))
        assertNull(resolveSourceKindForBody(""))
    }

    @Test
    fun `read the real novel repository before choosing instead of treating pb as Mihon`() = runBlocking {
        val url = "https://example.org/index.pb?token=abc"
        val result = resolveRepositoryAddress(url) {
            assertEquals(url, it)
            requireNotNull(javaClass.getResourceAsStream("/fixtures/novelsourcery-live-index.pb.gz")).use { it.readBytes() }
        }
        assertEquals(UnifiedSourceKind.TSUNDOKU, result?.kind)
        assertEquals(url, result?.url)
        assertNull(resolveRepositoryAddress(url) {
            requireNotNull(javaClass.getResourceAsStream("/fixtures/novelsourcery-index.protobuf.gz")).use { it.readBytes() }
        })
    }

    @Test
    fun `directory requests are sequential bounded and stop on the first present index`() = runBlocking {
        val base = "https://raw.githubusercontent.com/example/repo/main"
        val seen = mutableListOf<String>()
        val result = resolveRepositoryAddress(base) {
            seen += it
            if (it.endsWith(".pb")) null else """[{"pkg":"p","apk":"p.jar"}]""".encodeToByteArray()
        }
        assertEquals(listOf("$base/index.pb", "$base/index.min.json"), seen)
        assertEquals(ResolvedSourceAddress(UnifiedSourceKind.JAR, "$base/index.min.json"), result)
        seen.clear()
        val fallback = resolveRepositoryAddress("$base/") {
            seen += it
            if (it.endsWith(".pb")) "<html>404</html>".encodeToByteArray()
            else """[{"pkg":"p","apk":"p.jar"}]""".encodeToByteArray()
        }
        assertEquals(result, fallback)
        assertEquals(listOf("$base/index.pb", "$base/index.min.json"), seen)
        seen.clear()
        assertNull(resolveRepositoryAddress("$base/") { seen += it; "[]".encodeToByteArray() })
        assertEquals(listOf("$base/index.pb"), seen)
    }

    @Test
    fun `only conventional sibling metadata targets are followed`() = runBlocking {
        val base = "https://example.org/manga"
        val result = resolveRepositoryAddress("$base/repo.json") {
            if (it == "$base/repo.json") """{"meta":{"name":"Catalog"},"index_v2":"index.min.json"}""".encodeToByteArray()
            else """[{"pkg":"eu.kanade.tachiyomi.extension.en.a","apk":"a.apk"}]""".encodeToByteArray()
        }
        assertEquals(ResolvedSourceAddress(UnifiedSourceKind.MIHON, "$base/index.min.json"), result)
        assertNull(resolveRepositoryAddress("$base/repo.json") {
            assertEquals("$base/repo.json", it)
            """{"meta":{"name":"Other"},"index_v2":"../index.pb"}""".encodeToByteArray()
        })
    }

    @Test
    fun `CMS and unsupported file and release routes do not trigger remote probes`() = runBlocking {
        val api = "https://example.org/api.php/provide/vod/?ac=list"
        assertEquals(UnifiedSourceKind.TVBOX, resolveRepositoryAddress(api) { error("fetch") }?.kind)
        assertEquals(UnifiedSourceKind.LEGADO, resolveRepositoryAddress(api, UnifiedSourceKind.LEGADO) { error("fetch") }?.kind)
        for (url in listOf(
            "https://example.org/a.jar", "https://github.com/a/b/releases", "file:///foo", "content://a/b",
            "https://user:pass@example.org/index.pb", "https://user@example.org/api/vod",
        )) {
            assertNull(resolveRepositoryAddress(url) { error("fetch") })
        }
    }
}
