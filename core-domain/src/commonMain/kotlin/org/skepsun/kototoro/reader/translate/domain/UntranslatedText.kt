package org.skepsun.kototoro.reader.translate.domain

import org.skepsun.kototoro.core.dictionary.DictPair

/**
 * Recognizes answers of a language model that are still in the original language: it sometimes copies a page, or
 * writes it again in other words of the same language, instead of translating it.
 */
object UntranslatedText {
    private const val MIN_FOREIGN_SHARE = 0.25f
    private const val MIN_COPIED_WORDS = 3

    /** @param glossary fixed translations, which may keep a name in its original writing. */
    fun isUntranslated(
        source: String,
        translation: String,
        targetLang: String,
        glossary: List<DictPair> = emptyList(),
    ): Boolean {
        val target = targetLang.trim().lowercase().substringBefore('-').substringBefore('_')
        val text = glossary.filter { !it.excluded && it.original in source && it.translation.isNotBlank() }
            .fold(translation) { rest, term -> rest.replace(term.translation, "") }
        val letters = text.count(Char::isLetter)
        // A single character of another script is common in names and shop signs.
        val foreign = text.count { it.isLetter() && it.isForeignTo(target) }
        if (foreign > 0 && foreign >= letters * MIN_FOREIGN_SHARE) return true
        // Names, and words shared by both languages, are written the same; a whole sentence is not.
        return source.words().let { it.size >= MIN_COPIED_WORDS && it == translation.words() }
    }

    private fun Char.isForeignTo(target: String): Boolean = when (this) {
        'ー' -> false
        in '\u3041'..'\u30FF', in '\uFF66'..'\uFF9D' -> target != "ja"
        in '\u1100'..'\u11FF', in '\u3130'..'\u318F', in '\uAC00'..'\uD7A3' -> target != "ko"
        in '\u3400'..'\u4DBF', in '\u4E00'..'\u9FFF' -> target !in ideographicLanguages
        else -> false
    }

    private fun String.words() = lowercase().split(wordBreak).filter(String::isNotEmpty)

    private val wordBreak = Regex("""[^\p{L}\p{M}\p{N}]+""")
    private val ideographicLanguages = setOf("zh", "ja", "ko", "yue")
}
