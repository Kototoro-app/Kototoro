package org.skepsun.kototoro.reader.translate.domain

import kotlin.math.abs
import kotlin.math.ceil

/**
 * Platform-independent half of the CharSpot recognizer: input preprocessing and output decoding.
 * Mirrors `manga_ocr_charspot/core.py` of the reference implementation.
 */
internal object CharSpotOcrModel {

    /** Id of the "reject" class: a detected box that is not a readable character. */
    const val REJECT_ID = 6830
    private const val CLASS_COUNT = 6818
    private const val CELL_SIZE = 16
    private const val CELL_BUDGET = 256
    private const val BUDGET_CELL_SIZE = 14
    private const val SCALE_SEARCH_STEPS = 60
    private const val CHANNELS = 3

    // Pillow's 8-bit resampler: Catmull-Rom style bicubic (a = -0.5) in 22-bit fixed point.
    private const val BICUBIC_A = -0.5
    private const val BICUBIC_SUPPORT = 2.0
    private const val PRECISION_BITS = 22

    data class TargetSize(
        val contentWidth: Int,
        val contentHeight: Int,
        val canvasWidth: Int,
        val canvasHeight: Int,
    )

    /** Planar RGB, raw 0..255 values, laid out as `[3, height, width]`. */
    class Input(val pixels: FloatArray, val width: Int, val height: Int)

    fun targetSize(width: Int, height: Int): TargetSize {
        require(width > 0 && height > 0) { "Invalid image size ${width}x$height" }
        var low = 1e-4
        var high = 1000.0
        repeat(SCALE_SEARCH_STEPS) {
            val middle = (low + high) / 2
            if (cells(height, middle).toLong() * cells(width, middle) <= CELL_BUDGET) low = middle else high = middle
        }
        val scale = low * CELL_SIZE / BUDGET_CELL_SIZE
        val canvasWidth = cells(width, low) * CELL_SIZE
        val canvasHeight = cells(height, low) * CELL_SIZE
        return TargetSize(
            // rint rounds half to even, like Python's round()
            contentWidth = Math.rint(width * scale).toInt().coerceIn(1, canvasWidth),
            contentHeight = Math.rint(height * scale).toInt().coerceIn(1, canvasHeight),
            canvasWidth = canvasWidth,
            canvasHeight = canvasHeight,
        )
    }

    private fun cells(size: Int, scale: Double): Int = ceil(size * scale / BUDGET_CELL_SIZE).toInt()

    /** [argb] is row-major packed ARGB; alpha is ignored. */
    fun preprocess(argb: IntArray, width: Int, height: Int): Input {
        val size = targetSize(width, height)
        val content = resizeBicubic(argb, width, height, size.contentWidth, size.contentHeight)
        val plane = size.canvasWidth * size.canvasHeight
        val pixels = FloatArray(plane * CHANNELS)
        for (channel in 0 until CHANNELS) {
            val offset = channel * plane
            pixels.fill(
                borderMedian(content, size.contentWidth, size.contentHeight, channel).toFloat(),
                offset,
                offset + plane,
            )
            for (y in 0 until size.contentHeight) {
                var source = y * size.contentWidth * CHANNELS + channel
                var target = offset + y * size.canvasWidth
                repeat(size.contentWidth) {
                    pixels[target++] = (content[source].toInt() and 0xFF).toFloat()
                    source += CHANNELS
                }
            }
        }
        return Input(pixels, size.canvasWidth, size.canvasHeight)
    }

    /**
     * Antialiased bicubic resize, bit-exact with Pillow's `Resampling.BICUBIC`. `Bitmap.scale` does not
     * antialias when shrinking, which would alter thin strokes. Returns interleaved RGB bytes.
     */
    fun resizeBicubic(argb: IntArray, width: Int, height: Int, targetWidth: Int, targetHeight: Int): ByteArray {
        require(argb.size >= width * height) { "Not enough pixels for ${width}x$height" }
        val rounding = 1 shl (PRECISION_BITS - 1)
        val horizontal = Kernel(width, targetWidth)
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
        val vertical = Kernel(height, targetHeight)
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

    private class Kernel(sourceSize: Int, targetSize: Int) {
        val stride: Int
        val starts = IntArray(targetSize)
        val counts = IntArray(targetSize)
        val weights: IntArray

        init {
            val scale = sourceSize.toDouble() / targetSize
            val filterScale = scale.coerceAtLeast(1.0)
            val support = BICUBIC_SUPPORT * filterScale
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
                    row[i] = bicubic((i + start - center + 0.5) * inverseScale)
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

        private fun bicubic(value: Double): Double {
            val x = abs(value)
            return when {
                x < 1.0 -> ((BICUBIC_A + 2.0) * x - (BICUBIC_A + 3.0)) * x * x + 1
                x < 2.0 -> (((x - 5) * x + 8) * x - 4) * BICUBIC_A
                else -> 0.0
            }
        }
    }

    /** Median over the four edges (corners counted twice), truncated like the reference. */
    private fun borderMedian(rgb: ByteArray, width: Int, height: Int, channel: Int): Int {
        val histogram = IntArray(256)
        fun count(x: Int, y: Int) {
            histogram[rgb[(y * width + x) * CHANNELS + channel].toInt() and 0xFF]++
        }
        for (x in 0 until width) {
            count(x, 0)
            count(x, height - 1)
        }
        for (y in 0 until height) {
            count(0, y)
            count(width - 1, y)
        }
        // The sample count 2 * (width + height) is always even.
        val upperRank = width + height
        var lower = -1
        var seen = 0
        for (value in histogram.indices) {
            seen += histogram[value]
            if (lower < 0 && seen >= upperRank) lower = value
            if (seen > upperRank) return (lower + value) / 2
        }
        return lower
    }

    /** Output strings by class id: dictionary characters, unused slots, then the `!?` ligatures. */
    fun buildVocabulary(characters: List<String>): List<String> {
        require(characters.size <= CLASS_COUNT) { "Unexpected CharSpot vocabulary size ${characters.size}" }
        val marks = listOf("!", "?")
        val pairs = marks.flatMap { a -> marks.map { b -> a + b } }
        val triples = marks.flatMap { a -> pairs.map { pair -> a + pair } }
        return characters + List(CLASS_COUNT - characters.size) { "" } + pairs + triples
    }

    /** [order] lists indexes into [ids] in reading order. */
    fun decode(ids: LongArray, order: LongArray, vocabulary: List<String>): String = buildString {
        for (index in order) {
            val id = ids[index.toInt()].toInt()
            if (id != REJECT_ID) append(vocabulary.getOrElse(id) { "" })
        }
    }
}
