package org.skepsun.kototoro.reader.translate.domain

import org.skepsun.kototoro.core.dictionary.DictPair
import org.skepsun.kototoro.core.dictionary.TranslationDictionaryPolicy

/**
 * Translates the lines of a page together with PLaMo Translate. The model only translates: it takes no instructions,
 * and it keeps the line breaks of the text, which is how the lines are told apart.
 *
 * [PageTranslationRequest.before] is not used. The translations of test pages were not better with it.
 *
 * @param complete the continuation of a prompt up to the next tag of the format.
 */
class PlamoPageTranslator(private val complete: suspend (prompt: String) -> String) {

    /** Lines that could not be translated are missing from the result. */
    suspend fun translate(request: PageTranslationRequest): Map<String, String> {
        val result = LinkedHashMap<String, String>(request.texts.size)
        for (group in PageTranslationPrompt.split(request.texts.filter { it.isNotBlank() })) {
            val separator = if (request.sourceLang.primaryTag() in unspacedLanguages) "" else " "
            val lines = group.map { it.trim().replace(lineBreak, separator).replace(RESERVED, "") }
            val page = lines.joinToString("\n")
            val answers = complete(prompt(page, request)).nonBlankLines()
            if (answers.size == lines.size) {
                group.zip(answers).toMap(result)
            } else {
                // Lines were joined or split, so it is not known which translation belongs to which line.
                for ((text, line) in group.zip(lines)) {
                    val context = page.takeIf { lines.size > 1 }
                    val answer = complete(prompt(line, request, context)).nonBlankLines().joinToString(" ")
                    if (answer.isNotEmpty()) result[text] = answer
                }
            }
        }
        return result
    }

    private fun prompt(text: String, request: PageTranslationRequest, context: String? = null) = buildString {
        append("<|plamo:tag|>dataset<|plamo:msg|>translation")
        if (context != null) append("<|plamo:tag|>context<|plamo:msg|>").append(context)
        val terms = TranslationDictionaryPolicy.selectForPrompt(listOf(text), request.glossary)
        if (terms.isNotEmpty()) {
            append("<|plamo:tag|>glossary")
            for (term in terms) append(term.toEntry())
        }
        append("<|plamo:tag|>input")
        languageCode(request.sourceLang)?.let { append("<|plamo:key|>lang<|plamo:val|>").append(it) }
        append("<|plamo:msg|>").append(text)
        append("<|plamo:tag|>output<|plamo:key|>lang<|plamo:val|>")
        append(languageCode(request.targetLang) ?: request.targetLang)
        append("<|plamo:msg|>")
    }

    private fun DictPair.toEntry(): String {
        fun clean(term: String) = term.replace(lineBreak, " ").replace(RESERVED, "")
        return "<|plamo:index|>${clean(original)}<|plamo:item|>${clean(translation)}"
    }

    private fun String.nonBlankLines() = lines().map(String::trim).filter(String::isNotEmpty)

    internal companion object {
        private const val RESERVED = "<|plamo:"
        private val lineBreak = Regex("""\s*\n\s*""")
        private val unspacedLanguages = setOf("ja", "zh")
        private val traditionalTags = setOf("hant", "tw", "hk", "mo")

        private fun String.primaryTag() = trim().lowercase().substringBefore('-').substringBefore('_')

        /** The code that the model was trained with, or null when the language is not known. */
        fun languageCode(tag: String): String? = when (val primary = tag.primaryTag()) {
            "zh" -> if (tag.lowercase().split('-', '_').any { it in traditionalTags }) "zh-hant" else "zh-hans"
            "fil" -> "tl"
            "", "auto", "und" -> null
            else -> primary
        }
    }
}
