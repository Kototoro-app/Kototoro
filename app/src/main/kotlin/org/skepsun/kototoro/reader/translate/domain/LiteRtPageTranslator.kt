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
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/** A loaded model that translates the lines of a page together. */
internal interface PageModel : AutoCloseable {
    /** Lines that could not be translated are missing from the result. */
    suspend fun translate(request: PageTranslationRequest): Map<String, String>

    /** One short answer about a name; only the general model gives one. */
    suspend fun reviewName(prompt: String): String = error("Unsupported")
}

/** PLaMo Translate on llama.cpp. */
internal class LlamaPageTranslator(private val model: LlamaModel) : PageModel, AutoCloseable by model {
    private val translator = PlamoPageTranslator { prompt -> model.complete(prompt, MAX_OUTPUT_TOKENS) }

    override suspend fun translate(request: PageTranslationRequest) = translator.translate(request)

    private companion object {
        const val MAX_OUTPUT_TOKENS = 1024
    }
}

/** The general language model on LiteRT-LM that translates the lines of a page together. */
internal class LiteRtPageTranslator private constructor(private val engine: Engine) : PageModel {
    private val translator = PageTranslator { ask(it, MAX_OUTPUT_TOKENS) }

    override suspend fun translate(request: PageTranslationRequest): Map<String, String> = translator.translate(request)

    /** The proper names that occur in [texts]. */
    suspend fun findNames(texts: List<String>): List<String> = translator.findNames(texts)

    /** How the [names] of characters are written in the target language, without answers that cannot be right. */
    suspend fun translateNames(names: List<String>, targetLang: String): Map<String, String> =
        translator.translateNames(names, targetLang)

    override suspend fun reviewName(prompt: String): String = ask(prompt, NameReview.MAX_OUTPUT_TOKENS)

    private suspend fun ask(prompt: String, maxOutputTokens: Int): String = withContext(Dispatchers.IO) {
        ensureActive()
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
                    conversation.sendMessage(prompt, maxOutputToken = maxOutputTokens).toString()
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
