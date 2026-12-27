package org.skepsun.kototoro.reader.translate.domain

import android.graphics.Bitmap
import android.graphics.PointF
import android.graphics.Rect
import android.net.Uri

data class TextRegion(
    val rect: Rect,
    val confidence: Float = 1f,
    val detectorId: String = "",
    val directionHint: TextDirectionHint = inferTextDirectionHint(rect = rect),
    val angleHintDegrees: Float = inferTextAngleHintDegrees(rect = rect),
    val isAxisAligned: Boolean = inferAxisAlignedHint(rect = rect),
    val quadPoints: TextQuad = rectToTextQuad(rect),
)

interface ReaderTextDetector {

    suspend fun detect(sourceUri: Uri): List<TextRegion>

    suspend fun detect(bitmap: Bitmap): List<TextRegion>
}

interface ReaderTextRecognizer {

    suspend fun recognize(sourceUri: Uri, regions: List<TextRegion>): List<OcrTextBlock>

    suspend fun recognize(bitmap: Bitmap, regions: List<TextRegion>): List<OcrTextBlock>
}

internal fun Rect.toTextRect(): TextRect {
    return TextRect(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat())
}

internal fun TextRect.toAndroidRect(): Rect {
    return Rect(left.toInt(), top.toInt(), right.toInt(), bottom.toInt())
}

fun inferTextDirectionHint(
    rect: Rect?,
    text: String = "",
): TextDirectionHint {
    return inferTextDirectionHint(rect?.toTextRect(), text)
}

fun inferTextAngleHintDegrees(
    rect: Rect?,
    text: String = "",
): Float {
    return inferTextAngleHintDegrees(rect?.toTextRect(), text)
}

fun inferAxisAlignedHint(
    rect: Rect?,
): Boolean {
    return inferAxisAlignedHint(rect?.toTextRect())
}

fun rectToTextQuad(rect: Rect): TextQuad {
    return rectToTextQuad(rect.toTextRect())
}

fun textQuadToBoundingRect(quad: TextQuad): Rect {
    val xs = quad.points.map { it.first }
    val ys = quad.points.map { it.second }
    val left = xs.minOrNull()?.toInt() ?: 0
    val top = ys.minOrNull()?.toInt() ?: 0
    val right = xs.maxOrNull()?.toInt() ?: left
    val bottom = ys.maxOrNull()?.toInt() ?: top
    return Rect(left, top, right, bottom)
}

fun isAxisAlignedQuad(quad: TextQuad, tolerance: Float = 1f): Boolean {
    if (quad.points.size != 4) return false
    val points = quad.points.map { PointF(it.first, it.second) }
    val top = points[0]
    val right = points[1]
    val bottom = points[2]
    val left = points[3]
    return kotlin.math.abs(top.y - right.y) <= tolerance &&
        kotlin.math.abs(bottom.y - left.y) <= tolerance &&
        kotlin.math.abs(top.x - left.x) <= tolerance &&
        kotlin.math.abs(right.x - bottom.x) <= tolerance
}
