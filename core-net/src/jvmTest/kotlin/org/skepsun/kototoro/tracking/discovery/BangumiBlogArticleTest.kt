package org.skepsun.kototoro.tracking.discovery

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BangumiBlogArticleTest {
    @Test fun `returns complete paragraphs and inline CDN images in original order`() {
        // Synthetic fixture using the public blog's nesting and protocol-relative CDN URL shape.
        val html = """
            <div class="blog_title">Title outside body</div><div id="entry_content" class="content">
            First &amp; <b>nested</b> line<br><br>Second paragraph
            <img src="//lain.bgm.tv/pic/photo/l/ab/cd/fixture.jpg" alt="figure">
            <div>Text after image <i>continues</i>.</div>
            <img src="https://lain.bgm.tv/pic/photo/l/ab/cd/fixture2.png">
            </div><div id="comment_list">not the article</div>
        """.trimIndent()
        assertEquals(listOf(
            BangumiBlogBlock("text", "First & nested line"),
            BangumiBlogBlock("text", "Second paragraph"),
            BangumiBlogBlock("image", "figure", "https://lain.bgm.tv/pic/photo/l/ab/cd/fixture.jpg"),
            BangumiBlogBlock("text", "Text after image continues."),
            BangumiBlogBlock("image", "", "https://lain.bgm.tv/pic/photo/l/ab/cd/fixture2.png"),
        ), parseBangumiBlogArticle(html))
    }

    @Test fun `does not treat an excerpt login page or unrelated elements as complete content`() {
        assertEquals(emptyList<BangumiBlogBlock>(), parseBangumiBlogArticle(
            "<div class=content>excerpt</div><form>Sign in</form>",
        ))
    }

    @Test fun `ignores executable hidden and off-site content`() {
        val blocks = parseBangumiBlogArticle("""
            <div id=entry_content>
            <script>script text</script><iframe>iframe text</iframe><span hidden>hidden</span>
            <img src="https://lain.bgm.tv.evil.invalid/pic/a.jpg">
            <img src="https://lain.bgm.tv/pic/../a.jpg">
            <img src="http://lain.bgm.tv/pic/a.jpg"><img src="data:image/png,abc">
            <img src="https://lain.bgm.tv/pic/a.svg"><p>Kept</p>
            </div>
        """.trimIndent())
        assertEquals(listOf(BangumiBlogBlock("text", "Kept")), blocks)
        assertTrue(parseBangumiBlogArticle(" ".repeat(768 * 1024 + 1)).isEmpty())
    }
}
