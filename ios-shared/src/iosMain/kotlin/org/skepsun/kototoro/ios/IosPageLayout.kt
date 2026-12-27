package org.skepsun.kototoro.ios

import org.skepsun.kototoro.reader.translate.domain.ReaderBubbleOverlap
import org.skepsun.kototoro.reader.translate.domain.ReaderBubbleOverlapBox
import org.skepsun.kototoro.reader.translate.domain.ReaderPageLayout
import org.skepsun.kototoro.reader.translate.domain.ReaderTextMeasurement
import org.skepsun.kototoro.reader.translate.domain.TextRect

data class IosLayoutRect(
    val left: Double,
    val top: Double,
    val right: Double,
    val bottom: Double,
)

data class IosPageLayoutGeometry(
    val background: IosLayoutRect,
    val text: IosLayoutRect,
    val sample: IosLayoutRect,
)

data class IosTextMeasurement(
    val width: Double,
    val height: Double,
)

data class IosTextFontFit(
    val fontSize: Double,
    val width: Double,
    val height: Double,
)

data class IosSparseOverlapBox(
    val index: Int,
    val background: IosLayoutRect,
    val content: IosLayoutRect,
)

/** Shared page layout decisions for iOS; Swift supplies only UIKit measurements and drawing. */
object IosPageLayout {
    private const val BINARY_SEARCH_STEPS = 12

    /** Geometry of a block whose edges are fractions of the page, or null for an empty or invalid block. */
    fun geometry(
        left: Double,
        top: Double,
        right: Double,
        bottom: Double,
        pageWidth: Double,
        pageHeight: Double,
    ): IosPageLayoutGeometry? {
        val geometry = ReaderPageLayout.overlayGeometry(left, top, right, bottom, pageWidth, pageHeight) ?: return null
        return IosPageLayoutGeometry(
            background = geometry.background.toIos(),
            text = geometry.text.toIos(),
            sample = geometry.sample.toIos(),
        )
    }

    /** Maximum font for a block, derived from its original lettering thickness and content height. */
    fun maximumFont(
        contentHeight: Double,
        lineSize: Double,
        vertical: Boolean,
        pageWidth: Double,
        pageHeight: Double,
    ): Double {
        return ReaderPageLayout.maximumBlockFontSize(
            contentHeight = contentHeight.toFloat(),
            lineSize = lineSize.toFloat(),
            vertical = vertical,
            pageWidth = pageWidth.toFloat(),
            pageHeight = pageHeight.toFloat(),
        ).toDouble()
    }

    /**
     * Shared binary font-size search. [measure] must measure with the same width and attributes used for drawing.
     * Returns null when the 4pt minimum (or the supplied minimum) does not fit, so callers keep the original pixels.
     */
    fun fitHorizontalFontSize(
        width: Double,
        height: Double,
        minimumFontSize: Double,
        maximumFontSize: Double,
        measure: (Double) -> IosTextMeasurement,
    ): IosTextFontFit? {
        val fit = ReaderPageLayout.fitHorizontalFontSize(
            width = width.toFloat(),
            height = height.toFloat(),
            minimumFontSize = minimumFontSize.toFloat(),
            maximumFontSize = maximumFontSize.toFloat(),
            binarySearchSteps = BINARY_SEARCH_STEPS,
            measure = { fontSize ->
                val measured = measure(fontSize.toDouble())
                ReaderTextMeasurement(
                    width = measured.width.toFloat(),
                    height = measured.height.toFloat(),
                )
            },
        )
        if (!fit.fits) return null
        // The search compares single-precision sizes; drawing gets the exact measurement at the chosen size.
        val fontSize = fit.fontSize.toDouble()
        val measured = measure(fontSize)
        return IosTextFontFit(
            fontSize = fontSize,
            width = minOf(measured.width, width),
            height = minOf(measured.height, height),
        )
    }

    /** Returns the original indices of sparse overlapped bubbles to drop, using the shared Android rule. */
    fun suppressSparseOverlaps(boxes: List<IosSparseOverlapBox>): List<Int> {
        val result = ReaderBubbleOverlap.suppressSparseOverlaps(
            boxes.map { box ->
                ReaderBubbleOverlapBox(
                    index = box.index,
                    background = box.background.toTextRect(),
                    content = box.content.toTextRect(),
                )
            },
        )
        return result.removed.map { it.index }
    }

    private fun TextRect.toIos(): IosLayoutRect = IosLayoutRect(
        left = left.toDouble(),
        top = top.toDouble(),
        right = right.toDouble(),
        bottom = bottom.toDouble(),
    )

    private fun IosLayoutRect.toTextRect(): TextRect = TextRect(
        left = left.toFloat(),
        top = top.toFloat(),
        right = right.toFloat(),
        bottom = bottom.toFloat(),
    )
}
