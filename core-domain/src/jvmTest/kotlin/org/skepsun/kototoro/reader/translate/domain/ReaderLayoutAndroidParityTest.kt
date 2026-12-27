package org.skepsun.kototoro.reader.translate.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.random.Random

/** The shared rules against the whole-pixel arithmetic Android used before they moved here. */
class ReaderLayoutAndroidParityTest {
    private data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val width get() = right - left
        val height get() = bottom - top
        val area get() = max(1, width) * max(1, height)
        fun shared() = TextRect(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat())
        operator fun contains(other: Box) = left < right && top < bottom &&
            left <= other.left && top <= other.top && right >= other.right && bottom >= other.bottom
        fun overlap(other: Box): Int {
            val w = min(right, other.right) - max(left, other.left)
            val h = min(bottom, other.bottom) - max(top, other.top)
            return if (w <= 0 || h <= 0) 0 else w * h
        }
    }

    private fun TextRect.box() = Box(left.toInt(), top.toInt(), right.toInt(), bottom.toInt())

    private fun Random.box(limit: Int, maxSide: Int = limit / 2): Box {
        val left = nextInt(limit)
        val top = nextInt(limit)
        return Box(left, top, left + nextInt(1, maxSide), top + nextInt(1, maxSide))
    }

    private fun Random.inside(outer: Box): Box {
        val left = nextInt(outer.left, outer.right)
        val top = nextInt(outer.top, outer.bottom)
        return Box(left, top, nextInt(left, outer.right) + 1, nextInt(top, outer.bottom) + 1)
    }

    @Test
    fun `page intersection matches for every box that reaches the page`() {
        val random = Random(1)
        repeat(CASES) {
            val width = random.nextInt(2, 3000)
            val height = random.nextInt(2, 3000)
            val left = random.nextInt(-200, width)
            val top = random.nextInt(-200, height)
            val right = random.nextInt(max(1, left + 1), width + 300)
            val bottom = random.nextInt(max(1, top + 1), height + 300)
            val box = Box(left, top, right, bottom)
            val expected = Box(
                box.left.coerceIn(0, width - 1), box.top.coerceIn(0, height - 1),
                box.right.coerceIn(1, width), box.bottom.coerceIn(1, height),
            )
            assertEquals(
                expected,
                ReaderPageLayout.intersectWithPage(box.shared(), width.toFloat(), height.toFloat())?.box(),
            )
        }
    }

    @Test
    fun `sparse overlaps drop the same bubbles`() {
        val random = Random(2)
        var dropped = 0
        repeat(CASES) {
            val boxes = List(random.nextInt(2, 7)) {
                // Crowded, so that many boxes cover one another.
                val background = random.box(limit = 60, maxSide = 200)
                background to random.inside(background)
            }
            val expected = sparseSurvivors(boxes)
            dropped += boxes.size - expected.size
            val actual = ReaderBubbleOverlap.suppressSparseOverlaps(
                boxes.mapIndexed { index, (background, content) ->
                    ReaderBubbleOverlapBox(index, background.shared(), content.shared())
                },
            )
            assertEquals(expected, actual.keptIndices)
        }
        check(dropped > 100) { "only $dropped bubbles dropped" }
    }

    private fun sparseSurvivors(boxes: List<Pair<Box, Box>>): List<Int> {
        val removed = BooleanArray(boxes.size)
        fun contentArea(i: Int) = min(boxes[i].second.area, boxes[i].first.area)
        fun fill(i: Int) = contentArea(i).toFloat() / boxes[i].first.area.toFloat()
        fun loses(a: Int, b: Int) = boxes[a].first.area >= boxes[b].first.area * 1.9f &&
            fill(a) <= 0.34f && fill(b) >= fill(a) + 0.16f && contentArea(a) <= contentArea(b) * 1.1f &&
            (boxes[b].second in boxes[a].first || boxes[a].second.overlap(boxes[b].second) > 0)
        for (i in boxes.indices) {
            if (removed[i]) continue
            for (j in i + 1 until boxes.size) {
                if (removed[j]) continue
                val overlap = boxes[i].first.overlap(boxes[j].first)
                if (overlap <= 0) continue
                if (overlap.toFloat() / min(boxes[i].first.area, boxes[j].first.area).toFloat() < 0.58f) continue
                if (loses(i, j)) removed[i] = true else if (loses(j, i)) removed[j] = true
            }
        }
        return boxes.indices.filterNot { removed[it] }
    }

    @Test
    fun `segments project to the same boxes`() {
        val random = Random(3)
        repeat(CASES) {
            val union = random.box(1000)
            val sources = List(random.nextInt(1, 5)) { random.inside(union) }
            val outer = random.box(1000)
            val actual = ReaderTextSegments.projectContentRects(
                union.shared(), sources.map { it.shared() }, outer.shared(),
            )
            assertEquals(sources.mapNotNull { projected(union, it, outer) }, actual.map { it.box() })
        }
    }

    private fun projected(union: Box, rect: Box, outer: Box): Box? {
        val scaleX = outer.width.toFloat() / union.width.toFloat()
        val scaleY = outer.height.toFloat() / union.height.toFloat()
        val centerX = outer.left +
            ((rect.left + rect.right) * 0.5f - union.left.toFloat()) / union.width.toFloat() * outer.width.toFloat()
        val centerY = outer.top +
            ((rect.top + rect.bottom) * 0.5f - union.top.toFloat()) / union.height.toFloat() * outer.height.toFloat()
        val width = max(1, (rect.width.toFloat() * min(scaleX, 1.28f)).roundToInt())
        val height = max(1, (rect.height.toFloat() * min(scaleY, 1.28f)).roundToInt())
        var left = (centerX - width / 2f).roundToInt()
        var top = (centerY - height / 2f).roundToInt()
        var right = left + width
        var bottom = top + height
        if (left < outer.left) { left = outer.left; right = left + width }
        if (top < outer.top) { top = outer.top; bottom = top + height }
        if (right > outer.right) { right = outer.right; left = right - width }
        if (bottom > outer.bottom) { bottom = outer.bottom; top = bottom - height }
        return Box(
            left.coerceIn(outer.left, outer.right - 1), top.coerceIn(outer.top, outer.bottom - 1),
            right.coerceIn(left + 1, outer.right), bottom.coerceIn(top + 1, outer.bottom),
        ).takeIf { it.width > 1 && it.height > 1 }
    }

    @Test
    fun `segment padding reference and overlap match`() {
        val random = Random(4)
        repeat(CASES) {
            val boxes = List(random.nextInt(1, 5)) { random.box(200) }
            val shared = boxes.map { it.shared() }
            val maxPadding = random.nextInt(1, 14)
            val regions = boxes.mapNotNull {
                val padding = min(maxPadding, max(1, min(it.width, it.height) / 8))
                Box(it.left + padding, it.top + padding, it.right - padding, it.bottom - padding)
                    .takeIf { inner -> inner.width > 1 && inner.height > 1 }
            }
            assertEquals(regions, ReaderTextSegments.buildRegions(shared, maxPadding).map { it.content.box() })
            assertEquals(
                boxes.sortedBy { it.area }[(boxes.size - 1) / 2],
                ReaderTextSegments.resolveReferenceRect(shared)?.box(),
            )
            val overlapping = boxes.indices.any { i ->
                (i + 1 until boxes.size).any { j ->
                    val overlap = boxes[i].overlap(boxes[j])
                    overlap > 0 && overlap.toFloat() / min(boxes[i].area, boxes[j].area).toFloat() >= 0.18f
                }
            }
            assertEquals(overlapping, ReaderTextSegments.hasExcessiveOverlap(shared))
        }
    }

    @Test
    fun `font bounds and the horizontal walk match`() {
        val random = Random(5)
        repeat(CASES) {
            val width = random.nextInt(1, 900)
            val height = random.nextInt(1, 900)
            val text = "字 ".repeat(random.nextInt(1, 80))
            val length = text.length / 2
            val area = Math.sqrt(width.toDouble() * height * 0.45 / length).toFloat()
            val initial = max(18f, min(48f, min(area, min(height * 0.42f, width * 0.58f))))
            assertEquals(
                initial,
                ReaderPageLayout.horizontalInitialFontSize(text, width.toFloat(), height.toFloat(), 18f, 48f),
            )
            val largest = max(18f, min(48f, min(height * 0.82f, width * 0.82f)))
            assertEquals(largest, ReaderPageLayout.horizontalMaxFontSize(width.toFloat(), height.toFloat(), 18f, 48f))
            assertEquals(
                max(18f, min(48f, min(height * 0.48f, width * 0.82f))),
                ReaderPageLayout.verticalMaxFontSize(width.toFloat(), height.toFloat(), 18f, 48f),
            )

            fun lines(size: Float) = ceil(length / max(1, (width / size).toInt()).toDouble()).toInt()
            fun textHeight(size: Float) = ceil(lines(size) * size * 1.05f).toInt()
            fun textWidth(size: Float) = ceil(size * min(length, max(1, (width / size).toInt()))).toInt()
            val tolerance = max(6, (width * 0.04f).toInt())
            var size = initial
            while ((textHeight(size) > height || textWidth(size) - width - tolerance > 0) && size > 15f) {
                size = max(15f, size - 1f)
            }
            val fit = ReaderPageLayout.fitHorizontalFontSize(
                width = width.toFloat(), height = height.toFloat(), minimumFontSize = 15f, maximumFontSize = initial,
                widthTolerance = tolerance.toFloat(), step = 1f,
            ) { ReaderTextMeasurement(textWidth(it).toFloat(), textHeight(it).toFloat()) }
            assertEquals(size, fit.fontSize)
        }
    }

    @Test
    fun `vertical fit matches`() {
        val random = Random(6)
        repeat(CASES) {
            val width = random.nextInt(1, 300)
            val height = random.nextInt(1, 600)
            val count = random.nextInt(1, 120)
            val initial = random.nextInt(5, 60) + random.nextFloat()
            fun cell(size: Float) = ceil(max(size * 1.18f, size + max(2f, size * 0.16f)).toDouble()).toInt()
            fun columns(cell: Int) = ceil(count / max(1, height / cell).toDouble()).toInt()
            var size = initial.coerceIn(8f, 40f)
            while (columns(cell(size)) > max(1, width / cell(size)) && size > 8f) size = max(8f, size - 1f)
            val cell = cell(size)
            val rows = max(1, height / cell)
            val truncated = columns(cell) > max(1, width / cell)
            val fit = ReaderPageLayout.fitVerticalText(
                List(count) { "字" }, width, height, initial, 8f, 40f,
            ) { ReaderPageLayout.verticalCellSize(it, it) }!!
            assertEquals(size, fit.textSize)
            assertEquals(cell, fit.cellSize)
            assertEquals(rows, fit.rowCapacity)
            assertEquals(columns(cell) * cell, fit.requiredWidth)
            assertEquals(min(rows, count) * cell, fit.requiredHeight)
            assertEquals(truncated, fit.truncated)
            assertEquals(max(0, count - rows * max(1, width / cell)), fit.overflow)
        }
    }

    private companion object {
        const val CASES = 2000
    }
}
