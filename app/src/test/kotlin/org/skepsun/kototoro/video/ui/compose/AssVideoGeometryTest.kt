package org.skepsun.kototoro.video.ui.compose

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class AssVideoGeometryTest {
    private val wide = 2400f to 1080f

    @Test
    fun `fit pillarboxes a narrower video`() {
        val size = AssVideoGeometry(aspect = 16f / 9f).displaySize(wide.first, wide.second)
        assertEquals(1920f, size.first, 0.5f)
        assertEquals(1080f, size.second, 0.5f)
    }

    @Test
    fun `fit letterboxes a wider video`() {
        val size = AssVideoGeometry(aspect = 2.4f).displaySize(1080f, 1080f)
        assertEquals(1080f, size.first, 0.5f)
        assertEquals(450f, size.second, 0.5f)
    }

    @Test
    fun `fill crops to cover the container`() {
        val size = AssVideoGeometry(aspect = 16f / 9f, aspectMode = 1).displaySize(wide.first, wide.second)
        assertEquals(2400f, size.first, 0.5f)
        assertEquals(1350f, size.second, 0.5f)
    }

    @Test
    fun `stretch and unknown aspect use the whole container`() {
        assertEquals(wide, AssVideoGeometry(aspect = 1.5f, aspectMode = 4).displaySize(2400f, 1080f))
        assertEquals(wide, AssVideoGeometry(aspect = 0f).displaySize(2400f, 1080f))
    }
}
