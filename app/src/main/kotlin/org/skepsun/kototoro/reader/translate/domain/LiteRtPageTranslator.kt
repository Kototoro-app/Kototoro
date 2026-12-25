package org.skepsun.kototoro.reader.translate.domain

import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.skepsun.kototoro.core.dictionary.DictPair
import org.skepsun.kototoro.core.dictionary.GlossarySuggestions
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/** @property before what was said before [texts], for models that can use it. */
class PageTranslationRequest(
    val texts: List<String>,
    val sourceLang: String,
    val targetLang: String,
    val before: List<String> = emptyList(),
    val glossary: List<DictPair> = emptyList(),
)

/** Translates the lines of a page together with a general language model on LiteRT-LM. */
internal class LiteRtPageTranslator private constructor(private val engine: Engine) : AutoCloseable {

    /** Lines that could not be translated are missing from the result. */
    suspend fun translate(request: PageTranslationRequest): Map<String, String> {
        val result = LinkedHashMap<String, String>(request.texts.size)
        val before = request.before.toMutableList()
        for (group in PageTranslationPrompt.split(request.texts.filter { it.isNotBlank() })) {
            translateGroup(group, before, request, result)
            // A line that was skipped usually succeeds alone.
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
        suspend fun ask(some: List<String>): Map<String, String> {
            val answer = ask(PageTranslationPrompt.buildNameTranslations(some, targetLang))
            return PageTranslationPrompt.parseNameTranslations(answer, some)
                .filter { (name, guess) -> GlossarySuggestions.isPlausibleGuess(name, guess, targetLang) }
        }
        return names.chunked(MAX_NAMES).fold(emptyMap()) { result, some ->
            val guesses = ask(some)
            // A name that was answered wrongly among others often succeeds alone.
            val missing = if (some.size > 1) some - guesses.keys else emptyList()
            missing.fold(result + guesses) { all, name -> all + ask(listOf(name)) }
        }
    }

    private suspend fun translateGroup(
        group: List<String>,
        before: List<String>,
        request: PageTranslationRequest,
        result: MutableMap<String, String>,
    ) {
        currentCoroutineContext().ensureActive()
        val prompt = PageTranslationPrompt.build(
            texts = group,
            sourceLang = request.sourceLang,
            targetLang = request.targetLang,
            before = before,
            glossary = request.glossary,
        )
        PageTranslationPrompt.parse(ask(prompt), group.size).forEachIndexed { index, translation ->
            if (translation != null) result[group[index]] = translation
        }
    }

    private suspend fun ask(prompt: String): String = withContext(Dispatchers.IO) {
        val config = ConversationConfig(samplerConfig = SamplerConfig(topK = 1, topP = 1.0, temperature = 0.0))
        engine.createConversation(config).use { conversation ->
            coroutineScope {
                val isAnswered = AtomicBoolean(false)
                // The call below blocks, so a cancelled translation has to be stopped from another thread.
                val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
                    try {
                        awaitCancellation()
                    } finally {
                        if (!isAnswered.get()) conversation.cancelProcess()
                    }
                }
                try {
                    conversation.sendMessage(prompt, maxOutputToken = MAX_OUTPUT_TOKENS).toString()
                } catch (e: Exception) {
                    // A stopped answer is reported as an error of the runtime.
                    currentCoroutineContext().ensureActive()
                    throw e
                } finally {
                    isAnswered.set(true)
                    watcher.cancel()
                }
            }
        }
    }

    override fun close() = engine.close()

    companion object {
        private const val MAX_TOKENS = 4096
        private const val MAX_OUTPUT_TOKENS = 2048
        private const val MAX_NAMES = 8

        fun open(model: File, useGpu: Boolean): LiteRtPageTranslator {
            val cacheDir = File(model.parentFile, "cache").apply { mkdirs() }
            val engine = Engine(
                EngineConfig(
                    modelPath = model.absolutePath,
                    backend = if (useGpu) Backend.GPU() else Backend.CPU(),
                    maxNumTokens = MAX_TOKENS,
                    cacheDir = cacheDir.absolutePath,
                ),
            )
            try {
                engine.initialize()
            } catch (e: Throwable) {
                runCatching { engine.close() }
                throw e
            }
            return LiteRtPageTranslator(engine)
        }
    }
}
