package org.skepsun.kototoro.core.image

import coil3.size.Dimension
import coil3.size.Precision
import coil3.size.Scale
import coil3.size.Size
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DecodeSizeTest {

    private val maxSize = Size(Dimension.Pixels(4096), Dimension.Pixels(4096))

    private fun dst(
        srcWidth: Int,
        srcHeight: Int,
        target: Size,
        scale: Scale,
        precision: Precision = Precision.INEXACT,
    ) = aspectPreservingDstSize(srcWidth, srcHeight, target, scale, precision, maxSize)

    private fun assertSameAspect(srcWidth: Int, srcHeight: Int, actual: Pair<Int, Int>) {
        val expected = srcWidth.toDouble() / srcHeight
        val got = actual.first.toDouble() / actual.second
        assertTrue(kotlin.math.abs(expected - got) / expected < 0.02, "aspect $got differs from $expected")
    }

    @Test
    fun `fit keeps a tall page's aspect instead of taking the card size`() {
        val card = Size(Dimension.Pixels(300), Dimension.Pixels(430))
        val result = dst(720, 3822, card, Scale.FIT)

        assertEquals(430, result.second)
        assertSameAspect(720, 3822, result)
    }

    @Test
    fun `fill covers the card while keeping the aspect`() {
        val card = Size(Dimension.Pixels(300), Dimension.Pixels(430))
        val result = dst(720, 3822, card, Scale.FILL)

        assertEquals(300, result.first)
        assertSameAspect(720, 3822, result)
    }

    @Test
    fun `inexact precision never upscales`() {
        val card = Size(Dimension.Pixels(1000), Dimension.Pixels(1000))
        assertEquals(200 to 300, dst(200, 300, card, Scale.FIT))
    }

    @Test
    fun `exact precision may upscale but keeps the aspect`() {
        val card = Size(Dimension.Pixels(400), Dimension.Pixels(400))
        assertEquals(267 to 400, dst(200, 300, card, Scale.FIT, Precision.EXACT))
    }

    @Test
    fun `original size keeps the source dimensions`() {
        assertEquals(720 to 3822, dst(720, 3822, Size.ORIGINAL, Scale.FIT))
    }

    @Test
    fun `unbounded height still scales by width`() {
        val target = Size(Dimension.Pixels(360), Dimension.Undefined)
        val result = dst(720, 3822, target, Scale.FIT)

        assertEquals(360, result.first)
        assertSameAspect(720, 3822, result)
    }
}
