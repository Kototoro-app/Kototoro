package org.skepsun.kototoro.reader.translate.domain

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class ReaderSegmentRegion(
    val background: TextRect,
    val content: TextRect,
)

/**
 * Shared geometry for Android's segmented bubble layout: projected content ranges, per-segment padding, overlap
 * rejection and the reference segment used to pick a starting font size.
 */
object ReaderTextSegments {
    const val MAX_SIZE_EXPANSION_SCALE = 1.28f
    const val MAX_OVERLAP_RATIO = 0.18f

    fun segmentPadding(width: Int, height: Int, maxPadding: Int): Int {
        val minSide = min(width, height).coerceAtLeast(1)
        return min(maxPadding, max(1, minSide / 8))
    }

    fun buildRegions(backgrounds: List<TextRect>, maxPadding: Int): List<ReaderSegmentRegion> {
        return backgrounds.mapNotNull { background ->
            val padding = segmentPadding(
                width = background.width.roundToInt(),
                height = background.height.roundToInt(),
                maxPadding = maxPadding,
            )
            val content = ReaderPageLayout.inset(background, padding.toFloat())
                ?: return@mapNotNull null
            if (content.width <= 1f || content.height <= 1f) return@mapNotNull null
            ReaderSegmentRegion(background = background, content = content)
        }
    }

    fun projectContentRects(
        sourceUnion: TextRect,
        sourceRects: List<TextRect>,
        outer: TextRect,
        maxSizeExpansionScale: Float = MAX_SIZE_EXPANSION_SCALE,
    ): List<TextRect> {
        val sourceWidth = sourceUnion.width.roundToInt().coerceAtLeast(1)
        val sourceHeight = sourceUnion.height.roundToInt().coerceAtLeast(1)
        val outerLeft = outer.left.roundToInt()
        val outerTop = outer.top.roundToInt()
        val outerRight = outer.right.roundToInt()
        val outerBottom = outer.bottom.roundToInt()
        val outerWidth = outer.width.roundToInt().coerceAtLeast(1)
        val outerHeight = outer.height.roundToInt().coerceAtLeast(1)
        val positionScaleX = outerWidth.toFloat() / sourceWidth.toFloat()
        val positionScaleY = outerHeight.toFloat() / sourceHeight.toFloat()
        val sizeScaleX = if (positionScaleX <= 1f) positionScaleX else min(positionScaleX, maxSizeExpansionScale)
        val sizeScaleY = if (positionScaleY <= 1f) positionScaleY else min(positionScaleY, maxSizeExpansionScale)
        return sourceRects.mapNotNull { rect ->
            val centerX = outer.left + (
                (rect.exactCenterX - sourceUnion.left) / sourceWidth.toFloat() * outerWidth.toFloat()
                )
            val centerY = outer.top + (
                (rect.exactCenterY - sourceUnion.top) / sourceHeight.toFloat() * outerHeight.toFloat()
                )
            val targetWidth = max(1, (rect.width * sizeScaleX).roundToInt())
            val targetHeight = max(1, (rect.height * sizeScaleY).roundToInt())
            var left = (centerX - targetWidth / 2f).roundToInt()
            var top = (centerY - targetHeight / 2f).roundToInt()
            var right = left + targetWidth
            var bottom = top + targetHeight
            if (left < outerLeft) {
                left = outerLeft
                right = left + targetWidth
            }
            if (top < outerTop) {
                top = outerTop
                bottom = top + targetHeight
            }
            if (right > outerRight) {
                right = outerRight
                left = right - targetWidth
            }
            if (bottom > outerBottom) {
                bottom = outerBottom
                top = bottom - targetHeight
            }
            val projected = TextRect(
                left.coerceIn(outerLeft, outerRight - 1).toFloat(),
                top.coerceIn(outerTop, outerBottom - 1).toFloat(),
                right.coerceIn(left + 1, outerRight).toFloat(),
                bottom.coerceIn(top + 1, outerBottom).toFloat(),
            )
            projected.takeIf { it.width > 1f && it.height > 1f }
        }
    }

    fun resolveReferenceRect(projectedRects: List<TextRect>): TextRect? {
        if (projectedRects.isEmpty()) return null
        val sortedByArea = projectedRects.sortedBy { ReaderPageLayout.rectArea(it) }
        return sortedByArea[(sortedByArea.size - 1) / 2]
    }

    fun hasExcessiveOverlap(
        projectedRects: List<TextRect>,
        maxOverlapRatio: Float = MAX_OVERLAP_RATIO,
    ): Boolean {
        for (i in projectedRects.indices) {
            for (j in i + 1 until projectedRects.size) {
                val a = projectedRects[i]
                val b = projectedRects[j]
                val overlap = ReaderPageLayout.overlapArea(a, b)
                if (overlap <= 0f) continue
                val minArea = minOf(ReaderPageLayout.rectArea(a), ReaderPageLayout.rectArea(b))
                if (overlap / minArea >= maxOverlapRatio) return true
            }
        }
        return false
    }
}
