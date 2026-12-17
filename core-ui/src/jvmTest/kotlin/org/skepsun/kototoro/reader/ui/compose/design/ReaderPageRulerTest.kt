package org.skepsun.kototoro.reader.ui.compose.design

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs

class ReaderPageRulerTest {
    private fun layout(page: Int, width: Float) = readerRulerLayout(
        page = page - 1,
        lastPage = 1999,
        halfWidth = width / 2f,
        lensRadius = minOf(width * 0.39f, 92f),
    )

    @Test
    fun `long labels get space instead of being squeezed into a fixed number of slots`() {
        val short = layout(9, 284f)
        val long = layout(125, 284f)
        assertEquals(1f, long.getValue(124).scale)
        assertEquals(0f, long.getValue(124).x)
        assertTrue(short.values.count { it.reveal > 0f } > long.values.count { it.reveal > 0f })
        assertEquals(1f, long.getValue(123).reveal)
        assertEquals(0f, long.getValue(122).reveal)
        val narrow = layout(125, 176f)
        assertTrue(narrow.getValue(125).reveal in 0.01f..0.99f)
    }

    @Test
    fun `every graduation keeps a gap at digit boundaries and window sizes`() {
        for (width in listOf(150f, 192f, 232f, 284f, 384f)) {
            for (page in listOf(1, 9, 10, 13, 99, 100, 125, 999, 1000, 2000)) {
                var edge = Float.NEGATIVE_INFINITY
                for ((index, mark) in layout(page, width).toSortedMap()) {
                    assertTrue(index in 0..1999)
                    assertTrue(mark.x - mark.halfWidth > edge + 4f, "page=$page width=$width index=$index")
                    edge = mark.x + mark.halfWidth
                }
            }
        }
    }

    @Test
    fun `outer gaps compress monotonically with the cylinder on 11-15`() {
        val marks = layout(13, 284f)
        val m11 = marks.getValue(10)
        val m12 = marks.getValue(11)
        val m13 = marks.getValue(12)
        val m14 = marks.getValue(13)
        val m15 = marks.getValue(14)
        for (m in listOf(m11, m12, m13, m14, m15)) {
            assertEquals(1f, m.reveal, "All five labels 11..15 should be fully revealed")
        }
        val innerLeftGap = (m13.x - m13.halfWidth) - (m12.x + m12.halfWidth)
        val outerLeftGap = (m12.x - m12.halfWidth) - (m11.x + m11.halfWidth)
        val innerRightGap = (m14.x - m14.halfWidth) - (m13.x + m13.halfWidth)
        val outerRightGap = (m15.x - m15.halfWidth) - (m14.x + m14.halfWidth)
        assertTrue(innerLeftGap > outerLeftGap, "Expected outer left gap ($outerLeftGap) < inner ($innerLeftGap)")
        assertTrue(innerRightGap > outerRightGap, "Expected outer right gap ($outerRightGap) < inner ($innerRightGap)")
        assertTrue(abs(innerLeftGap - innerRightGap) < 0.5f, "Inner gaps should match symmetrically")
        assertTrue(abs(outerLeftGap - outerRightGap) < 1.0f, "Outer gaps should match symmetrically")
    }

    @Test
    fun `phone width digit transitions avoid partially clipped resting rim ghosts`() {
        for (page in listOf(9, 10, 11, 13, 34, 78, 99, 100, 125)) {
            val marks = layout(page, 284f)
            assertTrue(
                marks.values.all { it.reveal == 0f || it.reveal == 1f },
                "Unexpected partial resting reveal on page $page: $marks",
            )
        }
    }

    @Test
    fun `cylindrical optics have monotonic slope without flattening at outer neighbors`() {
        val lensRadius = 92f
        val center = evaluateRulerOptics(0f, lensRadius)
        assertEquals(1f, center.scaleY, 1e-4f)
        assertEquals(0f, center.perspectivePerDp, 1e-6f)
        assertEquals(1f, center.alpha, 1e-4f)

        val inner = evaluateRulerOptics(-40f, lensRadius)
        val mid = evaluateRulerOptics(-56f, lensRadius)
        val outer = evaluateRulerOptics(-72f, lensRadius)
        assertTrue(center.scaleY > inner.scaleY && inner.scaleY > mid.scaleY && mid.scaleY > outer.scaleY)
        assertTrue(center.alpha > inner.alpha && inner.alpha > mid.alpha && mid.alpha > outer.alpha)
        // Visual contour slope |perspectivePerDp * scaleY| must keep curving rather than flattening out at 11/15.
        val innerVisualSlope = abs(inner.perspectivePerDp) * inner.scaleY
        val outerVisualSlope = abs(outer.perspectivePerDp) * outer.scaleY
        assertTrue(
            outerVisualSlope > innerVisualSlope,
            "Outer slope ($outerVisualSlope) must exceed inner slope ($innerVisualSlope) for continuous curvature",
        )

        val rightMid = evaluateRulerOptics(+56f, lensRadius)
        assertEquals(mid.scaleY, rightMid.scaleY, 1e-5f)
        assertEquals(mid.scaleX, rightMid.scaleX, 1e-5f)
        assertEquals(mid.alpha, rightMid.alpha, 1e-5f)
        assertEquals(-mid.perspectivePerDp, rightMid.perspectivePerDp, 1e-5f)

        for (x in listOf(0f, 20f, 40f, 60f, 80f, 90f)) {
            val o = evaluateRulerOptics(x, lensRadius)
            assertTrue(o.scaleX / o.scaleY >= 0.70f, "Aspect ratio squeezed at x=$x: ${o.scaleX / o.scaleY}")
        }

        val shrunk = evaluateRulerOptics(0f, lensRadius, fitScale = 0.75f)
        assertEquals(0.75f, shrunk.scaleY, 1e-4f)
        assertEquals(center.scaleX / center.scaleY, shrunk.scaleX / shrunk.scaleY, 1e-4f)
    }
}
