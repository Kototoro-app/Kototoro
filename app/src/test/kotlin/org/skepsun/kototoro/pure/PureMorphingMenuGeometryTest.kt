package org.skepsun.kototoro.pure

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntSize
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.ui.menu.MorphingAnchorAlignment
import org.skepsun.kototoro.core.ui.menu.MorphingAnchorMenuGeometry

class PureMorphingMenuGeometryTest {

    @Test
    fun `top-left Pure site switcher expands in place from anchor top-left`() {
        val pillAnchor = Rect(left = 48f, top = 112f, right = 390f, bottom = 244f)
        val target = MorphingAnchorMenuGeometry.computeTargetRect(
            rootSize = IntSize(1080, 2400),
            anchorBounds = pillAnchor,
            menuSize = IntSize(684, 780),
            alignment = MorphingAnchorAlignment.TopStart,
            edgeInsetPx = 36f,
        )

        assertEquals(pillAnchor.left, target.left, 0.001f)
        assertEquals(pillAnchor.top, target.top, 0.001f)
        assertEquals(684f, target.width, 0.001f)
        assertEquals(780f, target.height, 0.001f)
    }

    @Test
    fun `top-right Pure overflow button expands in place from anchor top-right`() {
        val moreAnchor = Rect(left = 900f, top = 112f, right = 1032f, bottom = 244f)
        val target = MorphingAnchorMenuGeometry.computeTargetRect(
            rootSize = IntSize(1080, 2400),
            anchorBounds = moreAnchor,
            menuSize = IntSize(684, 620),
            alignment = MorphingAnchorAlignment.TopEnd,
            edgeInsetPx = 36f,
        )

        assertEquals(moreAnchor.right, target.right, 0.001f)
        assertEquals(moreAnchor.top, target.top, 0.001f)
        assertEquals(1032f - 684f, target.left, 0.001f)
        assertEquals(620f, target.height, 0.001f)
    }

    @Test
    fun `narrow screen clamps morph target inside horizontal and vertical insets`() {
        val narrowRoot = IntSize(360, 640)
        val rightAnchor = Rect(left = 304f, top = 40f, right = 348f, bottom = 84f)
        val clamped = MorphingAnchorMenuGeometry.computeTargetRect(
            rootSize = narrowRoot,
            anchorBounds = rightAnchor,
            menuSize = IntSize(400, 700),
            alignment = MorphingAnchorAlignment.TopEnd,
            edgeInsetPx = 12f,
        )

        assertEquals(12f, clamped.left, 0.001f)
        assertEquals(348f, clamped.right, 0.001f)
        assertEquals(336f, clamped.width, 0.001f)
        assertEquals(12f, clamped.top, 0.001f)
        assertEquals(628f, clamped.bottom, 0.001f)
        assertEquals(616f, clamped.height, 0.001f)
    }

    @Test
    fun `lerpRect clamps progress and preserves mild expressive spring overshoot`() {
        val start = Rect(left = 300f, top = 40f, right = 344f, bottom = 84f)
        val end = Rect(left = 116f, top = 40f, right = 344f, bottom = 340f)

        val atStart = MorphingAnchorMenuGeometry.lerpRect(start, end, -0.25f)
        assertEquals(start, atStart)

        val atHalf = MorphingAnchorMenuGeometry.lerpRect(start, end, 0.5f)
        assertEquals(208f, atHalf.left, 0.001f)
        assertEquals(40f, atHalf.top, 0.001f)
        assertEquals(344f, atHalf.right, 0.001f)
        assertEquals(212f, atHalf.bottom, 0.001f)

        val atOvershoot = MorphingAnchorMenuGeometry.lerpRect(start, end, 1.04f)
        val atExcessive = MorphingAnchorMenuGeometry.lerpRect(start, end, 1.50f)
        assertEquals(atOvershoot, atExcessive)
        assertEquals(344f, atOvershoot.right, 0.001f)
        assertEquals(40f, atOvershoot.top, 0.001f)
        assertTrue(atOvershoot.width > end.width)
        assertTrue(atOvershoot.height > end.height)
    }

    @Test
    fun `visual progress and retract threshold behave cleanly`() {
        assertEquals(0f, MorphingAnchorMenuGeometry.clampVisualProgress(-0.1f), 0.001f)
        assertEquals(1f, MorphingAnchorMenuGeometry.clampVisualProgress(1.04f), 0.001f)
        assertEquals(0f, MorphingAnchorMenuGeometry.computeContentAlpha(0.10f), 0.001f)
        assertEquals(1f, MorphingAnchorMenuGeometry.computeContentAlpha(0.70f), 0.001f)
        assertEquals(1f, MorphingAnchorMenuGeometry.computeAnchorSnapshotAlpha(0f), 0.001f)
        assertEquals(0f, MorphingAnchorMenuGeometry.computeAnchorSnapshotAlpha(0.30f), 0.001f)
        assertTrue(MorphingAnchorMenuGeometry.isRetractComplete(0.01f))
        assertFalse(MorphingAnchorMenuGeometry.isRetractComplete(0.02f))
    }
}
