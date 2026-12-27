package org.skepsun.kototoro.reader.translate.domain

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Marks a region that was grouped before recognition; it survives in the OCR cache. */
const val TEXT_BLOCK_DETECTOR_ID_PREFIX = "text_block:"
const val BUBBLE_DETECTOR_ID_PREFIX = "bubble_detector:"

/** Whole blocks must not be merged again: merge distances grow with the box size. */
fun isWholeBlockDetectorId(detectorId: String): Boolean =
    detectorId.startsWith(TEXT_BLOCK_DETECTOR_ID_PREFIX) || detectorId.startsWith(BUBBLE_DETECTOR_ID_PREFIX)

data class TextMergeFragment(
    val rect: TextRect,
    val text: String,
    val directionHint: TextDirectionHint = inferTextDirectionHint(rect, text),
    val angleHintDegrees: Float = inferTextAngleHintDegrees(rect, text),
    val isAxisAligned: Boolean = true,
    val quadPoints: TextQuad = rectToTextQuad(rect),
)

/**
 * @property spacing how many line thicknesses apart two fragments may sit and still merge (iOS default 0.9).
 * @property gapAllowance extra distance in the same coordinate unit as [TextRect] (Android's 3dp).
 * @property columnBucketWidth bucket width in the same coordinate unit used to tell Japanese columns apart.
 */
data class TextMergeOptions(
    val spacing: Float = ReaderTextMerge.DEFAULT_SPACING,
    val gapAllowance: Float = 0f,
    val columnBucketWidth: Float = 1f,
)

data class MergedTextGroup(
    val indices: List<Int>,
    val rect: TextRect,
    val text: String,
    val directionHint: TextDirectionHint,
    val angleHintDegrees: Float,
    val isAxisAligned: Boolean,
    val quadPoints: TextQuad,
)

/**
 * Shared OCR line grouping and text composition for Android and iOS. The geometry rules are Android's
 * [ReaderTextMergeRules] logic, parameterized by [TextMergeOptions] so iOS can keep its spacing slider.
 */
object ReaderTextMerge {
    const val DEFAULT_SPACING = 0.9f
    const val DEFAULT_GAP_PIXELS = 3f
    const val DEFAULT_COLUMN_BUCKET_PIXELS = 24f
    const val TOUCHING_LINE_DISTANCE = 0.1f

    private const val LEGACY_MAX_GAP_SCALE = 0.85f
    private const val MIN_OVERLAP_RATIO = 0.18f
    private const val INFLATION_LIMIT = 2.2f
    private const val DISTANCE_SCALE = 2.2f
    private const val EDGE_RATIO_THRESHOLD = 2.5f

    private val HYPHENATED_LINE_BREAK_REGEX = Regex("""(?<=\p{L})[\-‐‑‒–—]\s*[\r\n]+\s*(?=\p{L})""")
    private val INLINE_HYPHENATED_WORD_REGEX = Regex("""(?<=\p{L})[\-‐‑‒–—]\s+(?=\p{L})""")
    private val INLINE_SPACE_REGEX = Regex("""[ \t]{2,}""")

    /** The options matching Android's existing rules: 0.85 line thickness plus 3dp. */
    fun androidOptions(gapAllowance: Float, columnBucketWidth: Float): TextMergeOptions {
        return TextMergeOptions(
            spacing = LEGACY_MAX_GAP_SCALE,
            gapAllowance = gapAllowance,
            columnBucketWidth = columnBucketWidth,
        )
    }

    /**
     * iOS's spacing slider is in line thicknesses: 0.9 is the default and matches Android's 0.85 line scale
     * plus 3 pixels and the 24 pixel Japanese column bucket. Other values scale the threshold proportionally.
     */
    fun iosOptions(spacing: Float): TextMergeOptions {
        val safeSpacing = spacing.takeIf { it.isFinite() } ?: DEFAULT_SPACING
        val factor = (safeSpacing / DEFAULT_SPACING).coerceAtLeast(0f)
        return TextMergeOptions(
            spacing = LEGACY_MAX_GAP_SCALE * factor,
            gapAllowance = DEFAULT_GAP_PIXELS * factor,
            columnBucketWidth = DEFAULT_COLUMN_BUCKET_PIXELS,
        )
    }

    fun shouldMerge(
        a: TextMergeFragment,
        b: TextMergeFragment,
        options: TextMergeOptions = TextMergeOptions(),
    ): Boolean {
        return shouldMergeBoxes(
            aLeft = a.rect.left,
            aTop = a.rect.top,
            aRight = a.rect.right,
            aBottom = a.rect.bottom,
            aText = a.text,
            aDirectionHint = a.directionHint,
            aAngleHintDegrees = a.angleHintDegrees,
            aAxisAligned = a.isAxisAligned,
            bLeft = b.rect.left,
            bTop = b.rect.top,
            bRight = b.rect.right,
            bBottom = b.rect.bottom,
            bText = b.text,
            bDirectionHint = b.directionHint,
            bAngleHintDegrees = b.angleHintDegrees,
            bAxisAligned = b.isAxisAligned,
            options = options,
        )
    }

    /**
     * Allocation-free rule entry for platform adapters that call the predicate inside the O(n^2) pair loop.
     * [inferTextDirectionHint] and the same Android thresholds apply here as in the fragment overload.
     */
    fun shouldMergeBoxes(
        aLeft: Float,
        aTop: Float,
        aRight: Float,
        aBottom: Float,
        aText: String,
        aDirectionHint: TextDirectionHint,
        aAngleHintDegrees: Float,
        aAxisAligned: Boolean,
        bLeft: Float,
        bTop: Float,
        bRight: Float,
        bBottom: Float,
        bText: String,
        bDirectionHint: TextDirectionHint,
        bAngleHintDegrees: Float,
        bAxisAligned: Boolean,
        options: TextMergeOptions,
    ): Boolean {
        val aWidth = aRight - aLeft
        val aHeight = aBottom - aTop
        val bWidth = bRight - bLeft
        val bHeight = bBottom - bTop
        if (!isUsableBox(aLeft, aTop, aRight, aBottom, aWidth, aHeight) ||
            !isUsableBox(bLeft, bTop, bRight, bBottom, bWidth, bHeight)
        ) {
            return false
        }
        val aDirection = effectiveDirectionHint(aDirectionHint, aWidth, aHeight, aText)
        val bDirection = effectiveDirectionHint(bDirectionHint, bWidth, bHeight, bText)
        if (aAxisAligned && bAxisAligned) {
            val aAngle = effectiveAngleHintDegrees(
                aAngleHintDegrees, aDirectionHint, aWidth, aHeight, aText,
            )
            val bAngle = effectiveAngleHintDegrees(
                bAngleHintDegrees, bDirectionHint, bWidth, bHeight, bText,
            )
            val angleDiff = abs(aAngle - bAngle)
            if (angleDiff in 45.1f..134.9f) {
                return false
            }
        }
        if (
            aDirection != TextDirectionHint.UNKNOWN &&
            bDirection != TextDirectionHint.UNKNOWN &&
            aDirection != bDirection
        ) {
            return false
        }
        val dx = abs(floor((aLeft + aRight) / 2f) - floor((bLeft + bRight) / 2f))
        val dy = abs(floor((aTop + aBottom) / 2f) - floor((bTop + bBottom) / 2f))
        val minW = min(aWidth, bWidth).coerceAtLeast(1f)
        val minH = min(aHeight, bHeight).coerceAtLeast(1f)
        val xOverlap = overlapLen(aLeft, aRight, bLeft, bRight)
        val yOverlap = overlapLen(aTop, aBottom, bTop, bBottom)
        val xOverlapRatio = xOverlap / minW
        val yOverlapRatio = yOverlap / minH
        val gapX = axisGap(aLeft, aRight, bLeft, bRight)
        val gapY = axisGap(aTop, aBottom, bTop, bBottom)
        val maxGapX = minW * options.spacing + options.gapAllowance
        val maxGapY = minH * options.spacing + options.gapAllowance
        val preferColumnMerge = when {
            aDirection == TextDirectionHint.VERTICAL || bDirection == TextDirectionHint.VERTICAL -> true
            aDirection == TextDirectionHint.HORIZONTAL || bDirection == TextDirectionHint.HORIZONTAL -> false
            isLikelyVertical(aDirection, aWidth, aHeight) && isLikelyVertical(bDirection, bWidth, bHeight) -> true
            isLikelyHorizontal(aDirection, aWidth, aHeight) && isLikelyHorizontal(bDirection, bWidth, bHeight) -> false
            else -> {
                val avgWidth = (aWidth + bWidth) / 2f
                val avgHeight = (aHeight + bHeight) / 2f
                avgHeight > avgWidth * 1.2f
            }
        }
        val sameColumnCandidate =
            yOverlapRatio >= (MIN_OVERLAP_RATIO * 1.35f) &&
                gapX <= maxGapX * 0.95f &&
                dx <= minW * 1.85f
        val sameRowCandidate =
            xOverlapRatio >= (MIN_OVERLAP_RATIO * 1.35f) &&
                gapY <= maxGapY * 0.95f &&
                dy <= minH * 1.85f
        val primaryAxisAligned = if (preferColumnMerge) sameColumnCandidate else sameRowCandidate
        if (!primaryAxisAligned) return false
        // Reject pair if merged area grows too much compared with two source boxes.
        val mergedWidth = max(aRight, bRight) - min(aLeft, bLeft)
        val mergedHeight = max(aBottom, bBottom) - min(aTop, bTop)
        val sumArea = aWidth.coerceAtLeast(0f) * aHeight.coerceAtLeast(0f) +
            bWidth.coerceAtLeast(0f) * bHeight.coerceAtLeast(0f)
        val mergedArea = mergedWidth.coerceAtLeast(0f) * mergedHeight.coerceAtLeast(0f)
        if (sumArea > 0f) {
            val inflation = mergedArea / sumArea
            if (inflation > INFLATION_LIMIT && xOverlapRatio < 0.45f && yOverlapRatio < 0.45f) return false
        }
        // Final center-distance guard.
        return dx <= minW * DISTANCE_SCALE && dy <= minH * DISTANCE_SCALE
    }

    private fun isUsableBox(left: Float, top: Float, right: Float, bottom: Float, width: Float, height: Float): Boolean {
        return left.isFinite() && top.isFinite() && right.isFinite() && bottom.isFinite() &&
            width > 0f && height > 0f
    }

    private fun isLikelyVertical(
        direction: TextDirectionHint,
        width: Float,
        height: Float,
    ): Boolean {
        return when (direction) {
            TextDirectionHint.VERTICAL -> true
            TextDirectionHint.HORIZONTAL -> false
            TextDirectionHint.UNKNOWN -> height > width * 1.2f
        }
    }

    private fun isLikelyHorizontal(
        direction: TextDirectionHint,
        width: Float,
        height: Float,
    ): Boolean {
        return when (direction) {
            TextDirectionHint.HORIZONTAL -> true
            TextDirectionHint.VERTICAL -> false
            TextDirectionHint.UNKNOWN -> width >= height * 0.85f
        }
    }

    private fun effectiveDirectionHint(
        directionHint: TextDirectionHint,
        width: Float,
        height: Float,
        text: String,
    ): TextDirectionHint {
        if (directionHint != TextDirectionHint.UNKNOWN) {
            return directionHint
        }
        return inferTextDirectionFromSize(width, height, text)
    }

    private fun effectiveAngleHintDegrees(
        angleHintDegrees: Float,
        directionHint: TextDirectionHint,
        width: Float,
        height: Float,
        text: String,
    ): Float {
        if (angleHintDegrees != 0f || directionHint == TextDirectionHint.HORIZONTAL) {
            return angleHintDegrees
        }
        return when (inferTextDirectionFromSize(width, height, text)) {
            TextDirectionHint.VERTICAL -> 90f
            TextDirectionHint.HORIZONTAL -> 0f
            TextDirectionHint.UNKNOWN -> 0f
        }
    }

    private fun overlapLen(aStart: Float, aEnd: Float, bStart: Float, bEnd: Float): Float {
        return (min(aEnd, bEnd) - max(aStart, bStart)).coerceAtLeast(0f)
    }

    private fun axisGap(aStart: Float, aEnd: Float, bStart: Float, bEnd: Float): Float {
        return when {
            aEnd < bStart -> bStart - aEnd
            bEnd < aStart -> aStart - bEnd
            else -> 0f
        }
    }

    /**
     * Returns the indices of each group, ordered by their first item. Edges up to [keepDistance] are never pruned:
     * the ratio between two near-zero distances says nothing about separate blocks.
     */
    fun <T> groupIndices(
        items: List<T>,
        toFragment: (T) -> TextMergeFragment,
        keepDistance: Float = 0f,
        shouldMerge: (T, T) -> Boolean,
    ): List<List<Int>> {
        if (items.isEmpty()) return emptyList()
        val fragments = items.map(toFragment)
        val parent = IntArray(items.size) { it }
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

        for (i in items.indices) {
            for (j in i + 1 until items.size) {
                if (shouldMerge(items[i], items[j])) {
                    edgeDistances[i to j] = normalizedDistance(fragments[i], fragments[j])
                }
            }
        }
        applyEdgeDistancePruning(edgeDistances, items.size, keepDistance)
        for ((edge, _) in edgeDistances) {
            union(edge.first, edge.second)
        }
        val groups = linkedMapOf<Int, MutableList<Int>>()
        for (index in items.indices) {
            groups.getOrPut(find(index)) { mutableListOf() }.add(index)
        }
        return groups.values.toList()
    }

    fun groupFragments(
        fragments: List<TextMergeFragment>,
        options: TextMergeOptions = TextMergeOptions(),
        keepDistance: Float = 0f,
    ): List<List<Int>> {
        return groupIndices(fragments, { it }, keepDistance) { a, b -> shouldMerge(a, b, options) }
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
            nearest[edge.first] = min(nearest[edge.first], distance)
            nearest[edge.second] = min(nearest[edge.second], distance)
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

    private fun normalizedDistance(a: TextMergeFragment, b: TextMergeFragment): Float {
        val gapX = axisGap(a.rect.left, a.rect.right, b.rect.left, b.rect.right)
        val gapY = axisGap(a.rect.top, a.rect.bottom, b.rect.top, b.rect.bottom)
        val minW = min(a.rect.width, b.rect.width).coerceAtLeast(1f)
        val minH = min(a.rect.height, b.rect.height).coerceAtLeast(1f)
        val rectDistance = min(gapX / minW, gapY / minH) + max(gapX / minW, gapY / minH) * 0.25f
        val quadDistance = normalizedQuadDistance(a, b)
        return if (quadDistance < rectDistance) {
            quadDistance * 0.75f + rectDistance * 0.25f
        } else {
            rectDistance
        }
    }

    private fun normalizedQuadDistance(a: TextMergeFragment, b: TextMergeFragment): Float {
        val minPointDistance = minimumQuadPointDistance(a.quadPoints, b.quadPoints)
        val scale = minOf(
            a.rect.width.coerceAtLeast(1f),
            a.rect.height.coerceAtLeast(1f),
            b.rect.width.coerceAtLeast(1f),
            b.rect.height.coerceAtLeast(1f),
        ).coerceAtLeast(1f)
        return minPointDistance / scale
    }

    private fun minimumQuadPointDistance(a: TextQuad, b: TextQuad): Float {
        var best = Float.MAX_VALUE
        for ((ax, ay) in a.points) {
            for ((bx, by) in b.points) {
                val dx = ax - bx
                val dy = ay - by
                val distance = sqrt(dx * dx + dy * dy)
                if (distance < best) {
                    best = distance
                }
            }
        }
        return best
    }

    fun mergedRect(rects: List<TextRect>): TextRect? {
        if (rects.isEmpty()) return null
        var left = rects[0].left
        var top = rects[0].top
        var right = rects[0].right
        var bottom = rects[0].bottom
        for (i in 1 until rects.size) {
            left = min(left, rects[i].left)
            top = min(top, rects[i].top)
            right = max(right, rects[i].right)
            bottom = max(bottom, rects[i].bottom)
        }
        return TextRect(left, top, right, bottom)
    }

    fun majorityDirection(fragments: List<TextMergeFragment>): TextDirectionHint {
        if (fragments.isEmpty()) return TextDirectionHint.UNKNOWN
        val counts = fragments.groupingBy { it.directionHint }.eachCount()
        val vertical = counts[TextDirectionHint.VERTICAL] ?: 0
        val horizontal = counts[TextDirectionHint.HORIZONTAL] ?: 0
        return when {
            vertical > horizontal -> TextDirectionHint.VERTICAL
            horizontal > vertical -> TextDirectionHint.HORIZONTAL
            else -> TextDirectionHint.UNKNOWN
        }
    }

    fun majorityAngle(fragments: List<TextMergeFragment>): Float {
        if (fragments.isEmpty()) return 0f
        val vertical = fragments.count { it.directionHint == TextDirectionHint.VERTICAL }
        val horizontal = fragments.count { it.directionHint == TextDirectionHint.HORIZONTAL }
        return if (vertical > horizontal) 90f else 0f
    }

    fun mergeQuadPoints(fragments: List<TextMergeFragment>, mergedRect: TextRect): TextQuad {
        return fragments.firstNotNullOfOrNull { fragment ->
            fragment.quadPoints.takeIf { fragment.rect == mergedRect }
        } ?: rectToTextQuad(mergedRect)
    }

    fun isJapaneseSourceLanguage(sourceLang: String): Boolean {
        return sourceLang.trim().lowercase().startsWith("ja")
    }

    fun isLikelyColumnLayout(rects: List<TextRect>, columnBucketWidth: Float): Boolean {
        if (rects.size < 2) return false
        val avgWidth = rects.map { it.width }.average()
        val avgHeight = rects.map { it.height }.average()
        val bucket = columnBucketWidth.takeIf { it.isFinite() && it > 0f } ?: 1f
        val xBuckets = rects.map { (it.centerX / bucket).toInt() }.toSet().size
        return avgHeight > avgWidth * 1.2 && xBuckets >= 2
    }

    fun <T> orderInPage(
        items: List<T>,
        sourceLang: String,
        rect: (T) -> TextRect,
    ): List<T> {
        if (items.size < 2) return items
        return orderInPage(items, items.map(rect), sourceLang)
    }

    private fun <T> orderInPage(
        items: List<T>,
        rects: List<TextRect>,
        sourceLang: String,
    ): List<T> {
        if (items.size < 2) return items
        val orderedIndices = orderOcrRowsByFloat(
            items = items.indices.toList(),
            sourceLang = sourceLang,
            centerX = { rects[it].centerX },
            centerY = { rects[it].centerY },
            height = { rects[it].height },
        )
        return orderedIndices.map { items[it] }
    }

    fun <T> sortForReadingOrder(
        items: List<T>,
        sourceLang: String,
        columnBucketWidth: Float,
        rect: (T) -> TextRect,
    ): List<T> {
        if (items.isEmpty()) return emptyList()
        val rects = items.map(rect)
        return if (isJapaneseSourceLanguage(sourceLang) && isLikelyColumnLayout(rects, columnBucketWidth)) {
            items.indices.sortedWith(
                compareByDescending<Int> { rects[it].centerX }
                    .thenBy { rects[it].centerY }
            )
                .map { items[it] }
        } else {
            orderInPage(items, rects, sourceLang)
        }
    }

    fun sortFragmentsForReadingOrder(
        fragments: List<TextMergeFragment>,
        sourceLang: String,
        columnBucketWidth: Float,
    ): List<TextMergeFragment> {
        return sortForReadingOrder(fragments, sourceLang, columnBucketWidth) { it.rect }
    }

    fun composeGroupedText(
        fragments: List<TextMergeFragment>,
        sourceLang: String,
        columnBucketWidth: Float,
    ): String {
        if (fragments.isEmpty()) return ""
        val isJapanese = isJapaneseSourceLanguage(sourceLang)
        val sorted = sortFragmentsForReadingOrder(fragments, sourceLang, columnBucketWidth)
        val separator = when {
            isJapanese && isLikelyColumnLayout(fragments.map { it.rect }, columnBucketWidth) -> "\n"
            isJapanese || sourceLang.trim().lowercase().startsWith("zh") -> ""
            else -> " "
        }
        return sorted.joinToString(separator) { it.text.trim() }.trim()
    }

    fun normalizeSourceText(text: String, sourceLang: String): String {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || isJapaneseSourceLanguage(sourceLang)) return trimmed
        return trimmed
            .replace(HYPHENATED_LINE_BREAK_REGEX, "")
            .replace(INLINE_HYPHENATED_WORD_REGEX, "")
            .replace(INLINE_SPACE_REGEX, " ")
            .trim()
    }

    fun mergeFragments(
        fragments: List<TextMergeFragment>,
        sourceLang: String,
        options: TextMergeOptions = TextMergeOptions(),
        keepDistance: Float = 0f,
    ): List<MergedTextGroup> {
        if (fragments.isEmpty()) return emptyList()
        val merged = groupFragments(fragments, options, keepDistance).mapNotNull { indices ->
            val group = indices.map(fragments::get)
            val mergedRect = mergedRect(group.map { it.rect }) ?: return@mapNotNull null
            val mergedText = composeGroupedText(group, sourceLang, options.columnBucketWidth).trim()
            if (mergedText.isEmpty()) {
                null
            } else {
                MergedTextGroup(
                    indices = indices,
                    rect = mergedRect,
                    text = mergedText,
                    directionHint = majorityDirection(group),
                    angleHintDegrees = majorityAngle(group),
                    isAxisAligned = group.all { it.isAxisAligned },
                    quadPoints = mergeQuadPoints(group, mergedRect),
                )
            }
        }
        return orderInPage(merged, sourceLang) { it.rect }
    }
}
