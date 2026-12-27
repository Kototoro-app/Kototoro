package org.skepsun.kototoro.reader.translate.domain

data class ReaderBubbleOverlapBox(
    val index: Int,
    val background: TextRect,
    val content: TextRect,
)

data class ReaderBubbleOverlapRemoval(
    val index: Int,
    val background: TextRect,
    val content: TextRect,
    val fillRatio: Float,
)

data class ReaderBubbleOverlapResult(
    val keptIndices: List<Int>,
    val removed: List<ReaderBubbleOverlapRemoval>,
)

/**
 * Android's sparse-fill overlap suppression moved to commonMain so iOS uses the same decision when two prepared
 * bubbles overlap. A larger, mostly empty background that duplicates a fuller bubble is dropped, keeping the
 * original indices of the survivors.
 */
object ReaderBubbleOverlap {
    const val OVERLAP_SUPPRESSION_MIN_RATIO = 0.58f
    const val SPARSE_OVERLAP_MIN_AREA_MULTIPLIER = 1.9f
    const val SPARSE_OVERLAP_MAX_FILL_RATIO = 0.34f
    const val SPARSE_OVERLAP_MIN_FILL_RATIO_GAP = 0.16f
    const val SPARSE_OVERLAP_MAX_CONTENT_AREA_MULTIPLIER = 1.1f

    fun suppressSparseOverlaps(boxes: List<ReaderBubbleOverlapBox>): ReaderBubbleOverlapResult {
        if (boxes.size < 2) {
            return ReaderBubbleOverlapResult(
                keptIndices = boxes.map { it.index },
                removed = emptyList(),
            )
        }
        val footprints = boxes.mapIndexed { position, box ->
            val backgroundArea = ReaderPageLayout.rectArea(box.background)
            val contentArea = ReaderPageLayout.rectArea(box.content).coerceAtMost(backgroundArea)
            Footprint(
                position = position,
                box = box,
                backgroundArea = backgroundArea,
                contentArea = contentArea,
                fillRatio = contentArea / backgroundArea,
            )
        }
        val removed = BooleanArray(boxes.size)
        val removals = mutableListOf<ReaderBubbleOverlapRemoval>()
        for (i in footprints.indices) {
            if (removed[i]) continue
            for (j in i + 1 until footprints.size) {
                if (removed[j]) continue
                val first = footprints[i]
                val second = footprints[j]
                val overlap = ReaderPageLayout.overlapArea(first.box.background, second.box.background)
                if (overlap <= 0f) continue
                val overlapRatio = overlap / minOf(first.backgroundArea, second.backgroundArea)
                if (overlapRatio < OVERLAP_SUPPRESSION_MIN_RATIO) continue
                val loser = when {
                    shouldSuppressCandidate(first, second) -> first
                    shouldSuppressCandidate(second, first) -> second
                    else -> null
                } ?: continue
                removed[loser.position] = true
                removals += ReaderBubbleOverlapRemoval(
                    index = loser.box.index,
                    background = loser.box.background,
                    content = loser.box.content,
                    fillRatio = loser.fillRatio,
                )
            }
        }
        return ReaderBubbleOverlapResult(
            keptIndices = footprints.filterNot { removed[it.position] }.map { it.box.index },
            removed = removals,
        )
    }

    private fun shouldSuppressCandidate(candidate: Footprint, other: Footprint): Boolean {
        if (candidate.backgroundArea < other.backgroundArea * SPARSE_OVERLAP_MIN_AREA_MULTIPLIER) return false
        if (candidate.fillRatio > SPARSE_OVERLAP_MAX_FILL_RATIO) return false
        if (other.fillRatio < candidate.fillRatio + SPARSE_OVERLAP_MIN_FILL_RATIO_GAP) return false
        if (candidate.contentArea > other.contentArea * SPARSE_OVERLAP_MAX_CONTENT_AREA_MULTIPLIER) return false
        val candidateContainsOtherContent = ReaderPageLayout.contains(candidate.box.background, other.box.content)
        val contentOverlap = ReaderPageLayout.overlapArea(candidate.box.content, other.box.content)
        return candidateContainsOtherContent || contentOverlap > 0f
    }

    private data class Footprint(
        val position: Int,
        val box: ReaderBubbleOverlapBox,
        val backgroundArea: Float,
        val contentArea: Float,
        val fillRatio: Float,
    )
}
