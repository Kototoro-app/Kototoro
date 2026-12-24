package org.skepsun.kototoro.reader.translate.domain

import io.kotest.matchers.floats.plusOrMinus
import io.kotest.matchers.longs.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class TranslatedPageCanvasTest {

    @Test
    fun `narrow page is enlarged to the display width`() {
        textCanvasScale(764, 1200, 1280) shouldBe (1280f / 764f plusOrMinus 0.001f)
    }

    @Test
    fun `page as wide as the display keeps its size`() {
        textCanvasScale(1280, 1800, 1280) shouldBe 1f
        textCanvasScale(2000, 3000, 1280) shouldBe 1f
    }

    @Test
    fun `long strip stays inside the pixel limit`() {
        val scale = textCanvasScale(800, 12_000, 1440)
        val pixels = (800 * scale).toLong() * (12_000 * scale).toLong()
        pixels shouldBeLessThanOrEqual MAX_TEXT_CANVAS_PIXELS
        scale shouldBe (1.29f plusOrMinus 0.01f)
    }

    @Test
    fun `strip over the pixel limit is never shrunk`() {
        textCanvasScale(800, 40_000, 1440) shouldBe 1f
    }

    @Test
    fun `unknown size keeps the page as it is`() {
        textCanvasScale(0, 0, 1280) shouldBe 1f
    }
}
