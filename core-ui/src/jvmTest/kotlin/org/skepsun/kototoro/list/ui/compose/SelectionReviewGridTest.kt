package org.skepsun.kototoro.list.ui.compose

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SelectionReviewGridTest {
    @Test
    fun everyCoverStartsInTheFanAndFinishesAtItsDestination() {
        for (index in listOf(0, 1, 2, 9, 10_000)) {
            assertEquals(0f, selectionFlightProgress(0f, index))
            assertEquals(1f, selectionFlightProgress(1f, index))
            val timeline = (0..100).map { selectionFlightProgress(it / 100f, index) }
            assertTrue(timeline.zipWithNext().all { (a, b) -> a <= b })
        }
    }

    @Test
    fun visibleCoversLeadAndScrollDepthDoesNotExtendTheAnimation() {
        assertTrue(selectionFlightProgress(.2f, 0) > selectionFlightProgress(.2f, 2))
        assertEquals(selectionFlightProgress(.4f, 9), selectionFlightProgress(.4f, 10_000))
        assertEquals(0f, selectionStackAngle(0))
        assertEquals(-selectionStackAngle(2), selectionStackAngle(1))
    }
}
