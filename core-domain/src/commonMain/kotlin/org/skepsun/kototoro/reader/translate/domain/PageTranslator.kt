package org.skepsun.kototoro.reader.translate.domain

import org.skepsun.kototoro.core.dictionary.DictPair
import org.skepsun.kototoro.core.dictionary.GlossarySuggestions

/** @property before what was said before [texts], for models that can use it. */
class PageTranslationRequest(
    val texts: List<String>,
    val sourceLang: String,
    val targetLang: String,
    val before: List<String> = emptyList(),
    val glossary: List<DictPair> = emptyList(),
)

/**
 * Translates the lines of a page together with a general language model.
 *
 * @param ask the answer of the model to a prompt, without anything asked before.
 */
class PageTranslator(private val ask: suspend (prompt: String) -> String) {

    /** Lines that could not be translated are missing from the result. */
    suspend fun translate(request: PageTranslationRequest): Map<String, String> {
        val result = LinkedHashMap<String, String>(request.texts.size)
        val before = request.before.toMutableList()
        for (group in PageTranslationPrompt.split(request.texts.filter { it.isNotBlank() })) {
            translateGroup(group, before, request, result)
            // A line that was skipped or left in the original language usually succeeds alone.
            if (group.size > 1) group.forEachIndexed { index, text ->
                if (text !in result) translateGroup(listOf(text), before + group.take(index), request, result)
            }
            before += group
        }
        return result
    }

    /** The proper names that occur in [texts]. */
    suspend fun findNames(texts: List<String>): List<String> =
        PageTranslationPrompt.parseNames(ask(PageTranslationPrompt.buildNames(texts)), texts)

    /** How the [names] of characters are written in the target language, without answers that cannot be right. */
    suspend fun translateNames(names: List<String>, targetLang: String): Map<String, String> {
        suspend fun guess(some: List<String>): Map<String, String> {
            val answer = ask(PageTranslationPrompt.buildNameTranslations(some, targetLang))
            return PageTranslationPrompt.parseNameTranslations(answer, some)
                .filter { (name, guess) -> GlossarySuggestions.isPlausibleGuess(name, guess, targetLang) }
        }
        // Names in katakana have a prompt of their own.
        val (katakana, others) = names.partition(GlossarySuggestions::isKatakana)
        return (katakana.chunked(MAX_NAMES) + others.chunked(MAX_NAMES)).fold(emptyMap()) { result, some ->
            val guesses = guess(some)
            // A name that was answered wrongly among others often succeeds alone.
            val missing = if (some.size > 1) some - guesses.keys else emptyList()
            missing.fold(result + guesses) { all, name -> all + guess(listOf(name)) }
        }
    }

    private suspend fun translateGroup(
        group: List<String>,
        before: List<String>,
        request: PageTranslationRequest,
        result: MutableMap<String, String>,
    ) {
        val prompt = PageTranslationPrompt.build(
            texts = group,
            sourceLang = request.sourceLang,
            targetLang = request.targetLang,
            before = before,
            glossary = request.glossary,
        )
        PageTranslationPrompt.parse(ask(prompt), group.size).forEachIndexed { index, translation ->
            val text = group[index]
            if (translation != null &&
                !UntranslatedText.isUntranslated(text, translation, request.targetLang, request.glossary)
            ) {
                result[text] = translation
            }
        }
    }

    private companion object {
        const val MAX_NAMES = 8
    }
}
