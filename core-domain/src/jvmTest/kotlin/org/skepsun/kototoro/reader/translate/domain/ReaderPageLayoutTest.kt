package org.skepsun.kototoro.reader.translate.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.ceil
import kotlin.math.max

class ReaderPageLayoutTest {
    private val pageWidth = 1000.0
    private val pageHeight = 1400.0

    private fun rect(left: Int, top: Int, right: Int, bottom: Int) =
        TextRect(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat())

    private fun geometry(left: Double, top: Double, right: Double, bottom: Double) = ReaderPageLayout.overlayGeometry(
        left / pageWidth, top / pageHeight, right / pageWidth, bottom / pageHeight, pageWidth, pageHeight,
    )

    private fun assertRect(expected: TextRect, actual: TextRect) {
        assertEquals(expected.left, actual.left, 0.001f)
        assertEquals(expected.top, actual.top, 0.001f)
        assertEquals(expected.right, actual.right, 0.001f)
        assertEquals(expected.bottom, actual.bottom, 0.001f)
    }

    /** Square glyphs wrapped by character, one line being 1.2 sizes high. */
    private fun measure(text: String, width: Float): (Float) -> ReaderTextMeasurement = { size ->
        val perLine = max(1, (width / size).toInt())
        val lines = ceil(text.length / perLine.toFloat())
        ReaderTextMeasurement(width = minOf(perLine, text.length) * size, height = lines * size * 1.2f)
    }

    /** The search as iOS runs it. */
    private fun fitOverlay(text: String, area: TextRect, maximum: Float) = ReaderPageLayout.fitHorizontalFontSize(
        width = area.width,
        height = area.height,
        minimumFontSize = 4f,
        maximumFontSize = maximum,
        binarySearchSteps = 12,
        measure = measure(text, area.width),
    )

    @Test
    fun `narrow neighbours 21 apart keep to their own blocks`() {
        val first = geometry(100.0, 100.0, 122.0, 301.0)!!
        val second = geometry(143.0, 100.0, 165.0, 301.0)!!

        assertRect(rect(100, 100, 122, 301), first.background)
        assertRect(rect(143, 100, 165, 301), second.background)
        assertEquals(0f, ReaderPageLayout.overlapArea(first.background, second.background))
        for (block in listOf(first, second)) {
            assertTrue(ReaderPageLayout.contains(block.background, block.text))
            val maximum = ReaderPageLayout.maximumBlockFontSize(block.text.height, 0.022f, true, 1000f, 1400f)
            val fit = fitOverlay("窄框里的译文", block.text, maximum)
            assertTrue(fit.fits)
            assertTrue(fit.width <= block.text.width && fit.height <= block.text.height)
        }
        val kept = ReaderBubbleOverlap.suppressSparseOverlaps(
            listOf(
                ReaderBubbleOverlapBox(0, first.background, first.text),
                ReaderBubbleOverlapBox(1, second.background, second.text),
            ),
        )
        assertEquals(listOf(0, 1), kept.keptIndices)
    }

    @Test
    fun `text shrinks to fit and is refused once 4pt is too large`() {
        val area = geometry(100.0, 100.0, 122.0, 301.0)!!.text
        val fits = fitOverlay("字".repeat(120), area, 20f)
        assertTrue(fits.fits)
        assertTrue(fits.fontSize in 4f..20f)
        assertTrue(fits.height <= area.height)

        val refused = fitOverlay("字".repeat(400), area, 20f)
        assertFalse(refused.fits)
        assertEquals(4f, refused.fontSize)
    }

    @Test
    fun `a box lower than the smallest font is refused without measuring`() {
        val area = geometry(100.0, 100.0, 200.0, 103.0)!!.text
        val maximum = ReaderPageLayout.maximumBlockFontSize(area.height, 0.02f, false, 1000f, 1400f)
        val fit = ReaderPageLayout.fitHorizontalFontSize(
            width = area.width, height = area.height, minimumFontSize = 4f, maximumFontSize = maximum,
            binarySearchSteps = 12, measure = { error("must not measure") },
        )
        assertFalse(fit.fits)
    }

    @Test
    fun `text too wide or with an invalid measurement is refused`() {
        fun fit(measurement: ReaderTextMeasurement) = ReaderPageLayout.fitHorizontalFontSize(
            width = 20f, height = 100f, minimumFontSize = 4f, maximumFontSize = 12f, binarySearchSteps = 12,
        ) { measurement }.fits
        assertTrue(fit(ReaderTextMeasurement(20f, 100f)))
        assertFalse(fit(ReaderTextMeasurement(20.1f, 10f)))
        assertFalse(fit(ReaderTextMeasurement(10f, 100.1f)))
        assertFalse(fit(ReaderTextMeasurement(Float.NaN, 10f)))
        assertFalse(fit(ReaderTextMeasurement(0f, 0f)))
    }

    @Test
    fun `binary search and stepping agree within a step`() {
        val area = TextRect(0f, 0f, 200f, 60f)
        val text = "字".repeat(30)
        val searched = fitOverlay(text, area, 40f)
        val stepped = ReaderPageLayout.fitHorizontalFontSize(
            width = 200f, height = 60f, minimumFontSize = 4f, maximumFontSize = 40f, step = 1f,
            measure = measure(text, 200f),
        )
        assertTrue(searched.fits && stepped.fits)
        assertEquals(stepped.fontSize, searched.fontSize, 1f)
    }

    @Test
    fun `horizontal block keeps proportional margins and samples outside`() {
        val block = geometry(200.0, 300.0, 400.0, 350.0)!!
        assertRect(rect(200, 300, 400, 350), block.background)
        assertRect(rect(208, 302, 392, 348), block.text)
        assertRect(rect(190, 297, 410, 353), block.sample)
    }

    @Test
    fun `block over the page edge is cut to the page`() {
        val corner = geometry(-20.0, -10.0, 80.0, 40.0)!!
        assertRect(rect(0, 0, 80, 40), corner.background)
        assertTrue(ReaderPageLayout.contains(corner.background, corner.text))
        assertRect(rect(950, 1350, 1000, 1400), geometry(950.0, 1350.0, 1100.0, 1500.0)!!.background)
    }

    @Test
    fun `empty inverted outside and invalid blocks have no geometry`() {
        assertNull(geometry(100.0, 100.0, 100.0, 200.0))
        assertNull(geometry(100.0, 100.0, 200.0, 100.0))
        assertNull(geometry(200.0, 100.0, 100.0, 200.0))
        assertNull(geometry(-50.0, 100.0, 0.0, 200.0))
        assertNull(geometry(1000.0, 100.0, 1100.0, 200.0))
        assertNull(geometry(Double.NaN, 100.0, 200.0, 200.0))
        assertNull(geometry(0.0, 0.0, Double.POSITIVE_INFINITY, 200.0))
        assertNull(ReaderPageLayout.overlayGeometry(0.0, 0.0, 1.0, 1.0, 0.0, 100.0))
    }

    @Test
    fun `source lettering caps the font by its own axis`() {
        fun maximum(lineSize: Float, vertical: Boolean, height: Float = 500f) =
            ReaderPageLayout.maximumBlockFontSize(height, lineSize, vertical, 1000f, 1400f)
        assertEquals(19f, maximum(0.02f, vertical = true), 0.001f)
        assertEquals(26.6f, maximum(0.02f, vertical = false), 0.001f)
        assertEquals(28.5f, maximum(0f, vertical = false), 0.001f)
        assertEquals(6f, maximum(0.001f, vertical = true), 0.001f)
        assertEquals(12f, maximum(0.02f, vertical = false, height = 12f), 0.001f)
    }

    @Test
    fun `vertical direction needs the preference a usable box and stackable text`() {
        fun direction(preferred: Boolean, text: String, box: TextRect = rect(0, 0, 22, 201)) =
            ReaderPageLayout.preferredLayoutDirection(preferred, box, text)
        assertEquals(ReaderLayoutDirection.HORIZONTAL, direction(false, "译文"))
        assertEquals(ReaderLayoutDirection.VERTICAL, direction(true, "译文"))
        assertEquals(ReaderLayoutDirection.HORIZONTAL, direction(true, "مرحبا"))
        assertEquals(ReaderLayoutDirection.HORIZONTAL, direction(true, " \n "))
        assertEquals(ReaderLayoutDirection.HORIZONTAL, direction(true, "译文", rect(5, 5, 5, 50)))
    }

    @Test
    fun `joining letters are those Java calls right to left Arabic`() {
        val differing = (Char.MIN_VALUE..Char.MAX_VALUE).filter { ch ->
            Character.isDefined(ch) && ReaderPageLayout.containsArabicScript(ch.toString()) !=
                (Character.getDirectionality(ch) == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC)
        }
        assertEquals(emptyList<Char>(), differing)
    }

    @Test
    fun `vertical fit fills columns and reports what does not fit`() {
        fun fit(count: Int) = ReaderPageLayout.fitVerticalText(
            glyphs = List(count) { "字" }, width = 22, height = 201, initialTextSize = 18f, minTextSize = 6f,
            maxTextSize = 18f, cellSizeFor = { ReaderPageLayout.verticalCellSize(it, it) },
        )!!
        val short = fit(8)
        assertTrue(short.fits)
        assertTrue(short.requiredWidth <= 22 && short.requiredHeight <= 201)
        val long = fit(500)
        assertFalse(long.fits)
        assertEquals(6f, long.textSize)
        assertTrue(long.overflow > 0)
    }

    @Test
    fun `surrogate pairs stay one glyph`() {
        assertEquals(listOf("a", "😀", "字"), ReaderPageLayout.textToGlyphs(" a😀\n字\r"))
    }
}
