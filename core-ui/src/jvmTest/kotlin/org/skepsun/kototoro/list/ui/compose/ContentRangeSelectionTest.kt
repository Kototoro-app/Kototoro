package org.skepsun.kototoro.list.ui.compose

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ContentRangeSelectionTest {
    private val order = ContentSelectionOrder((1L..9L).toList())

    @Test fun stationaryToggleAndCancel() {
        for (before in listOf(emptySet(), setOf(2L, 5L))) {
            val ids = before.toMutableSet()
            val range = ContentRangeSelection(before, ids, order, 2)
            assertTrue(range.moveTo(2))
            assertFalse(range.moveTo(2))
            assertEquals(2L !in before, 2L in ids)
            assertEquals(before, range.cancel(order))
        }
    }

    @Test fun forwardShrinkAndCrossRestoresCommittedItems() {
        val before = setOf(7L)
        val ids = before.toMutableSet()
        val range = ContentRangeSelection(before, ids, order, 2)
        range.moveTo(8)
        assertEquals((2L..8L).toSet(), ids)
        range.moveTo(5)
        assertEquals(setOf(2L, 3L, 4L, 5L, 7L), ids)
        range.moveTo(1)
        assertEquals(setOf(1L, 2L, 7L), ids)
        assertEquals(before, range.cancel(order))
    }

    @Test fun reverseSubtractAcrossAnchor() {
        val before = setOf(1L, 3L, 4L, 5L, 8L)
        val ids = before.toMutableSet()
        val range = ContentRangeSelection(before, ids, order, 5)
        range.moveTo(1)
        assertEquals(setOf(8L), ids)
        range.moveTo(4)
        assertEquals(setOf(1L, 3L, 8L), ids)
        range.moveTo(9)
        assertEquals(setOf(1L, 3L, 4L), ids)
        range.moveTo(5)
        assertEquals(before - 5L, ids)
    }

    @Test fun appendThenFilterAndCancel() {
        val before = setOf(3L, 7L)
        val ids = before.toMutableSet()
        val range = ContentRangeSelection(before, ids, order, 8)
        assertFalse(range.moveTo(10))
        assertTrue(range.accept(ContentSelectionOrder(order.ids + 10L)))
        range.moveTo(10)
        assertEquals(before + setOf(8L, 9L, 10L), ids)
        assertFalse(range.accept(ContentSelectionOrder(order.ids.reversed())))
        val filtered = ContentSelectionOrder(listOf(7L, 9L))
        assertFalse(range.accept(filtered))
        assertEquals(setOf(7L), range.cancel(filtered))
        assertTrue(ContentSelectionOrder(emptyList()).reconcile(ids).isEmpty())
    }

    @Test fun largeNonNumericOrderAndGroupedKey() {
        val order = ContentSelectionOrder((1L..100_000L).reversed().toList() + -1L)
        val ids = mutableSetOf<Long>()
        val range = ContentRangeSelection(emptySet(), ids, order, 100_000)
        range.moveTo(-1)
        assertEquals(100_001, ids.size)
        range.moveTo(99_999)
        assertEquals(setOf(100_000L, 99_999L), ids)
        range.moveTo(-1)
        assertEquals(-1L, order.ids.last())
        assertTrue(-1L in ids)
    }

    @Test fun cancelKeepsFoldedButStillValidItems() {
        val visible = ContentSelectionOrder(listOf(1L, 3L), validKeys = setOf(1L, 2L, 3L))
        val before = setOf(2L)
        val ids = before.toMutableSet()
        val gesture = ContentRangeSelection(before, ids, visible, 1)
        gesture.moveTo(3)
        assertEquals(setOf(1L, 2L, 3L), ids)
        assertEquals(before, gesture.cancel(visible))
        assertTrue(gesture.cancel(ContentSelectionOrder(visible.ids)).isEmpty())
    }

    @Test fun horizontalSweepSurvivesTurnUntilFingerReturns() {
        for (before in listOf(emptySet(), order.ids.toSet())) {
            val ids = before.toMutableSet()
            val range = ContentRangeSelection(before, ids, order, 3)
            range.moveTo(3)
            range.moveTo(1, onAnchorRow = true)
            range.moveTo(4)
            fun expected(toggled: LongRange) = if (before.isEmpty()) toggled.toSet() else before - toggled.toSet()
            assertEquals(expected(1L..4L), ids)
            range.moveTo(8)
            assertEquals(expected(1L..8L), ids)
            range.moveTo(2, onAnchorRow = true)
            assertEquals(expected(2L..3L), ids)
            assertEquals(before, range.cancel(order))
        }
        val ids = mutableSetOf<Long>()
        val up = ContentRangeSelection(emptySet(), ids, order, 7)
        up.moveTo(7)
        up.moveTo(9, onAnchorRow = true)
        up.moveTo(6)
        assertEquals((6L..9L).toSet(), ids)
    }

    @Test fun usableEdgesAndSpeedRamp() {
        assertEquals(-1f, selectionScrollSpeed(5f, 80f, 500f, 60f))
        assertEquals(0f, selectionScrollSpeed(200f, 80f, 500f, 60f))
        assertEquals(.25f, selectionScrollSpeed(470f, 80f, 500f, 60f))
        assertEquals(1f, selectionScrollSpeed(510f, 80f, 500f, 60f))
    }
}
