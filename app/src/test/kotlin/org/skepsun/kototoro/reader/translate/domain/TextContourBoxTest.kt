package org.skepsun.kototoro.reader.translate.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class TextContourBoxTest {

    @Test
    fun `an upright box grows on every side`() {
        val corners = box(angle = 0.0).expandedCorners(distance = 5.0)

        assertCorners(listOf(75.0 to 65.0, 75.0 to 35.0, 125.0 to 35.0, 125.0 to 65.0), corners)
    }

    @Test
    fun `a quarter turn swaps width and height`() {
        val corners = box(angle = 90.0).expandedCorners(distance = 5.0)

        assertCorners(listOf(85.0 to 25.0, 115.0 to 25.0, 115.0 to 75.0, 85.0 to 75.0), corners)
    }

    private fun box(angle: Double) =
        TextContourBox(centerX = 100.0, centerY = 50.0, width = 40.0, height = 20.0, angleDegrees = angle, score = 1f)

    private fun assertCorners(expected: List<Pair<Double, Double>>, actual: List<Pair<Double, Double>>) {
        assertEquals(expected.size, actual.size)
        expected.zip(actual).forEach { (want, got) ->
            assertEquals(want.first, got.first, 1e-9)
            assertEquals(want.second, got.second, 1e-9)
        }
    }
}
