package org.skepsun.kototoro.ios

import kotlinx.coroutines.suspendCancellableCoroutine
import org.skepsun.kototoro.core.dictionary.DictPair
import org.skepsun.kototoro.reader.translate.domain.PageTranslationRequest
import org.skepsun.kototoro.reader.translate.domain.PageTranslator
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** A language model on the device; Swift owns its runtime. */
interface IosLanguageModel {
    /** Answers [prompt] on its own. [completion] gets the answer or an error message, once and on any thread. */
    fun answer(prompt: String, completion: (String?, String?) -> Unit)
}

/** Android's page translation with a general language model: the same prompts, groups and second attempts. */
class IosPageTranslator(private val model: IosLanguageModel) {
    private val translator = PageTranslator { prompt ->
        suspendCancellableCoroutine { continuation ->
            model.answer(prompt) { answer, error ->
                if (answer != null) {
                    continuation.resume(answer)
                } else {
                    continuation.resumeWithException(IllegalStateException(error ?: "No answer"))
                }
            }
        }
    }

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
