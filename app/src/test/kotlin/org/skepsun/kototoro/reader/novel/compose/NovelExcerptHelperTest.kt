package org.skepsun.kototoro.reader.novel.compose

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class NovelExcerptHelperTest {

    @Test
    fun `excerpt image target matches card content box`() {
        assertEquals(1080, NovelExcerptCardRenderer.CARD_WIDTH_PX)
        assertEquals(96, NovelExcerptCardRenderer.CARD_MARGIN_PX)
        assertEquals(888, NovelExcerptCardRenderer.IMAGE_MAX_WIDTH_PX)
        assertEquals(600, NovelExcerptCardRenderer.IMAGE_MAX_HEIGHT_PX)
    }

    @Test
    fun `sample size downsamples large photo to the card box`() {
        assertEquals(
            4,
            NovelExcerptHelper.calculateExcerptSampleSize(srcWidth = 4000, srcHeight = 3000),
        )
    }

    @Test
    fun `sample size handles extreme wide and tall images`() {
        assertEquals(
            16,
            NovelExcerptHelper.calculateExcerptSampleSize(srcWidth = 20_000, srcHeight = 1_000),
        )
        assertEquals(
            32,
            NovelExcerptHelper.calculateExcerptSampleSize(srcWidth = 1_200, srcHeight = 20_000),
        )
        assertEquals(
            64,
            NovelExcerptHelper.calculateExcerptSampleSize(srcWidth = 100_000, srcHeight = 1),
        )
        assertEquals(
            128,
            NovelExcerptHelper.calculateExcerptSampleSize(srcWidth = 1, srcHeight = 100_000),
        )
        assertEquals(
            128,
            NovelExcerptHelper.calculateExcerptSampleSize(srcWidth = 2, srcHeight = 100_000),
        )
    }

    @Test
    fun `sample size never upscales small images`() {
        assertEquals(
            1,
            NovelExcerptHelper.calculateExcerptSampleSize(srcWidth = 400, srcHeight = 300),
        )
    }

    @Test
    fun `sample size uses oriented dimensions for exif transposition`() {
        assertEquals(
            2,
            NovelExcerptHelper.calculateExcerptSampleSize(srcWidth = 800, srcHeight = 1200),
        )
        assertEquals(
            1,
            NovelExcerptHelper.calculateExcerptSampleSize(
                srcWidth = 800,
                srcHeight = 1200,
                transposed = true,
            ),
        )
        assertEquals(
            64,
            NovelExcerptHelper.calculateExcerptSampleSize(
                srcWidth = 2,
                srcHeight = 100_000,
                transposed = true,
            ),
        )
        assertEquals(
            128,
            NovelExcerptHelper.calculateExcerptSampleSize(
                srcWidth = 100_000,
                srcHeight = 1,
                transposed = true,
            ),
        )
    }

    @Test
    fun `sample size rejects invalid dimensions`() {
        assertEquals(1, NovelExcerptHelper.calculateExcerptSampleSize(0, 100))
        assertEquals(1, NovelExcerptHelper.calculateExcerptSampleSize(100, -1))
        assertEquals(1, NovelExcerptHelper.calculateExcerptSampleSize(100, 100, targetWidth = 0))
    }

    @Test
    fun `excerpt source prefers content over absolute-looking path and rejects other schemes`() {
        assertEquals(
            ExcerptImageSourceKind.CONTENT,
            classifyExcerptImageSource("content://media/external/images/media/123"),
        )
        assertEquals(
            ExcerptImageSourceKind.FILE,
            classifyExcerptImageSource("file:///storage/emulated/0/Pictures/cover.jpg"),
        )
        assertEquals(
            ExcerptImageSourceKind.ABSOLUTE_PATH,
            classifyExcerptImageSource("/storage/emulated/0/Pictures/cover.jpg"),
        )
        assertEquals(
            ExcerptImageSourceKind.UNSUPPORTED,
            classifyExcerptImageSource("https://example.com/media/cover.jpg"),
        )
        assertEquals(
            ExcerptImageSourceKind.UNSUPPORTED,
            classifyExcerptImageSource("relative/cover.jpg"),
        )
    }
}
