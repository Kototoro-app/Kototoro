package org.skepsun.kototoro.reader.translate.domain

import android.graphics.Bitmap
import android.graphics.Rect

internal class ReaderBubbleRenderCoordinator(
    private val isLikelyGarbledText: (String) -> Boolean,
    private val shouldSuppressRenderedBubble: (String, String, String) -> Boolean,
    private val isLikelySpeechBubbleRegion: (Bitmap, android.graphics.Rect) -> Boolean,
    private val prepareTranslatedBubble: (BubbleInput, String, Int, Int, Boolean) -> PreparedBubble?,
    private val qualityFilterEnabled: () -> Boolean,
    private val log: (() -> String) -> Unit,
) {

    fun prepareBubbles(
        bubbleInputs: List<BubbleInput>,
        translatedMap: Map<String, String>,
        targetLang: String,
        bitmap: Bitmap,
        bubbleTranslations: Map<Int, String> = emptyMap(),
    ): BubbleRenderPreparationResult {
        val preparedBubbles = mutableListOf<PreparedBubble>()
        var nonEmptyTranslatedCount = 0
        for ((index, bubble) in bubbleInputs.withIndex()) {
            val translated = (bubbleTranslations[index] ?: translatedMap[bubble.sourceText]).orEmpty().trim()
            if (translated.isBlank()) continue
            nonEmptyTranslatedCount++
            if (qualityFilterEnabled() && isLikelyGarbledText(translated)) {
                log {
                    "bubble render skipped_garbled index=$index"
                }
                continue
            }
            if (shouldSuppressRenderedBubble(bubble.sourceText, translated, targetLang)) {
                log {
                    "bubble render suppressed index=$index"
                }
                continue
            }
            val bubbleLikeRegion = if (bubble.detectorAnchored) {
                true
            } else {
                when (bubble.classId) {
                    2 -> false // RT-DETR text_free
                    1 -> true  // RT-DETR text_bubble
                    else -> isLikelySpeechBubbleRegion(bitmap, bubble.rect) // Legacy Model fallback (classId=0)
                }
            }
            val prepared = prepareTranslatedBubble(
                bubble,
                translated,
                bitmap.width,
                bitmap.height,
                bubbleLikeRegion,
            )
            if (prepared == null) {
                log {
                    "bubble render skipped_layout index=$index"
                }
                continue
            }
            prepared.debugOverlay?.let { overlay ->
                log {
                    "bubble debug diagnosis=${overlay.diagnosis} detectorAnchored=${overlay.detectorAnchored} vertical=${overlay.verticalPreferred} " +
                        "source=${overlay.sourceRect} content=${overlay.contentRect} prepared=${overlay.preparedRect} contentArea=${overlay.contentAreaRect}"
                }
            }
            preparedBubbles.add(prepared.copy(inputIndex = index))
        }
        val filteredBubbles = suppressSparseOverlappingBubbles(preparedBubbles)
        return BubbleRenderPreparationResult(
            preparedBubbles = filteredBubbles,
            nonEmptyTranslatedCount = nonEmptyTranslatedCount,
        )
    }

    private fun suppressSparseOverlappingBubbles(
        bubbles: List<PreparedBubble>,
    ): List<PreparedBubble> {
        if (bubbles.size < 2) return bubbles
        val boxes = bubbles.mapIndexed { index, bubble ->
            val backgroundRect = bubbleBackgroundRect(bubble)
            val contentRect = bubbleContentRect(bubble)
            ReaderBubbleOverlapBox(
                index = index,
                background = backgroundRect.toTextRect(),
                content = contentRect.toTextRect(),
            )
        }
        val result = ReaderBubbleOverlap.suppressSparseOverlaps(boxes)
        result.removed.forEach { removal ->
            log {
                "bubble render suppressed_overlap sparseFill=${"%.2f".format(removal.fillRatio)} " +
                    "background=${removal.background.toAndroidRect()} content=${removal.content.toAndroidRect()}"
            }
        }
        val keptIndices = result.keptIndices.toSet()
        return bubbles.filterIndexed { index, _ -> index in keptIndices }
    }

    private fun bubbleBackgroundRect(bubble: PreparedBubble): Rect {
        if (bubble.segments.isEmpty()) return Rect(bubble.rect)
        return mergeRects(bubble.segments.map { it.backgroundRect }) ?: Rect(bubble.rect)
    }

    private fun bubbleContentRect(bubble: PreparedBubble): Rect {
        if (bubble.segments.isNotEmpty()) {
            return mergeRects(bubble.segments.map { it.contentRect }) ?: bubbleContentRectFromPadding(bubble)
        }
        return bubbleContentRectFromPadding(bubble)
    }

    private fun bubbleContentRectFromPadding(bubble: PreparedBubble): Rect {
        return Rect(
            bubble.rect.left + bubble.padding,
            bubble.rect.top + bubble.padding,
            bubble.rect.left + bubble.padding + bubble.contentWidth,
            bubble.rect.top + bubble.padding + bubble.contentHeight,
        )
    }

    private fun mergeRects(rects: List<Rect>): Rect? {
        return ReaderTextMerge.mergedRect(rects.map { it.toTextRect() })?.toAndroidRect()
    }
}
