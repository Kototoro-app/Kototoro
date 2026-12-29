package org.skepsun.kototoro.reader.translate.domain

/**
 * Languages that share one choice of OCR models in settings.
 *
 * [recognizerModelIds] lists the recognizers that can read the script, best first. [representativeLanguage] is any
 * language of the group.
 */
enum class ReaderOcrLanguageGroup(
    val key: String,
    val representativeLanguage: String?,
    val recognizerModelIds: List<String>,
) {
    JAPANESE("ja", "ja", listOf(CHARSPOT, MANGA_OCR, HAYAI, MANGA_48PX, PP_OCR_V6)),
    KOREAN("ko", "ko", listOf(HAYAI, PP_OCR_KOREAN, MANGA_48PX)),
    CHINESE("zh", "zh", listOf(HAYAI, PP_OCR_V6, MANGA_48PX)),
    ENGLISH("en", "en", listOf(HAYAI, PP_OCR_LATIN, PP_OCR_V6, MANGA_48PX)),
    LATIN("latin", "fr", listOf(PP_OCR_LATIN, PP_OCR_V6, MANGA_48PX)),
    THAI("th", "th", listOf(PP_OCR_THAI, MANGA_48PX)),

    /** Also covers pages whose language is unknown, so nothing is left out. */
    OTHER(
        "other",
        null,
        listOf(PP_OCR_V6, MANGA_48PX, HAYAI, CHARSPOT, MANGA_OCR, PP_OCR_LATIN, PP_OCR_KOREAN, PP_OCR_THAI),
    ),
    ;

    companion object {
        fun of(language: String?): ReaderOcrLanguageGroup {
            return when (val normalized = language.normalizeReaderTranslationLanguageTag()) {
                "ja" -> JAPANESE
                "ko" -> KOREAN
                "zh" -> CHINESE
                "en" -> ENGLISH
                "th" -> THAI
                else -> if (normalized in latinScriptLanguages) LATIN else OTHER
            }
        }
    }
}

private const val CHARSPOT = "charspot_v2_small_fast"
private const val HAYAI = "hayai_ocr_v27_cjk_int4"
private const val MANGA_OCR = "mangaocr_2025_onnx"
private const val MANGA_48PX = "manga_48px_ctc_onnx"
private const val PP_OCR_V6 = "ppocrv6_medium_rec_onnx"
private const val PP_OCR_LATIN = "latin_ppocrv5_mobile_rec_onnx"
private const val PP_OCR_KOREAN = "korean_ppocrv5_mobile_rec_onnx"
private const val PP_OCR_THAI = "thai_ppocrv5_mobile_rec_onnx"

private val latinScriptLanguages = setOf(
    "af", "az", "bs", "ca", "cs", "cy", "da", "de", "es", "et", "eu", "fi", "fr", "gl", "hr", "hu", "id", "is", "it",
    "la", "lt", "lv", "ms", "nl", "no", "pl", "pt", "ro", "sk", "sl", "sq", "sv", "sw", "tl", "tr", "vi",
)
