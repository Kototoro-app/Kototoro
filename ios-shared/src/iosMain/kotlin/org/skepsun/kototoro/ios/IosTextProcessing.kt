package org.skepsun.kototoro.ios

import kotlin.math.roundToInt
import org.skepsun.kototoro.reader.translate.domain.ReaderTextFilter
import org.skepsun.kototoro.reader.translate.domain.ReaderTextMerge
import org.skepsun.kototoro.reader.translate.domain.TextDirectionHint
import org.skepsun.kototoro.reader.translate.domain.TextMergeFragment
import org.skepsun.kototoro.reader.translate.domain.TextRect
import org.skepsun.kototoro.reader.translate.domain.inferTextDirectionHint
import org.skepsun.kototoro.reader.translate.domain.rectToTextQuad

/** A line or block in normalized top-left coordinates; [lineSize] is the lettering thickness as a page fraction. */
data class IosTextMergeBlock(
    val left: Double,
    val top: Double,
    val right: Double,
    val bottom: Double,
    val text: String,
    val vertical: Boolean,
    val lineSize: Double,
)

/** Shared OCR line merge for Swift, equivalent to Android's ReaderTextMergeCoordinator. */
object IosTextMerge {
    /**
     * Groups [blocks] with the shared Android rules. [width] and [height] are the page's real pixel dimensions:
     * normalized boundaries are rounded into page pixels before grouping, so the Android pixel thresholds apply
     * exactly. [spacing] defaults to 0.9, matching Android's 0.85 + 3 px rule; other values scale the distance.
     * The returned rects are the exact unions of the original blocks picked by group index, and [language] controls
     * reading order and text concatenation.
     */
    fun merge(
        blocks: List<IosTextMergeBlock>,
        width: Int,
        height: Int,
        spacing: Double = ReaderTextMerge.DEFAULT_SPACING.toDouble(),
        language: String = "",
    ): List<IosTextMergeBlock> {
        if (blocks.isEmpty()) return emptyList()
        val pageWidth = width.coerceAtLeast(1)
        val pageHeight = height.coerceAtLeast(1)
        val safeSpacing = spacing.takeIf { it.isFinite() }?.toFloat() ?: ReaderTextMerge.DEFAULT_SPACING
        val fragments = blocks.map { block ->
            val rect = TextRect(
                left = roundBound(block.left * pageWidth),
                top = roundBound(block.top * pageHeight),
                right = roundBound(block.right * pageWidth),
                bottom = roundBound(block.bottom * pageHeight),
            )
            val direction = if (block.vertical) {
                TextDirectionHint.VERTICAL
            } else {
                inferTextDirectionHint(rect, block.text)
            }
            TextMergeFragment(
                rect = rect,
                text = block.text,
                directionHint = direction,
                angleHintDegrees = if (direction == TextDirectionHint.VERTICAL) 90f else 0f,
                isAxisAligned = true,
                quadPoints = rectToTextQuad(rect),
            )
        }
        return ReaderTextMerge.mergeFragments(fragments, language, ReaderTextMerge.iosOptions(safeSpacing)).map { group ->
            val source = group.indices.map { blocks[it] }
            val sizes = source.map { it.lineSize }.sorted()
            IosTextMergeBlock(
                left = source.minOf { it.left },
                top = source.minOf { it.top },
                right = source.maxOf { it.right },
                bottom = source.maxOf { it.bottom },
                text = group.text,
                vertical = when (group.directionHint) {
                    TextDirectionHint.VERTICAL -> true
                    TextDirectionHint.HORIZONTAL -> false
                    TextDirectionHint.UNKNOWN -> source.firstOrNull()?.vertical ?: false
                },
                lineSize = sizes[sizes.size / 2],
            )
        }
    }

    fun isWholeBlockDetectorId(detectorId: String): Boolean =
        org.skepsun.kototoro.reader.translate.domain.isWholeBlockDetectorId(detectorId)

    private fun roundBound(value: Double): Float {
        return if (value.isFinite()) value.roundToInt().toFloat() else 0f
    }
}

/** Shared OCR source noise filtering, normalization and translation quality filtering for Swift. */
object IosTextFilter {
    fun isNoiseSourceText(text: String): Boolean = ReaderTextFilter.isNoiseSourceText(text)

    fun normalizeSourceText(text: String, language: String): String =
        ReaderTextMerge.normalizeSourceText(text, language)

    fun isLikelyGarbledText(text: String): Boolean = ReaderTextFilter.isLikelyGarbledText(text)

    fun isAcceptableTranslation(
        sourceText: String,
        translatedText: String,
        sourceLanguage: String,
        targetLanguage: String,
        qualityFilterEnabled: Boolean,
    ): Boolean = ReaderTextFilter.isAcceptableTranslation(
        sourceText = sourceText,
        translatedText = translatedText,
        sourceLang = sourceLanguage,
        targetLang = targetLanguage,
        qualityFilterEnabled = qualityFilterEnabled,
    )

    /**
     * Keeps the result aligned with [sources]/[translations]; rejected translations become empty strings so the
     * caller keeps the block indices, source rects and line sizes unchanged.
     */
    fun filterTranslations(
        sources: List<String>,
        translations: List<String>,
        sourceLanguage: String,
        targetLanguage: String,
        qualityFilterEnabled: Boolean,
    ): List<String> = ReaderTextFilter.filterTranslations(
        sources = sources,
        translations = translations,
        sourceLang = sourceLanguage,
        targetLang = targetLanguage,
        qualityFilterEnabled = qualityFilterEnabled,
    )
}
