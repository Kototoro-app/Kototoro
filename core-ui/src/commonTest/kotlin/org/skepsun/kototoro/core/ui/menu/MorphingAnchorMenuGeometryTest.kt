package org.skepsun.kototoro.core.ui.menu

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntSize
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MorphingAnchorMenuGeometryTest {

    @Test
    fun topStartAnchorsLeftAndTopInPlace() {
        val anchor = Rect(left = 48f, top = 120f, right = 380f, bottom = 252f)
        val target = MorphingAnchorMenuGeometry.computeTargetRect(
            rootSize = IntSize(1080, 2400),
            anchorBounds = anchor,
            menuSize = IntSize(684, 720),
            alignment = MorphingAnchorAlignment.TopStart,
            edgeInsetPx = 36f,
        )

        assertEquals(48f, target.left)
        assertEquals(120f, target.top)
        assertEquals(732f, target.right)
        assertEquals(840f, target.bottom)
    }

    @Test
    fun topEndAnchorsRightAndTopInPlace() {
        val anchor = Rect(left = 900f, top = 120f, right = 1032f, bottom = 252f)
        val target = MorphingAnchorMenuGeometry.computeTargetRect(
            rootSize = IntSize(1080, 2400),
            anchorBounds = anchor,
            menuSize = IntSize(684, 600),
            alignment = MorphingAnchorAlignment.TopEnd,
            edgeInsetPx = 36f,
        )

        assertEquals(1032f, target.right)
        assertEquals(120f, target.top)
        assertEquals(348f, target.left)
        assertEquals(720f, target.bottom)
    }

    @Test
    fun rtlMirrorsStartAndEndAnchors() {
        val anchor = Rect(left = 500f, top = 100f, right = 632f, bottom = 232f)
        val startInRtl = MorphingAnchorMenuGeometry.computeTargetRect(
            rootSize = IntSize(1080, 2400),
            anchorBounds = anchor,
            menuSize = IntSize(400, 300),
            alignment = MorphingAnchorAlignment.TopStart,
            edgeInsetPx = 36f,
            isRtl = true,
        )
        assertEquals(632f, startInRtl.right)
        assertEquals(232f, startInRtl.left)

        val endInRtl = MorphingAnchorMenuGeometry.computeTargetRect(
            rootSize = IntSize(1080, 2400),
            anchorBounds = anchor,
            menuSize = IntSize(400, 300),
            alignment = MorphingAnchorAlignment.TopEnd,
            edgeInsetPx = 36f,
            isRtl = true,
        )
        assertEquals(500f, endInRtl.left)
        assertEquals(900f, endInRtl.right)
    }

    @Test
    fun narrowPhoneClampsWidthAndKeepsMenuInsideEdgeInsets() {
        val root = IntSize(320, 640)
        val edgeInset = 12f

        val leftAnchor = Rect(left = 8f, top = 24f, right = 140f, bottom = 68f)
        val wideFromLeft = MorphingAnchorMenuGeometry.computeTargetRect(
            rootSize = root,
            anchorBounds = leftAnchor,
            menuSize = IntSize(360, 420),
            alignment = MorphingAnchorAlignment.TopStart,
            edgeInsetPx = edgeInset,
        )
        assertEquals(12f, wideFromLeft.left)
        assertEquals(308f, wideFromLeft.right)
        assertEquals(296f, wideFromLeft.width)

        val rightAnchor = Rect(left = 264f, top = 520f, right = 308f, bottom = 564f)
        val bottomClamped = MorphingAnchorMenuGeometry.computeTargetRect(
            rootSize = root,
            anchorBounds = rightAnchor,
            menuSize = IntSize(260, 300),
            alignment = MorphingAnchorAlignment.TopEnd,
            edgeInsetPx = edgeInset,
        )
        assertEquals(48f, bottomClamped.left)
        assertEquals(308f, bottomClamped.right)
        assertEquals(328f, bottomClamped.top)
        assertEquals(628f, bottomClamped.bottom)
    }

    @Test
    fun openAboveAnchorPinsBottomEdge() {
        val anchor = Rect(left = 40f, top = 700f, right = 180f, bottom = 744f)
        val target = MorphingAnchorMenuGeometry.computeTargetRect(
            rootSize = IntSize(1080, 1000),
            anchorBounds = anchor,
            menuSize = IntSize(300, 240),
            alignment = MorphingAnchorAlignment.TopStart,
            edgeInsetPx = 12f,
            openAboveAnchor = true,
        )
        assertEquals(744f, target.bottom)
        assertEquals(504f, target.top)
    }

    @Test
    fun lerpRectPreservesPinnedAnchorEdgeAndClampsOvershoot() {
        val start = Rect(left = 340f, top = 40f, right = 384f, bottom = 84f)
        val end = Rect(left = 156f, top = 40f, right = 384f, bottom = 300f)

        assertEquals(start, MorphingAnchorMenuGeometry.lerpRect(start, end, 0f))
        assertEquals(start, MorphingAnchorMenuGeometry.lerpRect(start, end, -0.5f))
        assertEquals(end, MorphingAnchorMenuGeometry.lerpRect(start, end, 1f))

        val mid = MorphingAnchorMenuGeometry.lerpRect(start, end, 0.5f)
        assertEquals(248f, mid.left, 0.001f)
        assertEquals(40f, mid.top, 0.001f)
        assertEquals(384f, mid.right, 0.001f)
        assertEquals(192f, mid.bottom, 0.001f)

        val overshoot = MorphingAnchorMenuGeometry.lerpRect(start, end, 1.04f)
        assertEquals(384f, overshoot.right, 0.001f)
        assertEquals(40f, overshoot.top, 0.001f)
        assertTrue(overshoot.width > end.width)
        assertTrue(overshoot.height > end.height)

        val excessive = MorphingAnchorMenuGeometry.lerpRect(start, end, 1.8f)
        assertEquals(overshoot, excessive)
    }

    @Test
    fun progressAndCrossfadeCurvesAreClampedAndMonotonic() {
        assertEquals(0f, MorphingAnchorMenuGeometry.clampSizeProgress(-0.3f))
        assertEquals(MorphingAnchorMenuGeometry.MAX_SIZE_OVERSHOOT, MorphingAnchorMenuGeometry.clampSizeProgress(1.5f))
        assertEquals(0f, MorphingAnchorMenuGeometry.clampVisualProgress(-0.2f))
        assertEquals(1f, MorphingAnchorMenuGeometry.clampVisualProgress(1.04f))

        assertEquals(0f, MorphingAnchorMenuGeometry.computeContentAlpha(0f))
        assertEquals(0f, MorphingAnchorMenuGeometry.computeContentAlpha(0.14f))
        assertTrue(MorphingAnchorMenuGeometry.computeContentAlpha(0.4f) in 0.4f..0.6f)
        assertEquals(1f, MorphingAnchorMenuGeometry.computeContentAlpha(0.65f))
        assertEquals(1f, MorphingAnchorMenuGeometry.computeContentAlpha(1.04f))

        assertEquals(1f, MorphingAnchorMenuGeometry.computeAnchorSnapshotAlpha(0f))
        assertTrue(MorphingAnchorMenuGeometry.computeAnchorSnapshotAlpha(0.14f) in 0.45f..0.55f)
        assertEquals(0f, MorphingAnchorMenuGeometry.computeAnchorSnapshotAlpha(0.28f))
        assertEquals(0f, MorphingAnchorMenuGeometry.computeAnchorSnapshotAlpha(1f))

        assertEquals(1f, MorphingAnchorMenuGeometry.computeContentGlideFraction(0f))
        assertEquals(0f, MorphingAnchorMenuGeometry.computeContentGlideFraction(1f))

        assertTrue(MorphingAnchorMenuGeometry.isRetractComplete(0f))
        assertTrue(MorphingAnchorMenuGeometry.isRetractComplete(0.01f))
        assertFalse(MorphingAnchorMenuGeometry.isRetractComplete(0.02f))
    }
}
