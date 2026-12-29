package org.skepsun.kototoro.ios

import kotlinx.coroutines.suspendCancellableCoroutine
import org.skepsun.kototoro.core.dictionary.DictPair
import org.skepsun.kototoro.reader.translate.domain.PageTranslationRequest
import org.skepsun.kototoro.reader.translate.domain.PageTranslator
import org.skepsun.kototoro.reader.translate.domain.PlamoPageTranslator
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** A language model that Swift runs on the device or asks over the network. */
interface IosLanguageModel {
    /** Answers [prompt] on its own. [completion] gets the answer or an error message, once and on any thread. */
    fun answer(prompt: String, completion: (String?, String?) -> Unit)
}

/** [IosLanguageModel.answer] for coroutines. */
internal suspend fun IosLanguageModel.ask(prompt: String): String = suspendCancellableCoroutine { continuation ->
    answer(prompt) { answer, error ->
        if (answer != null) {
            continuation.resume(answer)
        } else {
            continuation.resumeWithException(IllegalStateException(error ?: "No answer"))
        }
    }
}

/** Android's page translation with a general language model: the same prompts, groups and second attempts. */
class IosPageTranslator(private val model: IosLanguageModel) {
    private val translator = PageTranslator { prompt -> model.ask(prompt) }

    /**
     * Translations of [texts] in the same order; a line without one is empty.
     *
     * @param source the BCP 47 tag of the original language, or null when it is unknown.
     * @param before what was said before [texts].
     */
    @Throws(Exception::class)
    suspend fun translate(
        texts: List<String>,
        source: String?,
        target: String,
        before: List<String>,
        terms: List<IosGlossaryTerm>,
    ): List<String> {
        val request = PageTranslationRequest(
            texts = texts,
            sourceLang = source ?: "auto",
            targetLang = target,
            before = before,
            glossary = terms.map { DictPair(it.original, it.translation) },
        )
        val translations = translator.translate(request)
        return texts.map { translations[it].orEmpty() }
    }
}

/**
 * Android's page translation with PLaMo Translate: the same prompt format, and the same line-by-line attempts when the
 * lines of a page come back joined or split. [model] completes a prompt up to the next tag of the format.
 */
class IosPlamoTranslator(private val model: IosLanguageModel) {
    private val translator = PlamoPageTranslator { prompt -> model.ask(prompt) }

    /**
     * Translations of [texts] in the same order; a line without one is empty.
     *
     * @param source the BCP 47 tag of the original language, or null when it is unknown.
     */
    @Throws(Exception::class)
    suspend fun translate(texts: List<String>, source: String?, target: String, terms: List<IosGlossaryTerm>): List<String> {
        val request = PageTranslationRequest(
            texts = texts,
            sourceLang = source ?: "auto",
            targetLang = target,
            glossary = terms.map { DictPair(it.original, it.translation) },
        )
        val translations = translator.translate(request)
        return texts.map { translations[it].orEmpty() }
    }
}
