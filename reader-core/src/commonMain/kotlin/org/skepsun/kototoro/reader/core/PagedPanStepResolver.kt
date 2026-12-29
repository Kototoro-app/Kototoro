package org.skepsun.kototoro.reader.core

import kotlin.math.abs

/**
 * Target canvas translation for a single pan-before-turn step within an overflowing paged slot.
 */
data class PagedPanStepTarget(
    val offsetX: Float,
    val offsetY: Float,
)

/**
 * Pure mathematical resolver for "pan before turning page" when a paged-reader page overflows the
 * viewport (e.g., Fit-to-Height on a wide spread, Fit-to-Width on a tall page, Original/Keep-Start,
 * or zoomed content).
 *
 * Coordinate convention matches [PagedPanBoundsResolver]:
 * - `range.endInclusive` aligns the visual LEFT / TOP edge with the viewport start.
 * - `range.start` aligns the visual RIGHT / BOTTOM edge with the viewport end.
 * - Reading forward in LTR moves left -> right (offsetX decreases toward `panRangeX.start`).
 * - Reading forward in RTL moves right -> left (offsetX increases toward `panRangeX.endInclusive`).
 * - Reading forward vertically moves top -> bottom (offsetY decreases toward `panRangeY.start`).
 */
object PagedPanStepResolver {

    const val DEFAULT_EDGE_TOLERANCE_PX: Float = 2f
    const val DEFAULT_STEP_FRACTION: Float = 0.90f
    const val DEFAULT_SNAP_REMAINDER_FRACTION: Float = 0.15f

    /**
     * Computes the next pan translation when a discrete page-turn action ([delta] > 0 = forward /
     * next, [delta] < 0 = backward / previous) is triggered.
     *
     * Returns `null` when the content fits the viewport or is already at the target edge in the
     * requested direction, signaling the caller to proceed with turning to the next/previous page.
     */
    fun resolveNextPanStep(
        delta: Int,
        readingDirection: SceneReadingDirection,
        currentOffsetX: Float,
        currentOffsetY: Float,
        panRangeX: ClosedFloatingPointRange<Float>,
        panRangeY: ClosedFloatingPointRange<Float>,
        viewportWidth: Float,
        viewportHeight: Float,
        edgeTolerancePx: Float = DEFAULT_EDGE_TOLERANCE_PX,
        stepFraction: Float = DEFAULT_STEP_FRACTION,
        snapRemainderFraction: Float = DEFAULT_SNAP_REMAINDER_FRACTION,
    ): PagedPanStepTarget? {
        if (delta == 0 ||
            !viewportWidth.isFinite() || !viewportHeight.isFinite() ||
            viewportWidth <= 0f || viewportHeight <= 0f ||
            !currentOffsetX.isFinite() || !currentOffsetY.isFinite() ||
            !panRangeX.start.isFinite() || !panRangeX.endInclusive.isFinite() ||
            !panRangeY.start.isFinite() || !panRangeY.endInclusive.isFinite()
        ) {
            return null
        }
        val forward = delta > 0
        val hasXOverflow = panRangeX.endInclusive - panRangeX.start > edgeTolerancePx
        val hasYOverflow = panRangeY.endInclusive - panRangeY.start > edgeTolerancePx
        if (!hasXOverflow && !hasYOverflow) return null

        val clampedX = currentOffsetX.coerceIn(panRangeX)
        val clampedY = currentOffsetY.coerceIn(panRangeY)
        val isRtl = readingDirection == SceneReadingDirection.RIGHT_TO_LEFT
        val isVerticalPrimary = readingDirection == SceneReadingDirection.TOP_TO_BOTTOM

        // Forward direction on X: LTR goes toward start (min), RTL goes toward endInclusive (max).
        val xForwardTowardMin = !isRtl
        val xTowardMin = if (forward) xForwardTowardMin else !xForwardTowardMin
        // Forward direction on Y: always top -> bottom (toward start / min).
        val yTowardMin = forward

        fun stepAxis(
            current: Float,
            range: ClosedFloatingPointRange<Float>,
            viewportSize: Float,
            towardMin: Boolean,
        ): Float? {
            val edge = if (towardMin) range.start else range.endInclusive
            val remaining = abs(edge - current)
            if (remaining <= edgeTolerancePx) return null
            val step = (viewportSize * stepFraction).coerceAtLeast(1f)
            val snapThreshold = step + viewportSize * snapRemainderFraction
            return if (remaining <= snapThreshold) {
                edge
            } else {
                val moved = if (towardMin) current - step else current + step
                moved.coerceIn(range)
            }
        }

        val xStartEdge = if (isRtl) panRangeX.start else panRangeX.endInclusive
        val xEndEdge = if (isRtl) panRangeX.endInclusive else panRangeX.start
        val yStartEdge = panRangeY.endInclusive
        val yEndEdge = panRangeY.start

        if (isVerticalPrimary) {
            if (hasYOverflow) {
                stepAxis(clampedY, panRangeY, viewportHeight, yTowardMin)?.let { nextY ->
                    return PagedPanStepTarget(clampedX, nextY)
                }
            }
            if (hasXOverflow) {
                stepAxis(clampedX, panRangeX, viewportWidth, xTowardMin)?.let { nextX ->
                    val resetY = if (hasYOverflow) {
                        if (forward) yStartEdge else yEndEdge
                    } else {
                        clampedY
                    }
                    return PagedPanStepTarget(nextX, resetY)
                }
            }
        } else {
            if (hasXOverflow) {
                stepAxis(clampedX, panRangeX, viewportWidth, xTowardMin)?.let { nextX ->
                    return PagedPanStepTarget(nextX, clampedY)
                }
            }
            if (hasYOverflow) {
                stepAxis(clampedY, panRangeY, viewportHeight, yTowardMin)?.let { nextY ->
                    val resetX = if (hasXOverflow) {
                        if (forward) xStartEdge else xEndEdge
                    } else {
                        clampedX
                    }
                    return PagedPanStepTarget(resetX, nextY)
                }
            }
        }
        return null
    }
}
