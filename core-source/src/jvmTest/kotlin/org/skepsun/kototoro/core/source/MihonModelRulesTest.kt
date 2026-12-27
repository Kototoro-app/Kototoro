package org.skepsun.kototoro.core.source

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class MihonModelRulesTest {
    @Test
    fun `content chapter and page identities separate sources parents and chapters`() {
        assertNotEquals(MihonModelRules.contentId("/same", "MIHON_1", "A"),
            MihonModelRules.contentId("/same", "MIHON_2", "A"))
        assertEquals(MihonModelRules.contentId("/same", "MIHON_1", "A"),
            MihonModelRules.contentId("/same", "MIHON_1", "B"))
        assertNotEquals(MihonModelRules.chapterId("/same", "MIHON_1", "/parent1"),
            MihonModelRules.chapterId("/same", "MIHON_1", "/parent2"))
        assertNotEquals(MihonModelRules.pageId("42", 0), MihonModelRules.pageId("43", 0))
    }

    @Test
    fun `scanlators become branches only when they compete for one chapter number`() {
        fun branches(vararg chapters: Pair<String?, Float>) =
            MihonModelRules.scanlatorBranches(chapters.toList(), { it.first }, { it.second })
        // Komga: some books credit a translator, others none — one list.
        assertFalse(branches("Alice" to 1f, null to 2f, "" to 3f, "Bob" to 4f))
        assertFalse(branches(null to 1f, null to 2f))
        // A blank credit and a missing one are the same group.
        assertFalse(branches("" to 1f, null to 1f))
        // Two groups translating the same chapter.
        assertTrue(branches("Alice" to 1f, "Bob" to 1f, "Alice" to 2f))
        assertTrue(branches(null to 1f, "Bob" to 1f))
    }

    @Test
    fun `blank content identity uses title then unknown and is nonnegative`() {
        assertEquals(MihonModelRules.contentId("", "MIHON_1", ""), MihonModelRules.contentId("unknown", "MIHON_1", ""))
        assertEquals(MihonModelRules.contentId("", "MIHON_1", "漫画"), MihonModelRules.contentId("漫画", "MIHON_1", ""))
        assertTrue(MihonModelRules.contentId("/漫画/😀", "MIHON_-9223372036854775808", "") >= 0)
    }

    @Test
    fun `relative cover URL resolution retains absolute protocol relative and ID URLs`() {
        assertNull(MihonModelRules.resolveUrl("https://a", " "))
        assertEquals("https://a/cover", MihonModelRules.resolveUrl("https://a/", "/cover"))
        assertEquals("https://b/cover", MihonModelRules.resolveUrl("https://a", "//b/cover"))
        assertEquals("http://b/cover", MihonModelRules.resolveUrl("https://a", "http://b/cover"))
        assertEquals("84652", MihonModelRules.resolveUrl("", "84652"))
    }

    @Test
    fun `cover Referer policy preserves declared and empty headers while retaining Android defaults`() {
        assertEquals("https://hitomi.la/", MihonModelRules.coverReferer("https://hitomi.la/cover", null))
        assertEquals("https://hitomi.la/",
            MihonModelRules.coverReferer("https://cdn.gold-usergeneratedcontent.net/cover", null))
        assertNull(MihonModelRules.coverReferer("https://fixture.invalid/cover", null))
        assertNull(MihonModelRules.coverReferer("https://hitomi.la/cover", "https://source.invalid/"))
        assertNull(MihonModelRules.coverReferer("https://hitomi.la/cover", ""))
    }

    @Test
    fun `manga URL cleanup strips only real base paths and leaves API IDs intact`() {
        assertEquals("84652", MihonModelRules.mangaUrl("https://a", "84652"))
        assertEquals("/path", MihonModelRules.mangaUrl("https://a/", "https://a/path"))
        assertEquals("https://ab/path", MihonModelRules.mangaUrl("https://a", "https://ab/path"))
        assertEquals("/path", MihonModelRules.mangaUrl("https://a", "https://ahttps//a/path"))
        assertEquals(
            "https://komga.example/api/v1/series/0S5MR89VZZ4XE",
            MihonModelRules.repairMangaUrl("https://komga.example/api/v1/series/0S5MR89VZZ4XE"),
        )
        assertEquals(
            "https://a/path",
            MihonModelRules.repairMangaUrl("https://ahttps//a/path"),
        )
    }

    @Test
    fun `sequential Crockford Base32 TSIDs never collide on content chapter or page IDs`() {
        val alphabet = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
        val sourceName = "MIHON_6903152116398407246"
        val seriesUrl = "https://komga.example/api/v1/series/0S5MR89VZZ4XE"

        // Confirm legacy base-31 hashing collides on adjacent Crockford Base32 pairs like 0P vs 11 ('P' - '1' == 31).
        val legacyBookA = "https://komga.example/api/v1/books/0S5MR89VZZ00P"
        val legacyBookB = "https://komga.example/api/v1/books/0S5MR89VZZ011"
        assertEquals(
            MihonModelRules.legacyChapterId(legacyBookA, sourceName, seriesUrl),
            MihonModelRules.legacyChapterId(legacyBookB, sourceName, seriesUrl),
        )
        assertEquals(
            MihonModelRules.legacyContentId(legacyBookA, sourceName, "A"),
            MihonModelRules.legacyContentId(legacyBookB, sourceName, "B"),
        )

        // New SHA-256 63-bit IDs must produce 100% distinct positive non-zero IDs across 256 consecutive TSIDs.
        val tsids = (0 until 256).map { i ->
            val hi = alphabet[i / 32]
            val lo = alphabet[i % 32]
            "0S5MR89VZZ0$hi$lo"
        }
        val contentIds = tsids.map { tsid ->
            MihonModelRules.contentId("https://komga.example/api/v1/series/$tsid", sourceName, tsid)
        }
        val chapterIds = tsids.map { tsid ->
            MihonModelRules.chapterId("https://komga.example/api/v1/books/$tsid", sourceName, seriesUrl)
        }
        val pageIds = chapterIds.map { chapterId -> MihonModelRules.pageId(chapterId.toString(), 0) }

        assertEquals(tsids.size, contentIds.toSet().size)
        assertEquals(tsids.size, chapterIds.toSet().size)
        assertEquals(tsids.size, pageIds.toSet().size)
        assertTrue(contentIds.all { it > 0L })
        assertTrue(chapterIds.all { it > 0L })
        assertTrue(pageIds.all { it > 0L })
    }

    @Test
    fun `legacy chapter ID shape and candidate variants cover absolute stripped proxy and Aniyomi forms`() {
        val mihon = "MIHON_6903152116398407246"
        val aniyomi = "ANIYOMI_42"
        val proxySeries = "https://komga.example/komga/api/v1/series/0S5MR89VZZ4XE"
        val bookUrl = "https://komga.example/komga/api/v1/books/0S5MR89VZZ011"

        assertTrue(MihonModelRules.isExtensionSourceName(mihon))
        assertTrue(MihonModelRules.isExtensionSourceName(aniyomi))
        assertTrue(MihonModelRules.isExtensionSourceName("TSUNDOKU_1"))
        assertFalse(MihonModelRules.isExtensionSourceName("LNREADER_1"))

        val positiveLegacy = 123_456L
        val negativeLegacy = (-123_456).toLong() and Long.MAX_VALUE
        val shaId = MihonModelRules.chapterId(bookUrl, mihon, proxySeries)
        assertTrue(MihonModelRules.isLegacyChapterIdShape(positiveLegacy))
        assertTrue(MihonModelRules.isLegacyChapterIdShape(negativeLegacy))
        assertFalse(MihonModelRules.isLegacyChapterIdShape(shaId))

        val candidates = MihonModelRules.legacyChapterIds(bookUrl, mihon, proxySeries)
        assertTrue(MihonModelRules.legacyChapterId(bookUrl, mihon, proxySeries) in candidates)
        assertTrue(MihonModelRules.legacyChapterId(bookUrl, mihon, "/komga/api/v1/series/0S5MR89VZZ4XE") in candidates)
        assertTrue(MihonModelRules.legacyChapterId(bookUrl, mihon, "/api/v1/series/0S5MR89VZZ4XE") in candidates)
        assertTrue(MihonModelRules.legacyChapterId(bookUrl, mihon, null) in candidates)
        assertTrue(MihonModelRules.isLegacyChapterId(
            MihonModelRules.legacyChapterId(bookUrl, mihon, "/api/v1/series/0S5MR89VZZ4XE"),
            bookUrl,
            mihon,
            proxySeries,
        ))
        assertFalse(MihonModelRules.isLegacyChapterId(shaId, bookUrl, mihon, proxySeries))

        val epUrl = "https://anime.example/ep/1"
        val aniyomiCandidates = MihonModelRules.legacyChapterIds(epUrl, aniyomi, "https://anime.example/show/1")
        assertTrue(MihonModelRules.legacyAniyomiEpisodeId(epUrl, aniyomi) in aniyomiCandidates)
        assertTrue(MihonModelRules.legacyAniyomiEpisodeId("/ep/1", aniyomi) in aniyomiCandidates)
    }

    @Test
    fun `genre class representations drop fragments and retain ordinary tags`() {
        assertEquals("爱情", MihonModelRules.cleanGenre("ThemeInfo(name=爱情, pathWord=aiqing)"))
        assertEquals("", MihonModelRules.cleanGenre("pathWord=aiqing)"))
        assertEquals("Science Fiction", MihonModelRules.cleanGenre("Science Fiction"))
    }

    @Test
    fun `source and explicit content ratings precede safe and adult genre inference`() {
        assertEquals("ADULT", MihonModelRules.contentRating(true, "SAFE", listOf("safe")))
        assertEquals("SUGGESTIVE", MihonModelRules.contentRating(false, "SUGGESTIVE", listOf("safe")))
        assertEquals("SAFE", MihonModelRules.contentRating(false, null, listOf("safe", "nsfw")))
        assertEquals("ADULT", MihonModelRules.contentRating(false, null, listOf(" NSFW ")))
        assertNull(MihonModelRules.contentRating(false, null, listOf("Romance")))
    }

    @Test
    fun `chapter ID candidates cover a baseUrl that ends in a path`() {
        val source = "MIHON_1"
        val parent = "https://site.example/en/manga/x?from=/a/b"
        val stripped = MihonModelRules.mangaUrl("https://site.example/en", parent)

        assertTrue(MihonModelRules.legacyChapterId("/c/1", source, stripped) in
            MihonModelRules.legacyChapterIds("/c/1", source, parent))
        assertTrue(MihonModelRules.chapterId("/c/1", source, stripped) in
            MihonModelRules.alternateParentChapterIds("/c/1", source, parent))
        assertFalse(MihonModelRules.legacyChapterId("/c/1", source, "/b") in
            MihonModelRules.legacyChapterIds("/c/1", source, parent))
    }
}
