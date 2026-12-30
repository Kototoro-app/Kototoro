package org.skepsun.kototoro.reader.ui.compose

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import kotlin.math.abs

/**
 * Follows the drawn edge of a speech balloon that the detector has already found. [pixels] is a small picture around
 * [balloon]; the paper colour is taken from right around the [lettering]. A long tail or a joined balloon is rounded
 * off where it leaves the detected box. Returns a closed outline in the same pixels, or null when the paper is not
 * enclosed, so an open balloon is never cut out half.
 */
internal fun traceBalloon(
    pixels: IntArray,
    width: Int,
    height: Int,
    balloon: Rect,
    lettering: Rect,
): List<Offset>? {
    val shade = paperShade(pixels, width, height, lettering) ?: return null
    // Thin lines turn pale in a small picture; a stricter match with the paper still sees them.
    for (tolerance in TOLERANCES) {
        val paper = BooleanArray(pixels.size) { isPaper(pixels[it], shade, tolerance) }
        fillBalloon(paper, width, height, balloon, lettering, limit = null)?.let { return it }
    }
    val limit = roundedBox(width, height, balloon.inflate(maxOf(balloon.width, balloon.height) * .02f))
    for (tolerance in TOLERANCES) {
        val paper = BooleanArray(pixels.size) { isPaper(pixels[it], shade, tolerance) }
        fillBalloon(paper, width, height, balloon, lettering, limit)?.let { return it }
    }
    return null
}

private fun fillBalloon(
    paper: BooleanArray,
    width: Int,
    height: Int,
    balloon: Rect,
    lettering: Rect,
    limit: BooleanArray?,
): List<Offset>? {
    // Closing off gaps of a pixel or two keeps the fill inside sketchy lines.
    val core = grow(paper, width, height, 1, outward = false)
    val queue = IntArray(paper.size)
    val filled = BooleanArray(paper.size)
    var end = 0
    lettering.inflate(2f).forEachPixel(width, height) { i ->
        if (core[i] && limit?.get(i) != false) {
            filled[i] = true
            queue[end++] = i
        }
    }
    flood(filled, queue, end, width, height) { core[it] && limit?.get(it) != false }
    if (limit != null) {
        // How much of the rounding is an opening in the balloon rather than its own edge.
        var rim = 0
        var open = 0
        for (i in limit.indices) {
            if (!limit[i] || !touchesOutside(limit, i, width, height)) continue
            rim++
            if (filled[i]) open++
        }
        if (open > rim * MAX_OPENING) return null
    }
    cutNecks(filled, queue, width, height, lettering, if (limit == null) NECK else NECK * 2)
    // Whatever the outside cannot reach belongs to the balloon, including the letters.
    val outside = BooleanArray(paper.size)
    end = 0
    for (i in paper.indices) {
        val x = i % width
        val edge = x == 0 || x == width - 1 || i < width || i >= paper.size - width
        if (!edge) continue
        if (filled[i]) return null
        outside[i] = true
        queue[end++] = i
    }
    flood(outside, queue, end, width, height) { !filled[it] }
    var mask = BooleanArray(paper.size) { !outside[it] }
    // Letters that touch the edge would leave a notch.
    val closed = close(mask, width, height)
    lettering.forEachPixel(width, height) { if (closed[it]) mask[it] = true }
    // Drop hairlines that escaped, then take the inked border in.
    mask = grow(mask, width, height, 2, outward = false)
    mask = grow(mask, width, height, 2 + 1 + BORDER, outward = true)
    val outline = largestLoop(mask, width, height) ?: return null
    var total = 0
    var covered = 0
    lettering.forEachPixel(width, height) { total++; if (mask[it]) covered++ }
    if (covered < total * .97f || overlap(outline.bounds(), balloon) < .7f) return null
    return smooth(outline)
}

/**
 * Paper that leaks through a small gap spreads along the outside of the balloon. Dropping everything that hangs on by
 * less than twice [radius] removes it; growing back a little further than that keeps spikes and tails.
 */
private fun cutNecks(filled: BooleanArray, queue: IntArray, width: Int, height: Int, lettering: Rect, radius: Int) {
    val body = filled.copyOf()
    val closed = close(filled, width, height)
    lettering.forEachPixel(width, height) { if (closed[it]) body[it] = true }
    val thick = grow(body, width, height, radius, outward = false)
    val kept = BooleanArray(body.size)
    var end = 0
    lettering.forEachPixel(width, height) {
        if (thick[it]) {
            kept[it] = true
            queue[end++] = it
        }
    }
    if (end == 0) return
    flood(kept, queue, end, width, height) { thick[it] }
    val reach = grow(kept, width, height, radius * 2 + 2, outward = true)
    // Only paper connected to the kept part within that reach comes back.
    end = 0
    for (i in kept.indices) if (kept[i]) queue[end++] = i
    flood(kept, queue, end, width, height) { body[it] && reach[it] }
    for (i in filled.indices) filled[i] = filled[i] && kept[i]
}

private fun close(mask: BooleanArray, width: Int, height: Int) =
    grow(grow(mask, width, height, NOTCH, outward = true), width, height, NOTCH, outward = false)

internal fun List<Offset>.bounds() = Rect(minOf { it.x }, minOf { it.y }, maxOf { it.x }, maxOf { it.y })

/** The most common shade around the letters. */
private fun paperShade(pixels: IntArray, width: Int, height: Int, lettering: Rect): Int? {
    val counts = IntArray(4096)
    lettering.inflate(3f).forEachPixel(width, height) { counts[bin(pixels[it])]++ }
    val best = counts.indices.maxBy { counts[it] }
    if (counts[best] == 0) return null
    // Average the shade itself: the strict tolerances are finer than a bin.
    var red = 0
    var green = 0
    var blue = 0
    lettering.inflate(3f).forEachPixel(width, height) {
        val pixel = pixels[it]
        if (bin(pixel) == best) {
            red += pixel shr 16 and 255
            green += pixel shr 8 and 255
            blue += pixel and 255
        }
    }
    val count = counts[best]
    return (red / count shl 16) or (green / count shl 8) or (blue / count)
}

private fun isPaper(pixel: Int, shade: Int, tolerance: Int) =
    abs((pixel shr 16 and 255) - (shade shr 16 and 255)) <= tolerance &&
        abs((pixel shr 8 and 255) - (shade shr 8 and 255)) <= tolerance &&
        abs((pixel and 255) - (shade and 255)) <= tolerance

/** A box with generously rounded sides, about the shape most balloons have. */
private fun roundedBox(width: Int, height: Int, box: Rect) = BooleanArray(width * height) {
    val dx = (it % width + .5f - box.center.x) / (box.width / 2)
    val dy = (it / width + .5f - box.center.y) / (box.height / 2)
    dx * dx * dx * dx + dy * dy * dy * dy <= 1f
}

private fun touchesOutside(mask: BooleanArray, i: Int, width: Int, height: Int): Boolean {
    val x = i % width
    return x == 0 || x == width - 1 || i < width || i >= width * (height - 1) ||
        !mask[i - 1] || !mask[i + 1] || !mask[i - width] || !mask[i + width]
}

private inline fun Rect.forEachPixel(width: Int, height: Int, action: (Int) -> Unit) {
    for (y in top.toInt().coerceAtLeast(0)..bottom.toInt().coerceAtMost(height - 1)) {
        for (x in left.toInt().coerceAtLeast(0)..right.toInt().coerceAtMost(width - 1)) action(y * width + x)
    }
}

private fun bin(pixel: Int) = (pixel shr 20 and 15 shl 8) or (pixel shr 12 and 15 shl 4) or (pixel shr 4 and 15)

private inline fun flood(
    reached: BooleanArray,
    queue: IntArray,
    start: Int,
    width: Int,
    height: Int,
    open: (Int) -> Boolean,
) {
    var end = start
    var head = 0
    while (head < end) {
        val i = queue[head++]
        val x = i % width
        for (side in 0..3) {
            val next = when (side) {
                0 -> if (x > 0) i - 1 else continue
                1 -> if (x < width - 1) i + 1 else continue
                2 -> if (i >= width) i - width else continue
                else -> if (i < width * (height - 1)) i + width else continue
            }
            if (!reached[next] && open(next)) {
                reached[next] = true
                queue[end++] = next
            }
        }
    }
}

/** Grows or shrinks by [steps] pixels, measured with a 3-4 chamfer distance. */
private fun grow(mask: BooleanArray, width: Int, height: Int, steps: Int, outward: Boolean): BooleanArray {
    val far = Int.MAX_VALUE / 2
    val distance = IntArray(mask.size) { if (mask[it] == outward) 0 else far }
    for (y in 0 until height) for (x in 0 until width) {
        val i = y * width + x
        var d = distance[i]
        if (d == 0) continue
        if (x > 0) d = minOf(d, distance[i - 1] + 3)
        if (y > 0) {
            d = minOf(d, distance[i - width] + 3)
            if (x > 0) d = minOf(d, distance[i - width - 1] + 4)
            if (x < width - 1) d = minOf(d, distance[i - width + 1] + 4)
        }
        distance[i] = d
    }
    for (y in height - 1 downTo 0) for (x in width - 1 downTo 0) {
        val i = y * width + x
        var d = distance[i]
        if (d == 0) continue
        if (x < width - 1) d = minOf(d, distance[i + 1] + 3)
        if (y < height - 1) {
            d = minOf(d, distance[i + width] + 3)
            if (x < width - 1) d = minOf(d, distance[i + width + 1] + 4)
            if (x > 0) d = minOf(d, distance[i + width - 1] + 4)
        }
        distance[i] = d
    }
    return BooleanArray(mask.size) { (distance[it] <= steps * 3) == outward }
}

/** Walks the pixel edges with the mask on the right and keeps the longest loop. */
private fun largestLoop(mask: BooleanArray, width: Int, height: Int): List<Offset>? {
    fun at(x: Int, y: Int) = x in 0 until width && y in 0 until height && mask[y * width + x]
    val seen = BooleanArray(mask.size)
    var best: List<Offset>? = null
    for (start in mask.indices) {
        val sx = start % width
        val sy = start / width
        if (seen[start] || !mask[start] || at(sx, sy - 1)) continue
        val loop = ArrayList<Offset>()
        var x = sx
        var y = sy
        var dx = 1
        var dy = 0
        do {
            loop += Offset(x.toFloat(), y.toFloat())
            // Heading right along the top of a pixel.
            if (dx == 1) seen[y * width + x] = true
            x += dx
            y += dy
            // The pixels ahead on the left and on the right of the corner just reached.
            val left = when {
                dx == 1 -> at(x, y - 1)
                dx == -1 -> at(x - 1, y)
                dy == 1 -> at(x, y)
                else -> at(x - 1, y - 1)
            }
            val right = when {
                dx == 1 -> at(x, y)
                dx == -1 -> at(x - 1, y - 1)
                dy == 1 -> at(x - 1, y)
                else -> at(x, y - 1)
            }
            val old = dx
            if (left) {
                dx = dy
                dy = -old
            } else if (!right) {
                dx = -dy
                dy = old
            }
        } while (x != sx || y != sy || dx != 1)
        if (loop.size > (best?.size ?: 0)) best = loop
    }
    return best?.takeIf { it.size >= 24 }
}

private fun smooth(loop: List<Offset>): List<Offset> {
    val size = loop.size
    return (0 until size step 2).map { i ->
        var x = 0f
        var y = 0f
        var total = 0
        for (d in -SMOOTHING..SMOOTHING) {
            val weight = SMOOTHING + 1 - abs(d)
            val point = loop[(i + d + size) % size]
            x += point.x * weight
            y += point.y * weight
            total += weight
        }
        Offset(x / total, y / total)
    }
}

private fun overlap(a: Rect, b: Rect): Float {
    val shared = a.intersect(b)
    if (shared.width <= 0 || shared.height <= 0) return 0f
    val common = shared.width * shared.height
    return common / (a.width * a.height + b.width * b.height - common)
}

private val TOLERANCES = intArrayOf(44, 24, 12)
private const val MAX_OPENING = .3f
private const val NOTCH = 5
private const val NECK = 4
private const val BORDER = 2
private const val SMOOTHING = 5
