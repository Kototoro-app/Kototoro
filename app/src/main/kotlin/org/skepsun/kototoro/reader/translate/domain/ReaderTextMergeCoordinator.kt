package org.skepsun.kototoro.reader.translate.domain

import android.graphics.Rect

internal class ReaderTextMergeCoordinator(
    private val shouldMergeFragments: (TextFragment, TextFragment) -> Boolean,
    private val mergeRects: (List<Rect>) -> Rect?,
    private val composeMergedText: (List<TextFragment>, String) -> String,
) {

    fun merge(
        fragments: List<TextFragment>,
        sourceLang: String,
    ): List<TextFragment> {
        if (fragments.size < 2) return fragments

        return group(fragments).mapNotNull { indices ->
            val group = indices.map(fragments::get)
            val mergedRect = mergeRects(group.map { it.rect }) ?: return@mapNotNull null
            val mergedText = composeMergedText(group, sourceLang).trim()
            if (mergedText.isEmpty()) {
                null
            } else {
                TextFragment(
                    rect = mergedRect,
                    text = mergedText,
                    directionHint = majorityDirection(group),
                    angleHintDegrees = majorityAngle(group),
                    isAxisAligned = group.all { it.isAxisAligned },
                    quadPoints = mergeQuadPoints(group, mergedRect),
                )
            }
        }.inPageOrder(sourceLang)
    }

    /** Groups detected lines into blocks before recognition, for recognizers that read whole blocks. */
    fun mergeRegions(regions: List<TextRegion>): List<TextRegion> {
        val fragments = regions.map { region ->
            TextFragment(
                rect = region.rect,
                text = "",
                directionHint = region.directionHint,
                angleHintDegrees = region.angleHintDegrees,
                isAxisAligned = region.isAxisAligned,
                quadPoints = region.quadPoints,
                detectorId = region.detectorId,
            )
        }
        return group(fragments, keepDistance = TOUCHING_LINE_DISTANCE).mapNotNull { indices ->
            val first = regions[indices.first()]
            val detectorId = TEXT_BLOCK_DETECTOR_ID_PREFIX + first.detectorId
            if (indices.size == 1) return@mapNotNull first.copy(detectorId = detectorId)
            val group = indices.map(fragments::get)
            val mergedRect = mergeRects(group.map { it.rect }) ?: return@mapNotNull null
            TextRegion(
                rect = mergedRect,
                confidence = indices.map { regions[it].confidence }.average().toFloat(),
                detectorId = detectorId,
                directionHint = majorityDirection(group),
                angleHintDegrees = majorityAngle(group),
                isAxisAligned = group.all { it.isAxisAligned },
                quadPoints = mergeQuadPoints(group, mergedRect),
            )
        }
    }

    /**
     * Returns the indices of each group, ordered by their first fragment. Edges up to [keepDistance] are
     * never pruned: the ratio between two near-zero distances says nothing about separate blocks.
     */
    private fun group(fragments: List<TextFragment>, keepDistance: Float = 0f): List<List<Int>> {
        val parent = IntArray(fragments.size) { it }
        val edgeDistances = linkedMapOf<Pair<Int, Int>, Float>()

        fun find(x: Int): Int {
            var current = x
            while (parent[current] != current) {
                parent[current] = parent[parent[current]]
                current = parent[current]
            }
            return current
        }

        fun union(a: Int, b: Int) {
            val rootA = find(a)
            val rootB = find(b)
            if (rootA != rootB) {
                parent[rootB] = rootA
            }
        }

        for (i in fragments.indices) {
            for (j in i + 1 until fragments.size) {
                if (shouldMergeFragments(fragments[i], fragments[j])) {
                    edgeDistances[i to j] = normalizedDistance(fragments[i], fragments[j])
                }
            }
        }

        applyEdgeDistancePruning(edgeDistances, fragments.size, keepDistance)

        for ((edge, _) in edgeDistances) {
            union(edge.first, edge.second)
        }

        val groups = linkedMapOf<Int, MutableList<Int>>()
        for (index in fragments.indices) {
            groups.getOrPut(find(index)) { mutableListOf() }.add(index)
        }
        return groups.values.toList()
    }

    private fun majorityDirection(group: List<TextFragment>): TextDirectionHint {
        if (group.isEmpty()) return TextDirectionHint.UNKNOWN
        val counts = group.groupingBy { it.directionHint }.eachCount()
        val vertical = counts[TextDirectionHint.VERTICAL] ?: 0
        val horizontal = counts[TextDirectionHint.HORIZONTAL] ?: 0
        return when {
            vertical > horizontal -> TextDirectionHint.VERTICAL
            horizontal > vertical -> TextDirectionHint.HORIZONTAL
            else -> TextDirectionHint.UNKNOWN
        }
    }

    private fun applyEdgeDistancePruning(
        edgeDistances: MutableMap<Pair<Int, Int>, Float>,
        nodeCount: Int,
        keepDistance: Float,
    ) {
        if (edgeDistances.isEmpty() || nodeCount < 3) return
        // Each edge only needs the closest neighbor distance at either end.
        val nearest = FloatArray(nodeCount) { Float.MAX_VALUE }
        for ((edge, distance) in edgeDistances) {
            nearest[edge.first] = minOf(nearest[edge.first], distance)
            nearest[edge.second] = minOf(nearest[edge.second], distance)
        }
        edgeDistances.entries.removeAll { (edge, distance) ->
            val a = nearest[edge.first]
            val b = nearest[edge.second]
            distance > keepDistance && (
                (a > 0f && distance / a > EDGE_RATIO_THRESHOLD) ||
                    (b > 0f && distance / b > EDGE_RATIO_THRESHOLD)
                )
        }
    }

    private fun majorityAngle(group: List<TextFragment>): Float {
        if (group.isEmpty()) return 0f
        val vertical = group.count { it.directionHint == TextDirectionHint.VERTICAL }
        val horizontal = group.count { it.directionHint == TextDirectionHint.HORIZONTAL }
        return if (vertical > horizontal) 90f else 0f
    }

    private fun mergeQuadPoints(group: List<TextFragment>, mergedRect: Rect): TextQuad {
        return group.firstNotNullOfOrNull { fragment ->
            fragment.quadPoints.takeIf { fragment.rect == mergedRect }
        } ?: rectToTextQuad(mergedRect)
    }

    private fun normalizedDistance(a: TextFragment, b: TextFragment): Float {
        val gapX = axisGap(a.rect.left, a.rect.right, b.rect.left, b.rect.right).toFloat()
        val gapY = axisGap(a.rect.top, a.rect.bottom, b.rect.top, b.rect.bottom).toFloat()
        val minW = minOf(a.rect.width(), b.rect.width()).coerceAtLeast(1)
        val minH = minOf(a.rect.height(), b.rect.height()).coerceAtLeast(1)
        val rectDistance = minOf(gapX / minW, gapY / minH) + maxOf(gapX / minW, gapY / minH) * 0.25f
        val quadDistance = normalizedQuadDistance(a, b)
        return if (quadDistance < rectDistance) {
            quadDistance * 0.75f + rectDistance * 0.25f
        } else {
            rectDistance
        }
    }

    private fun normalizedQuadDistance(a: TextFragment, b: TextFragment): Float {
        val minPointDistance = minimumQuadPointDistance(a.quadPoints, b.quadPoints)
        val scale = minOf(
            a.rect.width().coerceAtLeast(1),
            a.rect.height().coerceAtLeast(1),
            b.rect.width().coerceAtLeast(1),
            b.rect.height().coerceAtLeast(1),
        ).toFloat().coerceAtLeast(1f)
        return minPointDistance / scale
    }

    private fun minimumQuadPointDistance(a: TextQuad, b: TextQuad): Float {
        var best = Float.MAX_VALUE
        for ((ax, ay) in a.points) {
            for ((bx, by) in b.points) {
                val dx = ax - bx
                val dy = ay - by
                val distance = kotlin.math.sqrt(dx * dx + dy * dy)
                if (distance < best) {
                    best = distance
                }
            }
        }
        return best
    }

    private fun axisGap(aStart: Int, aEnd: Int, bStart: Int, bEnd: Int): Int {
        return when {
            aEnd < bStart -> bStart - aEnd
            bEnd < aStart -> aStart - bEnd
            else -> 0
        }
    }

    private companion object {
        const val EDGE_RATIO_THRESHOLD = 2.5f

        // Tuned on real and synthetic pages: larger values start joining separate bubbles.
        const val TOUCHING_LINE_DISTANCE = 0.1f
    }
}

/** Marks a region that was grouped before recognition; it survives in the OCR cache. */
internal const val TEXT_BLOCK_DETECTOR_ID_PREFIX = "text_block:"
internal const val BUBBLE_DETECTOR_ID_PREFIX = "bubble_detector:"

/** Whole blocks must not be merged again: merge distances grow with the box size. */
internal fun isWholeBlockDetectorId(detectorId: String): Boolean =
    detectorId.startsWith(TEXT_BLOCK_DETECTOR_ID_PREFIX) || detectorId.startsWith(BUBBLE_DETECTOR_ID_PREFIX)
