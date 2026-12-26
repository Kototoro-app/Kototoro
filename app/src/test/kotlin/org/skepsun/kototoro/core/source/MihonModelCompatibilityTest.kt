package org.skepsun.kototoro.core.source

import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.online.HttpSource
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.mihon.model.MihonMangaSource
import org.skepsun.kototoro.mihon.model.toKotoChapter
import org.skepsun.kototoro.mihon.model.toKotoContent
import org.skepsun.kototoro.mihon.model.toKotoPage
import org.skepsun.kototoro.mihon.model.toMihonManga
import org.skepsun.kototoro.parsers.model.ContentRating
import org.skepsun.kototoro.parsers.util.longHashCode

class MihonModelCompatibilityTest {
    private val source = MihonMangaSource(mockk<CatalogueSource>().also {
        every { it.id } returns 9007199254740993L
        every { it.lang } returns "zh"
        every { it.name } returns "Fixture"
    }, "fixture")

    @Test
    fun `shared identities match Android adapters and retain legacy hashes for migration`() {
        for (url in listOf("/manga", "84652", "/漫画/😀", "")) {
            val title = "漫画"
            val expected = MihonModelRules.contentId(url, source.name, title)
            assertTrue(expected > 0L)
            val manga = SManga.create().apply { this.url = url; this.title = title }
            assertEquals(expected, manga.toKotoContent(source).id)
            val legacy = "${source.name}|manga|${url.ifBlank { title }}".longHashCode() and Long.MAX_VALUE
            assertEquals(legacy, MihonModelRules.legacyContentId(url, source.name, title))
        }
    }

    @Test
    fun `chapter and page adapters match shared collision-free parent-scoped identity`() {
        val chapter = SChapter.create().apply { url = "/chapter"; name = "Chapter"; chapter_number = 2f }
        val result = chapter.toKotoChapter(source, parentUrl = "/parent")
        val expectedChapterId = MihonModelRules.chapterId("/chapter", source.name, "/parent")
        assertEquals(expectedChapterId, result.id)
        assertEquals(
            "${source.name}|chapter|/parent|/chapter".hashCode().toLong() and Long.MAX_VALUE,
            MihonModelRules.legacyChapterId("/chapter", source.name, "/parent"),
        )
        assertEquals(
            MihonModelRules.pageId(expectedChapterId.toString(), 7),
            Page(7, "/origin", "/image").toKotoPage(source, chapter, result.id).id,
        )

        // Crockford Base32 TSID pairs like 0P / 11 must never collide.
        val bookA = SChapter.create().apply { url = "https://komga.test/api/v1/books/0S5MR89VZZ00P"; name = "Ch 17" }
        val bookB = SChapter.create().apply { url = "https://komga.test/api/v1/books/0S5MR89VZZ011"; name = "Ch 28" }
        assertNotEquals(
            bookA.toKotoChapter(source, parentUrl = "https://komga.test/api/v1/series/0S5MR89VZZ4XE").id,
            bookB.toKotoChapter(source, parentUrl = "https://komga.test/api/v1/series/0S5MR89VZZ4XE").id,
        )
    }

    @Test
    fun `toMihonManga preserves absolute Komga URLs by default and strips only when requested`() {
        val komgaSource = MihonMangaSource(mockk<HttpSource>().also {
            every { it.id } returns 42L
            every { it.lang } returns "all"
            every { it.name } returns "Komga"
            every { it.baseUrl } returns "https://komga.example"
        }, "komga")
        val content = SManga.create().apply {
            url = "https://komga.example/api/v1/series/0S5MR89VZZ4XE"
            title = "Series"
        }.toKotoContent(komgaSource)

        assertEquals(
            "https://komga.example/api/v1/series/0S5MR89VZZ4XE",
            content.toMihonManga().url,
        )
        assertEquals(
            "/api/v1/series/0S5MR89VZZ4XE",
            content.toMihonManga(stripBaseUrl = true).url,
        )
    }

    @Test
    fun `compiled extension can set missing rating without losing the listing item`() {
        val manga = SManga.create().apply { url = "/series/fixture"; title = "Fixture" }
        // Invoke the same setter descriptor as a precompiled extension, not a Kotlin adapter.
        SManga::class.java.getMethod("setContentRating", SManga.ContentRating::class.java)
            .invoke(manga, null)

        val result = manga.toKotoContent(source)
        assertEquals("Fixture", result.title)
        assertNull(result.contentRating)
        assertNull(manga.copy().contentRating)

        manga.genres = listOf("nsfw")
        assertEquals(ContentRating.ADULT, manga.toKotoContent(source).contentRating)
        assertEquals(ContentRating.ADULT, manga.toKotoContent(source.copy(isNsfw = true)).contentRating)
    }

    @Test
    fun `extension ABI rating names and public fields load and preserve age policy`() {
        val ratingType = SManga.ContentRating::class.java
        val setter = SManga::class.java.getMethod("setContentRating", ratingType)
        val manga = SManga.create().apply { url = "/series/fixture"; title = "Fixture" }
        val expected = mapOf(
            "SAFE" to ContentRating.SAFE,
            "SUGGESTIVE" to ContentRating.SUGGESTIVE,
            "ADULT" to ContentRating.ADULT,
            "Everyone" to ContentRating.SAFE,
            "Teen" to ContentRating.SUGGESTIVE,
            "Mature" to ContentRating.ADULT,
            "Adults" to ContentRating.ADULT,
        )
        for ((name, rating) in expected) {
            // Exercise both named lookup (the reported failure) and the field used by compiled APKs.
            val fromName = java.lang.Enum.valueOf(ratingType, name)
            assertEquals(fromName, ratingType.getField(name).get(null), name)
            setter.invoke(manga, fromName)
            assertEquals(fromName, manga.copy().contentRating, name)
            assertEquals(rating, manga.toKotoContent(source).contentRating, name)
            assertEquals(ContentRating.ADULT, manga.toKotoContent(source.copy(isNsfw = true)).contentRating, name)
        }
        assertEquals(listOf("SAFE", "SUGGESTIVE", "ADULT"), ratingType.enumConstants.take(3).map { it.name })
    }

    @Test
    fun `shared rating and genre cleanup preserve Android mapping precedence`() {
        val manga = SManga.create().apply {
            url = "/manga"; title = "Fixture"
            genres = listOf("ThemeInfo(name=爱情, pathWord=aiqing)", "pathWord=aiqing)", "safe", "nsfw")
            contentRating = SManga.ContentRating.SAFE
        }
        val content = manga.toKotoContent(source)
        assertEquals(ContentRating.SAFE, content.contentRating)
        assertEquals(setOf("爱情", "safe", "nsfw"), content.tags.map { it.title }.toSet())
        assertEquals(ContentRating.ADULT, manga.toKotoContent(source.copy(isNsfw = true)).contentRating)
    }
}
