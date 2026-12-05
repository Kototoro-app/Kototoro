package org.skepsun.kototoro.reader.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ChapterBrowserUrlTest {

    @Test
    fun `opens numbered Comick chapters on the public site`() {
        assertEquals(
            "https://comick.example/comic/series/AbC-chapter-12.5-pt-br",
            resolve("series|AbC|chapter|12.5|pt-br", source = "COMICK"),
        )
        assertEquals(
            "https://comick.example/comic/series/AbC-volume--1-en",
            resolve("series|AbC|volume|-1|en", source = "COMICK"),
        )
    }

    @Test
    fun `opens unnumbered Comick chapters by hid`() {
        assertEquals(
            "https://comick.example/comic/series/AbC",
            resolve("series|AbC|no|-1|en", source = "COMICK"),
        )
    }

    @Test
    fun `uses a public URL supplied by the source`() {
        assertEquals(
            "https://reader.example/comic/chapter-3",
            resolve("chapter|3", sourceChapterUrl = "https://reader.example/comic/chapter-3"),
        )
    }

    @Test
    fun `resolves ordinary chapter links and preserves encoded URL data`() {
        assertEquals("https://reader.example/chapter/3", resolve("https://reader.example/chapter/3"))
        assertEquals("https://comick.example/chapter/3", resolve("/chapter/3"))
        assertEquals("https://comick.example/comic/chapter%7C3?t=a%2Fb", resolve("chapter%7C3?t=a%2Fb"))
        assertEquals("https://reader.example/chapter/3", resolve("//reader.example/chapter/3"))
    }

    @Test
    fun `falls back to the work page for unsupported or malformed locators`() {
        assertEquals(publicUrl, resolve("series|AbC|chapter|3|en"))
        assertEquals(publicUrl, resolve("series|AbC|chapter|3", source = "COMICK"))
        assertEquals(publicUrl, resolve("..|AbC|no|-1|en", source = "COMICK"))
        assertEquals(publicUrl, resolve("https://reader.example/chapter|3"))
        assertEquals(publicUrl, resolve("javascript:alert(1)"))
        assertEquals(publicUrl, resolve(""))
    }

    @Test
    fun `uses a web work URL as final fallback and rejects local content`() {
        assertEquals(
            "https://reader.example/work",
            resolveChapterBrowserUrl("", "https://reader.example/work", null, "OTHER"),
        )
        assertNull(resolveChapterBrowserUrl("", "file:///comic.cbz", "content://chapter/1", "LOCAL"))
    }

    private fun resolve(chapterUrl: String, source: String = "OTHER", sourceChapterUrl: String? = null) =
        resolveChapterBrowserUrl(publicUrl, "", chapterUrl, source, sourceChapterUrl)

    private val publicUrl = "https://comick.example/comic/series"
}
