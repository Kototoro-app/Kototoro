package org.skepsun.kototoro.reader.translate.domain

import android.content.Context
import android.os.SystemClock
import android.util.Log
import ai.djl.huggingface.tokenizers.HuggingFaceTokenizer
import ai.djl.sentencepiece.SpTokenizer
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import org.skepsun.kototoro.core.dictionary.GlossarySuggestions
import org.skepsun.kototoro.core.dictionary.DictPair
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.ReaderTranslationMode
import org.skepsun.kototoro.core.util.ext.processLifecycleScope
import org.skepsun.kototoro.reader.translate.data.OfflineTranslationModel
import org.skepsun.kototoro.reader.translate.data.OnnxModelManager
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class OnnxReaderTranslationEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val onnxModelManager: OnnxModelManager,
    private val settings: AppSettings,
) {

    private sealed interface RuntimeHolder {
        val modelId: String
        fun close()
    }

    private data class GenericRuntime(
        override val modelId: String,
        val backend: String,
        val tokenizer: HuggingFaceTokenizer,
        val session: OrtSession,
        val inputNames: Set<String>,
        val logitsOutputName: String,
        val promptTemplate: PromptTemplateInfo,
    ) : RuntimeHolder {
        override fun close() {
            runCatching { session.close() }
            runCatching { tokenizer.close() }
        }
    }

    private data class NllbRuntime(
        override val modelId: String,
        val backend: String,
        val tokenizer: HuggingFaceTokenizer? = null,
        val madladTokenizer: SpTokenizer? = null,
        val encoderSession: OrtSession,
        val decoderSession: OrtSession,
        val cacheInitSession: OrtSession,
        val embedLmSession: OrtSession,
        val decoderInputNames: Set<String>,
        val decoderOutputNames: Set<String>,
        val layers: Int,
        val hiddenSize: Int,
    ) : RuntimeHolder {
        override fun close() {
            runCatching { encoderSession.close() }
            runCatching { decoderSession.close() }
            runCatching { cacheInitSession.close() }
            runCatching { embedLmSession.close() }
            runCatching { tokenizer?.close() }
            runCatching { madladTokenizer?.close() }
        }
    }

    private data class Qwen35Runtime(
        override val modelId: String,
        val backend: String,
        val tokenizer: HuggingFaceTokenizer,
        val embedSession: OrtSession,
        val decoderSession: OrtSession,
        val decoderInputNames: Set<String>,
        val decoderInputInfo: Map<String, TensorInfo>,
        val disableThinkingInputName: String?,
        val stopTokenIds: Set<Long>,
    ) : RuntimeHolder {
        override fun close() {
            runCatching { embedSession.close() }
            runCatching { decoderSession.close() }
            runCatching { tokenizer.close() }
        }
    }

    private data class TranslateGemmaRuntime(
        override val modelId: String,
        val backend: String,
        val tokenizer: HuggingFaceTokenizer,
        val embedSession: OrtSession?,
        val decoderSession: OrtSession,
        val disableThinkingInputName: String?,
        val decoderInputNames: Set<String>,
        val decoderInputInfo: Map<String, TensorInfo>,
        val stopTokenIds: Set<Long>,
        val promptTemplate: PromptTemplateInfo,
    ) : RuntimeHolder {
        override fun close() {
            runCatching { embedSession?.close() }
            runCatching { decoderSession.close() }
            runCatching { tokenizer.close() }
        }
    }

    private class PageRuntime(
        override val modelId: String,
        val model: File,
        val isGpu: Boolean,
        val translator: PageModel,
    ) : RuntimeHolder {
        val backend = if (isGpu) "GPU" else "CPU"

        override fun close() {
            runCatching { translator.close() }
        }
    }

    private data class QwenStepResult(
        val nextToken: Long,
        val decoderRun: OrtSession.Result,
        val totalSequenceLength: Int,
    )

    private val lock = Mutex()
    @Volatile private var nameReviewJob: Job? = null
    private val tokenizerLock = Mutex()
    private var runtime: RuntimeHolder? = null
    private var pageRelease: Job? = null
    private var isPageGpuBroken = false

    init {
        // A switch to ML Kit or an online engine will not trigger another ONNX batch.
        processLifecycleScope.launch(Dispatchers.IO) {
            settings.observe(
                AppSettings.KEY_READER_TRANSLATION_MODE,
                AppSettings.KEY_READER_TRANSLATION_ONNX_MODEL_ID,
            ).collect {
                lock.withLock {
                    if (runtime?.modelId != selectedModelId()) {
                        runtime?.close()
                        runtime = null
                    }
                }
            }
        }
    }

    private fun selectedModelId(): String? = settings.readerTranslationOnnxModelId
        .takeIf { settings.readerTranslationMode != ReaderTranslationMode.API_ONLY && it.isNotEmpty() }

    private enum class PromptTemplateFamily {
        GENERIC_TRANSLATE_ONLY,
        HY_MT_CHAT,
        TRANSLATE_GEMMA_TEXT,
    }

    private data class PromptTemplateInfo(
        val family: PromptTemplateFamily,
        val source: String,
    )

    suspend fun translateBatch(
        texts: List<String>,
        sourceLang: String,
        targetLang: String,
        modelId: String,
        before: List<String> = emptyList(),
        glossary: List<DictPair> = emptyList(),
    ): Map<String, String> = withTranslationPriority {
        // Hold ownership through all child jobs so another batch cannot close a live native session.
        if (texts.isEmpty() || modelId != selectedModelId()) return emptyMap()
        android.util.Log.d(LOG_TAG, "translateBatch: modelId=$modelId, texts.size=${texts.size}")
        val rt = ensureRuntime(modelId)
        if (rt == null) {
            android.util.Log.e(LOG_TAG, "translateBatch: ensureRuntime returned null for modelId=$modelId")
            return texts.associateWith { "" }
        }
        android.util.Log.d(LOG_TAG, "translateBatch: runtime loaded successfully, type=${rt.javaClass.simpleName}")
        if (rt is PageRuntime) {
            val request = PageTranslationRequest(texts, sourceLang, targetLang, before, glossary)
            val translated = usePageModel(rt, "translated ${texts.size} lines after ${before.size}") { it.translate(request) }
            return texts.associateWith { translated[it].orEmpty() }
        }
        val parallelism = if (rt is TranslateGemmaRuntime) 1 else minOf(MAX_PARALLEL_TRANSLATIONS, texts.size)
        Log.d(
            LOG_TAG,
            "ONNX translate batch start size=${texts.size} parallel=$parallelism model=${rt.modelId} backend=${runtimeBackend(rt)}"
        )
        if (rt is Qwen35Runtime && texts.size > 1) {
            val batchMap = runCatching {
                translateBatchQwen35(rt, texts, sourceLang, targetLang)
            }.onFailure {
                if (it is CancellationException) throw it
                Log.w(LOG_TAG, "Qwen batch translate failed: ${it.message}", it)
            }.getOrDefault(emptyMap())
            val merged = LinkedHashMap<String, String>(texts.size)
            for (text in texts) {
                val out = batchMap[text].orEmpty().trim()
                if (out.isNotBlank()) {
                    merged[text] = out
                }
            }
            val missing = texts.filter { merged[it].isNullOrBlank() }
            if (missing.isNotEmpty()) {
                Log.d(LOG_TAG, "Qwen batch partial hit=${merged.size}/${texts.size}, fallback singles missing=${missing.size}")
                merged.putAll(
                    translateIndividually(
                        runtime = rt,
                        texts = missing,
                        sourceLang = sourceLang,
                        targetLang = targetLang,
                        parallelism = parallelism,
                        allowForceReload = false,
                        modelId = modelId,
                    )
                )
            }
            return texts.associateWith { merged[it].orEmpty() }
        }
        return translateIndividually(
            runtime = rt,
            texts = texts,
            sourceLang = sourceLang,
            targetLang = targetLang,
            parallelism = parallelism,
            allowForceReload = texts.size == 1,
            modelId = modelId,
        )
    }

    /** Whether the selected offline model can look for names in the text of a chapter. */
    fun canFindNames(): Boolean = selectedModelId() == OfflineTranslationModel.GEMMA_4.id &&
        onnxModelManager.isModelDownloaded(OfflineTranslationModel.GEMMA_4.id)

    private suspend inline fun <T> withTranslationPriority(block: () -> T): T {
        nameReviewJob?.cancel()
        return lock.withLock { block() }
    }

    internal fun canReviewNames(): Boolean = !EditionProfile.isPure && android.os.Process.is64Bit() && canFindNames()

    internal suspend fun reviewName(prompt: String, isCurrent: suspend () -> Boolean): String = coroutineScope {
        lock.withLock {
            nameReviewJob = currentCoroutineContext().job
            try {
                check(canReviewNames() && isCurrent())
                val page = ensureRuntime(OfflineTranslationModel.GEMMA_4.id) as? PageRuntime
                    ?: error("Gemma unavailable")
                usePageModel(page, "name review", retryOnCpu = false) {
                    currentCoroutineContext().ensureActive()
                    check(it is LiteRtPageTranslator && canReviewNames() && isCurrent())
                    it.reviewName(prompt)
                }
            } finally {
                nameReviewJob = null
            }
        }
    }

    /** The proper names that occur in [texts]; null when the model cannot be used. */
    suspend fun findNames(texts: List<String>): List<String>? = lock.withLock {
        val page = selectedModelId()?.let { ensureRuntime(it) } as? PageRuntime ?: return null
        if (page.translator !is LiteRtPageTranslator) return null
        usePageModel(page, "looked for names in ${texts.size} lines") { (it as LiteRtPageTranslator).findNames(texts) }
    }

    /** Proposals for how to write [names] in the target language; names without a usable one are left out. */
    suspend fun guessNames(names: List<String>, targetLang: String): Map<String, String> {
        val asked = names.filter { GlossarySuggestions.canGuess(it, targetLang) }
        if (asked.isEmpty()) return emptyMap()
        return lock.withLock {
            val page = selectedModelId()?.let { ensureRuntime(it) } as? PageRuntime ?: return emptyMap()
            if (page.translator !is LiteRtPageTranslator) return emptyMap()
            usePageModel(page, "proposed ${asked.size} names") {
                (it as LiteRtPageTranslator).translateNames(asked, targetLang)
            }
        }
    }

    private suspend fun <T> usePageModel(
        loaded: PageRuntime,
        description: String,
        retryOnCpu: Boolean = true,
        block: suspend (PageModel) -> T,
    ): T {
        pageRelease?.cancel()
        val startedAt = SystemClock.elapsedRealtime()
        var used = loaded
        try {
            val result = try {
                block(used.translator)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val model = used.model
                if (!retryOnCpu || !used.isGpu) throw e
                // Some GPU drivers load the model but cannot run it.
                Log.w(LOG_TAG, "The page model failed on the GPU, using the CPU", e)
                isPageGpuBroken = true
                used.close()
                runtime = null
                used = tryCreatePageRuntime(used.modelId, model, useGpu = false) ?: throw e
                runtime = used
                block(used.translator)
            }
            Log.d(
                LOG_TAG,
                "Page model $description backend=${used.backend} ms=${SystemClock.elapsedRealtime() - startedAt}",
            )
            return result
        } finally {
            // The model takes gigabytes of memory, and loading it again takes a few seconds.
            pageRelease = processLifecycleScope.launch(Dispatchers.IO) {
                delay(PAGE_MODEL_IDLE_MS)
                lock.withLock {
                    if (runtime is PageRuntime) {
                        runtime?.close()
                        runtime = null
                    }
                }
            }
        }
    }

    private suspend fun translateIndividually(
        runtime: RuntimeHolder,
        texts: List<String>,
        sourceLang: String,
        targetLang: String,
        parallelism: Int,
        allowForceReload: Boolean,
        modelId: String,
    ): Map<String, String> {
        val semaphore = Semaphore(parallelism.coerceAtLeast(1))
        return coroutineScope {
            texts.map { text ->
                async(Dispatchers.Default) {
                    semaphore.withPermit {
                        var translated = runCatching {
                            translateWithRuntime(runtime, text, sourceLang, targetLang)
                        }.onFailure {
                            if (it is CancellationException) throw it
                            it.printStackTrace()
                        }.getOrDefault("")
                        if (translated.isBlank() && text.isNotBlank() && allowForceReload) {
                            val refreshed = ensureRuntime(modelId, forceReload = true)
                            if (refreshed != null) {
                                translated = runCatching {
                                    translateWithRuntime(refreshed, text, sourceLang, targetLang)
                                }.onFailure {
                                    if (it is CancellationException) throw it
                                    it.printStackTrace()
                                }.getOrDefault("")
                            }
                        }
                        text to translated
                    }
                }
            }.awaitAll().toMap(LinkedHashMap(texts.size))
        }
    }

    private suspend fun translateWithRuntime(
        runtime: RuntimeHolder,
        text: String,
        sourceLang: String,
        targetLang: String,
    ): String {
        return when (runtime) {
            is NllbRuntime -> translateOneNllb(runtime, text, sourceLang, targetLang)
            is GenericRuntime -> translateOneGeneric(runtime, text, sourceLang, targetLang)
            is Qwen35Runtime -> translateOneQwen35(runtime, text, sourceLang, targetLang)
            is TranslateGemmaRuntime -> translateOneTranslateGemma(runtime, text, sourceLang, targetLang)
            is PageRuntime ->
                runtime.translator.translate(PageTranslationRequest(listOf(text), sourceLang, targetLang))[text].orEmpty()
        }
    }

    private suspend fun ensureRuntime(modelId: String, forceReload: Boolean = false): RuntimeHolder? {
        android.util.Log.d(LOG_TAG, "ensureRuntime: modelId=$modelId, forceReload=$forceReload")
        if (modelId.isBlank()) {
            android.util.Log.e(LOG_TAG, "ensureRuntime: modelId is blank")
            return null
        }
        val isDownloaded = onnxModelManager.isModelDownloaded(modelId)
        android.util.Log.d(LOG_TAG, "ensureRuntime: isModelDownloaded=$isDownloaded")
        if (!isDownloaded) {
            android.util.Log.e(LOG_TAG, "ensureRuntime: model not downloaded: $modelId")
            return null
        }
        val current = runtime
        if (!forceReload && current != null && current.modelId == modelId) {
            return current
        }
        runtime?.close()
        runtime = null
        val modelDir = onnxModelManager.getModelDir(modelId)
        runtime = createRuntimeWithFallback(modelId, modelDir)
        return runtime
    }

    private fun createRuntimeWithFallback(modelId: String, modelDir: File): RuntimeHolder? {
        val modelType = modelId.lowercase()
        Log.i(LOG_TAG, "Attempting to create runtime for model: $modelId")

        // Sequential fallback: GPU -> CPU
        for (useGpu in listOf(true, false)) {
            val pageModel = modelDir.listFiles()?.firstOrNull { it.isFile && it.extension in PAGE_MODEL_EXTENSIONS }
            if (pageModel != null && useGpu && (isPageGpuBroken || pageModel.extension == GGUF)) continue
            val typeLabel = if (!useGpu) "CPU" else if (pageModel != null) "GPU" else "GPU(NNAPI)"
            Log.d(LOG_TAG, "Trying $typeLabel initialization for $modelId")

            val rt = when {
                pageModel != null -> tryCreatePageRuntime(modelId, pageModel, useGpu)
                // 1. Check for NLLB specifically
                modelDir.walkTopDown().any { it.name.equals("NLLB_encoder.onnx", true) } -> {
                    tryCreateNllbRuntime(modelId, modelDir, typeLabel, useGpu)
                }
                // 2. Check for Qwen 3.5
                modelDir.walkTopDown().any { it.name.contains("decoder_model_merged", true) } || modelId.contains("qwen", true) -> {
                    tryCreateQwen35Runtime(modelId, modelDir, typeLabel, useGpu)
                }
                // 3. Check for TranslateGemma
                modelDir.walkTopDown().any { it.name.contains("translategemma", true) } ||
                    modelId.contains("translategemma", true) ||
                    modelDir.walkTopDown().any { it.name.equals("genai_config.json", true) && modelId.contains("hy_mt", true) } -> {
                    tryCreateTranslateGemmaRuntime(modelId, modelDir, typeLabel, useGpu)
                }
                // 4. Fallback to Madlad or Generic
                else -> {
                    tryCreateMadladLikeRuntime(modelId, modelDir, typeLabel, useGpu)
                        ?: tryCreateGenericRuntime(modelId, modelDir, typeLabel, useGpu)
                }
            }

            if (rt != null) {
                Log.i(LOG_TAG, "Successfully initialized $modelId with $typeLabel")
                return rt
            }
            Log.w(LOG_TAG, "$typeLabel initialization failed for $modelId, trying next fallback...")
        }
        return null
    }

    private fun tryCreatePageRuntime(modelId: String, model: File, useGpu: Boolean): PageRuntime? = try {
        val startedAt = SystemClock.elapsedRealtime()
        val translator = if (model.extension == GGUF) {
            LlamaPageTranslator(LlamaModel.open(model, context.applicationInfo.nativeLibraryDir))
        } else {
            LiteRtPageTranslator.open(model, useGpu)
        }
        PageRuntime(modelId, model, useGpu, translator).also {
            Log.i(LOG_TAG, "Loaded $modelId on ${it.backend} in ${SystemClock.elapsedRealtime() - startedAt} ms")
        }
    } catch (e: Exception) {
        Log.w(LOG_TAG, "Cannot load $modelId", e)
        null
    } catch (e: LinkageError) {
        Log.w(LOG_TAG, "The runtime of $modelId is not available", e)
        null
    }

    private fun createSessionOptions(useGpu: Boolean): OrtSession.SessionOptions {
        val options = OrtSession.SessionOptions()
        options.setMemoryPatternOptimization(false)
        options.setCPUArenaAllocator(false)
        options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.NO_OPT)
        if (useGpu) {
            val result = runCatching { options.addNnapi() }
            if (result.isSuccess) {
                Log.i(LOG_TAG, "ONNX NNAPI accelerator added successfully")
            } else {
                Log.w(LOG_TAG, "ONNX NNAPI accelerator failed to add: ${result.exceptionOrNull()?.message}")
            }
        }
        return options
    }

    private fun tryCreateNllbRuntime(modelId: String, modelDir: File, backend: String, useGpu: Boolean): NllbRuntime? {
        val encoder = modelDir.walkTopDown().firstOrNull { it.isFile && it.name.equals("NLLB_encoder.onnx", ignoreCase = true) }
        val decoder = modelDir.walkTopDown().firstOrNull { it.isFile && it.name.equals("NLLB_decoder.onnx", ignoreCase = true) }
        val cacheInit = modelDir.walkTopDown().firstOrNull { it.isFile && it.name.equals("NLLB_cache_initializer.onnx", ignoreCase = true) }
        val embedLm = modelDir.walkTopDown().firstOrNull { it.isFile && it.name.equals("NLLB_embed_and_lm_head.onnx", ignoreCase = true) }
        val tokenizerDir = findTokenizerPath(modelDir) ?: return null
        if (encoder == null || decoder == null || cacheInit == null || embedLm == null) {
            return null
        }
        val options = createSessionOptions(useGpu)
        val opened = mutableListOf<AutoCloseable>()
        return try {
            val env = OrtEnvironment.getEnvironment()
            fun open(file: File) = env.createSession(file.absolutePath, options).also { opened += it }
            val decoderSession = open(decoder)
            NllbRuntime(
                modelId = modelId,
                backend = backend,
                tokenizer = HuggingFaceTokenizer.newInstance(tokenizerDir.toPath()).also { opened += it },
                encoderSession = open(encoder),
                decoderSession = decoderSession,
                cacheInitSession = open(cacheInit),
                embedLmSession = open(embedLm),
                decoderInputNames = decoderSession.inputNames,
                decoderOutputNames = decoderSession.outputNames,
                layers = 12,
                hiddenSize = 64,
            )
        } catch (e: Throwable) {
            opened.asReversed().forEach { runCatching { it.close() } }
            if (e is CancellationException) throw e
            e.printStackTrace()
            null
        } finally {
            runCatching { options.close() }
        }
    }

    private fun tryCreateMadladLikeRuntime(modelId: String, modelDir: File, backend: String, useGpu: Boolean): NllbRuntime? {
        if (!modelDir.exists()) return null
        val encoder = modelDir.walkTopDown().firstOrNull { it.isFile && it.extension.equals("onnx", true) && it.name.contains("encoder", true) }
        val decoder = modelDir.walkTopDown().firstOrNull { it.isFile && it.extension.equals("onnx", true) && it.name.contains("decoder", true) }
        val cacheInit = modelDir.walkTopDown().firstOrNull {
            it.isFile && it.extension.equals("onnx", true) &&
                it.name.contains("cache", true) && it.name.contains("init", true)
        }
        val embedLm = modelDir.walkTopDown().firstOrNull {
            it.isFile && it.extension.equals("onnx", true) &&
                (it.name.contains("embed", true) || it.name.contains("lm_head", true) || it.name.contains("lm", true))
        }
        val spModel = modelDir.walkTopDown().firstOrNull { it.isFile && it.extension.equals("model", true) }
        if (encoder == null || decoder == null || cacheInit == null || embedLm == null || spModel == null) {
            return null
        }
        val options = createSessionOptions(useGpu)
        return try {
            val env = OrtEnvironment.getEnvironment()
            val decoderSession = env.createSession(decoder.absolutePath, options)
            NllbRuntime(
                modelId = modelId,
                backend = backend,
                madladTokenizer = SpTokenizer(spModel.toPath()),
                encoderSession = env.createSession(encoder.absolutePath, options),
                decoderSession = decoderSession,
                cacheInitSession = env.createSession(cacheInit.absolutePath, options),
                embedLmSession = env.createSession(embedLm.absolutePath, options),
                decoderInputNames = decoderSession.inputNames,
                decoderOutputNames = decoderSession.outputNames,
                layers = 32,
                hiddenSize = 128,
            )
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { options.close() }
        }
    }

    private fun tryCreateGenericRuntime(modelId: String, modelDir: File, backend: String, useGpu: Boolean): GenericRuntime? {
        val tokenizerPath = findTokenizerPath(modelDir) ?: return null
        val decoderPath = findDecoderOnnxPath(modelDir) ?: return null
        val tokenizer = HuggingFaceTokenizer.newInstance(tokenizerPath.toPath())
        val env = OrtEnvironment.getEnvironment()
        val options = createSessionOptions(useGpu)
        val session = try {
            env.createSession(decoderPath.absolutePath, options)
        } finally {
            options.close()
        }
        val inputNames = session.inputNames
        if ("input_ids" !in inputNames) {
            runCatching { session.close() }
            runCatching { tokenizer.close() }
            return null
        }
        val logitsOutputName = session.outputNames.firstOrNull { it.contains("logits") }
            ?: session.outputNames.firstOrNull()
            ?: run {
                runCatching { session.close() }
                runCatching { tokenizer.close() }
                return null
            }
        val promptTemplate = detectPromptTemplate(
            modelId = modelId,
            modelDir = modelDir,
            fallbackFamily = PromptTemplateFamily.GENERIC_TRANSLATE_ONLY,
        )
        Log.i(
            LOG_TAG,
            "Generic ONNX prompt template=${promptTemplate.family.name.lowercase()} source=${promptTemplate.source} model=$modelId"
        )
        return GenericRuntime(modelId, backend, tokenizer, session, inputNames, logitsOutputName, promptTemplate)
    }

    private fun tryCreateQwen35Runtime(modelId: String, modelDir: File, backend: String, useGpu: Boolean): Qwen35Runtime? {
        val tokenizerPath = findTokenizerPath(modelDir) ?: return null
        val decoderPath = findQwenDecoderOnnxPath(modelDir) ?: return null
        val embedPath = findQwenEmbedOnnxPath(modelDir) ?: return null
        val tokenizer = HuggingFaceTokenizer.newInstance(tokenizerPath.toPath())
        val env = OrtEnvironment.getEnvironment()
        val options = createSessionOptions(useGpu)
        return try {
            val embedSession = env.createSession(embedPath.absolutePath, options)
            val decoderSession = env.createSession(decoderPath.absolutePath, options)
            val inputNames = decoderSession.inputNames
            if ("inputs_embeds" !in inputNames) {
                runCatching { embedSession.close() }
                runCatching { decoderSession.close() }
                runCatching { tokenizer.close() }
                return null
            }
            val inputInfo = decoderSession.inputInfo.mapNotNull { (name, nodeInfo) ->
                (name to (nodeInfo.info as? TensorInfo))
            }.filter { it.second != null }.associate { it.first to it.second!! }
            val disableThinkingInputName = inputNames.firstOrNull {
                it.equals("enable_thinking", ignoreCase = true) ||
                    it.equals("disable_thinking", ignoreCase = true)
            }
            Qwen35Runtime(
                modelId = modelId,
                backend = backend,
                tokenizer = tokenizer,
                embedSession = embedSession,
                decoderSession = decoderSession,
                decoderInputNames = inputNames,
                decoderInputInfo = inputInfo,
                disableThinkingInputName = disableThinkingInputName,
                stopTokenIds = loadStopTokens(modelDir),
            ).also {
                Log.i(
                    LOG_TAG,
                    if (disableThinkingInputName != null) {
                        "Qwen ONNX thinking control input detected: $disableThinkingInputName"
                    } else {
                        "Qwen ONNX thinking control input not found in graph; prompt-level suppression only"
                    }
                )
            }
        } catch (_: Throwable) {
            runCatching { tokenizer.close() }
            null
        } finally {
            runCatching { options.close() }
        }
    }

    private fun tryCreateTranslateGemmaRuntime(modelId: String, modelDir: File, backend: String, useGpu: Boolean): TranslateGemmaRuntime? {
        val tokenizerPath = findTokenizerPath(modelDir) ?: return null
        val decoderPath = modelDir.walkTopDown().firstOrNull { it.isFile && it.name.equals("model.onnx", true) }
            ?: findQwenDecoderOnnxPath(modelDir) ?: return null
        val embedPath = findQwenEmbedOnnxPath(modelDir)
        val tokenizer = HuggingFaceTokenizer.newInstance(tokenizerPath.toPath())
        val env = OrtEnvironment.getEnvironment()
        val options = createSessionOptions(useGpu)
        return try {
            val decoderSession = env.createSession(decoderPath.absolutePath, options)
            val embedSession = if (embedPath != null) env.createSession(embedPath.absolutePath, options) else null
            val inputNames = decoderSession.inputNames
            if ("inputs_embeds" !in inputNames && "input_ids" !in inputNames) {
                runCatching { embedSession?.close() }
                runCatching { decoderSession.close() }
                runCatching { tokenizer.close() }
                return null
            }
            val inputInfo = decoderSession.inputInfo.mapNotNull { (name, nodeInfo) ->
                (name to (nodeInfo.info as? TensorInfo))
            }.filter { it.second != null }.associate { it.first to it.second!! }
            val disableThinkingInputName = inputNames.firstOrNull {
                it.equals("enable_thinking", ignoreCase = true) ||
                    it.equals("disable_thinking", ignoreCase = true)
            }
            val promptTemplate = detectPromptTemplate(
                modelId = modelId,
                modelDir = modelDir,
                fallbackFamily = PromptTemplateFamily.TRANSLATE_GEMMA_TEXT,
            )
            Log.i(
                LOG_TAG,
                "TranslateGemma prompt template=${promptTemplate.family.name.lowercase()} source=${promptTemplate.source} model=$modelId"
            )
            TranslateGemmaRuntime(
                modelId = modelId,
                backend = backend,
                tokenizer = tokenizer,
                embedSession = embedSession,
                decoderSession = decoderSession,
                decoderInputNames = inputNames,
                decoderInputInfo = inputInfo,
                disableThinkingInputName = disableThinkingInputName,
                stopTokenIds = loadStopTokens(modelDir),
                promptTemplate = promptTemplate,
            )
        } catch (_: Throwable) {
            runCatching { tokenizer.close() }
            null
        } finally {
            runCatching { options.close() }
        }
    }

    private suspend fun translateOneGeneric(runtime: GenericRuntime, text: String, sourceLang: String, targetLang: String): String {
        val input = text.trim()
        if (input.isEmpty()) return ""
        val prompt = buildPromptForTemplateFamily(
            family = runtime.promptTemplate.family,
            sourceLang = sourceLang,
            targetLang = targetLang,
            input = input,
        )
        val encoded = tokenizerLock.withLock { runtime.tokenizer.encode(prompt).ids }
        if (encoded.isEmpty()) return ""
        val ids = encoded.toMutableList()
        val generated = ArrayList<Long>(MAX_NEW_TOKENS)
        repeat(MAX_NEW_TOKENS) {
            currentCoroutineContext().ensureActive()
            val next = runGenericDecoderStep(runtime, ids.toLongArray()) ?: return@repeat
            if (next in STOP_TOKEN_IDS) return@repeat
            generated += next
            ids += next
        }
        if (generated.isEmpty()) return ""
        return tokenizerLock.withLock { runtime.tokenizer.decode(generated.toLongArray()).trim() }
    }

    private suspend fun translateOneQwen35(
        runtime: Qwen35Runtime,
        text: String,
        sourceLang: String,
        targetLang: String,
    ): String {
        val input = text.trim()
        if (input.isEmpty()) return ""
        val targetLangName = translateGemmaLanguageName(normalizeTranslateGemmaLanguageCode(targetLang))
        val primaryPrompt = "<|im_start|>system\nYou are a professional manga translator.\n" +
            "Translate from $sourceLang to $targetLang.\n" +
            "Output compact JSON only. No thinking. No explanation. No markdown.\n" +
            "Do not amplify repeated onomatopoeia or screams.\n" +
            "Keep the repetition count close to the source and concise in $targetLangName.\n" +
            "For long repeated screams like キャアアアアアアア, prefer a short natural $targetLangName sound effect rather than dozens of repeated characters.\n<|im_end|>\n" +
            "<|im_start|>user\nTranslate from $sourceLang to $targetLang:\n$input\n/no_think\n<|im_end|>\n" +
            "<|im_start|>assistant\n<think> </think>\n{\"translation\":\""
        val firstAttempt = runQwen35Generation(
            runtime = runtime,
            prompt = primaryPrompt,
            input = input,
            maxNewTokens = MAX_QWEN_NEW_TOKENS,
            jsonPrefill = true,
        )
        val firstSanitized = extractQwenTranslation(firstAttempt.rawOutput, firstAttempt.jsonPrefill)
        if (firstSanitized.isNotBlank()) {
            return firstSanitized
        }
        Log.w(
            LOG_TAG,
            "Qwen primary decode produced no usable translation, retrying src=${oneLine(input, 80)} raw=${oneLine(firstAttempt.rawOutput, 160)}"
        )
        val retryPrompt = "<|im_start|>system\nTranslate from $sourceLang to $targetLang. " +
            "Return translated text only. No thinking. No explanation. " +
            "Do not amplify repeated onomatopoeia or screams; keep them concise.\n<|im_end|>\n" +
            "<|im_start|>user\n$input\n/no_think\n<|im_end|>\n" +
            "<|im_start|>assistant\n<think> </think>\n"
        val retryAttempt = runQwen35Generation(
            runtime = runtime,
            prompt = retryPrompt,
            input = input,
            maxNewTokens = MAX_QWEN_RETRY_NEW_TOKENS,
            jsonPrefill = false,
        )
        return extractQwenTranslation(retryAttempt.rawOutput, retryAttempt.jsonPrefill)
    }

    private suspend fun translateBatchQwen35(
        runtime: Qwen35Runtime,
        texts: List<String>,
        sourceLang: String,
        targetLang: String,
    ): Map<String, String> {
        if (texts.isEmpty()) return emptyMap()
        val targetLangName = translateGemmaLanguageName(normalizeTranslateGemmaLanguageCode(targetLang))
        val indexedInput = JSONArray().apply {
            texts.forEachIndexed { index, text ->
                put(JSONObject().put("id", index + 1).put("text", text))
            }
        }
        val prompt = "<|im_start|>system\n" +
            "You are a professional manga translator.\n" +
            "These lines belong to the same manga page and the same chapter flow.\n" +
            "OCR may contain mistakes, broken characters, repeated sounds, or truncated words.\n" +
            "Use nearby lines as context to infer the most natural translation, but do not invent new plot details.\n" +
            "Never return empty translations.\n" +
            "If a line is mostly an onomatopoeia or scream, translate it into a natural $targetLangName scream or sound effect.\n" +
            "Do not amplify repeated onomatopoeia or screams beyond the source.\n" +
            "Keep repeated screams concise in $targetLangName, usually one short exclamation instead of many repeated characters.\n" +
            "If a line contains a person name plus an honorific, keep the name and translate the honorific naturally.\n" +
            "Return compact JSON only in this format: {\"items\":[{\"id\":1,\"translation\":\"...\"}]}\n" +
            "No thinking. No explanation. No markdown. No extra fields.\n" +
            "<|im_end|>\n" +
            "<|im_start|>user\n" +
            "Translate from $sourceLang to $targetLang. Same page OCR lines:\n" +
            indexedInput.toString() + "\n" +
            "/no_think\n" +
            "<|im_end|>\n" +
            "<|im_start|>assistant\n" +
            "<think> </think>\n" +
            "{\"items\":["
        val attempt = runQwen35Generation(
            runtime = runtime,
            prompt = prompt,
            input = texts.joinToString(" | "),
            maxNewTokens = batchMaxNewTokens(texts),
            jsonPrefill = false,
            completionPredicate = ::looksLikeCompletedBatchJsonSuffix,
        )
        val parsed = parseQwenBatchTranslations(attempt.rawOutput, texts)
        if (parsed.isNotEmpty()) {
            return parsed
        }
        Log.w(LOG_TAG, "Qwen batch decode produced no usable translations")
        return emptyMap()
    }

    private data class QwenGenerationAttempt(
        val rawOutput: String,
        val jsonPrefill: Boolean,
    )

    private suspend fun runQwen35Generation(
        runtime: Qwen35Runtime,
        prompt: String,
        input: String,
        maxNewTokens: Int,
        jsonPrefill: Boolean,
        completionPredicate: ((String) -> Boolean)? = null,
    ): QwenGenerationAttempt {
        val promptIds = tokenizerLock.withLock { runtime.tokenizer.encode(prompt).ids }
        if (promptIds.isEmpty()) return QwenGenerationAttempt("", jsonPrefill)
        val generated = ArrayList<Long>(maxNewTokens)
        var prevRun: OrtSession.Result? = null
        var nextInputIds = promptIds.map { it.toLong() }.toLongArray()
        var pastSequenceLength = 0
        var step = 0
        try {
            while (step < maxNewTokens) {
                currentCoroutineContext().ensureActive()
                val result = runQwen35Step(runtime, nextInputIds, pastSequenceLength, prevRun) ?: break
                runCatching { prevRun?.close() }
                prevRun = result.decoderRun
                pastSequenceLength = result.totalSequenceLength
                val nextToken = result.nextToken
                if (nextToken in runtime.stopTokenIds) {
                    break
                }
                generated += nextToken
                nextInputIds = longArrayOf(nextToken)
                if (generated.size >= 6) {
                    val partial = tokenizerLock.withLock { runtime.tokenizer.decode(generated.toLongArray()).trim() }
                    if (completionPredicate != null && completionPredicate(partial)) {
                        break
                    }
                    if (jsonPrefill && looksLikeCompletedTranslationSuffix(partial)) {
                        break
                    }
                    if (!jsonPrefill && looksLikeCompletedTranslationJson(partial)) {
                        break
                    }
                }
                step++
            }
        } finally {
            runCatching { prevRun?.close() }
        }
        val rawOutput = tokenizerLock.withLock { runtime.tokenizer.decode(generated.toLongArray()).trim() }
        Log.d(
            LOG_TAG,
            "Qwen translate done backend=${runtime.backend} generatedTokens=${generated.size} src=${oneLine(input, 80)} raw=${oneLine(rawOutput, 160)}"
        )
        return QwenGenerationAttempt(rawOutput = rawOutput, jsonPrefill = jsonPrefill)
    }

    private suspend fun translateOneTranslateGemma(
        runtime: TranslateGemmaRuntime,
        text: String,
        sourceLang: String,
        targetLang: String,
    ): String {
        val input = text.trim()
        if (input.isEmpty()) return ""

        val prompt = buildPromptForTemplateFamily(
            family = runtime.promptTemplate.family,
            sourceLang = sourceLang,
            targetLang = targetLang,
            input = input,
        )

        val promptIds = tokenizerLock.withLock { runtime.tokenizer.encode(prompt).ids }
        if (promptIds.isEmpty()) return ""

        val generated = ArrayList<Long>(MAX_NEW_TOKENS)
        var prevRun: OrtSession.Result? = null
        var nextInputIds = promptIds.map { it.toLong() }.toLongArray()
        var pastSequenceLength = 0
        var step = 0

        try {
            while (step < MAX_NEW_TOKENS) {
                currentCoroutineContext().ensureActive()
                val result = runTranslateGemmaStep(runtime, nextInputIds, pastSequenceLength, prevRun) ?: break
                runCatching { prevRun?.close() }
                prevRun = result.decoderRun
                pastSequenceLength = result.totalSequenceLength
                val nextToken = result.nextToken
                if (nextToken in runtime.stopTokenIds || nextToken == 1L || nextToken == 107L) {
                    break
                }
                generated += nextToken
                nextInputIds = longArrayOf(nextToken)

                if (generated.size >= 6) {
                    val partial = tokenizerLock.withLock { runtime.tokenizer.decode(generated.toLongArray()).trim() }
                    if (partial.contains("<end_of_turn>")) break
                }
                step++
            }
        } finally {
            runCatching { prevRun?.close() }
        }
        val rawOutput = tokenizerLock.withLock { runtime.tokenizer.decode(generated.toLongArray()).trim() }
        val stripped = rawOutput
            .substringBefore("<end_of_turn>")
            .replace(Regex("(?is)<think>.*?</think>"), "")
            .trim()
        return stripped
    }

    private fun buildPromptForTemplateFamily(
        family: PromptTemplateFamily,
        sourceLang: String,
        targetLang: String,
        input: String,
    ): String {
        return when (family) {
            PromptTemplateFamily.HY_MT_CHAT -> hyMtPrompt(targetLang, input)
            PromptTemplateFamily.TRANSLATE_GEMMA_TEXT -> buildTranslateGemmaTextPrompt(
                sourceLang = sourceLang,
                targetLang = targetLang,
                input = input,
            )
            PromptTemplateFamily.GENERIC_TRANSLATE_ONLY -> buildGenericTranslatePrompt(
                sourceLang = sourceLang,
                targetLang = targetLang,
                input = input,
            )
        }
    }

    private fun buildGenericTranslatePrompt(
        sourceLang: String,
        targetLang: String,
        input: String,
    ): String {
        return "Translate from $sourceLang to $targetLang. Return only translation.\n\n$input"
    }

    private fun buildTranslateGemmaTextPrompt(
        sourceLang: String,
        targetLang: String,
        input: String,
    ): String {
        val sourceLangCode = normalizeTranslateGemmaLanguageCode(sourceLang)
        val targetLangCode = normalizeTranslateGemmaLanguageCode(targetLang)
        val sourceLangName = translateGemmaLanguageName(sourceLangCode)
        val targetLangName = translateGemmaLanguageName(targetLangCode)
        return buildString(input.length + 320) {
            append("<start_of_turn>user\n")
            append("You are a professional ")
            append(sourceLangName)
            append(" (")
            append(sourceLangCode)
            append(") to ")
            append(targetLangName)
            append(" (")
            append(targetLangCode)
            append(") translator. Your goal is to accurately convey the meaning and nuances of the original ")
            append(sourceLangName)
            append(" text while adhering to ")
            append(targetLangName)
            append(" grammar, vocabulary, and cultural sensitivities.\n")
            append("Produce only the ")
            append(targetLangName)
            append(" translation, without any additional explanations or commentary. Please translate the following ")
            append(sourceLangName)
            append(" text into ")
            append(targetLangName)
            append(":\n\n\n")
            append(input)
            append("<end_of_turn>\n<start_of_turn>model\n")
        }
    }

    private fun detectPromptTemplate(
        modelId: String,
        modelDir: File,
        fallbackFamily: PromptTemplateFamily,
    ): PromptTemplateInfo {
        val chatTemplateFile = File(modelDir, "chat_template.jinja")
        if (chatTemplateFile.isFile) {
            val family = detectPromptTemplateFromText(chatTemplateFile.readText(), fallbackFamily)
            return PromptTemplateInfo(family = family, source = "chat_template.jinja")
        }
        val tokenizerConfigFile = File(modelDir, "tokenizer_config.json")
        if (tokenizerConfigFile.isFile) {
            val family = runCatching {
                val root = JSONObject(tokenizerConfigFile.readText())
                root.optString("chat_template")
            }.getOrNull()?.takeIf { it.isNotBlank() }?.let { template ->
                detectPromptTemplateFromText(template, fallbackFamily)
            }
            if (family != null) {
                return PromptTemplateInfo(family = family, source = "tokenizer_config.json")
            }
        }
        if (modelId.contains("translategemma", ignoreCase = true)) {
            return PromptTemplateInfo(
                family = PromptTemplateFamily.TRANSLATE_GEMMA_TEXT,
                source = "model_id_hint",
            )
        }
        if (modelId.contains("hy_mt", ignoreCase = true)) {
            return PromptTemplateInfo(
                family = PromptTemplateFamily.HY_MT_CHAT,
                source = "model_id_hint",
            )
        }
        return PromptTemplateInfo(family = fallbackFamily, source = "fallback")
    }

    private fun detectPromptTemplateFromText(
        templateText: String,
        fallbackFamily: PromptTemplateFamily,
    ): PromptTemplateFamily {
        val normalized = templateText.lowercase()
        if (
            normalized.contains("hy_user") &&
            normalized.contains("hy_assistant")
        ) {
            return PromptTemplateFamily.HY_MT_CHAT
        }
        if (
            normalized.contains("source_lang_code") &&
            normalized.contains("target_lang_code") &&
            normalized.contains("professional") &&
            normalized.contains("translation")
        ) {
            return PromptTemplateFamily.TRANSLATE_GEMMA_TEXT
        }
        return fallbackFamily
    }

    private fun normalizeTranslateGemmaLanguageCode(lang: String): String {
        return lang.trim().replace('_', '-').ifBlank { "en" }
    }

    private fun translateGemmaLanguageName(langCode: String): String {
        val tag = langCode.replace('_', '-')
        val locale = Locale.forLanguageTag(tag)
        val displayName = locale.getDisplayLanguage(Locale.ENGLISH).trim()
        if (displayName.isNotBlank()) return displayName
        val baseCode = tag.substringBefore('-')
        val baseLocale = Locale.forLanguageTag(baseCode)
        return baseLocale.getDisplayLanguage(Locale.ENGLISH).trim().ifBlank { tag }
    }

    private fun extractQwenTranslation(rawOutput: String, jsonPrefill: Boolean): String {
        if (rawOutput.isBlank()) return ""
        val normalized = if (jsonPrefill) {
            val suffix = rawOutput.substringBefore("<|im_end|>").trim()
            "{\"translation\":\"$suffix"
        } else {
            rawOutput
        }
        val stripped = normalized
            .replace(Regex("(?is)<think>.*?</think>"), "")
            .replace(Regex("(?is)<think>.*$"), "")
            .trim()
        return try {
            val jsonStart = stripped.indexOf('{')
            val jsonEnd = stripped.lastIndexOf('}')
            if (jsonStart != -1 && jsonEnd != -1 && jsonEnd > jsonStart) {
                val json = JSONObject(stripped.substring(jsonStart, jsonEnd + 1))
                json.optString("translation").ifBlank {
                    json.optString("translatedText").ifBlank {
                        json.optString("output")
                    }
                }.trim()
            } else {
                stripped
            }
        } catch (_: Exception) {
            stripped
                .substringAfter("\"translation\":\"", "")
                .substringBeforeLast("\"}")
                .substringBefore("<|im_end|>")
                .replace("\\n", "\n")
                .replace("\\\"", "\"")
                .trim()
        }.takeUnless { candidate ->
            candidate.isBlank() ||
                candidate.contains("<think>", ignoreCase = true) ||
                candidate.contains("Thinking Process", ignoreCase = true)
        }.orEmpty()
    }

    private fun looksLikeCompletedTranslationJson(text: String): Boolean {
        if (text.isBlank()) return false
        return COMPLETED_TRANSLATION_JSON_REGEX.containsMatchIn(text.trim())
    }

    private fun looksLikeCompletedTranslationSuffix(text: String): Boolean {
        if (text.isBlank()) return false
        val trimmed = text.trim()
        return trimmed.contains("\"}") || trimmed.contains("\"\n}")
    }

    private fun looksLikeCompletedBatchJsonSuffix(text: String): Boolean {
        if (text.isBlank()) return false
        val trimmed = text.trim()
        return trimmed.contains("]}")
    }

    private fun batchMaxNewTokens(texts: List<String>): Int {
        val totalChars = texts.sumOf { it.length }
        return (80 + totalChars * 2).coerceIn(96, MAX_QWEN_BATCH_NEW_TOKENS)
    }

    private fun parseQwenBatchTranslations(
        rawOutput: String,
        texts: List<String>,
    ): Map<String, String> {
        if (rawOutput.isBlank() || texts.isEmpty()) return emptyMap()
        val normalized = rawOutput
            .replace(Regex("(?is)<think>.*?</think>"), "")
            .replace(Regex("(?is)<think>.*$"), "")
            .replace("```json", "", ignoreCase = true)
            .replace("```", "")
            .trim()
        val wrapped = when {
            normalized.startsWith("{\"items\"") -> completeBatchJson(normalized)
            normalized.startsWith("[") -> completeBatchJson("{\"items\":$normalized")
            normalized.startsWith("{\"id\"") -> completeBatchJson("{\"items\":[$normalized")
            else -> {
                val firstItem = normalized.indexOf("{\"id\"")
                if (firstItem != -1) {
                    completeBatchJson("{\"items\":[" + normalized.substring(firstItem))
                } else {
                    return emptyMap()
                }
            }
        }
        val jsonStart = wrapped.indexOf('{')
        val jsonEnd = wrapped.lastIndexOf('}')
        if (jsonStart == -1 || jsonEnd <= jsonStart) return emptyMap()
        return runCatching {
            val root = JSONObject(wrapped.substring(jsonStart, jsonEnd + 1))
            val items = root.optJSONArray("items") ?: return@runCatching emptyMap<String, String>()
            buildMap {
                for (i in 0 until items.length()) {
                    val obj = items.optJSONObject(i) ?: continue
                    val id = obj.optInt("id", -1)
                    if (id !in 1..texts.size) continue
                    val translation = obj.optString("translation").trim().ifBlank {
                        obj.optString("translatedText").trim()
                    }
                    if (translation.isNotBlank()) {
                        put(texts[id - 1], translation)
                    }
                }
            }
        }.getOrElse {
            emptyMap()
        }
    }

    private fun completeBatchJson(text: String): String {
        var result = text.trim()
        if (!result.startsWith("{\"items\"")) return result
        if (!result.contains("\"items\"")) return result
        if (!result.contains("]")) {
            result += "]"
        }
        if (!result.endsWith("}")) {
            result += "}"
        }
        if (!result.endsWith("]}")) {
            if (result.endsWith("]")) {
                result += "}"
            } else if (!result.contains("]}")) {
                result += "]}"
            }
        }
        return result
    }

    private fun runtimeBackend(runtime: RuntimeHolder): String {
        return when (runtime) {
            is GenericRuntime -> runtime.backend
            is NllbRuntime -> runtime.backend
            is Qwen35Runtime -> runtime.backend
            is TranslateGemmaRuntime -> runtime.backend
            is PageRuntime -> runtime.backend
        }
    }

    private fun runQwen35Step(
        runtime: Qwen35Runtime,
        inputTokenIds: LongArray,
        pastSequenceLength: Int,
        prevRun: OrtSession.Result?,
    ): QwenStepResult? {
        if (inputTokenIds.isEmpty()) return null
        val inputIdsTensor = createInt64Tensor(inputTokenIds)
        var embedRun: OrtSession.Result? = null
        val created = mutableListOf<OnnxTensor>()
        try {
            embedRun = runtime.embedSession.run(mapOf("input_ids" to inputIdsTensor))
            val embedTensor = (embedRun.get("inputs_embeds").orElse(null) as? OnnxTensor)
                ?: (runtime.embedSession.outputNames.firstOrNull()?.let { name ->
                    embedRun.get(name).orElse(null) as? OnnxTensor
                })
                ?: return null
            val seqLen = inputTokenIds.size
            val totalLen = pastSequenceLength + seqLen
            val attentionMask = createInt64Tensor(LongArray(totalLen) { 1L }).also { created += it }
            val positionIds = createQwenPositionIds(pastSequenceLength, seqLen).also { created += it }
            val decoderInputs = mutableMapOf<String, OnnxTensor>()
            decoderInputs["inputs_embeds"] = embedTensor
            decoderInputs["attention_mask"] = attentionMask
            decoderInputs["position_ids"] = positionIds
            runtime.disableThinkingInputName?.let { inputName ->
                val value = when {
                    inputName.equals("enable_thinking", ignoreCase = true) -> createBooleanTensor(false)
                    inputName.equals("disable_thinking", ignoreCase = true) -> createBooleanTensor(true)
                    else -> createBooleanTensor(false)
                }
                decoderInputs[inputName] = value
                created += value
            }
            for (name in runtime.decoderInputNames) {
                if (name == "inputs_embeds" || name == "attention_mask" || name == "position_ids") continue
                if (name == runtime.disableThinkingInputName) continue
                if (name.startsWith("past_")) {
                    if (prevRun == null) {
                        val info = runtime.decoderInputInfo[name] ?: return null
                        val zero = createZeroTensorForInput(name, info, pastSequenceLength = 0)
                        decoderInputs[name] = zero
                        created += zero
                    } else {
                        val presentName = mapPastInputToPresentOutput(name)
                        decoderInputs[name] = prevRun.get(presentName).orElse(null) as? OnnxTensor ?: return null
                    }
                } else {
                    return null
                }
            }
            val decoderRun = runtime.decoderSession.run(decoderInputs)
            val logits = (decoderRun.get("logits").orElse(null) as? OnnxTensor)
                ?: (runtime.decoderSession.outputNames.firstOrNull()?.let { name ->
                    decoderRun.get(name).orElse(null) as? OnnxTensor
                })
                ?: run {
                    decoderRun.close()
                    return null
                }
            val nextToken = argmaxLastToken(logits.value) ?: run {
                decoderRun.close()
                return null
            }
            return QwenStepResult(nextToken, decoderRun, totalLen)
        } finally {
            runCatching { inputIdsTensor.close() }
            created.forEach { runCatching { it.close() } }
            runCatching { embedRun?.close() }
        }
    }

    private fun runTranslateGemmaStep(
        runtime: TranslateGemmaRuntime,
        inputTokenIds: LongArray,
        pastSequenceLength: Int,
        prevRun: OrtSession.Result?,
    ): QwenStepResult? {
        if (inputTokenIds.isEmpty()) return null
        val inputIdsTensor = createInt64Tensor(inputTokenIds)
        var embedRun: OrtSession.Result? = null
        val created = mutableListOf<OnnxTensor>()
        created += inputIdsTensor
        try {
            val seqLen = inputTokenIds.size
            val totalLen = pastSequenceLength + seqLen
            val attentionMask = createInt64Tensor(LongArray(totalLen) { 1L }).also { created += it }
            val positionIds = createInt64Tensor(LongArray(seqLen) { (pastSequenceLength + it).toLong() }).also { created += it }
            val decoderInputs = mutableMapOf<String, OnnxTensor>()

            if (runtime.embedSession != null) {
                embedRun = runtime.embedSession.run(mapOf("input_ids" to inputIdsTensor))
                val embedTensor = (embedRun.get("inputs_embeds").orElse(null) as? OnnxTensor)
                    ?: (runtime.embedSession.outputNames.firstOrNull()?.let { name ->
                        embedRun.get(name).orElse(null) as? OnnxTensor
                    }) ?: return null
                decoderInputs["inputs_embeds"] = embedTensor
            } else {
                if ("input_ids" in runtime.decoderInputNames) {
                    decoderInputs["input_ids"] = inputIdsTensor
                }
            }

            if ("attention_mask" in runtime.decoderInputNames) {
                decoderInputs["attention_mask"] = attentionMask
            }
            if ("position_ids" in runtime.decoderInputNames) {
                decoderInputs["position_ids"] = positionIds
            }

            for (name in runtime.decoderInputNames) {
                if (name == "inputs_embeds" || name == "input_ids" || name == "attention_mask" || name == "position_ids") continue
                if (name.startsWith("past_key_values.")) {
                    if (prevRun == null) {
                        val info = runtime.decoderInputInfo[name] ?: return null
                        val zero = createZeroTensorForInput(name, info, pastSequenceLength = 0)
                        decoderInputs[name] = zero
                        created += zero
                    } else {
                        val presentName = mapPastInputToPresentOutput(name)
                        decoderInputs[name] = prevRun.get(presentName).orElse(null) as? OnnxTensor ?: return null
                    }
                }
            }

            val decoderRun = runtime.decoderSession.run(decoderInputs)
            val logits = (decoderRun.get("logits").orElse(null) as? OnnxTensor)
                ?: (runtime.decoderSession.outputNames.firstOrNull()?.let { name ->
                    decoderRun.get(name).orElse(null) as? OnnxTensor
                })
                ?: run {
                    decoderRun.close()
                    return null
                }
            val nextToken = argmaxLastToken(logits.value) ?: run {
                decoderRun.close()
                return null
            }
            return QwenStepResult(nextToken, decoderRun, totalLen)
        } finally {
            created.forEach { runCatching { it.close() } }
            runCatching { embedRun?.close() }
        }
    }

    private fun runGenericDecoderStep(runtime: GenericRuntime, inputIds: LongArray): Long? {
        val inputs = linkedMapOf<String, OnnxTensor>()
        try {
            for (name in runtime.inputNames) {
                when (name) {
                    "input_ids" -> inputs[name] = createInt64Tensor(inputIds)
                    "attention_mask" -> inputs[name] = createInt64Tensor(LongArray(inputIds.size) { 1L })
                    "position_ids" -> inputs[name] = createInt64Tensor(LongArray(inputIds.size) { it.toLong() })
                    else -> return null
                }
            }
            runtime.session.run(inputs).use { result ->
                val logits = result.get(runtime.logitsOutputName).orElse(null) as? OnnxTensor ?: return null
                return argmaxLastToken(logits.value)
            }
        } finally {
            inputs.values.forEach { runCatching { it.close() } }
        }
    }

    private suspend fun translateOneNllb(runtime: NllbRuntime, text: String, sourceLang: String, targetLang: String): String {
        val input = text.trim()
        if (input.isEmpty()) return ""
        val hf = runtime.tokenizer
        val sp = runtime.madladTokenizer?.getProcessor()
        val eos = sp?.getId("</s>") ?: NLLB_DECODER_START_TOKEN
        val (inputIds, targetId) = tokenizerLock.withLock {
            if (hf != null) {
                // The HF tokenizer already uses the model's vocabulary including language and special IDs.
                fun languageId(lang: String): Long? = nllbLanguageCode(lang)?.let {
                    hf.encode(it, false, false).ids.singleOrNull()?.takeIf { id -> id > NLLB_DICTIONARY_LENGTH }
                }
                val source = languageId(sourceLang) ?: return ""
                val target = languageId(targetLang) ?: return ""
                val encoded = hf.encode(input, false, false).ids
                nllbInputIds(source, encoded) to target.toInt()
            } else {
                requireNotNull(sp)
                val encoded = sp.encode("<2${targetLang.trim().lowercase().substringBefore('-')}> $input")
                LongArray(encoded.size + 1) { encoded.getOrElse(it) { eos }.toLong() } to null
            }
        }
        val mask = createInt64Tensor(LongArray(inputIds.size) { 1L })
        var encoderRun: OrtSession.Result? = null
        var cacheInitRun: OrtSession.Result? = null
        var prevDecoderRun: OrtSession.Result? = null
        var emptyPast: OnnxTensor? = null
        try {
            encoderRun = createInt64Tensor(inputIds).use { ids ->
                val inputs = mutableMapOf<String, OnnxTensor>()
                val names = runtime.encoderSession.inputNames
                if ("input_ids" in names) inputs["input_ids"] = ids
                if ("attention_mask" in names) inputs["attention_mask"] = mask
                runWithEmbeddings(runtime, runtime.encoderSession, inputs, ids)
            }
            val encoderHidden = encoderRun.get("last_hidden_state").orElse(null) as? OnnxTensor ?: return ""

            val cacheInput = mutableMapOf<String, OnnxTensor>()
            cacheInput["encoder_hidden_states"] = encoderHidden
            cacheInitRun = runtime.cacheInitSession.run(cacheInput)
            emptyPast = createEmptyPastTensor(runtime.hiddenSize)

            val outputTokens = mutableListOf<Int>()
            var step = 0
            var nextInputId = if (hf != null) NLLB_DECODER_START_TOKEN else MADLAD_DECODER_START_TOKEN
            while (step < MAX_NEW_TOKENS) {
                currentCoroutineContext().ensureActive()
                val decInputTensors = mutableMapOf<String, OnnxTensor>()
                if ("encoder_attention_mask" in runtime.decoderInputNames) decInputTensors["encoder_attention_mask"] = mask
                if ("encoder_hidden_states" in runtime.decoderInputNames) decInputTensors["encoder_hidden_states"] = encoderHidden
                for (i in 0 until runtime.layers) {
                    val dKeyName = "past_key_values.$i.decoder.key"
                    val dValName = "past_key_values.$i.decoder.value"
                    val eKeyName = "past_key_values.$i.encoder.key"
                    val eValName = "past_key_values.$i.encoder.value"
                    if (dKeyName in runtime.decoderInputNames) {
                        decInputTensors[dKeyName] = if (step == 0) emptyPast!! else (prevDecoderRun?.get("present.$i.decoder.key")?.orElse(null) as? OnnxTensor ?: return "")
                    }
                    if (dValName in runtime.decoderInputNames) {
                        decInputTensors[dValName] = if (step == 0) emptyPast!! else (prevDecoderRun?.get("present.$i.decoder.value")?.orElse(null) as? OnnxTensor ?: return "")
                    }
                    if (eKeyName in runtime.decoderInputNames) {
                        decInputTensors[eKeyName] = cacheInitRun?.get("present.$i.encoder.key")?.orElse(null) as? OnnxTensor ?: return ""
                    }
                    if (eValName in runtime.decoderInputNames) {
                        decInputTensors[eValName] = cacheInitRun?.get("present.$i.encoder.value")?.orElse(null) as? OnnxTensor ?: return ""
                    }
                }
                val decoderRun = createInt64Tensor(longArrayOf(nextInputId.toLong())).use { ids ->
                    if ("input_ids" in runtime.decoderInputNames) decInputTensors["input_ids"] = ids
                    runWithEmbeddings(runtime, runtime.decoderSession, decInputTensors, ids)
                }
                val previous = prevDecoderRun
                prevDecoderRun = decoderRun
                previous?.close()
                // NLLB forces a language token at the first step. Do not decode or append the unforced prediction.
                if (step++ == 0 && targetId != null) {
                    nextInputId = targetId
                    continue
                }
                val token = selectNllbNextToken(runtime, decoderRun) ?: return ""
                if (token == eos) break
                outputTokens += token
                nextInputId = token
            }
            if (outputTokens.isEmpty()) return ""
            return tokenizerLock.withLock {
                if (hf != null) {
                    hf.decode(LongArray(outputTokens.size) { outputTokens[it].toLong() }, true).trim()
                } else {
                    val ids = outputTokens.filter { it in 4 until NLLB_DICTIONARY_LENGTH }.toIntArray()
                    if (ids.isEmpty()) "" else requireNotNull(sp).decode(ids).replace('▁', ' ').trim()
                }
            }
        } finally {
            runCatching { mask.close() }
            runCatching { prevDecoderRun?.close() }
            runCatching { cacheInitRun?.close() }
            runCatching { encoderRun?.close() }
            runCatching { emptyPast?.close() }
        }
    }

    private fun runWithEmbeddings(
        runtime: NllbRuntime,
        session: OrtSession,
        inputs: MutableMap<String, OnnxTensor>,
        ids: OnnxTensor,
    ): OrtSession.Result {
        if ("embed_matrix" !in session.inputNames) return session.run(inputs)
        val (matrix, owner) = requireNotNull(runNllbEmbed(runtime, ids, false, null))
        return owner.use {
            inputs["embed_matrix"] = matrix
            session.run(inputs)
        }
    }

    private fun selectNllbNextToken(runtime: NllbRuntime, decoderRun: OrtSession.Result): Int? {
        val logitsTensor = if ("logits" in runtime.decoderOutputNames) {
            decoderRun.get("logits").orElse(null) as? OnnxTensor
        } else {
            val preLogits = decoderRun.get("pre_logits").orElse(null) as? OnnxTensor ?: return null
            val lm = runNllbEmbed(runtime, null, true, preLogits) ?: return null
            return lm.second.use { argmaxLastToken(lm.first.value)?.toInt() }
        }
        val raw = logitsTensor?.value ?: return null
        return argmaxLastToken(raw)?.toInt()
    }

    private fun runNllbEmbed(
        runtime: NllbRuntime,
        inputIds: OnnxTensor?,
        useLmHead: Boolean,
        preLogits: OnnxTensor?,
    ): Pair<OnnxTensor, OrtSession.Result>? {
        val inputs = mutableMapOf<String, OnnxTensor>()
        val created = mutableListOf<OnnxTensor>()
        try {
            if (inputIds != null && "input_ids" in runtime.embedLmSession.inputNames) {
                inputs["input_ids"] = inputIds
            } else if ("input_ids" in runtime.embedLmSession.inputNames) {
                createInt64Tensor(longArrayOf(0L, 2L)).also {
                    created += it
                    inputs["input_ids"] = it
                }
            }
            if ("pre_logits" in runtime.embedLmSession.inputNames) {
                if (preLogits != null) {
                    inputs["pre_logits"] = preLogits
                } else {
                    createFloatTensor(longArrayOf(1L, 1L, 1024L)).also {
                        created += it
                        inputs["pre_logits"] = it
                    }
                }
            }
            if ("use_lm_head" in runtime.embedLmSession.inputNames) {
                createBooleanTensor(useLmHead).also {
                    created += it
                    inputs["use_lm_head"] = it
                }
            }
            val outputName = if (useLmHead) "logits" else "embed_matrix"
            val result = runtime.embedLmSession.run(inputs, setOf(outputName))
            val tensor = result.get(outputName).orElse(null) as? OnnxTensor ?: run {
                result.close()
                return null
            }
            return tensor to result
        } finally {
            created.forEach { runCatching { it.close() } }
        }
    }

    private fun createInt64Tensor(values: LongArray): OnnxTensor {
        return OnnxTensor.createTensor(OrtEnvironment.getEnvironment(), LongBuffer.wrap(values), longArrayOf(1L, values.size.toLong()))
    }

    private fun createQwenPositionIds(pastSequenceLength: Int, sequenceLength: Int): OnnxTensor {
        val values = LongArray(3 * sequenceLength)
        for (i in 0 until sequenceLength) {
            val pos = (pastSequenceLength + i).toLong()
            values[i] = pos
            values[sequenceLength + i] = pos
            values[sequenceLength * 2 + i] = pos
        }
        return OnnxTensor.createTensor(
            OrtEnvironment.getEnvironment(),
            LongBuffer.wrap(values),
            longArrayOf(3L, 1L, sequenceLength.toLong()),
        )
    }

    private fun createZeroTensorForInput(name: String, info: TensorInfo, pastSequenceLength: Int): OnnxTensor {
        val shape = info.shape.mapIndexed { index, dim ->
            when {
                dim > 0L -> dim
                index == 0 -> 1L
                name.startsWith("past_key_values.") && index == 2 -> pastSequenceLength.toLong()
                else -> 1L
            }
        }.toLongArray()
        val size = shape.fold(1L) { acc, dim -> acc * dim }.toInt().coerceAtLeast(0)
        return OnnxTensor.createTensor(
            OrtEnvironment.getEnvironment(),
            FloatBuffer.wrap(FloatArray(size)),
            shape,
        )
    }

    private fun mapPastInputToPresentOutput(name: String): String {
        return when {
            name.startsWith("past_key_values.") -> name.replaceFirst("past_key_values.", "present.")
            name.startsWith("past_conv.") -> name.replaceFirst("past_conv.", "present_conv.")
            name.startsWith("past_recurrent.") -> name.replaceFirst("past_recurrent.", "present_recurrent.")
            else -> name
        }
    }

    private fun createBooleanTensor(value: Boolean): OnnxTensor {
        return OnnxTensor.createTensor(OrtEnvironment.getEnvironment(), booleanArrayOf(value))
    }

    private fun createFloatTensor(shape: LongArray): OnnxTensor {
        val size = shape.fold(1L) { acc, dim -> acc * dim }.toInt().coerceAtLeast(0)
        return OnnxTensor.createTensor(OrtEnvironment.getEnvironment(), FloatBuffer.wrap(FloatArray(size) { 0f }), shape)
    }

    private fun createEmptyPastTensor(hiddenSize: Int): OnnxTensor {
        return OnnxTensor.createTensor(
            OrtEnvironment.getEnvironment(),
            FloatBuffer.wrap(FloatArray(0)),
            longArrayOf(1L, 16L, 0L, hiddenSize.toLong()),
        )
    }

    private fun argmaxLastToken(value: Any): Long? {
        return when (value) {
            is Array<*> -> argmaxFromArray(value)
            else -> null
        }
    }

    private fun argmaxFromArray(value: Array<*>): Long? {
        if (value.isEmpty()) return null
        val first = value.firstOrNull() ?: return null
        if (first is FloatArray) return argmax(first)
        if (first is Array<*>) {
            val lastSeq = first.lastOrNull()
            if (lastSeq is FloatArray) return argmax(lastSeq)
            if (lastSeq is Array<*>) {
                val last = lastSeq.lastOrNull()
                if (last is FloatArray) return argmax(last)
            }
        }
        return null
    }

    private fun argmax(values: FloatArray): Long {
        var maxIndex = 0
        var maxValue = Float.NEGATIVE_INFINITY
        for (i in values.indices) {
            if (values[i] > maxValue) {
                maxValue = values[i]
                maxIndex = i
            }
        }
        return maxIndex.toLong()
    }

    private fun findTokenizerPath(modelDir: File): File? {
        if (!modelDir.exists()) return null
        val tokenizerJson = modelDir.walkTopDown().firstOrNull { it.isFile && it.name.equals("tokenizer.json", ignoreCase = true) }
        if (tokenizerJson != null) return tokenizerJson.parentFile
        val vocab = modelDir.walkTopDown().firstOrNull { it.isFile && it.name.equals("vocab.json", ignoreCase = true) }
        val merges = modelDir.walkTopDown().firstOrNull { it.isFile && it.name.equals("merges.txt", ignoreCase = true) }
        return if (vocab != null && merges != null && vocab.parentFile == merges.parentFile) vocab.parentFile else null
    }

    private fun findDecoderOnnxPath(modelDir: File): File? {
        if (!modelDir.exists()) return null
        return modelDir.walkTopDown()
            .filter { it.isFile && it.extension.equals("onnx", ignoreCase = true) }
            .sortedWith(compareByDescending<File> { it.name.contains("decoder", true) }.thenByDescending { it.length() })
            .firstOrNull()
    }

    private fun findQwenDecoderOnnxPath(modelDir: File): File? {
        if (!modelDir.exists()) return null
        return modelDir.walkTopDown()
            .filter { it.isFile && it.extension.equals("onnx", true) && it.name.contains("decoder_model_merged", true) }
            .sortedWith(compareByDescending<File> { it.name.contains("_q4", true) }.thenByDescending { it.length() })
            .firstOrNull()
    }

    private fun findQwenEmbedOnnxPath(modelDir: File): File? {
        if (!modelDir.exists()) return null
        return modelDir.walkTopDown()
            .filter { it.isFile && it.extension.equals("onnx", true) && it.name.contains("embed_tokens", true) }
            .sortedWith(compareByDescending<File> { it.name.contains("_q4", true) }.thenByDescending { it.length() })
            .firstOrNull()
    }

    private fun loadStopTokens(modelDir: File): Set<Long> {
        val defaults = mutableSetOf(
            0L, 1L, 2L,
            HY_EOT_TOKEN_ID, HY_EOS_TOKEN_ID,
            QWEN_EOS_TOKEN_ID, QWEN_ALT_EOS_TOKEN_ID,
            QWEN2_EOS_TOKEN_ID, QWEN2_ALT_EOS_TOKEN_ID,
        )
        val generationConfig = listOf(
            File(modelDir, "generation_config.json"),
            File(modelDir, "genai_config.json"),
        ).firstOrNull { it.isFile } ?: return defaults
        return runCatching {
            val root = JSONObject(generationConfig.readText())
            val model = root.optJSONObject("model")
            val eos = if (root.has("eos_token_id")) {
                root.opt("eos_token_id")
            } else {
                model?.opt("eos_token_id")
            }
            when (eos) {
                is Number -> defaults += eos.toLong()
                is JSONArray -> {
                    for (i in 0 until eos.length()) {
                        val value = eos.opt(i)
                        if (value is Number) defaults += value.toLong()
                    }
                }
            }
            defaults
        }.getOrDefault(defaults)
    }

    companion object {
        /**
         * The prompt recommended by the publisher, without a system message. With other wording, or with
         * language codes instead of names, the model often answers in English.
         */
        internal fun hyMtPrompt(targetLang: String, input: String): String {
            val language = hyMtLanguageName(targetLang)
            return "<｜hy_begin▁of▁sentence｜><｜hy_User｜>" +
                "将以下文本翻译为$language，注意只需要输出翻译后的结果，不要额外解释：\n\n$input<｜hy_Assistant｜>"
        }

        /** The Chinese language names used by the publisher, as the prompt is in Chinese. */
        private fun hyMtLanguageName(tag: String): String {
            val locale = Locale.forLanguageTag(tag.trim().replace('_', '-'))
            return when (val language = locale.language) {
                "zh" -> if (locale.script == "Hant" || locale.country in setOf("TW", "HK", "MO")) "繁体中文" else "简体中文"
                "ar" -> "阿拉伯语"
                "bg" -> "保加利亚语"
                "bn" -> "孟加拉语"
                "ca" -> "加泰罗尼亚语"
                "cs" -> "捷克语"
                "da" -> "丹麦语"
                "de" -> "德语"
                "el" -> "希腊语"
                "en" -> "英语"
                "es" -> "西班牙语"
                "fi" -> "芬兰语"
                "fr" -> "法语"
                "hi" -> "印地语"
                "hr" -> "克罗地亚语"
                "id", "in" -> "印尼语"
                "it" -> "意大利语"
                "ja" -> "日语"
                "ko" -> "韩语"
                "nl" -> "荷兰语"
                "pl" -> "波兰语"
                "pt" -> "葡萄牙语"
                "ro" -> "罗马尼亚语"
                "ru" -> "俄语"
                "sk" -> "斯洛伐克语"
                "sv" -> "瑞典语"
                "th" -> "泰语"
                "tl", "fil" -> "菲律宾语"
                "tr" -> "土耳其语"
                "uk" -> "乌克兰语"
                "vi" -> "越南语"
                else -> locale.getDisplayLanguage(Locale.SIMPLIFIED_CHINESE).ifBlank { language.ifBlank { tag } }
            }
        }

        internal fun nllbLanguageCode(language: String): String? {
            val tag = language.trim().lowercase().replace('_', '-')
            if (tag.startsWith("zh-hant") || tag == "zh-tw" || tag == "zh-hk") return "zho_Hant"
            return BCP47_TO_NLLB[tag.substringBefore('-')]
        }

        internal fun nllbInputIds(source: Long, tokens: LongArray): LongArray =
            longArrayOf(source) + tokens + NLLB_DECODER_START_TOKEN.toLong()

        private const val LOG_TAG = "ReaderTranslate"
        private const val MAX_NEW_TOKENS = 200
        private const val MAX_QWEN_NEW_TOKENS = 48
        private const val MAX_QWEN_RETRY_NEW_TOKENS = 32
        private const val MAX_QWEN_BATCH_NEW_TOKENS = 224
        private const val MAX_PARALLEL_TRANSLATIONS = 2
        private const val PAGE_MODEL_IDLE_MS = 60_000L
        private const val GGUF = "gguf"
        private val PAGE_MODEL_EXTENSIONS = setOf("litertlm", GGUF)
        private const val NLLB_DICTIONARY_LENGTH = 256000
            private const val NLLB_DECODER_START_TOKEN = 2
            private const val MADLAD_DECODER_START_TOKEN = 0
            private const val HY_EOT_TOKEN_ID = 120008L
            private const val HY_EOS_TOKEN_ID = 120020L
            private const val QWEN_EOS_TOKEN_ID = 248044L
            private const val QWEN_ALT_EOS_TOKEN_ID = 248046L
            private const val QWEN2_EOS_TOKEN_ID = 151643L
            private const val QWEN2_ALT_EOS_TOKEN_ID = 151645L
        private val STOP_TOKEN_IDS = setOf(0L, 1L, 2L)
        private val COMPLETED_TRANSLATION_JSON_REGEX =
            Regex("""\{\s*"translation"\s*:\s*"((?:\\.|[^"\\])*)"\s*\}""", RegexOption.DOT_MATCHES_ALL)

        private fun oneLine(text: String, limit: Int = 140): String {
            if (text.isBlank()) return ""
            return text.replace('\n', ' ').replace('\r', ' ').trim().let {
                if (it.length <= limit) it else it.take(limit) + "..."
            }
        }

        private val BCP47_TO_NLLB = mapOf(
            "ar" to "arb_Arab", "bg" to "bul_Cyrl", "ca" to "cat_Latn", "zh" to "zho_Hans",
            "cs" to "ces_Latn", "da" to "dan_Latn", "de" to "deu_Latn", "el" to "ell_Grek",
            "en" to "eng_Latn", "es" to "spa_Latn", "fi" to "fin_Latn", "fr" to "fra_Latn",
            "gl" to "glg_Latn", "hr" to "hrv_Latn", "it" to "ita_Latn", "ja" to "jpn_Jpan",
            "ko" to "kor_Hang", "mk" to "mkd_Cyrl", "nl" to "nld_Latn", "pl" to "pol_Latn",
            "pt" to "por_Latn", "ro" to "ron_Latn", "ru" to "rus_Cyrl", "sk" to "slk_Latn",
            "sv" to "swe_Latn", "tl" to "tgl_Latn", "tr" to "tur_Latn", "uk" to "ukr_Cyrl",
            "vi" to "vie_Latn", "bn" to "ben_Beng", "hi" to "hin_Deva", "id" to "ind_Latn",
            "th" to "tha_Thai",
        )

    }
}
