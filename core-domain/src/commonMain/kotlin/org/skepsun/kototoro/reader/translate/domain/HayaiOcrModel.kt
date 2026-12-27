package org.skepsun.kototoro.reader.translate.domain

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * Platform-independent half of the Hayai recognizer: input preprocessing and token decoding.
 * Mirrors `inference_onnx.py` of the reference implementation.
 */
object HayaiOcrModel {

    const val PAD_ID = 16000
    const val BOS_ID = 16001
    const val EOS_ID = 16002
    const val PATCH_VALUES = 768

    /** The most tokens read for one block. */
    const val MAX_NEW_TOKENS = 128
    private const val PATCH_SIZE = 16
    private const val POSITION_SIDE = 16
    private const val MIN_PATCHES = 64
    private const val MAX_SCALE = 4.0
    private const val PATCH_MULTIPLE = 8
    private const val SPECIAL_TOKENS = 4

    /** Larger inputs take up to twice as long without reading better. */
    private const val PATCH_LIMIT = 192
    private const val SMALL_PATCH_LIMIT = 128

    /** Size of the resized crop, counted in 16 px patches. */
    data class Grid(val rows: Int, val columns: Int) {
        val patches: Int get() = rows * columns
    }

    /** [pixels] and [positions] hold [paddedPatches] rows of [PATCH_VALUES] values. */
    class Input(val pixels: FloatArray, val positions: FloatArray, val grid: Grid, val paddedPatches: Int) {
        val visionTokens: Int get() = ((grid.rows + 1) / 2) * ((grid.columns + 1) / 2)
    }

    fun grid(width: Int, height: Int): Grid {
        require(width > 0 && height > 0) { "Invalid image size ${width}x$height" }
        return grid(width, height, patchBudget(width, height))
    }

    private fun grid(width: Int, height: Int, maxPatches: Int): Grid {
        val fitted = largestGrid(width, height, maxPatches, 1e-5, MAX_SCALE)
        if (fitted.second.patches >= MIN_PATCHES) return fitted.second
        return largestGrid(width, height, min(MIN_PATCHES, maxPatches), fitted.first, 100.0).second
    }

    private fun largestGrid(width: Int, height: Int, maxPatches: Int, from: Double, to: Double): Pair<Double, Grid> {
        fun at(scale: Double) = Grid(cells(height, scale), cells(width, scale))
        var low = from
        var high = to
        while (high - low >= 1e-5) {
            val middle = 0.5 * (low + high)
            if (at(middle).patches <= maxPatches) low = middle else high = middle
        }
        return low to at(low)
    }

    private fun cells(size: Int, scale: Double): Int = max(1, ceil(size * scale / PATCH_SIZE).toInt())

    /**
     * The reference picks 128, 192, 256 or 384 patches. Below [PATCH_LIMIT] that only leaves the two shapes that are
     * already enlarged enough at 128.
     */
    private fun patchBudget(width: Int, height: Int): Int {
        val small = grid(width, height, SMALL_PATCH_LIMIT)
        val scale = min(small.rows * PATCH_SIZE / height.toDouble(), small.columns * PATCH_SIZE / width.toDouble())
        val aspect = max(width, height).toDouble() / min(width, height)
        val ratio = width.toDouble() / height
        val tall = ratio < 0.77 && scale >= 1.65 && aspect < 3.8
        val wide = ratio > 1.30 && scale >= 2.35 && aspect < 3.2
        return if (tall || wide) SMALL_PATCH_LIMIT else PATCH_LIMIT
    }

    /** [argb] is row-major packed ARGB; alpha is ignored. [positionTable] comes from [readPositionTable]. */
    fun preprocess(argb: IntArray, width: Int, height: Int, positionTable: FloatArray): Input {
        val grid = grid(width, height)
        val rowBytes = grid.columns * PATCH_SIZE * 3
        val image = PillowResizer.resize(
            argb,
            width,
            height,
            grid.columns * PATCH_SIZE,
            grid.rows * PATCH_SIZE,
            PillowResizer.Filter.BILINEAR,
        )
        val padded = (grid.patches + PATCH_MULTIPLE - 1) / PATCH_MULTIPLE * PATCH_MULTIPLE
        val pixels = FloatArray(padded * PATCH_VALUES)
        var target = 0
        for (row in 0 until grid.rows) {
            for (column in 0 until grid.columns) {
                for (y in 0 until PATCH_SIZE) {
                    val source = (row * PATCH_SIZE + y) * rowBytes + column * PATCH_SIZE * 3
                    for (x in 0 until PATCH_SIZE * 3) {
                        pixels[target++] = (image[source + x].toInt() and 0xFF) * (2f / 255f) - 1f
                    }
                }
            }
        }
        return Input(pixels, positions(grid, padded, positionTable), grid, padded)
    }

    private fun positions(grid: Grid, padded: Int, table: FloatArray): FloatArray {
        val output = FloatArray(padded * PATCH_VALUES)
        val vertical = positionWeights(grid.rows)
        val horizontal = positionWeights(grid.columns)
        for (row in 0 until grid.rows) {
            for (column in 0 until grid.columns) {
                val target = (row * grid.columns + column) * PATCH_VALUES
                for (i in 0 until POSITION_SIDE) {
                    if (vertical[row][i] == 0f) continue
                    for (j in 0 until POSITION_SIDE) {
                        val weight = vertical[row][i] * horizontal[column][j]
                        if (weight == 0f) continue
                        val source = (i * POSITION_SIDE + j) * PATCH_VALUES
                        for (k in 0 until PATCH_VALUES) output[target + k] += weight * table[source + k]
                    }
                }
            }
        }
        return output
    }

    private fun positionWeights(size: Int): Array<FloatArray> {
        val scale = POSITION_SIDE.toFloat() / size
        val inverseScale = if (scale > 1f) 1f / scale else 1f
        return Array(size) { index ->
            val center = scale * (index + 0.5f)
            val row = FloatArray(POSITION_SIDE) { max(0f, 1f - abs(it + 0.5f - center) * inverseScale) }
            val total = row.sum()
            FloatArray(POSITION_SIDE) { row[it] / total }
        }
    }

    /** Reads the little-endian float32 values of the `.npy` file; its header comes first and varies in length. */
    fun readPositionTable(npy: ByteArray): FloatArray {
        val size = POSITION_SIDE * POSITION_SIDE * PATCH_VALUES
        val offset = npy.size - size * Float.SIZE_BYTES
        require(offset > 0) { "Unexpected Hayai position table of ${npy.size} bytes" }
        return FloatArray(size) { index ->
            val at = offset + index * Float.SIZE_BYTES
            Float.fromBits(
                (npy[at].toInt() and 0xFF) or ((npy[at + 1].toInt() and 0xFF) shl 8) or
                    ((npy[at + 2].toInt() and 0xFF) shl 16) or ((npy[at + 3].toInt() and 0xFF) shl 24),
            )
        }
    }

    /**
     * The tokens by id, from `model.vocab` of `tokenizer.json` (token to id). Ids beyond the number of entries are
     * left out and gaps stay empty.
     */
    fun vocabulary(entries: Map<String, Int>): List<String> {
        val vocabulary = MutableList(entries.size) { "" }
        for ((token, id) in entries) {
            if (id in vocabulary.indices) vocabulary[id] = token
        }
        return vocabulary
    }

    /** Joins byte-level BPE tokens, whose characters each stand for one UTF-8 byte. */
    fun decode(ids: List<Int>, vocabulary: List<String>): String {
        val bytes = ArrayList<Byte>()
        for (id in ids) {
            if (id < SPECIAL_TOKENS) continue
            vocabulary.getOrNull(id)?.forEach { char -> BYTE_VALUES[char]?.let { bytes += it.toByte() } }
        }
        return bytes.toByteArray().decodeToString()
    }

    /** GPT-2's mapping: printable bytes stand for themselves, the others start at U+0100. */
    private val BYTE_VALUES: Map<Char, Int> = buildMap {
        var next = 256
        for (byte in 0..255) {
            val printable = byte in 33..126 || byte in 161..172 || byte in 174..255
            put(if (printable) byte.toChar() else (next++).toChar(), byte)
        }
    }
}
