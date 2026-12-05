package org.skepsun.kototoro.core.ui.compose

import androidx.compose.ui.unit.dp
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class StableAnchoredBottomSheetTest {

    @Test
    fun `sheet width is capped on wide windows`() {
        assertEquals(760.dp, calculateStableSheetWidth(1280.dp, 760.dp))
    }

    @Test
    fun `sheet width still fills narrow windows`() {
        assertEquals(360.dp, calculateStableSheetWidth(360.dp, 760.dp))
    }

    @Test
    fun `sheet width remains unconstrained without a maximum`() {
        assertEquals(1280.dp, calculateStableSheetWidth(1280.dp, null))
    }

    @Test
    fun `sheets without a peek keep the half anchor`() {
        assertEquals(
            mapOf(
                StableSheetAnchor.Full to 0f,
                StableSheetAnchor.ThreeQuarter to 250f,
                StableSheetAnchor.Middle to 500f,
                StableSheetAnchor.Hidden to 1000f,
            ),
            stableSheetAnchorOffsets(hostHeightPx = 1000f, peekHeightPx = null),
        )
    }

    @Test
    fun `peek anchor shows exactly the peek height`() {
        assertEquals(640f, stableSheetAnchorOffsets(1000f, 360f)[StableSheetAnchor.Middle])
    }

    @Test
    fun `a peek taller than sixty percent drops the middle anchor`() {
        val offsets = stableSheetAnchorOffsets(1000f, 700f)
        assertNull(offsets[StableSheetAnchor.Middle])
        assertEquals(250f, offsets[StableSheetAnchor.ThreeQuarter])
    }

    @Test
    fun `an unmeasured peek uses the half anchor`() {
        assertEquals(500f, stableSheetAnchorOffsets(1000f, 0f)[StableSheetAnchor.Middle])
    }

    @Test
    fun `peek sheets open at the middle anchor, others at three quarters`() {
        assertEquals(StableSheetAnchor.Middle, stableSheetInitialAnchor(usePeekAnchor = true))
        assertEquals(StableSheetAnchor.ThreeQuarter, stableSheetInitialAnchor(usePeekAnchor = false))
    }

    @Test
    fun `the sheet opens at its preferred anchor when it exists`() {
        val offsets = stableSheetAnchorOffsets(1000f, 360f)
        assertEquals(StableSheetAnchor.Middle, stableSheetOpenAnchor(offsets, StableSheetAnchor.Middle))
    }

    @Test
    fun `a peek sheet without a middle anchor opens at three quarters`() {
        val offsets = stableSheetAnchorOffsets(1000f, 700f)
        assertEquals(StableSheetAnchor.ThreeQuarter, stableSheetOpenAnchor(offsets, StableSheetAnchor.Middle))
    }

    @Test
    fun `the sheet waits for the host height before opening`() {
        assertFalse(stableSheetReadyToOpen(hostHeightPx = 0f, peekHeightPx = null, waitForPeek = false))
        assertTrue(stableSheetReadyToOpen(hostHeightPx = 1000f, peekHeightPx = null, waitForPeek = false))
    }

    @Test
    fun `a peek sheet waits for its peek before opening`() {
        assertFalse(stableSheetReadyToOpen(hostHeightPx = 1000f, peekHeightPx = null, waitForPeek = true))
        assertTrue(stableSheetReadyToOpen(hostHeightPx = 1000f, peekHeightPx = 360f, waitForPeek = true))
    }

    @Test
    fun `header collapses above an available peek stop`() {
        for (target in listOf(StableSheetAnchor.Full, StableSheetAnchor.ThreeQuarter)) {
            assertTrue(stableSheetHeaderCollapsed(true, hasPeekAnchor = true, openExpanded = false, target = target))
        }
        assertFalse(
            stableSheetHeaderCollapsed(true, hasPeekAnchor = true, openExpanded = false, target = StableSheetAnchor.Middle),
        )
    }

    @Test
    fun `a peek too tall for a stop collapses the header only at full height`() {
        // A phone in landscape: the header alone fills three quarters, so full height must make room.
        assertTrue(stableSheetHeaderCollapsed(true, hasPeekAnchor = false, openExpanded = false, target = StableSheetAnchor.Full))
        assertFalse(
            stableSheetHeaderCollapsed(true, hasPeekAnchor = false, openExpanded = false, target = StableSheetAnchor.ThreeQuarter),
        )
    }

    @Test
    fun `sheets opened expanded and sheets without a peek keep their header`() {
        assertFalse(stableSheetHeaderCollapsed(true, hasPeekAnchor = false, openExpanded = true, target = StableSheetAnchor.Full))
        assertFalse(stableSheetHeaderCollapsed(false, hasPeekAnchor = true, openExpanded = false, target = StableSheetAnchor.Full))
    }

    @Test
    fun `dragging down past middle from full or three-quarter settles to hidden`() {
        val anchors = stableSheetAnchorOffsets(hostHeightPx = 1000f, peekHeightPx = null)
            .entries
            .map { it.key to it.value }
            .sortedBy { it.second }
        val threshold: (Float) -> Float = { distance -> minOf(distance * 0.28f, 48f) }

        assertEquals(
            StableSheetAnchor.Hidden,
            resolveStableSheetTargetAnchor(
                anchors = anchors,
                currentAnchor = StableSheetAnchor.Full,
                offsetPx = 700f,
                velocityYPxPerSec = 0f,
                velocityThresholdPxPerSec = 96f,
                positionalThreshold = threshold,
            ),
        )
        assertEquals(
            StableSheetAnchor.Hidden,
            resolveStableSheetTargetAnchor(
                anchors = anchors,
                currentAnchor = StableSheetAnchor.ThreeQuarter,
                offsetPx = 850f,
                velocityYPxPerSec = 0f,
                velocityThresholdPxPerSec = 96f,
                positionalThreshold = threshold,
            ),
        )
    }

    @Test
    fun `dragging up past three-quarter from middle settles to full`() {
        val anchors = stableSheetAnchorOffsets(hostHeightPx = 1000f, peekHeightPx = null)
            .entries
            .map { it.key to it.value }
            .sortedBy { it.second }
        val threshold: (Float) -> Float = { distance -> minOf(distance * 0.28f, 48f) }

        assertEquals(
            StableSheetAnchor.Full,
            resolveStableSheetTargetAnchor(
                anchors = anchors,
                currentAnchor = StableSheetAnchor.Middle,
                offsetPx = 50f,
                velocityYPxPerSec = 0f,
                velocityThresholdPxPerSec = 96f,
                positionalThreshold = threshold,
            ),
        )
    }

    @Test
    fun `small drag stays on current anchor while velocity flick advances`() {
        val anchors = stableSheetAnchorOffsets(hostHeightPx = 1000f, peekHeightPx = null)
            .entries
            .map { it.key to it.value }
            .sortedBy { it.second }
        val threshold: (Float) -> Float = { distance -> minOf(distance * 0.28f, 48f) }

        assertEquals(
            StableSheetAnchor.ThreeQuarter,
            resolveStableSheetTargetAnchor(
                anchors = anchors,
                currentAnchor = StableSheetAnchor.ThreeQuarter,
                offsetPx = 270f,
                velocityYPxPerSec = 0f,
                velocityThresholdPxPerSec = 96f,
                positionalThreshold = threshold,
            ),
        )
        assertEquals(
            StableSheetAnchor.Middle,
            resolveStableSheetTargetAnchor(
                anchors = anchors,
                currentAnchor = StableSheetAnchor.ThreeQuarter,
                offsetPx = 270f,
                velocityYPxPerSec = 300f,
                velocityThresholdPxPerSec = 96f,
                positionalThreshold = threshold,
            ),
        )
        assertEquals(
            StableSheetAnchor.ThreeQuarter,
            resolveStableSheetTargetAnchor(
                anchors = anchors,
                currentAnchor = StableSheetAnchor.ThreeQuarter,
                offsetPx = 320f,
                velocityYPxPerSec = -300f,
                velocityThresholdPxPerSec = 96f,
                positionalThreshold = threshold,
            ),
        )
    }
}
