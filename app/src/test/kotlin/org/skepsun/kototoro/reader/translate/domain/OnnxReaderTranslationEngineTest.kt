package org.skepsun.kototoro.reader.translate.domain

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.BuildConfig
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.ReaderTranslationMode
import org.skepsun.kototoro.core.util.ext.processLifecycleScope
import org.skepsun.kototoro.reader.translate.data.OfflineTranslationModel
import org.skepsun.kototoro.reader.translate.data.OnnxModelManager
import org.skepsun.kototoro.reader.translate.data.OnnxOfficialModelCatalog

class OnnxReaderTranslationEngineTest {
    private val gemma = OfflineTranslationModel.GEMMA_4.id

    /** An engine whose loaded GPU model is [translator], so that no native library is needed. */
    private fun engine(translator: PageModel): OnnxReaderTranslationEngine {
        val models = mockk<OnnxModelManager> { every { isModelDownloaded(gemma) } returns true }
        val settings = mockk<AppSettings>(relaxed = true) {
            every { readerTranslationOnnxModelId } returns gemma
            every { readerTranslationMode } returns ReaderTranslationMode.LOCAL_ONLY
        }
        val engine = OnnxReaderTranslationEngine(mockk(relaxed = true), models, settings)
        val holder = Class.forName(OnnxReaderTranslationEngine::class.java.name + "\$PageRuntime")
            .declaredConstructors.first().apply { isAccessible = true }
            .newInstance(gemma, File("gemma.litertlm"), true, translator)
        OnnxReaderTranslationEngine::class.java.getDeclaredField("runtime").apply { isAccessible = true }
            .set(engine, holder)
        return engine
    }
    @Test
    fun `NLLB keeps Hugging Face ids and adds only source and end tokens`() {
        val encoded = longArrayOf(4L, 299L, 256000L)
        assertArrayEquals(
            longArrayOf(256047L, 4L, 299L, 256000L, 2L),
            OnnxReaderTranslationEngine.nllbInputIds(256047L, encoded),
        )
        val model = requireNotNull(OnnxOfficialModelCatalog.findById("nllb_rtranslator_2_0_0"))
        assertEquals(listOf("tokenizer.json"), model.files.map { it.fileName }.filterNot { it.endsWith(".onnx") })
        val tokenizer = model.files.first { it.fileName == "tokenizer.json" }
        assertEquals(
            "https://huggingface.co/facebook/nllb-200-distilled-600M/resolve/f8d333a098d19b4fd9a8b18f94170487ad3f821d/tokenizer.json",
            tokenizer.downloadUrl,
        )
        assertEquals("e316b82de11d0f951f370943b3c438311629547285129b0b81dadabd01bca665", tokenizer.sha256)
    }

    @Test
    fun `NLLB maps regional tags to the requested script`() {
        mapOf(
            "ar-SA" to "arb_Arab",
            "bn" to "ben_Beng",
            "hi-IN" to "hin_Deva",
            "id_ID" to "ind_Latn",
            "th" to "tha_Thai",
            "zh-Hant" to "zho_Hant",
            "zh-CN" to "zho_Hans",
        ).forEach { (tag, expected) ->
            assertEquals(expected, OnnxReaderTranslationEngine.nllbLanguageCode(tag))
        }
        assertNull(OnnxReaderTranslationEngine.nllbLanguageCode("unknown"))
    }

    @Test
    fun `Hy-MT gets the recommended prompt with a Chinese language name`() {
        assertEquals(
            "<｜hy_begin▁of▁sentence｜><｜hy_User｜>" +
                "将以下文本翻译为简体中文，注意只需要输出翻译后的结果，不要额外解释：\n\nやあ<｜hy_Assistant｜>",
            OnnxReaderTranslationEngine.hyMtPrompt("zh", "やあ"),
        )
        mapOf(
            "zh-CN" to "简体中文",
            "zh_Hant" to "繁体中文",
            "zh-TW" to "繁体中文",
            "en-US" to "英语",
            "id" to "印尼语",
            "tl" to "菲律宾语",
        ).forEach { (tag, name) ->
            assertTrue("翻译为$name，" in OnnxReaderTranslationEngine.hyMtPrompt(tag, "x"), tag)
        }
    }

    /** Runs [block] on a 64-bit process, with the idle release of the model left in [Dispatchers.Default]. */
    private fun withDevice(block: suspend () -> Unit) {
        val coroutines = "org.skepsun.kototoro.core.util.ext.CoroutinesKt"
        val scope = CoroutineScope(Job() + Dispatchers.Default)
        mockkStatic(android.os.Process::class)
        mockkStatic(coroutines)
        try {
            every { android.os.Process.is64Bit() } returns true
            every { processLifecycleScope } returns scope
            runBlocking { withTimeout(10_000) { block() } }
        } finally {
            scope.cancel()
            unmockkStatic(coroutines)
            unmockkStatic(android.os.Process::class)
        }
    }

    private val standard = BuildConfig.FLAVOR == "standard"

    @Test
    fun `name review runs once and neither retries nor reloads after a failure`() = withDevice {
        val model = mockk<PageModel>(relaxed = true) {
            coEvery { reviewName(any()) } throws IllegalStateException("GPU")
        }
        val engine = engine(model)
        assertEquals(standard, engine.canReviewNames())
        assertTrue(runCatching { engine.reviewName("prompt") { true } }.exceptionOrNull() is IllegalStateException)
        assertTrue(runCatching { engine.reviewName("prompt") { false } }.exceptionOrNull() is IllegalStateException)
        // Pure never reaches the model, and a page that is no longer current does not either.
        coVerify(exactly = if (standard) 1 else 0) { model.reviewName(any()) }
        coVerify(exactly = 0) { model.close() }
    }

    @Test
    fun `translating a page stops a running name review`() = withDevice {
        if (!standard) return@withDevice
        val started = CompletableDeferred<Unit>()
        val model = mockk<PageModel>(relaxed = true) {
            coEvery { reviewName(any()) } coAnswers {
                started.complete(Unit)
                awaitCancellation()
            }
            coEvery { translate(any()) } returns mapOf("春" to "春天")
        }
        val engine = engine(model)
        supervisorScope {
            val review = async(Dispatchers.Default) { engine.reviewName("prompt") { true } }
            started.await()
            assertEquals(mapOf("春" to "春天"), engine.translateBatch(listOf("春"), "ja", "zh", gemma))
            assertTrue(runCatching { review.await() }.exceptionOrNull() is CancellationException)
        }
        // The engine is free again, and a new review can start.
        coEvery { model.reviewName(any()) } returns "answer"
        assertEquals("answer", engine.reviewName("prompt") { true })
    }
}
