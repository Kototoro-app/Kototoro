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
                val sharedGroup = group.map { it.toMergeFragment() }
                TextFragment(
                    rect = mergedRect,
                    text = mergedText,
                    directionHint = ReaderTextMerge.majorityDirection(sharedGroup),
                    angleHintDegrees = ReaderTextMerge.majorityAngle(sharedGroup),
                    isAxisAligned = group.all { it.isAxisAligned },
                    quadPoints = ReaderTextMerge.mergeQuadPoints(sharedGroup, mergedRect.toTextRect()),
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
