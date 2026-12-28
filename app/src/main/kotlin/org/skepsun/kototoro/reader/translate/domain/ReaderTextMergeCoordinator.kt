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
        val inBlocks = fragments.isNotEmpty() &&
            fragments.all { it.detectorId.startsWith(BLOCK_LINE_DETECTOR_ID_PREFIX) }
        if (fragments.size < 2 && !inBlocks) return fragments

        val groups = if (inBlocks) {
            fragments.indices.groupBy { fragments[it].detectorId }.values
        } else {
            group(fragments)
        }
        return groups.mapNotNull { indices ->
            val group = indices.map(fragments::get)
            val mergedRect = mergeRects(group.map { it.rect }) ?: return@mapNotNull null
            val mergedText = composeMergedText(group, sourceLang).trim()
            if (mergedText.isEmpty()) {
                null
            } else {
                val sharedGroup = group.map { it.toMergeFragment() }
                TextFragment(
                    rect = mergedRect,
                    text = mergedText,
                    directionHint = ReaderTextMerge.majorityDirection(sharedGroup),
                    angleHintDegrees = ReaderTextMerge.majorityAngle(sharedGroup),
                    isAxisAligned = group.all { it.isAxisAligned },
                    quadPoints = ReaderTextMerge.mergeQuadPoints(sharedGroup, mergedRect.toTextRect()),
                    detectorId = if (inBlocks) blockDetectorId(group.first().detectorId) else "",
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
        return group(fragments, keepDistance = ReaderTextMerge.TOUCHING_LINE_DISTANCE).mapNotNull { indices ->
            val first = regions[indices.first()]
            val detectorId = TEXT_BLOCK_DETECTOR_ID_PREFIX + first.detectorId
            if (indices.size == 1) return@mapNotNull first.copy(detectorId = detectorId)
            val group = indices.map(fragments::get)
            val mergedRect = mergeRects(group.map { it.rect }) ?: return@mapNotNull null
            val sharedGroup = group.map { it.toMergeFragment() }
            TextRegion(
                rect = mergedRect,
                confidence = indices.map { regions[it].confidence }.average().toFloat(),
                detectorId = detectorId,
                directionHint = ReaderTextMerge.majorityDirection(sharedGroup),
                angleHintDegrees = ReaderTextMerge.majorityAngle(sharedGroup),
                isAxisAligned = group.all { it.isAxisAligned },
                quadPoints = ReaderTextMerge.mergeQuadPoints(sharedGroup, mergedRect.toTextRect()),
            )
        }
    }

    private fun group(fragments: List<TextFragment>, keepDistance: Float = 0f): List<List<Int>> {
        return ReaderTextMerge.groupIndices(
            items = fragments,
            toFragment = { it.toMergeFragment() },
            keepDistance = keepDistance,
            shouldMerge = { a, b -> shouldMergeFragments(a, b) },
        )
    }
}

/** Marks a line that belongs to a detected block, followed by the block's index and its own detector ID. */
internal const val BLOCK_LINE_DETECTOR_ID_PREFIX = "block_line:"

private fun blockDetectorId(lineDetectorId: String): String =
    lineDetectorId.removePrefix(BLOCK_LINE_DETECTOR_ID_PREFIX).substringAfter(':')

/** Keeps the [lines] that lie in one of the [blocks] and marks each with the block that covers most of it. */
internal fun assignLinesToBlocks(lines: List<TextRegion>, blocks: List<TextRegion>): List<TextRegion> {
    return lines.mapNotNull { line ->
        val index = blocks.indices.maxByOrNull { overlapArea(line.rect, blocks[it].rect) } ?: return@mapNotNull null
        val lineArea = (line.rect.right - line.rect.left).toLong() * (line.rect.bottom - line.rect.top)
        if (overlapArea(line.rect, blocks[index].rect) * 2 < lineArea) return@mapNotNull null
        line.copy(detectorId = "$BLOCK_LINE_DETECTOR_ID_PREFIX$index:${blocks[index].detectorId}")
    }
}

private fun overlapArea(a: Rect, b: Rect): Long {
    val width = (minOf(a.right, b.right) - maxOf(a.left, b.left)).coerceAtLeast(0)
    val height = (minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)).coerceAtLeast(0)
    return width.toLong() * height
}
