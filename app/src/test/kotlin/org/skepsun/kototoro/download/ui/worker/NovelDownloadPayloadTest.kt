package org.skepsun.kototoro.download.ui.worker

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.reader.novel.NovelHtmlImageResolver
import org.skepsun.kototoro.reader.novel.NovelHtmlNormalizer

class NovelDownloadPayloadTest {

    @Test
    fun `empty and invisible chapters cannot be marked downloaded`() {
        listOf("", "<p><br>&nbsp;&#8203;</p>", "<!-- empty -->", "<script>placeholder</script>").forEach { raw ->
            assertFalse(hasNovelDownloadPayload(NovelHtmlNormalizer.sanitize(raw), emptyList()))
        }
    }

    @Test
    fun `short actual text remains a valid downloaded chapter`() {
        assertTrue(hasNovelDownloadPayload(NovelHtmlNormalizer.sanitize("<p>终</p>"), emptyList()))
    }

    @Test
    fun `pure illustrations work when images are included`() {
        val baseUrl = "https://example.org/story/"
        val html = NovelHtmlNormalizer.sanitize("<img data-src='illustration.jpg'>", baseUrl)
        val urls = NovelHtmlImageResolver.extractImageUrls(html, baseUrl)
        assertTrue(hasNovelDownloadPayload(html, urls))
        assertTrue(hasNovelDownloadPayload("<img src='data:image/png;base64,AAA='>", listOf("data:image/png;base64,AAA=")))
        assertFalse(hasNovelDownloadPayload("<img alt='placeholder'>", emptyList()))
        assertFalse(hasNovelDownloadPayload("<img src='data:image/png;base64,'>", listOf("data:image/png;base64,")))
    }
    @Test
    fun `empty HTML does not trigger network retries but missing responses still can`() {
        assertFalse(DownloadPolicy.shouldRetry(noReadableNovelChapterError(hasMissingPayload = false)))
        assertTrue(DownloadPolicy.shouldRetry(noReadableNovelChapterError(hasMissingPayload = true)))
    }
}
