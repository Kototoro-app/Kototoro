package org.skepsun.kototoro.reader.translate.domain

import java.util.Locale

private const val AUTO_LANGUAGE = "auto"
private const val DEFAULT_SOURCE_LANGUAGE = "ja"
internal const val MANGA_OCR_RECOGNIZER_MODEL_ID = "mangaocr_2025_onnx"
internal const val MANGA_48PX_CTC_RECOGNIZER_MODEL_ID = "manga_48px_ctc_onnx"

private val supportedTranslationLanguages = setOf(
    "ar",
    "bg",
    "bn",
    "ca",
    "cs",
    "da",
    "de",
    "el",
    "en",
    "es",
    "fi",
    "fr",
    "hi",
    "hr",
    "id",
    "it",
    "ja",
    "ko",
    "nl",
    "pl",
    "pt",
    "ro",
    "ru",
    "sk",
    "sv",
    "th",
    "tl",
    "tr",
    "uk",
    "vi",
    "zh",
)

fun isAutoReaderTranslationLanguage(language: String?): Boolean {
    return language.normalizeReaderTranslationLanguageTag() == AUTO_LANGUAGE
}

fun resolveReaderTranslationSourceLanguage(
    preferredLanguage: String?,
    contentLanguage: String?,
): String {
    val normalizedPreference = preferredLanguage.normalizeReaderTranslationLanguageTag()
    return if (normalizedPreference == AUTO_LANGUAGE) {
        contentLanguage.normalizeReaderTranslationLanguageTag()
            ?.takeIf { it in supportedTranslationLanguages }
            ?: DEFAULT_SOURCE_LANGUAGE
    } else {
        normalizedPreference
            ?.takeIf { it in supportedTranslationLanguages }
            ?: DEFAULT_SOURCE_LANGUAGE
    }
}

fun String?.normalizeReaderTranslationLanguageTag(): String? {
    return this
        ?.trim()
        ?.lowercase()
        ?.replace('_', '-')
        ?.substringBefore('-')
        ?.ifBlank { null }
}

fun resolveAutomaticReaderOcrLanguage(
    translatedLanguage: String?,
    sourceLanguage: String?,
    branch: String? = null,
): String? {
    return sequenceOf(resolveReaderBranchLanguage(branch), translatedLanguage, sourceLanguage)
        .mapNotNull { it.normalizeReaderTranslationLanguageTag() }
        .firstOrNull { it !in unknownContentLanguages }
}

/** The language that OCR models are chosen for: the source language set by the user, else the one of the content. */
fun resolveReaderOcrLanguage(preferredLanguage: String?, contentLanguage: String?): String? {
    return preferredLanguage.normalizeReaderTranslationLanguageTag()
        ?.takeIf { it in supportedTranslationLanguages }
        ?: contentLanguage.normalizeReaderTranslationLanguageTag()
}

/**
 * Japanese uses CharSpot; Chinese, English and Korean use Hayai. Installations that only have a former default keep it
 * until the new one is installed, so that a page does not have to wait for the download.
 */
internal fun resolveAutomaticReaderRecognizerModelId(
    language: String?,
    isModelInstalled: (String) -> Boolean = { true },
): String {
    val lineRecognizer = resolveAutomaticPaddleRecognizerModelId(language)
    val candidates = when (ReaderOcrLanguageGroup.of(language)) {
        ReaderOcrLanguageGroup.JAPANESE -> listOf(
            CharSpotOcrReaderTextRecognizer.MODEL_ID,
            CharSpotOcrReaderTextRecognizer.FORMER_MODEL_ID,
            MANGA_OCR_RECOGNIZER_MODEL_ID,
        )

        ReaderOcrLanguageGroup.CHINESE,
        ReaderOcrLanguageGroup.ENGLISH,
        ReaderOcrLanguageGroup.KOREAN,
        -> listOf(
            HayaiOcrReaderTextRecognizer.MODEL_ID,
            HayaiOcrReaderTextRecognizer.FORMER_MODEL_ID,
            lineRecognizer,
        )

        else -> return lineRecognizer
    }
    return candidates.firstOrNull(isModelInstalled) ?: candidates.first()
}

/**
 * CharSpot and Hayai read whole blocks, which the RT-DETR detector returns directly. The other recognizers keep DBNet,
 * and so do these two while RT-DETR is still missing, so that a page does not have to wait for the download.
 */
internal fun resolveAutomaticReaderDetectorModelId(
    recognizerModelId: String,
    isModelInstalled: (String) -> Boolean = { true },
): String {
    val waitsForRtDetr = !isModelInstalled(BubbleReaderTextDetector.COMIC_TEXT_RT_DETR_MODEL_ID) &&
        isModelInstalled(DefaultDbNetTextDetector.MODEL_ID)
    return if (recognizerModelId in wholeBlockRecognizerModelIds && !waitsForRtDetr) {
        BubbleReaderTextDetector.COMIC_TEXT_RT_DETR_MODEL_ID
    } else {
        DefaultDbNetTextDetector.MODEL_ID
    }
}

internal val wholeBlockRecognizerModelIds = setOf(
    CharSpotOcrReaderTextRecognizer.MODEL_ID,
    CharSpotOcrReaderTextRecognizer.FORMER_MODEL_ID,
    HayaiOcrReaderTextRecognizer.MODEL_ID,
    HayaiOcrReaderTextRecognizer.FORMER_MODEL_ID,
)

/** Recognizers with their own pipeline. All others run in [PaddleReaderOcrEngine] and read single lines. */
internal val ownPipelineRecognizerModelIds =
    wholeBlockRecognizerModelIds + MANGA_OCR_RECOGNIZER_MODEL_ID + BaberuOcrReaderTextRecognizer.MODEL_ID

/** RT-DETR returns whole blocks. Line recognizers cannot read those, so DBNet finds the lines inside each block. */
internal fun needsLinesInsideBlocks(recognizerModelId: String, detectorModelId: String): Boolean {
    return detectorModelId == BubbleReaderTextDetector.COMIC_TEXT_RT_DETR_MODEL_ID &&
        recognizerModelId !in ownPipelineRecognizerModelIds
}

internal fun resolveReaderBranchLanguage(branch: String?): String? {
    val normalizedBranch = branch?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: return null
    val matches = branchLanguageMarkers.mapNotNull { (language, markers) ->
        language.takeIf { markers.any { marker -> normalizedBranch.containsLanguageMarker(marker) } }
    }.distinct()
    return matches.singleOrNull()
}

private fun String.containsLanguageMarker(marker: String): Boolean {
    if (marker.any { !it.isLetterOrDigit() && it != '-' }) {
        return contains(marker)
    }
    return Regex("(?<![\\p{L}\\p{N}])${Regex.escape(marker)}(?![\\p{L}\\p{N}])")
        .containsMatchIn(this)
}

private val branchLanguageMarkers: Map<String, Set<String>> by lazy {
    supportedTranslationLanguages.associateWith { language ->
        val locale = Locale.forLanguageTag(language)
        buildSet {
            add(language)
            add(locale.getDisplayLanguage(Locale.ENGLISH))
            add(locale.getDisplayLanguage(locale))
            add(locale.getDisplayLanguage(Locale.SIMPLIFIED_CHINESE))
            add(locale.getDisplayLanguage(Locale.TRADITIONAL_CHINESE))
        }.mapTo(linkedSetOf()) { it.trim().lowercase(Locale.ROOT) }
            .filterTo(linkedSetOf()) { it.isNotEmpty() }
    }
}

private val unknownContentLanguages = setOf(
    "all",
    "auto",
    "multi",
    "multilingual",
    "und",
    "unknown",
)
