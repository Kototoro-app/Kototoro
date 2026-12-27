package org.skepsun.kototoro.reader.translate.domain

import org.skepsun.kototoro.core.dictionary.DictPair
import org.skepsun.kototoro.core.dictionary.GlossarySuggestions
import org.skepsun.kototoro.core.dictionary.TranslationDictionaryPolicy

/**
 * Asks a general language model for several lines at once, so that it can use the lines around each one, for example
 * to correct characters that were misread.
 */
object PageTranslationPrompt {
    private const val MAX_LINES = 12
    private const val MAX_CHARS = 1200
    private const val MAX_CONTEXT_LINES = 12
    private const val MAX_CONTEXT_CHARS = 400
    private const val MAX_NAMES_CHARS = 2000
    private const val MAX_NAME_LENGTH = 24
    private val listMark = Regex("""^\s*(?:[-*•・]|\d{1,3}\s*[.．、:：)）])\s*""")
    private val numbered = Regex("""^\s*(\d{1,3})\s*[.．、:：)）]\s*(.*)$""")
    private val lineBreak = Regex("""\s*\n\s*""")

    /** Splits the texts into groups that fit into the context of the model; the order is kept. */
    fun split(texts: List<String>): List<List<String>> {
        val groups = mutableListOf<MutableList<String>>()
        var chars = 0
        for (text in texts) {
            val group = groups.lastOrNull()
            if (group == null || group.size == MAX_LINES || chars + text.length > MAX_CHARS) {
                groups += mutableListOf(text)
                chars = text.length
            } else {
                group += text
                chars += text.length
            }
        }
        return groups
    }

    /**
     * @param before the text that comes before [texts]; only its end is used.
     * @param glossary fixed translations; only the terms that occur in [texts] are used.
     */
    fun build(
        texts: List<String>,
        sourceLang: String,
        targetLang: String,
        before: List<String> = emptyList(),
        glossary: List<DictPair> = emptyList(),
    ): String {
        val separator = if (sourceLang.substringBefore('-').lowercase() in setOf("ja", "zh")) "" else " "
        return buildString {
            append("You are a professional translator of comics and novels. Below are ${texts.size} numbered lines of ")
            append(languageName(sourceLang))
            append(" text in reading order. They were read by OCR, so a few characters may have been mistaken for ")
            append("similar-looking ones; use the context to correct them silently.\nTranslate every line into natural, ")
            append("colloquial ")
            append(languageName(targetLang))
            append(". Keep the numbering, write exactly one line per item, and output only the translations without ")
            append("explanations.\n")
            val terms = TranslationDictionaryPolicy.selectForPrompt(texts, glossary)
            if (terms.isNotEmpty()) {
                append("\nUse these fixed translations for names and terms:\n")
                terms.forEach { append("${it.original} = ${it.translation}\n") }
            }
            val context = contextLines(before, separator)
            if (context.isNotEmpty()) {
                append("\nThe lines just before these, for context only. Do not translate them again:\n")
                context.forEach { append(it).append('\n') }
            }
            if (terms.isNotEmpty() || context.isNotEmpty()) append("\nLines to translate:")
            texts.forEachIndexed { index, text ->
                append("\n${index + 1}. ")
                append(text.trim().replace(lineBreak, separator))
            }
            // Without a reminder after the text, Gemma answered some Japanese pages in Japanese.
            append("\n\nWrite the translations in ${languageName(targetLang)} only")
            if (sourceLang.substringBefore('-').lowercase() !in setOf("auto", targetLang.substringBefore('-').lowercase())) {
                append(", never in ${languageName(sourceLang)}")
            }
            append('.')
        }
    }

    /** Asks for the names in [texts]; only as many lines are used as fit into the context of the model. */
    fun buildNames(texts: List<String>): String = buildString {
        append("Below is dialogue from one chapter of a comic, read by OCR. List the names of people, places, ")
        append("organizations and special techniques that occur in it, one per line and spelled exactly as in the text. ")
        append("Do not translate them. List only proper names, no ordinary words, and no explanations.\n")
        var chars = 0
        for (text in texts.map { it.trim().replace(lineBreak, " ") }.filter(String::isNotEmpty).distinct()) {
            chars += text.length
            if (chars > MAX_NAMES_CHARS) break
            append('\n').append(text)
        }
    }

    /** The names in an answer to [buildNames] that really occur in [texts]. */
    fun parseNames(answer: String, texts: List<String>): List<String> {
        val text = texts.joinToString("\n") { it.replace(lineBreak, "") }
        return answer.lineSequence()
            .map { it.replace(listMark, "").substringBefore('=').substringBefore('（').substringBefore('(').trim() }
            .filter { it.length in 2..MAX_NAME_LENGTH && it in text }
            .distinct()
            .toList()
    }

    /** Asks how the [names] of characters are written in the target language. */
    fun buildNameTranslations(names: List<String>, targetLang: String): String {
        val language = languageName(targetLang)
        val task = if (language == "English") {
            "Give the usual English spelling of each name. Answer one per line as name=spelling, without explanations."
        } else if (!names.all(GlossarySuggestions::isKatakana)) {
            "Give the $language form that a published translation would use for each. Keep the Chinese characters that " +
                "a name already has, write Japanese names in hiragana and Korean names with the characters usual for " +
                "them, and write all others how they sound. Answer one per line as name=translation, without " +
                "explanations."
        } else {
            "Give the $language transliteration that a published translation would use for each. They are names of " +
                "people: write how they sound, never what the word means. Answer one per line as name=translation, " +
                "without explanations."
        }
        return "Below are names of characters in a comic. $task\n\n" + names.joinToString("\n")
    }

    /** The translations in an answer to [buildNameTranslations]. */
    fun parseNameTranslations(answer: String, names: List<String>): Map<String, String> = answer.lineSequence()
        .map { it.replace(listMark, "") }
        .filter { '=' in it }
        .map { it.substringBefore('=').trim() to it.substringAfter('=').trim() }
        .filter { (name, translation) -> name in names && translation.isNotEmpty() }
        .toMap()

    private fun contextLines(before: List<String>, separator: String): List<String> {
        var chars = 0
        return before.asReversed().asSequence()
            .map { it.trim().replace(lineBreak, separator) }
            .filter(String::isNotEmpty)
            .take(MAX_CONTEXT_LINES)
            .takeWhile {
                chars += it.length
                chars <= MAX_CONTEXT_CHARS
            }
            .toList()
            .asReversed()
    }

    /** The translations by position; null where the answer has none. */
    fun parse(answer: String, count: Int): List<String?> {
        val result = arrayOfNulls<StringBuilder>(count)
        var current: StringBuilder? = null
        for (line in answer.lines()) {
            val match = numbered.matchEntire(line)
            val index = match?.groupValues?.get(1)?.toInt()?.minus(1)
            if (index != null) {
                // Numbers that were not asked for, or were answered before, are dropped.
                current = StringBuilder(match.groupValues[2].trim())
                if (index in 0 until count && result[index] == null) result[index] = current
            } else if (line.isNotBlank()) {
                current?.append(' ')?.append(line.trim())
            }
        }
        if (count == 1 && result[0] == null) result[0] = StringBuilder(answer.trim())
        return result.map { it?.toString()?.trim()?.takeIf(String::isNotEmpty) }
    }

    /** The English name of the language, which is what the model is told; others are given by their tag, and "auto" is unknown. */
    fun languageName(tag: String): String {
        val parts = tag.trim().lowercase().split('-', '_')
        if (parts.first() == "zh") {
            return if (parts.any { it in traditionalTags }) "Traditional Chinese" else "Simplified Chinese"
        }
        if (parts.first() == "auto") return "foreign-language"
        return languageNames[parts.first()] ?: tag
    }

    private val traditionalTags = setOf("hant", "tw", "hk", "mo")
    private val languageNames = """
        ar=Arabic bg=Bulgarian bn=Bangla ca=Catalan cs=Czech da=Danish de=German el=Greek en=English es=Spanish
        fa=Persian fi=Finnish fil=Filipino fr=French he=Hebrew hi=Hindi hr=Croatian hu=Hungarian id=Indonesian
        it=Italian ja=Japanese ko=Korean ms=Malay nb=Norwegian nl=Dutch no=Norwegian pl=Polish pt=Portuguese
        ro=Romanian ru=Russian sk=Slovak sr=Serbian sv=Swedish ta=Tamil te=Telugu th=Thai tl=Filipino tr=Turkish
        uk=Ukrainian ur=Urdu vi=Vietnamese
    """.trim().split(Regex("""\s+""")).associate { it.substringBefore('=') to it.substringAfter('=') }
}
