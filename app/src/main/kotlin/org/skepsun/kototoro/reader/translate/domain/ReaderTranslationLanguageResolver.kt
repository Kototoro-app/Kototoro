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

/**
 * Japanese uses CharSpot. Installations that only have MangaOCR, the former default, keep it until
 * CharSpot is installed, so that a page does not have to wait for the download.
 */
internal fun resolveAutomaticReaderRecognizerModelId(
    language: String?,
    isModelInstalled: (String) -> Boolean = { true },
): String {
    return when {
        language.normalizeReaderTranslationLanguageTag() != "ja" -> resolveAutomaticPaddleRecognizerModelId(language)
        !isModelInstalled(CharSpotOcrReaderTextRecognizer.MODEL_ID) &&
            isModelInstalled(MANGA_OCR_RECOGNIZER_MODEL_ID) -> MANGA_OCR_RECOGNIZER_MODEL_ID
        else -> CharSpotOcrReaderTextRecognizer.MODEL_ID
    }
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

private val wholeBlockRecognizerModelIds =
    setOf(CharSpotOcrReaderTextRecognizer.MODEL_ID, HayaiOcrReaderTextRecognizer.MODEL_ID)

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
