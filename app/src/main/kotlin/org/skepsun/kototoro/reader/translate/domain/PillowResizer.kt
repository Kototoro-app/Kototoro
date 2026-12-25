package org.skepsun.kototoro.reader.translate.domain

import kotlin.math.abs
import kotlin.math.ceil

/**
 * Antialiased resize, bit-exact with Pillow's 8-bit resampler, which the OCR models were trained with.
 * `Bitmap.scale` does not antialias when shrinking, which would alter thin strokes.
 */
internal object PillowResizer {

    private const val CHANNELS = 3
    private const val PRECISION_BITS = 22

    enum class Filter(val support: Double) {
        BILINEAR(1.0) {
            override fun weight(value: Double): Double = (1.0 - abs(value)).coerceAtLeast(0.0)
        },
        BICUBIC(2.0) {
            override fun weight(value: Double): Double {
                val x = abs(value)
                return when {
                    x < 1.0 -> ((BICUBIC_A + 2.0) * x - (BICUBIC_A + 3.0)) * x * x + 1
                    x < 2.0 -> (((x - 5) * x + 8) * x - 4) * BICUBIC_A
                    else -> 0.0
                }
            }
        }, ;

        abstract fun weight(value: Double): Double
    }

    private const val BICUBIC_A = -0.5

    /**
     * [argb] is row-major packed ARGB; alpha is ignored. Returns interleaved RGB bytes.
     */
    fun resize(
        argb: IntArray,
        width: Int,
        height: Int,
        targetWidth: Int,
        targetHeight: Int,
        filter: Filter,
    ): ByteArray {
        require(argb.size >= width * height) { "Not enough pixels for ${width}x$height" }
        val rounding = 1 shl (PRECISION_BITS - 1)
        val horizontal = Kernel(width, targetWidth, filter)
        val rowSize = targetWidth * CHANNELS
        val rows = ByteArray(rowSize * height)
        for (y in 0 until height) {
            val sourceRow = y * width
            for (x in 0 until targetWidth) {
                var red = rounding
                var green = rounding
                var blue = rounding
                val source = sourceRow + horizontal.starts[x]
                val weights = x * horizontal.stride
                for (i in 0 until horizontal.counts[x]) {
                    val pixel = argb[source + i]
                    val weight = horizontal.weights[weights + i]
                    red += (pixel shr 16 and 0xFF) * weight
                    green += (pixel shr 8 and 0xFF) * weight
                    blue += (pixel and 0xFF) * weight
                }
                val target = y * rowSize + x * CHANNELS
                rows[target] = toByte(red)
                rows[target + 1] = toByte(green)
                rows[target + 2] = toByte(blue)
            }
        }
        val vertical = Kernel(height, targetHeight, filter)
        val output = ByteArray(rowSize * targetHeight)
        for (y in 0 until targetHeight) {
            val start = vertical.starts[y] * rowSize
            val weights = y * vertical.stride
            for (x in 0 until rowSize) {
                var sum = rounding
                var source = start + x
                for (i in 0 until vertical.counts[y]) {
                    sum += (rows[source].toInt() and 0xFF) * vertical.weights[weights + i]
                    source += rowSize
                }
                output[y * rowSize + x] = toByte(sum)
            }
        }
        return output
    }

    private fun toByte(fixedPoint: Int): Byte = (fixedPoint shr PRECISION_BITS).coerceIn(0, 255).toByte()

    private class Kernel(sourceSize: Int, targetSize: Int, filter: Filter) {
        val stride: Int
        val starts = IntArray(targetSize)
        val counts = IntArray(targetSize)
        val weights: IntArray

        init {
            val scale = sourceSize.toDouble() / targetSize
            val filterScale = scale.coerceAtLeast(1.0)
            val support = filter.support * filterScale
            stride = ceil(support).toInt() * 2 + 1
            weights = IntArray(targetSize * stride)
            val inverseScale = 1.0 / filterScale
            val row = DoubleArray(stride)
            for (index in 0 until targetSize) {
                val center = (index + 0.5) * scale
                val start = (center - support + 0.5).toInt().coerceAtLeast(0)
                val count = (center + support + 0.5).toInt().coerceAtMost(sourceSize) - start
                var total = 0.0
                for (i in 0 until count) {
                    row[i] = filter.weight((i + start - center + 0.5) * inverseScale)
                    total += row[i]
                }
                starts[index] = start
                counts[index] = count
                for (i in 0 until count) {
                    val value = (if (total != 0.0) row[i] / total else row[i]) * (1 shl PRECISION_BITS)
                    weights[index * stride + i] = (if (value < 0) value - 0.5 else value + 0.5).toInt()
                }
            }
        }
    }
}
