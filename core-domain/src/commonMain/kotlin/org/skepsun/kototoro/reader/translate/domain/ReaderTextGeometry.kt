package org.skepsun.kototoro.reader.translate.domain

import kotlin.math.floor

/**
 * A text box in one unit for both axes. Both platforms pass page pixels, so distances and ratios compare the same
 * way and Android's integer-pixel heuristics keep their exact thresholds.
 */
data class TextRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    /** Android's Rect.centerX()/centerY() floor integer pixel centers, which the grouping rules depend on. */
    val centerX: Float get() = floor((left + right) / 2f)
    val centerY: Float get() = floor((top + bottom) / 2f)
    val exactCenterX: Float get() = (left + right) / 2f
    val exactCenterY: Float get() = (top + bottom) / 2f
    val area: Float get() = width.coerceAtLeast(0f) * height.coerceAtLeast(0f)

    val isUsable: Boolean
        get() = left.isFinite() && top.isFinite() && right.isFinite() && bottom.isFinite() &&
            width > 0f && height > 0f
}

data class TextQuad(
    val points: List<Pair<Float, Float>>,
) {
    init {
        require(points.size == 4) { "TextQuad requires exactly 4 points" }
    }
}

enum class TextDirectionHint {
    UNKNOWN,
    HORIZONTAL,
    VERTICAL,
}

fun inferTextDirectionHint(
    rect: TextRect?,
    text: String = "",
): TextDirectionHint {
    if (rect == null) return TextDirectionHint.UNKNOWN
    return inferTextDirectionFromSize(rect.width, rect.height, text)
}

internal fun inferTextDirectionFromSize(
    width: Float,
    height: Float,
    text: String,
): TextDirectionHint {
    val safeWidth = width.coerceAtLeast(1f)
    val safeHeight = height.coerceAtLeast(1f)
    if (safeHeight > safeWidth * 13f / 10f) {
        return TextDirectionHint.VERTICAL
    }
    if (safeWidth > safeHeight * 13f / 10f) {
        return TextDirectionHint.HORIZONTAL
    }
    if (text.any { it == '\n' }) {
        return TextDirectionHint.VERTICAL
    }
    return TextDirectionHint.UNKNOWN
}

fun inferTextAngleHintDegrees(
    rect: TextRect?,
    text: String = "",
): Float {
    return when (inferTextDirectionHint(rect, text)) {
        TextDirectionHint.VERTICAL -> 90f
        TextDirectionHint.HORIZONTAL -> 0f
        TextDirectionHint.UNKNOWN -> 0f
    }
}

fun inferAxisAlignedHint(
    rect: TextRect?,
): Boolean {
    return rect != null
}

fun rectToTextQuad(rect: TextRect): TextQuad {
    return TextQuad(
        points = listOf(
            rect.left to rect.top,
            rect.right to rect.top,
            rect.right to rect.bottom,
            rect.left to rect.bottom,
        ),
    )
}
