package org.skepsun.kototoro.reader.ui.compose

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ReaderDoubleTapDragTest {

    @Test
    fun `reversal swaps the zoom response of equal upward and downward drags`() {
        val normalDown = resolveReaderDragZoomScale(2f, 0.15f, reverseDirection = false)
        val normalUp = resolveReaderDragZoomScale(2f, -0.15f, reverseDirection = false)

        assertTrue(normalDown > 2f)
        assertTrue(normalUp < 2f)
        assertEquals(normalUp, resolveReaderDragZoomScale(2f, 0.15f, reverseDirection = true))
        assertEquals(normalDown, resolveReaderDragZoomScale(2f, -0.15f, reverseDirection = true))
    }
}
