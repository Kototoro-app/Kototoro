package org.skepsun.kototoro.core.image

import coil3.decode.DecodeUtils
import coil3.request.Options
import coil3.request.maxBitmapSize
import coil3.size.Precision
import coil3.size.Scale
import coil3.size.Size
import coil3.util.component1
import coil3.util.component2
import kotlin.math.roundToInt

/**
 * Output size for a decoder that resizes its bitmap itself.
 *
 * [DecodeUtils.computeDstSize] returns the *target* size, not a size with the source's aspect
 * ratio, so scaling a bitmap to it stretches the image to the target box (a tall page ends up
 * squashed into a thumbnail card). This applies the same multiplier Coil's own bitmap decoder
 * uses, which keeps the aspect ratio and honours [Options.scale] and [Options.precision].
 */
internal fun Options.aspectPreservingDstSize(srcWidth: Int, srcHeight: Int): Pair<Int, Int> =
    aspectPreservingDstSize(srcWidth, srcHeight, size, scale, precision, maxBitmapSize)

internal fun aspectPreservingDstSize(
    srcWidth: Int,
    srcHeight: Int,
    size: Size,
    scale: Scale,
    precision: Precision,
    maxSize: Size,
): Pair<Int, Int> {
    val (targetWidth, targetHeight) = DecodeUtils.computeDstSize(
        srcWidth = srcWidth,
        srcHeight = srcHeight,
        targetSize = size,
        scale = scale,
        maxSize = maxSize,
    )
    var multiplier = DecodeUtils.computeSizeMultiplier(
        srcWidth = srcWidth,
        srcHeight = srcHeight,
        dstWidth = targetWidth,
        dstHeight = targetHeight,
        scale = scale,
    )
    if (precision == Precision.INEXACT) {
        multiplier = multiplier.coerceAtMost(1.0)
    }
    return (srcWidth * multiplier).roundToInt().coerceAtLeast(1) to
        (srcHeight * multiplier).roundToInt().coerceAtLeast(1)
}
