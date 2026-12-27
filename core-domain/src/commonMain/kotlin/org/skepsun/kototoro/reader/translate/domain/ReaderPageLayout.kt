package org.skepsun.kototoro.reader.translate.domain

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Where a translation covering its own source block goes, in page units. */
data class ReaderOverlayGeometry(
    /** The painted area: the source block within the page, never more. */
    val background: TextRect,
    /** The area text may use, inside [background]. */
    val text: TextRect,
    /** The outline paper color is read from. It may reach past the block, as nothing is painted there. */
    val sample: TextRect,
)

data class ReaderTextMeasurement(
    val width: Float,
    val height: Float,
)

data class ReaderTextFontFit(
    val fontSize: Float,
    val width: Float,
    val height: Float,
    val fits: Boolean,
)

enum class ReaderLayoutDirection {
    HORIZONTAL,
    VERTICAL,
}

data class ReaderVerticalGlyphFit(
    val glyphs: List<String>,
    val textSize: Float,
    val cellSize: Int,
    val rowCapacity: Int,
    val requiredWidth: Int,
    val requiredHeight: Int,
    val overflow: Int,
    val truncated: Boolean,
) {
    val fits: Boolean get() = overflow == 0 && !truncated
}

/**
 * Shared page and text-box layout decisions. Platforms supply only native measurements and pixel/dp constants;
 * geometry, insets, preferred direction, font-size search and vertical glyph fitting live here.
 */
object ReaderPageLayout {
    private const val OVERLAY_PADDING_FRACTION = 0.04f
    private const val OVERLAY_SAMPLE_FRACTION = 0.05f
    private const val OVERLAY_SAMPLE_MIN_MARGIN = 3f

    private val ARABIC_LETTERS = listOf(
        '\u0608'..'\u0608', '\u060B'..'\u060B', '\u060D'..'\u060D', '\u061B'..'\u064A', '\u066D'..'\u066F',
        '\u0671'..'\u06D5', '\u06E5'..'\u06E6', '\u06EE'..'\u06EF', '\u06FA'..'\u070D', '\u070F'..'\u0710',
        '\u0712'..'\u072F', '\u074D'..'\u07A5', '\u07B1'..'\u07B1', '\u0860'..'\u086A', '\u0870'..'\u088E',
        '\u08A0'..'\u08C9', '\uFB50'..'\uFBC2', '\uFBD3'..'\uFD3D', '\uFD50'..'\uFD8F', '\uFD92'..'\uFDC7',
        '\uFDF0'..'\uFDFC', '\uFE70'..'\uFE74', '\uFE76'..'\uFEFC',
    )

    fun intersectWithPage(rect: TextRect, pageWidth: Float, pageHeight: Float): TextRect? {
        if (!rect.left.isFinite() || !rect.top.isFinite() || !rect.right.isFinite() || !rect.bottom.isFinite()) {
            return null
        }
        if (!pageWidth.isFinite() || !pageHeight.isFinite() || pageWidth <= 0f || pageHeight <= 0f) return null
        val left = max(rect.left, 0f)
        val top = max(rect.top, 0f)
        val right = min(rect.right, pageWidth)
        val bottom = min(rect.bottom, pageHeight)
        if (right - left <= 0f || bottom - top <= 0f) return null
        return TextRect(left, top, right, bottom)
    }

    /**
     * Geometry of a translation painted over its own block, whose [left]..[bottom] are fractions of the page. Null
     * when the block is empty, invalid or outside the page.
     */
    fun overlayGeometry(
        left: Double,
        top: Double,
        right: Double,
        bottom: Double,
        pageWidth: Double,
        pageHeight: Double,
    ): ReaderOverlayGeometry? {
        val block = TextRect(
            left = (left * pageWidth).toFloat(),
            top = (top * pageHeight).toFloat(),
            right = (right * pageWidth).toFloat(),
            bottom = (bottom * pageHeight).toFloat(),
        )
        val background = intersectWithPage(block, pageWidth.toFloat(), pageHeight.toFloat()) ?: return null
        val text = inset(
            background,
            horizontal = background.width * OVERLAY_PADDING_FRACTION,
            vertical = background.height * OVERLAY_PADDING_FRACTION,
        ) ?: return null
        return ReaderOverlayGeometry(
            background = background,
            text = text,
            sample = expand(
                block,
                horizontal = max(OVERLAY_SAMPLE_MIN_MARGIN, block.width * OVERLAY_SAMPLE_FRACTION),
                vertical = max(OVERLAY_SAMPLE_MIN_MARGIN, block.height * OVERLAY_SAMPLE_FRACTION),
            ),
        )
    }

    fun inset(rect: TextRect, horizontal: Float, vertical: Float = horizontal): TextRect? {
        if (!rect.isUsable) return null
        return TextRect(rect.left + horizontal, rect.top + vertical, rect.right - horizontal, rect.bottom - vertical)
            .takeIf { it.isUsable }
    }

    fun expand(
        rect: TextRect,
        horizontal: Float,
        vertical: Float = horizontal,
    ): TextRect {
        return TextRect(rect.left - horizontal, rect.top - vertical, rect.right + horizontal, rect.bottom + vertical)
    }

    fun rectArea(rect: TextRect): Float {
        return rect.width.coerceAtLeast(1f) * rect.height.coerceAtLeast(1f)
    }

    fun overlapArea(a: TextRect, b: TextRect): Float {
        val left = max(a.left, b.left)
        val top = max(a.top, b.top)
        val right = min(a.right, b.right)
        val bottom = min(a.bottom, b.bottom)
        if (right <= left || bottom <= top) return 0f
        return (right - left) * (bottom - top)
    }

    fun contains(outer: TextRect, inner: TextRect): Boolean {
        return outer.width > 0f && outer.height > 0f &&
            outer.left <= inner.left && outer.top <= inner.top &&
            outer.right >= inner.right && outer.bottom >= inner.bottom
    }

    /** Whether [text] has a letter of a joining script (Java's RIGHT_TO_LEFT_ARABIC), which must stay a shaped run. */
    fun containsArabicScript(text: String): Boolean = text.any { ch -> ARABIC_LETTERS.any { ch in it } }

    /** Vertical only when the caller prefers it and the text can be stacked glyph by glyph in a usable box. */
    fun preferredLayoutDirection(verticalPreferred: Boolean, box: TextRect, text: String): ReaderLayoutDirection {
        val vertical = verticalPreferred && box.isUsable && textToGlyphs(text).isNotEmpty() &&
            !containsArabicScript(text)
        return if (vertical) ReaderLayoutDirection.VERTICAL else ReaderLayoutDirection.HORIZONTAL
    }

    fun horizontalInitialFontSize(
        text: String,
        width: Float,
        height: Float,
        minFontSize: Float,
        maxInitialFontSize: Float,
        widthRatio: Float = 0.58f,
        heightRatio: Float = 0.42f,
        areaFactor: Double = 0.45,
    ): Float {
        val len = text.filterNot { it.isWhitespace() }.length.coerceAtLeast(1)
        val areaBasedSize = sqrt(width.toDouble() * height.toDouble() * areaFactor / len.toDouble()).toFloat()
        val dimBound = min(height * heightRatio, width * widthRatio)
        return min(maxInitialFontSize, min(areaBasedSize, dimBound)).coerceAtLeast(minFontSize)
    }

    fun horizontalMaxFontSize(
        width: Float,
        height: Float,
        minFontSize: Float,
        maxFontSize: Float,
        widthRatio: Float = 0.82f,
        heightRatio: Float = 0.82f,
    ): Float {
        return min(maxFontSize, min(height * heightRatio, width * widthRatio)).coerceAtLeast(minFontSize)
    }

    fun verticalMaxFontSize(
        width: Float,
        height: Float,
        minFontSize: Float,
        maxFontSize: Float,
        widthRatio: Float = 0.82f,
        heightRatio: Float = 0.48f,
    ): Float {
        return min(maxFontSize, min(height * heightRatio, width * widthRatio)).coerceAtLeast(minFontSize)
    }

    fun blockLetterFontSize(
        lineSize: Float,
        vertical: Boolean,
        pageWidth: Float,
        pageHeight: Float,
        fallbackFraction: Float = 0.03f,
    ): Float {
        return if (lineSize.isFinite() && lineSize > 0f) {
            lineSize * (if (vertical) pageWidth else pageHeight)
        } else {
            pageWidth * fallbackFraction
        }
    }

    fun maximumBlockFontSize(
        contentHeight: Float,
        lineSize: Float,
        vertical: Boolean,
        pageWidth: Float,
        pageHeight: Float,
        minimumFontSize: Float = 6f,
        capScale: Float = 0.95f,
    ): Float {
        val letter = blockLetterFontSize(lineSize, vertical, pageWidth, pageHeight)
        return min(contentHeight, max(minimumFontSize, letter * capScale))
    }

    /**
     * Finds the largest font size in [minimumFontSize, maximumFontSize] whose native measurement fits the box.
     * The platform supplies [measure]; when [binarySearchSteps] is positive it uses iOS's binary search, otherwise
     * it walks down in [step] increments like Android. A result with [ReaderTextFontFit.fits] false records the
     * measurement at the minimum size so the caller can either ellipsize (Android) or keep the original (iOS).
     */
    fun fitHorizontalFontSize(
        width: Float,
        height: Float,
        minimumFontSize: Float,
        maximumFontSize: Float,
        widthTolerance: Float = 0f,
        heightTolerance: Float = 0f,
        step: Float = 1f,
        binarySearchSteps: Int = 0,
        measure: (Float) -> ReaderTextMeasurement,
    ): ReaderTextFontFit {
        if (!width.isFinite() || !height.isFinite() || width <= 0f || height <= 0f ||
            !minimumFontSize.isFinite() || !maximumFontSize.isFinite() ||
            minimumFontSize < 0f || maximumFontSize < minimumFontSize
        ) {
            return ReaderTextFontFit(
                fontSize = minimumFontSize.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f,
                width = 0f,
                height = 0f,
                fits = false,
            )
        }
        val widthLimit = width + widthTolerance.takeIf { it.isFinite() }?.coerceAtLeast(0f).orZero()
        val heightLimit = height + heightTolerance.takeIf { it.isFinite() }?.coerceAtLeast(0f).orZero()
        fun fits(measurement: ReaderTextMeasurement): Boolean {
            return measurement.width.isFinite() && measurement.height.isFinite() &&
                measurement.width > 0f && measurement.height > 0f &&
                measurement.width <= widthLimit && measurement.height <= heightLimit
        }
        val maxMeasurement = measure(maximumFontSize)
        if (fits(maxMeasurement)) {
            return ReaderTextFontFit(maximumFontSize, maxMeasurement.width, maxMeasurement.height, true)
        }
        if (binarySearchSteps > 0) {
            val minMeasurement = measure(minimumFontSize)
            if (!fits(minMeasurement)) {
                return ReaderTextFontFit(minimumFontSize, minMeasurement.width, minMeasurement.height, false)
            }
            var low = minimumFontSize
            var high = maximumFontSize
            var lowMeasurement = minMeasurement
            repeat(binarySearchSteps) {
                val middle = (low + high) / 2f
                val middleMeasurement = measure(middle)
                if (fits(middleMeasurement)) {
                    low = middle
                    lowMeasurement = middleMeasurement
                } else {
                    high = middle
                }
            }
            return ReaderTextFontFit(low, lowMeasurement.width, lowMeasurement.height, true)
        }
        val safeStep = step.takeIf { it.isFinite() && it > 0f } ?: 1f
        var size = maximumFontSize
        var measurement = maxMeasurement
        while (size > minimumFontSize) {
            val next = (size - safeStep).coerceAtLeast(minimumFontSize)
            size = if (next >= size) minimumFontSize else next
            measurement = measure(size)
            if (fits(measurement)) {
                return ReaderTextFontFit(size, measurement.width, measurement.height, true)
            }
        }
        return ReaderTextFontFit(size, measurement.width, measurement.height, false)
    }

    fun textToGlyphs(text: String): List<String> {
        val cleaned = text.replace("\r", "").replace("\n", "").trim()
        if (cleaned.isBlank()) return emptyList()
        val result = ArrayList<String>(cleaned.length)
        var index = 0
        while (index < cleaned.length) {
            val ch = cleaned[index]
            if (ch in '\uD800'..'\uDBFF' && index + 1 < cleaned.length && cleaned[index + 1] in '\uDC00'..'\uDFFF') {
                result.add(cleaned.substring(index, index + 2))
                index += 2
            } else {
                result.add(ch.toString())
                index++
            }
        }
        return result
    }

    fun verticalCellSize(fontSize: Float, maxGlyphWidth: Float): Int {
        val sideBearingPadding = max(2f, fontSize * 0.16f)
        return ceil(max(fontSize * 1.18f, maxGlyphWidth + sideBearingPadding).toDouble())
            .toInt()
            .coerceAtLeast(1)
    }

    fun verticalUsedWidth(glyphCount: Int, rowCapacity: Int, cellSize: Int): Int {
        val columns = ceil(glyphCount / rowCapacity.coerceAtLeast(1).toDouble()).toInt().coerceAtLeast(1)
        return columns * cellSize.coerceAtLeast(1)
    }

    fun verticalUsedHeight(glyphCount: Int, rowCapacity: Int, cellSize: Int): Int {
        val rows = min(rowCapacity.coerceAtLeast(1), glyphCount).coerceAtLeast(1)
        return rows * cellSize.coerceAtLeast(1)
    }

    fun fitVerticalText(
        glyphs: List<String>,
        width: Int,
        height: Int,
        initialTextSize: Float,
        minTextSize: Float,
        maxTextSize: Float,
        cellSizeFor: (Float) -> Int,
    ): ReaderVerticalGlyphFit? {
        if (glyphs.isEmpty()) return null
        val safeWidth = width.coerceAtLeast(1)
        val safeHeight = height.coerceAtLeast(1)
        val minimum = minTextSize.coerceAtLeast(0.1f)
        val maximum = max(maxTextSize, minimum)
        var textSize = initialTextSize.coerceIn(minimum, maximum)
        while (textSize >= minimum) {
            val cell = cellSizeFor(textSize).coerceAtLeast(1)
            val rows = max(1, safeHeight / cell)
            val columnsMax = max(1, safeWidth / cell)
            val columnsNeeded = ceil(glyphs.size / rows.toDouble()).toInt().coerceAtLeast(1)
            if (columnsNeeded <= columnsMax) {
                return ReaderVerticalGlyphFit(
                    glyphs = glyphs,
                    textSize = textSize,
                    cellSize = cell,
                    rowCapacity = rows,
                    requiredWidth = columnsNeeded * cell,
                    requiredHeight = min(rows, glyphs.size).coerceAtLeast(1) * cell,
                    overflow = 0,
                    truncated = false,
                )
            }
            if (textSize <= minimum) break
            val next = max(minimum, textSize - 1f)
            if (next >= textSize) break
            textSize = next
        }
        val minCell = cellSizeFor(minimum).coerceAtLeast(1)
        val minRows = max(1, safeHeight / minCell)
        val minColumnsMax = max(1, safeWidth / minCell)
        val capacity = max(1, minRows * minColumnsMax)
        val neededColumns = ceil(glyphs.size / minRows.toDouble()).toInt().coerceAtLeast(1)
        return ReaderVerticalGlyphFit(
            glyphs = glyphs,
            textSize = minimum,
            cellSize = minCell,
            rowCapacity = minRows,
            requiredWidth = neededColumns * minCell,
            requiredHeight = min(minRows, glyphs.size).coerceAtLeast(1) * minCell,
            overflow = (glyphs.size - capacity).coerceAtLeast(0),
            truncated = glyphs.size > capacity,
        )
    }

    private fun Float?.orZero(): Float = this ?: 0f
}
