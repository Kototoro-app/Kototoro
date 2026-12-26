package org.skepsun.kototoro.reader.translate.domain

import kotlin.math.ceil
import kotlin.math.round

/**
 * Platform-independent half of the CharSpot recognizer: input preprocessing and output decoding.
 * Mirrors `manga_ocr_charspot/core.py` of the reference implementation.
 */
object CharSpotOcrModel {

    /** Id of the "reject" class: a detected box that is not a readable character. */
    const val REJECT_ID = 6830
    private const val CLASS_COUNT = 6818
    private const val CELL_SIZE = 16
    private const val CELL_BUDGET = 256
    private const val BUDGET_CELL_SIZE = 14
    private const val SCALE_SEARCH_STEPS = 60
    private const val CHANNELS = 3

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
            // Rounds half to even, like Python's round()
            contentWidth = round(width * scale).toInt().coerceIn(1, canvasWidth),
            contentHeight = round(height * scale).toInt().coerceIn(1, canvasHeight),
            canvasWidth = canvasWidth,
            canvasHeight = canvasHeight,
        )
    }

    private fun cells(size: Int, scale: Double): Int = ceil(size * scale / BUDGET_CELL_SIZE).toInt()

    /** [argb] is row-major packed ARGB; alpha is ignored. */
    fun preprocess(argb: IntArray, width: Int, height: Int): Input {
        val size = targetSize(width, height)
        val content = PillowResizer.resize(
            argb,
            width,
            height,
            size.contentWidth,
            size.contentHeight,
            PillowResizer.Filter.BICUBIC,
        )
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
