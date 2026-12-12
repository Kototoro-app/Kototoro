package org.skepsun.kototoro.core.source

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import kotlin.io.encoding.Base64

class KotatsuNovelChapterTest {
    @Test
    fun `resolves a chapter placeholder once and decodes UTF-8 HTML`() = runBlocking {
        val html = "<h2>本文 é</h2><img src=\"https://example.test/p.png\">"
        val chapter = "/book/hash?entry=*"
        var calls = 0
        val encoded = Base64.Default.encode(html.encodeToByteArray()).chunked(12).joinToString("\n")
        val body = resolveKotatsuNovelHtml(chapter, chapter) {
            calls++
            "data:text/html;charset=utf-8;base64,$encoded"
        }
        assertEquals(html, body)
        assertEquals(1, calls)
    }

    @Test
    fun `keeps inline HTML without calling the parser a second time`() = runBlocking {
        val data = "data:text/html;base64,PHA+SGVsbG88L3A+"
        assertEquals("<p>Hello</p>", resolveKotatsuNovelHtml("/chapter/1", data) { error("unexpected resolution") })
    }

    @Test
    fun `ignores different pages and local chapter URLs`() = runBlocking {
        assertNull(resolveKotatsuNovelHtml("/chapter/1", "/page.png") { error("unexpected resolution") })
        for (local in listOf("file:/chapter.html", "zip:/book#chapter", "content://book", "epub://book/1")) {
            assertNull(resolveKotatsuNovelHtml(local, local) { error("unexpected resolution") })
        }
    }

    @Test
    fun `rejects non-HTML or malformed resolved bodies`() = runBlocking {
        val chapter = "/chapter/1"
        for (invalid in listOf("https://example.test/file.epub", "data:image/png;base64,AAAA",
            "data:text/html;base64,???", "data:text/html;charset=utf-8;base64,",
        )) {
            assertNull(resolveKotatsuNovelHtml(chapter, chapter) { invalid })
        }
    }

    @Test
    fun `does not hide parser cancellation`() {
        assertThrows<CancellationException> {
            runBlocking { resolveKotatsuNovelHtml("/chapter/1", "/chapter/1") { throw CancellationException() } }
        }
    }
}
