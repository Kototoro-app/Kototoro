package org.skepsun.kototoro.reader.translate.domain

/**
 * Shared OCR noise, source-text and translation-quality rules. Android keeps its quality switch by passing
 * [qualityFilterEnabled]; iOS calls the same rules without a separate switch.
 */
object ReaderTextFilter {
    private const val MANGA_OCR_NOISE_SYMBOLS = ".…・。、!！?？ー—―─～〜ッっ"
    private val MANGA_OCR_NOISE_RUN = 5..8
    private val NUMERIC_SEPARATOR_RUN = Regex("""(?:\d[：:/／．.]){3,}""")

    /** Symbols only, or a run of one character, as MangaOCR makes up for crops without text. */
    fun isMangaOcrNoise(text: String): Boolean {
        val letters = text.filterNot { it.isWhitespace() || it in MANGA_OCR_NOISE_SYMBOLS }
        return letters.isEmpty() || (letters.length in MANGA_OCR_NOISE_RUN && letters.toSet().size == 1)
    }

    /** Generic OCR source noise filter for both platforms before grouping/translation. */
    fun isNoiseSourceText(text: String): Boolean = isMangaOcrNoise(text)

    fun isLikelyGarbledText(text: String): Boolean {
        if (text.isBlank()) return true
        if (text.any { it == '\uFFFD' }) return true
        val len = text.length
        val qCount = text.count { it == '?' || it == '？' }
        if (len >= 4 && qCount * 2 >= len) return true
        val normalized = normalizeForTranslationCompare(text)
        if (normalized.length >= 10) {
            val freq = normalized.groupingBy { it }.eachCount().values.sortedDescending()
            val top1 = freq.firstOrNull() ?: 0
            val top2 = freq.take(2).sum()
            if (top1 * 100 / normalized.length >= 60) return true
            if (top2 * 100 / normalized.length >= 85) return true
        }
        var maxRun = 1
        var run = 1
        for (i in 1 until text.length) {
            if (text[i] == text[i - 1]) {
                run++
                if (run > maxRun) maxRun = run
            } else {
                run = 1
            }
        }
        return len >= 6 && maxRun >= len * 2 / 3
    }

    fun isLikelyNoisyOcrSource(text: String): Boolean {
        if (text.isBlank()) return false
        val len = text.length
        if (len < 8) return false
        val digits = text.count { it.isDigit() }
        val symbols = text.count {
            !it.isWhitespace() &&
                !it.isLetterOrDigit() &&
                !isJapaneseKana(it) &&
                !isCjkUnifiedIdeograph(it)
        }
        val separators = text.count { it in SEPARATORS }
        val ratio = (digits + symbols + separators).toFloat() / len.toFloat()
        return ratio >= 0.28f || (digits >= 4 && separators >= 4) || NUMERIC_SEPARATOR_RUN.containsMatchIn(text)
    }

    fun normalizeForTranslationCompare(text: String): String {
        return buildString(text.length) {
            for (ch in text) {
                if (ch.isLetterOrDigit() || isCjkUnifiedIdeograph(ch) || isJapaneseKana(ch)) {
                    append(ch)
                }
            }
        }.trim()
    }

    fun isWeakTranslatedNoise(text: String, targetLang: String): Boolean {
        if (text.isBlank()) return true
        val compact = text.filterNot { it.isWhitespace() }
        if (compact.isBlank()) return true
        val normalized = normalizeForTranslationCompare(compact)
        if (normalized.isBlank()) return true
        val digits = compact.count { it.isDigit() }
        val latin = compact.count { isLatinLetterLike(it) }
        val cjk = compact.count { isCjkUnifiedIdeograph(it) }
        val kana = compact.count { isJapaneseKana(it) }
        val strongText = cjk + kana
        if (normalized.length <= 3 && digits + latin >= normalized.length) return true
        if (normalized.length <= 5 && digits >= 2 && strongText <= 1) return true
        if (targetLang.startsWith("zh") && normalized.length <= 4 && cjk == 0 && digits + latin >= 2) return true
        return false
    }

    /** Whether a noisy OCR source produced a weak or unchanged translation. The caller applies the quality switch. */
    fun shouldSuppressRenderedBubble(
        sourceText: String,
        translatedText: String,
        targetLang: String,
    ): Boolean {
        val sourceNoisy = isLikelyNoisyOcrSource(sourceText)
        if (!sourceNoisy) return false
        if (isWeakTranslatedNoise(translatedText, targetLang)) return true
        val sourceNormalized = normalizeForTranslationCompare(sourceText)
        val translatedNormalized = normalizeForTranslationCompare(translatedText)
        if (sourceNormalized.isNotBlank() && translatedNormalized.isNotBlank() && sourceNormalized == translatedNormalized) {
            return true
        }
        return false
    }

    fun isAcceptableTranslation(
        sourceText: String,
        translatedText: String,
        sourceLang: String,
        targetLang: String,
        qualityFilterEnabled: Boolean,
    ): Boolean {
        if (translatedText.isBlank()) return false
        if (translatedText == "..." || translatedText == "…") return false
        if (!qualityFilterEnabled) return true
        if (shouldSuppressRenderedBubble(sourceText, translatedText, targetLang)) return false
        return true
    }

    /** The render-time quality decision on Android: garbled translations are hidden as well as suppressed ones. */
    fun isAcceptableRenderedTranslation(
        sourceText: String,
        translatedText: String,
        sourceLang: String,
        targetLang: String,
        qualityFilterEnabled: Boolean,
    ): Boolean {
        if (!isAcceptableTranslation(sourceText, translatedText, sourceLang, targetLang, qualityFilterEnabled)) {
            return false
        }
        if (qualityFilterEnabled && isLikelyGarbledText(translatedText)) return false
        return true
    }

    /** Keeps the translation list aligned with its source blocks; dropped translations become empty strings. */
    fun filterTranslations(
        sources: List<String>,
        translations: List<String>,
        sourceLang: String,
        targetLang: String,
        qualityFilterEnabled: Boolean,
    ): List<String> {
        return translations.mapIndexed { index, translated ->
            val source = sources.getOrElse(index) { "" }
            if (isAcceptableRenderedTranslation(source, translated, sourceLang, targetLang, qualityFilterEnabled)) {
                translated
            } else {
                ""
            }
        }
    }

    fun isJapaneseKana(char: Char): Boolean {
        return char in '\u3040'..'\u30FF' || char == 'ー'
    }

    fun isCjkUnifiedIdeograph(char: Char): Boolean {
        return char in '\u3400'..'\u4DBF' ||
            char in '\u4E00'..'\u9FFF' ||
            char in '\uF900'..'\uFAFF'
    }

    fun isLatinLetterLike(char: Char): Boolean {
        return when (char) {
            in 'a'..'z', in 'A'..'Z' -> true
            in '\u00C0'..'\u024F' -> char.isLetter()
            in '\u1E00'..'\u1EFF' -> char.isLetter()
            in '\uFF21'..'\uFF3A', in '\uFF41'..'\uFF5A' -> true
            else -> false
        }
    }

    private val SEPARATORS = setOf(':', '：', '/', '／', '.', '．', '…', '-', 'ー')
}
