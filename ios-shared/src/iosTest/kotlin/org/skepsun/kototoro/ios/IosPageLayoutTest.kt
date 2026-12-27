package org.skepsun.kototoro.ios

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class IosPageLayoutTest {
    private fun geometry(left: Int, top: Int, right: Int, bottom: Int) = IosPageLayout.geometry(
        left / 1000.0, top / 1400.0, right / 1000.0, bottom / 1400.0, 1000.0, 1400.0,
    )

    @Test
    fun `narrow neighbours keep their own widths`() {
        val first = assertNotNull(geometry(100, 100, 122, 301))
        val second = assertNotNull(geometry(143, 100, 165, 301))
        assertEquals(22.0, first.background.right - first.background.left, 0.001)
        assertTrue(first.background.right < second.background.left)
        assertTrue(first.text.left > first.background.left && first.text.right < first.background.right)
        assertTrue(first.sample.left < first.background.left)
        assertNull(geometry(100, 100, 100, 301))
        assertNull(geometry(1001, 100, 1050, 301))
    }

    @Test
    fun `fit measures at the size it returns and refuses text too large at 4pt`() {
        val measured = mutableListOf<Double>()
        val fit = assertNotNull(
            IosPageLayout.fitHorizontalFontSize(20.24, 193.0, 4.0, 20.0) { size ->
                measured += size
                IosTextMeasurement(20.24, size * 12)
            },
        )
        assertTrue(fit.fontSize > 16.0 && fit.fontSize * 12 <= 193.0)
        assertEquals(measured.last(), fit.fontSize)
        assertEquals(20.24, fit.width)
        assertEquals(fit.fontSize * 12, fit.height)
        assertNull(IosPageLayout.fitHorizontalFontSize(20.24, 193.0, 4.0, 20.0) { IosTextMeasurement(20.0, it * 60) })
        assertNull(IosPageLayout.fitHorizontalFontSize(20.24, 3.0, 4.0, 3.0) { IosTextMeasurement(1.0, 1.0) })
    }

    @Test
    fun `sparse overlap returns the original index to drop`() {
        val sparse = IosSparseOverlapBox(
            7, IosLayoutRect(0.0, 0.0, 300.0, 300.0), IosLayoutRect(100.0, 130.0, 200.0, 170.0),
        )
        val full = IosSparseOverlapBox(
            3, IosLayoutRect(90.0, 100.0, 210.0, 200.0), IosLayoutRect(95.0, 105.0, 205.0, 195.0),
        )
        assertEquals(listOf(7), IosPageLayout.suppressSparseOverlaps(listOf(full, sparse)))
    }
}
