package org.skepsun.kototoro.reader.ui.compose

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntSize
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * The small detector bundled with the app; `smart_zoom.txt` next to it names its training data. Platforms only load and
 * run it.
 */
interface SmartZoomModel {
    /** Called when the reader turns smart zoom on, so that the first hold does not wait for loading. */
    suspend fun prepare() = Unit

    /**
     * Runs on one gray image, row by row and scaled to 0..1, whose sides are multiples of 32. Null while the model
     * cannot be used.
     */
    suspend fun run(input: FloatArray, width: Int, height: Int): SmartZoomGrid?

    /** Called when the reader no longer needs the model. */
    suspend fun release() = Unit
}

/**
 * One cell per 8 input pixels: [scores] holds a plane for lettering and one for balloons, [edges] four planes for each
 * of them with the distances to the left, top, right and bottom edge in input pixels.
 */
class SmartZoomGrid(val scores: FloatArray, val edges: FloatArray)

internal data class SmartZoomBox(val rect: Rect, val isBalloon: Boolean, val score: Float)

/**
 * Holding anywhere in [hit] magnifies the [balloon] around it, or just the lettering in [focus] without one. [lettering]
 * is the exact box of a target that stands for lettering, null for a balloon's blank margin. One that is not [sure] is
 * looked at again from close up before it is magnified.
 */
internal data class SmartZoomTarget(
    val hit: Rect,
    val focus: Rect,
    val balloon: SmartZoomBalloon? = null,
    val lettering: Rect? = null,
    val sure: Boolean = true,
) {
    val region get() = balloon?.box ?: focus
}

internal data class SmartZoomBalloon(val box: Rect, val lettering: Rect)

/** Any screen shape is shrunk to about the same number of pixels, which keeps lettering as large as in training. */
internal fun smartZoomInputSize(view: IntSize): IntSize {
    val scale = sqrt(INPUT_AREA / (view.width.toFloat() * view.height))
    fun side(length: Int) = (length * scale / INPUT_STEP).roundToInt().coerceAtLeast(1) * INPUT_STEP
    return IntSize(side(view.width), side(view.height))
}

/** Averages each 2 x 2 block of a picture drawn at twice the input size; thin strokes would flicker otherwise. */
internal fun smartZoomInput(pixels: IntArray, input: IntSize): FloatArray {
    val row = input.width * 2
    fun gray(pixel: Int) = (pixel shr 16 and 255) * .299f + (pixel shr 8 and 255) * .587f + (pixel and 255) * .114f
    return FloatArray(input.width * input.height) { index ->
        val at = index / input.width * 2 * row + index % input.width * 2
        (gray(pixels[at]) + gray(pixels[at + 1]) + gray(pixels[at + row]) + gray(pixels[at + row + 1])) / (4 * 255f)
    }
}

/** Boxes in pixels of the [view] that was shrunk to [input]. */
internal fun SmartZoomGrid.boxes(input: IntSize, view: IntSize): List<SmartZoomBox> {
    val columns = input.width / CELL
    val rows = input.height / CELL
    val cells = columns * rows
    val scaleX = view.width / input.width.toFloat()
    val scaleY = view.height / input.height.toFloat()
    fun find(plane: Int, threshold: Float) = merge(
        (0 until cells).filter { scores[plane * cells + it] > threshold }
            .sortedByDescending { scores[plane * cells + it] }.take(MAX_CELLS)
            .map { cell ->
                val x = (cell % columns + .5f) * CELL
                val y = (cell / columns + .5f) * CELL
                fun edge(side: Int) = edges[(plane * 4 + side) * cells + cell]
                val rect = Rect((x - edge(0)) * scaleX, (y - edge(1)) * scaleY, (x + edge(2)) * scaleX,
                    (y + edge(3)) * scaleY)
                SmartZoomBox(rect, plane == 1, scores[plane * cells + cell])
            },
    )
    val lettering = find(plane = 0, threshold = FAINT_TEXT_SCORE)
    // A bright face or window may look like a balloon, but there is no trace of lettering in it.
    val balloons = find(plane = 1, threshold = .3f).filter { balloon ->
        balloon.score >= SURE_BALLOON_SCORE || balloon.score >= BALLOON_SCORE &&
            lettering.any { it.rect.overlap(balloon.rect) > .6f * it.rect.area }
    }
    return lettering.filter { it.score >= TEXT_SCORE } + balloons
}

/** Neighbouring cells report the same thing. The best one names it, and those that agree refine its edges. */
private fun merge(boxes: List<SmartZoomBox>): List<SmartZoomBox> {
    val groups = ArrayList<MutableList<SmartZoomBox>>()
    for (box in boxes) {
        val group = groups.firstOrNull { (best) ->
            val shared = best.rect.overlap(box.rect)
            shared > .45f * (best.rect.area + box.rect.area - shared) ||
                shared > .86f * minOf(best.rect.area, box.rect.area)
        }
        if (group == null) {
            groups += mutableListOf(box)
        } else {
            val best = group.first().rect
            val shared = best.overlap(box.rect)
            if (shared > .6f * (best.area + box.rect.area - shared)) group += box
        }
    }
    return groups.map { group ->
        val total = group.sumOf { (it.score * it.score).toDouble() }
        fun mean(edge: (Rect) -> Float) = (group.sumOf { (it.score * it.score * edge(it.rect)).toDouble() } / total).toFloat()
        group.first().copy(rect = Rect(mean { it.left }, mean { it.top }, mean { it.right }, mean { it.bottom }))
    }
}

/** Lettering wins over the balloon around it, and a balloon's blank margin leads to its lettering. */
internal fun smartZoomTargets(boxes: List<SmartZoomBox>, margin: Float): List<SmartZoomTarget> {
    val (balloons, texts) = boxes.sortedBy { it.rect.area }.partition { it.isBalloon }
    val margins = balloons.map { it.rect }.map { box ->
        val inside = texts.filter { it.rect.center in box }
        val balloon = inside.map { it.rect }.reduceOrNull(::union)?.let { SmartZoomBalloon(box, it) }
        SmartZoomTarget(box, balloon?.lettering ?: box, balloon, sure = inside.any { it.score >= SURE_TEXT_SCORE })
    }
    val lettering = texts.map { (text, _, score) ->
        val balloon = margins.firstOrNull { text.center in it.hit }?.balloon
        SmartZoomTarget(text.inflate(margin), text, balloon, text, score >= SURE_TEXT_SCORE)
    }
    return lettering + margins
}

/** The margins of stacked balloons overlap: the lettering under the finger wins, then the nearest, then a balloon. */
internal fun List<SmartZoomTarget>.at(point: Offset): SmartZoomTarget? {
    val near = filter { point in it.hit }
    return near.filter { it.lettering != null }.minByOrNull { it.lettering!!.distanceSquared(point) } ?: near.firstOrNull()
}

/**
 * The square of the [view] to look at again: around a [target] the first look was not sure of, or around the [point]
 * where it found nothing. Null when a second look has nothing to add, as something large is not seen better from closer.
 */
internal fun smartZoomCloseUp(target: SmartZoomTarget?, point: Offset, view: IntSize): Rect? {
    // At this size the second look would see the page as large as the first one did.
    val widest = SMART_ZOOM_CLOSE_UP.width / sqrt(INPUT_AREA / (view.width.toFloat() * view.height))
    if (target == null) return Rect(point, widest / 4)
    if (target.sure) return null
    val side = maxOf(widest / 2, 1.8f * maxOf(target.region.width, target.region.height))
    return if (side > widest) null else Rect(target.region.center, side / 2)
}

/** What remains of the targets after a second look at [target], or at the [point] without one, found [boxes]. */
internal fun List<SmartZoomTarget>.settle(
    target: SmartZoomTarget?,
    point: Offset,
    boxes: List<SmartZoomBox>,
    margin: Float,
): List<SmartZoomTarget> {
    if (target?.lettering?.contains(point) != true && (target == null || target.lettering != null)) {
        // The first look missed the lettering right under the finger.
        val missed = smartZoomTargets(boxes.filter { it.score >= MISSED_SCORE }, margin).at(point)
        if (missed?.lettering?.contains(point) == true) return this + missed.copy(sure = true)
        if (target == null) return this
    }
    val region = target.region
    val confirmed = boxes.any { (rect, _, score) ->
        val shared = rect.overlap(region)
        score >= CONFIRMED_SCORE && (shared > .3f * (rect.area + region.area - shared) || shared > .7f * region.area ||
            shared > .7f * rect.area && rect.area > .15f * region.area)
    }
    if (!confirmed) return filter { it.region != region }
    val seen = if (target.balloon != null) region else boxes.filter { !it.isBalloon }.fold(region) { all, (rect) ->
        val shared = rect.overlap(all)
        if (shared > .45f * (rect.area + all.area - shared)) union(all, rect) else all
    }
    val settled = if (seen == region) target.copy(sure = true) else
        target.copy(hit = seen.inflate(margin), focus = seen, lettering = seen, sure = true)
    return map { if (it == target) settled else it }
}

private fun Rect.distanceSquared(point: Offset): Float {
    val x = maxOf(left - point.x, point.x - right, 0f)
    val y = maxOf(top - point.y, point.y - bottom, 0f)
    return x * x + y * y
}

private val Rect.area get() = width * height

private fun Rect.overlap(other: Rect) = (minOf(right, other.right) - maxOf(left, other.left)).coerceAtLeast(0f) *
    (minOf(bottom, other.bottom) - maxOf(top, other.top)).coerceAtLeast(0f)

private fun union(a: Rect, b: Rect) =
    Rect(minOf(a.left, b.left), minOf(a.top, b.top), maxOf(a.right, b.right), maxOf(a.bottom, b.bottom))

/** The input of a second look. */
internal val SMART_ZOOM_CLOSE_UP = IntSize(448, 448)

private const val INPUT_AREA = 416f * 900
private const val INPUT_STEP = 32
private const val CELL = 8
private const val MAX_CELLS = 300
private const val FAINT_TEXT_SCORE = .15f
private const val TEXT_SCORE = .45f
private const val SURE_TEXT_SCORE = .7f
private const val CONFIRMED_SCORE = .5f
private const val MISSED_SCORE = .6f
private const val BALLOON_SCORE = .5f
private const val SURE_BALLOON_SCORE = .75f
