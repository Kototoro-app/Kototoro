package org.skepsun.kototoro.reader.novel.compose

import kotlin.math.roundToInt

/**
 * Source-text anchor for starting or resuming TTS from the currently visible scroll position.
 */
data class NovelTtsVisibleAnchor(
    val chapterId: Long,
    val chapterIndex: Int,
    val sourceOffset: Int,
)

internal data class VisibleNovelTextBlockSnapshot(
    val windowIndex: Int,
    val chapterId: Long,
    val chapterIndex: Int,
    val isTextBlock: Boolean,
    val sourceRange: IntRange?,
    val originalLength: Int,
    val indentLength: Int,
    val itemOffsetPx: Int,
    val itemSizePx: Int,
    val textTopInItemPx: Float = 0f,
    val textHeightPx: Float = 0f,
    val firstVisibleRenderedOffset: ((localYPx: Float) -> Int)? = null,
)

internal sealed interface NovelTtsViewportFollowDecision {
    data object InViewport : NovelTtsViewportFollowDecision

    data class ScrollToBlock(
        val blockIndex: Int,
        val scrollOffsetPx: Int = 0,
    ) : NovelTtsViewportFollowDecision
}

/**
 * Resolves the first visible text anchor in the scroll viewport, skipping image blocks and
 * mapping a partially scrolled-in paragraph to its first visible line's source offset.
 */
internal fun resolveFirstVisibleNovelTextAnchor(
    visibleItems: List<VisibleNovelTextBlockSnapshot>,
    viewportTopPx: Int = 0,
): NovelTtsVisibleAnchor? {
    for (item in visibleItems) {
        if (!item.isTextBlock) continue
        val sourceRange = item.sourceRange ?: continue
        if (item.originalLength <= 0) continue
        if (item.itemOffsetPx + item.itemSizePx <= viewportTopPx) continue

        val localYInText = (viewportTopPx - item.itemOffsetPx - item.textTopInItemPx).coerceAtLeast(0f)
        if (item.textHeightPx > 0f && localYInText >= item.textHeightPx) continue

        val renderedOffset = item.firstVisibleRenderedOffset?.invoke(localYInText) ?: 0
        val originalOffset = (renderedOffset - item.indentLength)
            .coerceIn(0, (item.originalLength - 1).coerceAtLeast(0))
        return NovelTtsVisibleAnchor(
            chapterId = item.chapterId,
            chapterIndex = item.chapterIndex,
            sourceOffset = sourceRange.first + originalOffset,
        )
    }
    return null
}

/**
 * Maps a chapter-relative [highlightRange] onto a block's rendered text range [0, textLength),
 * accounting for any leading paragraph indent not present in [sourceRange].
 */
internal fun computeNovelTtsLocalHighlightRange(
    sourceRange: IntRange?,
    highlightRange: IntRange?,
    textLength: Int,
    indentDelta: Int = 0,
): IntRange? {
    if (sourceRange == null || highlightRange == null || textLength <= 0) return null
    val start = maxOf(sourceRange.first, highlightRange.first)
    val end = minOf(sourceRange.last, highlightRange.last)
    if (start > end) return null
    val localStart = (start - sourceRange.first + indentDelta).coerceIn(0, textLength)
    val localEndExclusive = (end - sourceRange.first + 1 + indentDelta).coerceIn(localStart, textLength)
    if (localEndExclusive <= localStart) return null
    return localStart until localEndExclusive
}

/**
 * Finds the window block index for [chapterId] whose [sourceRange] contains or is closest to [highlightRange].
 */
internal fun findNovelTtsTargetBlockIndex(
    blocks: List<Pair<Long, IntRange?>>,
    chapterId: Long,
    highlightRange: IntRange,
): Int {
    val exactIndex = blocks.indexOfFirst { (blockChapterId, sourceRange) ->
        blockChapterId == chapterId && sourceRange != null &&
            maxOf(sourceRange.first, highlightRange.first) <= minOf(sourceRange.last, highlightRange.last)
    }
    if (exactIndex >= 0) return exactIndex

    val nextIndex = blocks.indexOfFirst { (blockChapterId, sourceRange) ->
        blockChapterId == chapterId && sourceRange != null && sourceRange.first >= highlightRange.first
    }
    if (nextIndex >= 0) return nextIndex

    return blocks.indexOfLast { (blockChapterId, sourceRange) ->
        blockChapterId == chapterId && sourceRange != null && sourceRange.first <= highlightRange.first
    }
}

/**
 * Decides whether the viewport should auto-scroll to keep the spoken block/line visible.
 * Only triggers a scroll when the spoken line/block has left the visible viewport.
 */
internal fun resolveNovelTtsViewportFollow(
    targetBlockIndex: Int,
    visibleItemOffsetPx: Int?,
    visibleItemSizePx: Int?,
    viewportTopPx: Int,
    viewportBottomPx: Int,
    textTopInItemPx: Float = 0f,
    spokenLineTopInTextPx: Float? = null,
    spokenLineBottomInTextPx: Float? = null,
): NovelTtsViewportFollowDecision {
    if (targetBlockIndex < 0) return NovelTtsViewportFollowDecision.InViewport
    if (visibleItemOffsetPx == null || visibleItemSizePx == null) {
        return NovelTtsViewportFollowDecision.ScrollToBlock(blockIndex = targetBlockIndex, scrollOffsetPx = 0)
    }
    if (spokenLineTopInTextPx != null && spokenLineBottomInTextPx != null) {
        val lineTopInViewport = visibleItemOffsetPx + textTopInItemPx + spokenLineTopInTextPx
        val lineBottomInViewport = visibleItemOffsetPx + textTopInItemPx + spokenLineBottomInTextPx
        if (lineTopInViewport < viewportTopPx || lineBottomInViewport > viewportBottomPx) {
            val targetOffset = (textTopInItemPx + spokenLineTopInTextPx).roundToInt().coerceAtLeast(0)
            return NovelTtsViewportFollowDecision.ScrollToBlock(
                blockIndex = targetBlockIndex,
                scrollOffsetPx = targetOffset,
            )
        }
        return NovelTtsViewportFollowDecision.InViewport
    }
    if (visibleItemOffsetPx + visibleItemSizePx <= viewportTopPx || visibleItemOffsetPx >= viewportBottomPx) {
        return NovelTtsViewportFollowDecision.ScrollToBlock(blockIndex = targetBlockIndex, scrollOffsetPx = 0)
    }
    return NovelTtsViewportFollowDecision.InViewport
}
