package org.skepsun.kototoro.reader.translate.domain

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Platform-independent half of the RT-DETR comic detectors: page slicing and output decoding.
 *
 * The exported models scale their boxes by `orig_target_sizes`, given as width then height, so the output is already
 * in pixels of the slice that was passed in.
 */
internal object RtDetrTextBoxes {

    const val INPUT_SIZE = 640
    const val CLASS_BUBBLE = 0

    /** Real text scores well above this; at 0.15 screentones and hatching were reported as text. */
    const val MIN_SCORE = 0.4f

    data class Slice(val top: Int, val bottom: Int)

    /** [isCut] marks a box that ends at an inner slice edge, so the next slice may hold the complete one. */
    data class Box(
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int,
        val classId: Int,
        val score: Float,
        val isCut: Boolean = false,
    ) {
        val width get() = right - left
        val height get() = bottom - top
        val area get() = width.toLong() * height
    }

    /** Text in long strips becomes unreadable when the whole strip is squeezed into the square input. */
    fun slices(width: Int, height: Int): List<Slice> {
        if (height <= width * MAX_WHOLE_PAGE_RATIO) return listOf(Slice(0, height))
        val sliceHeight = (width * SLICE_HEIGHT_RATIO).roundToInt()
        val travel = height - sliceHeight
        // Steps of at most one page width leave an overlap of at least half a width.
        val steps = (travel + width - 1) / width
        return (0..steps).map { index ->
            val top = (index.toLong() * travel / steps).toInt()
            Slice(top, top + sliceHeight)
        }
    }

    fun decode(
        labels: LongArray,
        boxes: FloatArray,
        scores: FloatArray,
        slice: Slice,
        pageWidth: Int,
        pageHeight: Int,
    ): List<Box> {
        val sliceHeight = slice.bottom - slice.top
        val edge = sliceHeight * CUT_EDGE_RATIO
        return scores.indices.mapNotNull { index ->
            val score = scores[index]
            if (score.isNaN() || score < MIN_SCORE) return@mapNotNull null
            val top = boxes[index * 4 + 1]
            val bottom = boxes[index * 4 + 3]
            Box(
                left = boxes[index * 4].roundToInt().coerceIn(0, pageWidth),
                top = (top.roundToInt() + slice.top).coerceIn(slice.top, slice.bottom),
                right = boxes[index * 4 + 2].roundToInt().coerceIn(0, pageWidth),
                bottom = (bottom.roundToInt() + slice.top).coerceIn(slice.top, slice.bottom),
                classId = labels[index].toInt(),
                score = score,
                isCut = (slice.top > 0 && top < edge) || (slice.bottom < pageHeight && bottom > sliceHeight - edge),
            ).takeIf { it.width >= MIN_SIDE && it.height >= MIN_SIDE }
        }
    }

    /** Drops repeated boxes, preferring complete ones. A text block inside its speech bubble is not a repeat. */
    fun merge(boxes: List<Box>): List<Box> {
        val kept = ArrayList<Box>(boxes.size)
        for (box in boxes.sortedWith(compareBy<Box> { it.isCut }.thenByDescending { it.score })) {
            val isBubble = box.classId == CLASS_BUBBLE
            if (kept.none { (it.classId == CLASS_BUBBLE) == isBubble && isRepeat(it, box) }) kept += box
        }
        return kept
    }

    private fun isRepeat(a: Box, b: Box): Boolean {
        val width = min(a.right, b.right) - max(a.left, b.left)
        val height = min(a.bottom, b.bottom) - max(a.top, b.top)
        if (width <= 0 || height <= 0) return false
        val intersection = width.toFloat() * height
        if (intersection / (a.area + b.area - intersection) >= REPEAT_IOU) return true
        val covered = intersection / min(a.area, b.area)
        if (covered >= REPEAT_CONTAINMENT) return true
        val sameCenter = abs(a.left + a.right - b.left - b.right) / 2f <= min(a.width, b.width) * 0.45f &&
            abs(a.top + a.bottom - b.top - b.bottom) / 2f <= min(a.height, b.height) * 0.18f
        return sameCenter && covered >= REPEAT_CENTERED_OVERLAP
    }

    private const val MAX_WHOLE_PAGE_RATIO = 2
    private const val SLICE_HEIGHT_RATIO = 1.5f
    private const val CUT_EDGE_RATIO = 0.01f
    private const val MIN_SIDE = 8
    private const val REPEAT_IOU = 0.35f
    private const val REPEAT_CONTAINMENT = 0.86f
    private const val REPEAT_CENTERED_OVERLAP = 0.55f
}
