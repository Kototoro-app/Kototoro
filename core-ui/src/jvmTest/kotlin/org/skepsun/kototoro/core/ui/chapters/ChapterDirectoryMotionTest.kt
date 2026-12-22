package org.skepsun.kototoro.core.ui.chapters

import androidx.compose.ui.unit.dp
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ChapterDirectoryMotionTest {
    private val band = 110f

    @Test
    fun `the belt is flat outside the band and joins it without a jump`() {
        assertEquals(0f, chapterBeltShift(band, band))
        assertEquals(0f, chapterBeltShift(500f, band))
        assertTrue(chapterBeltShift(band - 1f, band) < 0.01f)
    }

    @Test
    fun `rows only get shorter towards the edge and never fold over`() {
        var belt = -band
        var previousStep = 0f
        for (distance in 109 downTo 0) {
            val next = -distance + chapterBeltShift(distance.toFloat(), band)
            val step = next - belt
            assertTrue(step >= previousStep - 0.001f, "The curve must tighten steadily at $distance")
            assertTrue(step in 0.999f..7f, "A row never folds over at $distance")
            belt = next
            previousStep = step
        }
    }

    @Test
    fun `the overscan supplies exactly the belt the curve uses up`() {
        assertEquals(ChapterBeltOverscan.value, chapterBeltShift(0f, band), 0.01f)
        assertTrue(chapterBeltShift(0f, band, angle = 0.4f) < ChapterBeltOverscan.value)
        assertEquals(0f, chapterBeltShift(0f, band, angle = 0f))
    }

    @Test
    fun `an edge with nothing beyond it stays flat`() {
        assertEquals(0f, chapterBeltEngagement(0f, band))
        assertEquals(0f, chapterBeltEngagement(-300f, band))
        assertEquals(0f, chapterBeltEngagement(Float.NEGATIVE_INFINITY, band))
        assertEquals(1f, chapterBeltEngagement(Float.POSITIVE_INFINITY, band))
        assertEquals(0.5f, chapterBeltEngagement(band / 2, band), 0.001f)
    }

    @Test
    fun `touches can be traced back to the row drawn under them`() {
        fun shape(top: Float, bottom: Float) = ChapterBeltShape(60f, 860f, band, ChapterBeltExtent(top, bottom) { null })
        val middle = shape(Float.NEGATIVE_INFINITY, Float.POSITIVE_INFINITY)
        assertEquals(460f, middle.source(460f))
        assertEquals(60f - chapterBeltShift(0f, band), middle.source(60f), 0.01f)
        assertEquals(860f + chapterBeltShift(0f, band), middle.source(860f), 0.01f)
        val ends = shape(76f, 844f)
        for (y in listOf(60f, 80f, 460f, 840f, 860f)) assertEquals(y, ends.source(y))
    }

    @Test
    fun `the blur is strongest at the edges short and absent at the ends of the list`() {
        fun stops(top: Float, bottom: Float, visibleBottom: Float = 860f, blur: ChapterEdgeBlur = ChapterEdgeBlur(16.dp, 16.dp)) =
            chapterEdgeBlurStops(ChapterBeltShape(60f, visibleBottom, band, ChapterBeltExtent(top, bottom) { null }), 920f, 56f, blur)
        val beyond = Float.POSITIVE_INFINITY
        val middle = stops(-beyond, beyond)!!
        assertEquals(listOf(16.dp, 16.dp, 0.dp, 0.dp, 16.dp, 16.dp), middle.map { it.radius })
        val positions = middle.map { it.fraction * 920f }
        listOf(0f, 60f, 116f, 804f, 860f, 920f).zip(positions) { expected, actual -> assertEquals(expected, actual, 0.01f) }

        assertEquals(0.dp, stops(76f, beyond)!!.first().radius)
        assertEquals(0.dp, stops(-beyond, 844f)!!.last().radius)
        assertNull(stops(76f, 844f))
        assertNull(stops(-beyond, beyond, blur = ChapterEdgeBlur()))
        // A panel that is still rising shows next to nothing of its list.
        assertNull(stops(-beyond, beyond, visibleBottom = 20f))
        val sliver = stops(-beyond, beyond, visibleBottom = 90f)!!.map { it.fraction }
        assertEquals(sliver.sorted(), sliver)
    }

    @Test
    fun `a short panel gets a smaller band`() {
        assertEquals(110f, chapterBeltBand(110f, 800f))
        assertTrue(chapterBeltBand(110f, 300f) in 55f..70f)
        assertTrue(chapterBeltBand(110f, -50f) > 0f)
    }

    @Test
    fun `rows fly in one after another settle without overshoot and all finish in time`() {
        assertEquals(0f, chapterEntranceFraction(0f, 0))
        val middle = (0..4).map { chapterEntranceFraction(300f, it) }
        assertEquals(middle.sortedDescending(), middle)
        assertTrue(middle.first() > middle.last())
        for (row in listOf(-3, 0, 9, 500)) {
            assertEquals(1f, chapterEntranceFraction(CHAPTER_ENTRANCE_TOTAL_MILLIS.toFloat(), row))
        }
        val path = (0..100).map { chapterEntranceEasing(it / 100f) }
        assertEquals(path.sorted(), path)
        assertEquals(0f, path.first())
        assertEquals(1f, path.last())
    }
}
