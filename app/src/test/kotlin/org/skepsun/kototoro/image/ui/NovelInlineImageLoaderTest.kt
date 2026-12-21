package org.skepsun.kototoro.image.ui

import coil3.size.Dimension
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class NovelInlineImageLoaderTest {

    @Test
    fun `inline image request constrains only width when column width is known`() {
        val size = inlineImageRequestSize(720)

        assertEquals(Dimension.Pixels(720), size?.width)
        assertEquals(Dimension.Undefined, size?.height)
    }

    @Test
    fun `inline image request stays unconstrained without a positive width`() {
        assertNull(inlineImageRequestSize(null))
        assertNull(inlineImageRequestSize(0))
        assertNull(inlineImageRequestSize(-1))
    }
}
