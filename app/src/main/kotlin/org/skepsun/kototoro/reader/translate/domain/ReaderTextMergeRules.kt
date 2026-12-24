package org.skepsun.kototoro.reader.translate.domain

import android.graphics.Rect
import kotlin.math.max
import kotlin.math.min

/** Decides from geometry whether two detected text lines belong to the same block. */
internal class ReaderTextMergeRules(private val dp: (Float) -> Int) {

    fun shouldMerge(a: TextFragment, b: TextFragment): Boolean {
        val aDirection = effectiveDirectionHint(a)
        val bDirection = effectiveDirectionHint(b)
        if (a.isAxisAligned && b.isAxisAligned) {
            val angleDiff = kotlin.math.abs(effectiveAngleHintDegrees(a) - effectiveAngleHintDegrees(b))
            if (angleDiff in 45.1f..134.9f) {
                return false
            }
        }
        if (
            aDirection != TextDirectionHint.UNKNOWN &&
            bDirection != TextDirectionHint.UNKNOWN &&
            aDirection != bDirection
        ) {
            return false
        }
        val acx = a.rect.centerX().toFloat()
        val acy = a.rect.centerY().toFloat()
        val bcx = b.rect.centerX().toFloat()
        val bcy = b.rect.centerY().toFloat()
        val dx = kotlin.math.abs(acx - bcx)
        val dy = kotlin.math.abs(acy - bcy)
        val minW = min(a.rect.width(), b.rect.width()).toFloat().coerceAtLeast(1f)
        val minH = min(a.rect.height(), b.rect.height()).toFloat().coerceAtLeast(1f)
        val xOverlap = overlapLen(a.rect.left, a.rect.right, b.rect.left, b.rect.right).toFloat()
        val yOverlap = overlapLen(a.rect.top, a.rect.bottom, b.rect.top, b.rect.bottom).toFloat()
        val xOverlapRatio = xOverlap / minW
        val yOverlapRatio = yOverlap / minH
        val gapX = axisGap(a.rect.left, a.rect.right, b.rect.left, b.rect.right).toFloat()
        val gapY = axisGap(a.rect.top, a.rect.bottom, b.rect.top, b.rect.bottom).toFloat()
        val maxGapScale = 0.85f
        val minOverlapRatio = 0.18f
        val inflationLimit = 2.2f
        val maxGapX = minW * maxGapScale + dp(3f)
        val maxGapY = minH * maxGapScale + dp(3f)
        val preferColumnMerge = shouldPreferColumnMerge(a, b, aDirection, bDirection)
        val sameColumnCandidate =
            yOverlapRatio >= (minOverlapRatio * 1.35f) &&
                gapX <= maxGapX * 0.95f &&
                dx <= minW * 1.85f
        val sameRowCandidate =
            xOverlapRatio >= (minOverlapRatio * 1.35f) &&
                gapY <= maxGapY * 0.95f &&
                dy <= minH * 1.85f
        val primaryAxisAligned = if (preferColumnMerge) sameColumnCandidate else sameRowCandidate
        if (!primaryAxisAligned) return false
        // Reject pair if merged area grows too much compared with two source boxes.
        val mergedWidth = max(a.rect.right, b.rect.right) - min(a.rect.left, b.rect.left)
        val mergedHeight = max(a.rect.bottom, b.rect.bottom) - min(a.rect.top, b.rect.top)
        val sumArea = rectArea(a.rect) + rectArea(b.rect)
        val mergedArea = (mergedWidth.coerceAtLeast(0) * mergedHeight.coerceAtLeast(0)).toFloat()
        if (sumArea > 0f) {
            val inflation = mergedArea / sumArea
            if (inflation > inflationLimit && xOverlapRatio < 0.45f && yOverlapRatio < 0.45f) return false
        }

        // Final center-distance guard.
        val distanceScale = 2.2f
        return dx <= minW * distanceScale && dy <= minH * distanceScale
    }

    private fun shouldPreferColumnMerge(
        a: TextFragment,
        b: TextFragment,
        aDirection: TextDirectionHint,
        bDirection: TextDirectionHint,
    ): Boolean {
        return when {
            aDirection == TextDirectionHint.VERTICAL || bDirection == TextDirectionHint.VERTICAL -> true
            aDirection == TextDirectionHint.HORIZONTAL || bDirection == TextDirectionHint.HORIZONTAL -> false
            isLikelyVerticalFragment(a) && isLikelyVerticalFragment(b) -> true
            isLikelyHorizontalFragment(a) && isLikelyHorizontalFragment(b) -> false
            else -> {
                val avgWidth = (a.rect.width() + b.rect.width()) / 2f
                val avgHeight = (a.rect.height() + b.rect.height()) / 2f
                avgHeight > avgWidth * 1.2f
            }
        }
    }

    private fun isLikelyVerticalFragment(fragment: TextFragment): Boolean {
        return when (effectiveDirectionHint(fragment)) {
            TextDirectionHint.VERTICAL -> true
            TextDirectionHint.HORIZONTAL -> false
            else -> fragment.rect.height() > fragment.rect.width() * 1.2f
        }
    }

    private fun isLikelyHorizontalFragment(fragment: TextFragment): Boolean {
        return when (effectiveDirectionHint(fragment)) {
            TextDirectionHint.HORIZONTAL -> true
            TextDirectionHint.VERTICAL -> false
            else -> fragment.rect.width() >= fragment.rect.height() * 0.85f
        }
    }

    private fun effectiveDirectionHint(fragment: TextFragment): TextDirectionHint {
        if (fragment.directionHint != TextDirectionHint.UNKNOWN) {
            return fragment.directionHint
        }
        return inferTextDirectionHint(fragment.rect, fragment.text)
    }

    private fun effectiveAngleHintDegrees(fragment: TextFragment): Float {
        if (fragment.angleHintDegrees != 0f || fragment.directionHint == TextDirectionHint.HORIZONTAL) {
            return fragment.angleHintDegrees
        }
        return inferTextAngleHintDegrees(fragment.rect, fragment.text)
    }

    private fun overlapLen(aStart: Int, aEnd: Int, bStart: Int, bEnd: Int): Int {
        return (min(aEnd, bEnd) - max(aStart, bStart)).coerceAtLeast(0)
    }

    private fun axisGap(aStart: Int, aEnd: Int, bStart: Int, bEnd: Int): Int {
        return when {
            aEnd < bStart -> bStart - aEnd
            bEnd < aStart -> aStart - bEnd
            else -> 0
        }
    }

    private fun rectArea(rect: Rect): Float {
        return (rect.width().coerceAtLeast(0) * rect.height().coerceAtLeast(0)).toFloat()
    }
}
