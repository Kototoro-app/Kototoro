package org.skepsun.kototoro.reader.translate.data

import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.ReaderOcrEngine
import org.skepsun.kototoro.core.prefs.ReaderOcrMode
import org.skepsun.kototoro.core.prefs.ReaderOcrQuality
import org.skepsun.kototoro.core.prefs.ReaderTranslationMode
import org.skepsun.kototoro.reader.domain.ReaderPageEnhancementController
import org.skepsun.kototoro.reader.translate.domain.buildReaderContentAddressedRenderedCacheKey
import org.skepsun.kototoro.reader.translate.domain.buildReaderRenderedCacheKey
import org.skepsun.kototoro.reader.translate.domain.buildReaderTextCacheKeyForSettings

/**
 * A stored chapter translation is only "ready" while the recipe that produced it still matches the
 * settings. Changing one produced-pixel input must invalidate it; changing nothing must stay stable, or
 * the chapter list would flag every finished chapter as stale on each redraw.
 */
class ChapterTranslationRecipeTest {

    @Test
    fun `fingerprint is stable for the same recipe`() {
        assertEquals(recipe().fingerprint(), recipe().fingerprint())
    }

    @Test
    fun `changing the translation backend invalidates the fingerprint`() {
        val llm = recipe(backendEndpoint = "https://api.example.com/v1", backendModel = "gemini-2.5-flash")
        val otherModel = recipe(backendEndpoint = "https://api.example.com/v1", backendModel = "gpt-4o-mini")

        assertNotEquals(llm.fingerprint(), otherModel.fingerprint())
    }

    @Test
    fun `changing the language pair invalidates the fingerprint`() {
        val toChinese = recipe(targetLang = "zh")
        val toEnglish = recipe(targetLang = "en")

        assertNotEquals(toChinese.fingerprint(), toEnglish.fingerprint())
    }

    @Test
    fun `changing the bubble layout invalidates the fingerprint`() {
        val balanced = recipe(bubbleGroupingTuning = "BALANCED")
        val strict = recipe(bubbleGroupingTuning = "STRICT")

        assertNotEquals(balanced.fingerprint(), strict.fingerprint())
    }

    @Test
    fun `engine label names the ocr engine and the translation backend`() {
        val label = recipe(
            ocrEngine = "PADDLE",
            ocrRecognitionModel = "manga_48px_ctc_onnx",
            backendPreset = "GEMINI",
            backendEndpoint = "https://example.com",
            backendModel = "gemini-2.5-flash",
        ).engineLabel()

        assertTrue(label.contains("Paddle"), label)
        assertTrue(label.contains("GEMINI"), label)
        assertTrue(label.contains("gemini-2.5-flash"), label)
    }

    @Test
    fun `mlkit only recipe has no backend model in its label`() {
        val label = recipe(ocrEngine = "MLKIT", backendEndpoint = "", backendOnnxModel = "manga_48px_ctc_onnx")
            .engineLabel()

        assertTrue(label.contains("MLKit"), label)
        assertTrue(label.contains("ONNX"), label)
    }

    @Test
    fun `legacy record without fingerprint is not flagged stale`() {
        val state = resolveChapterTranslationState(
            record = record(fingerprint = ""),
            key = key(fingerprint = "abc123"),
        )

        assertTrue(state.isPrepared)
        assertFalse(state.isStale)
    }

    @Test
    fun `record from another recipe is flagged stale`() {
        val state = resolveChapterTranslationState(
            record = record(fingerprint = "oldrecipe"),
            key = key(fingerprint = "newrecipe"),
        )

        assertTrue(state.isPrepared)
        assertTrue(state.isStale)
    }

    @Test
    fun `record matching the current recipe stays ready`() {
        val state = resolveChapterTranslationState(
            record = record(fingerprint = "same"),
            key = key(fingerprint = "same"),
        )

        assertFalse(state.isStale)
        assertEquals(2, state.version)
    }

    @Test
    fun `effective backend matches the settings actually used by each translation mode`() {
        fun recipeFor(
            mode: ReaderTranslationMode,
            onnx: String = "nllb_rtranslator_2_0_0",
            preset: String = "CUSTOM",
            endpoint: String = "https://api.example.com/v1/chat/completions",
            model: String = "gpt-4o-mini",
        ): ChapterTranslationRecipe {
            val settings = mockk<AppSettings>(relaxed = true) {
                every { readerTranslationOcrEngine } returns ReaderOcrEngine.MLKIT
                every { readerTranslationOcrMode } returns ReaderOcrMode.BASIC
                every { readerTranslationMode } returns mode
                every { readerTranslationOnnxModelId } returns onnx
                every { readerTranslationApiProviderPreset } returns preset
                every { readerTranslationApiEndpoint } returns endpoint
                every { readerTranslationApiModel } returns model
                every { readerTranslationPaddleDetModelId } returns ""
                every { readerTranslationPaddleOfficialModelId } returns ""
                every { readerTranslationBubbleGroupingTuning } returns "BALANCED"
                every { readerTranslationOverlayCompactness } returns "BALANCED"
                every { readerTranslationRenderStyle } returns "COMPACT_OVERLAY"
            }
            return settings.toChapterTranslationRecipe(sourceLang = "ja", targetLang = "zh")
        }

        // API_ONLY ignores ONNX changes, invalidates on API changes.
        assertEquals(
            recipeFor(ReaderTranslationMode.API_ONLY, onnx = "nllb_rtranslator_2_0_0").fingerprint(),
            recipeFor(ReaderTranslationMode.API_ONLY, onnx = "hy_mt_v1_0_0_beta").fingerprint(),
        )
        assertNotEquals(
            recipeFor(ReaderTranslationMode.API_ONLY, endpoint = "https://a.example/v1").fingerprint(),
            recipeFor(ReaderTranslationMode.API_ONLY, endpoint = "https://b.example/v1").fingerprint(),
        )

        // LOCAL_ONLY ignores API changes, invalidates on ONNX changes.
        assertEquals(
            recipeFor(ReaderTranslationMode.LOCAL_ONLY, preset = "CUSTOM", endpoint = "https://a.example/v1", model = "m1").fingerprint(),
            recipeFor(ReaderTranslationMode.LOCAL_ONLY, preset = "GEMINI", endpoint = "https://b.example/v1", model = "m2").fingerprint(),
        )
        assertNotEquals(
            recipeFor(ReaderTranslationMode.LOCAL_ONLY, onnx = "nllb_rtranslator_2_0_0").fingerprint(),
            recipeFor(ReaderTranslationMode.LOCAL_ONLY, onnx = "hy_mt_v1_0_0_beta").fingerprint(),
        )

        // LOCAL_FIRST uses both ONNX and API fallback, so changing either invalidates.
        assertNotEquals(
            recipeFor(ReaderTranslationMode.LOCAL_FIRST, onnx = "nllb_rtranslator_2_0_0").fingerprint(),
            recipeFor(ReaderTranslationMode.LOCAL_FIRST, onnx = "hy_mt_v1_0_0_beta").fingerprint(),
        )
        assertNotEquals(
            recipeFor(ReaderTranslationMode.LOCAL_FIRST, endpoint = "https://a.example/v1").fingerprint(),
            recipeFor(ReaderTranslationMode.LOCAL_FIRST, endpoint = "https://b.example/v1").fingerprint(),
        )
        assertNotEquals(
            recipeFor(ReaderTranslationMode.LOCAL_FIRST, model = "m1").fingerprint(),
            recipeFor(ReaderTranslationMode.LOCAL_FIRST, model = "m2").fingerprint(),
        )

        // Switching mode itself invalidates even when all backend fields match.
        assertNotEquals(
            recipeFor(ReaderTranslationMode.LOCAL_ONLY).fingerprint(),
            recipeFor(ReaderTranslationMode.LOCAL_FIRST).fingerprint(),
        )
        assertNotEquals(
            recipeFor(ReaderTranslationMode.LOCAL_FIRST).fingerprint(),
            recipeFor(ReaderTranslationMode.API_ONLY).fingerprint(),
        )
    }

    @Test
    fun `chapter and page cache keys agree on which settings they ignore`() {
        var translationMode = ReaderTranslationMode.API_ONLY
        var ocrEngine = ReaderOcrEngine.PADDLE
        var ocrMode = ReaderOcrMode.ADVANCED
        var ocrQuality = ReaderOcrQuality.BALANCED
        var onnxModel = "nllb_rtranslator_2_0_0"
        var apiPreset = "CUSTOM"
        var apiEndpoint = "https://std.example/v1/chat/completions"
        var apiModel = "gpt-4o-mini"
        var apiKey = "super-secret-std-key"
        var detModel = "det-v1"
        var recModel = "rec-v1"

        val settings = mockk<AppSettings>(relaxed = true) {
            every { readerTranslationMode } answers { translationMode }
            every { readerTranslationOcrEngine } answers { ocrEngine }
            every { readerTranslationOcrMode } answers { ocrMode }
            every { readerTranslationOcrQuality } answers { ocrQuality }
            every { readerTranslationOnnxModelId } answers { onnxModel }
            every { readerTranslationApiProviderPreset } answers { apiPreset }
            every { readerTranslationApiEndpoint } answers { apiEndpoint }
            every { readerTranslationApiModel } answers { apiModel }
            every { readerTranslationApiKey } answers { apiKey }
            every { readerTranslationPaddleDetModelId } answers { detModel }
            every { readerTranslationPaddleOfficialModelId } answers { recModel }
            every { readerTranslationRenderStyle } returns "COMPACT_OVERLAY"
            every { readerTranslationOverlayCompactness } returns "BALANCED"
            every { readerTranslationBubbleGroupingTuning } returns "BALANCED"
            every { isReaderTranslationQualityFilterEnabled } returns true
        }
        val controller = ReaderPageEnhancementController(settings, mockk(relaxed = true))

        data class Snapshot(
            val chapter: String,
            val renderedV2: String,
            val renderedV1: String,
            val text: String,
            val work: String,
        )

        fun snapshot() = Snapshot(
            chapter = settings.resolveChapterTranslationKey("ja", "zh").fingerprint,
            renderedV2 = buildReaderContentAddressedRenderedCacheKey(
                settings = settings,
                sourceFingerprint = "fp123",
                sourceLang = "ja",
                targetLang = "zh",
                renderCacheEpoch = 0,
                pageEpoch = 0,
                autoRecognizerLanguage = "ja",
            ),
            renderedV1 = buildReaderRenderedCacheKey(
                settings = settings,
                pageUrl = "https://page.example/1.jpg",
                sourceUri = "file:///1.jpg",
                sourceLang = "ja",
                targetLang = "zh",
                renderCacheEpoch = 0,
                pageEpoch = 0,
                autoRecognizerLanguage = "ja",
            ),
            text = buildReaderTextCacheKeyForSettings(settings, "hello", "ja", "zh"),
            work = controller.currentWorkSignature(),
        )

        val base = snapshot()
        assertFalse(base.work.contains(apiKey))

        // API keys and the unused offline model must not change any key.
        apiKey = "changed-std-key"
        onnxModel = "hy_mt_v1_0_0_beta" // unused in API_ONLY
        assertEquals(base, snapshot())

        // The settings that do produce the pixels must invalidate every key.
        ocrEngine = ReaderOcrEngine.MLKIT
        val otherOcr = snapshot()
        assertNotEquals(base.chapter, otherOcr.chapter)
        assertNotEquals(base.renderedV2, otherOcr.renderedV2)
        assertNotEquals(base.renderedV1, otherOcr.renderedV1)
        assertNotEquals(base.work, otherOcr.work)

        apiModel = "other-model"
        val otherModel = snapshot()
        assertNotEquals(otherOcr.chapter, otherModel.chapter)
        assertNotEquals(otherOcr.renderedV2, otherModel.renderedV2)
        assertNotEquals(otherOcr.renderedV1, otherModel.renderedV1)
        assertNotEquals(otherOcr.text, otherModel.text)
        assertNotEquals(otherOcr.work, otherModel.work)
    }

    @Test
    fun `fingerprint stays the one stored for finished translations`() {
        // Stored per chapter: a different value marks every translation made so far as stale.
        assertEquals(
            "812216fcc71786bc",
            recipe().copy(translationMode = "API_ONLY", pipelineMode = TWO_STAGE_PIPELINE_ID).fingerprint(),
        )
    }

    private fun recipe(
        ocrEngine: String = "MLKIT",
        ocrRecognitionModel: String = "",
        backendPreset: String = "CUSTOM",
        backendEndpoint: String = "",
        backendModel: String = "gpt-4o-mini",
        backendOnnxModel: String = "",
        bubbleGroupingTuning: String = "BALANCED",
        sourceLang: String = "ja",
        targetLang: String = "zh",
    ) = ChapterTranslationRecipe(
        ocrEngine = ocrEngine,
        ocrMode = "BASIC",
        ocrDetectionModel = "",
        ocrRecognitionModel = ocrRecognitionModel,
        ocrDetectionMaxSide = 1280,
        ocrDetectionThreshold = 0.3f,
        ocrMinBoxSize = 8,
        ocrRecognitionThreshold = 0.5f,
        ocrRecognitionMaxWidth = 1024,
        ocrRecognitionBatchSize = 4,
        backendPreset = backendPreset,
        backendEndpoint = backendEndpoint,
        backendModel = backendModel,
        backendOnnxModel = backendOnnxModel,
        isBubbleDetectorEnabled = true,
        isBubbleGroupingEnabled = true,
        bubbleGroupingTuning = bubbleGroupingTuning,
        isQualityFilterEnabled = true,
        renderStyle = "COMPACT_OVERLAY",
        overlayCompactness = "BALANCED",
        sourceLang = sourceLang,
        targetLang = targetLang,
    )

    private fun record(fingerprint: String) = ChapterTranslationStore.Record(
        sourceLang = "ja",
        targetLang = "zh",
        pages = 18,
        preparedAt = 1_700_000_000_000L,
        fingerprint = fingerprint,
        engineLabel = "MLKit → MLKit",
        version = 2,
    )

    private fun key(fingerprint: String) = ChapterTranslationKey(
        fingerprint = fingerprint,
        engineLabel = "MLKit → MLKit",
        sourceLang = "ja",
        targetLang = "zh",
    )
}
