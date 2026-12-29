package org.skepsun.kototoro.core.prefs

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Resources
import android.net.ConnectivityManager
import androidx.preference.PreferenceManager
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.reader.translate.domain.ReaderOcrLanguageGroup
import org.skepsun.kototoro.settings.READER_TRANSLATION_VISIBLE_DETECTOR_MODEL_IDS

class AppSettingsOcrRecognizerTest {
    private val context = mockk<Context>()
    private val preferences = mockk<SharedPreferences>()
    private val stored = mutableMapOf<String, String>()

    @BeforeEach
    fun setUp() {
        mockkStatic(PreferenceManager::class)
        every { PreferenceManager.getDefaultSharedPreferences(context) } returns preferences
        every { context.getSystemService(Context.CONNECTIVITY_SERVICE) } returns mockk<ConnectivityManager>()
        every { context.resources } returns mockk<Resources> {
            every { getStringArray(any()) } returns emptyArray()
        }
        every { preferences.contains(any()) } returns false
        every { preferences.getString(any(), any()) } answers { stored[firstArg<String>()] ?: secondArg() }
        every { preferences.getStringSet(any(), any()) } answers {
            (secondArg<Set<String>?>() ?: emptySet()).toMutableSet()
        }
        every { preferences.getBoolean(any(), any()) } answers { secondArg() }
        stored[AppSettings.KEY_READER_TRANSLATION_OCR_MODE] = ReaderOcrMode.ADVANCED.name
    }

    @AfterEach
    fun tearDown() {
        unmockkStatic(PreferenceManager::class)
    }

    @Test
    fun `nothing chosen means automatic models for every language`() {
        val settings = AppSettings(context)
        ReaderOcrLanguageGroup.entries.forEach { group ->
            val language = group.representativeLanguage
            withClue(group) {
                settings.readerTranslationRecModelId(language) shouldBe "AUTO"
                settings.isReaderTranslationDetModelAutomatic(language) shouldBe true
                settings.readerTranslationDetModelId(language) shouldBe "manga_default_det_20241225_onnx"
            }
        }
    }

    @Test
    fun `every model offered for a language stays selected and leaves the other languages alone`() {
        val settings = AppSettings(context)
        ReaderOcrLanguageGroup.entries.forEach { group ->
            group.recognizerModelIds.forEach { modelId ->
                stored[AppSettings.readerTranslationRecModelKey(group)] = modelId
                withClue("$group $modelId") {
                    settings.readerTranslationRecModelId(group.representativeLanguage) shouldBe modelId
                }
            }
            READER_TRANSLATION_VISIBLE_DETECTOR_MODEL_IDS.forEach { modelId ->
                stored[AppSettings.readerTranslationDetModelKey(group)] = modelId
                withClue("$group $modelId") {
                    settings.readerTranslationDetModelId(group.representativeLanguage) shouldBe modelId
                    settings.isReaderTranslationDetModelAutomatic(group.representativeLanguage) shouldBe false
                }
            }
            (ReaderOcrLanguageGroup.entries - group).forEach { other ->
                withClue("$group does not change $other") {
                    settings.getReaderTranslationRecModelSelection(other) shouldBe "AUTO"
                    settings.getReaderTranslationDetModelSelection(other) shouldBe "AUTO"
                }
            }
            stored -= AppSettings.READER_TRANSLATION_OCR_MODEL_KEYS
        }
    }

    @Test
    fun `a selected first series CharSpot is replaced by its successor`() {
        val settings = AppSettings(context)
        ReaderOcrLanguageGroup.entries.forEach {
            stored[AppSettings.readerTranslationRecModelKey(it)] = "charspot_base_q8_fast"
        }
        settings.readerTranslationRecModelId("ja") shouldBe "AUTO"
        settings.readerTranslationRecModelId(null) shouldBe "charspot_v2_small_fast"
        settings.readerTranslationRecModelId("ko") shouldBe "AUTO"
    }

    @Test
    fun `a selected Hayai ZH is replaced by its successor`() {
        val settings = AppSettings(context)
        ReaderOcrLanguageGroup.entries.forEach {
            stored[AppSettings.readerTranslationRecModelKey(it)] = "hayai_ocr_v27_zh_int4"
        }
        listOf("zh", "en", "ko").forEach { settings.readerTranslationRecModelId(it) shouldBe "AUTO" }
        settings.readerTranslationRecModelId("ja") shouldBe "hayai_ocr_v27_cjk_int4"
        settings.readerTranslationRecModelId(null) shouldBe "hayai_ocr_v27_cjk_int4"
        settings.readerTranslationRecModelId("th") shouldBe "AUTO"
    }

    @Test
    fun `the recognizer older versions shared applies to the languages it can read`() {
        val settings = AppSettings(context)
        stored[AppSettings.KEY_READER_TRANSLATION_PADDLE_OFFICIAL_MODEL_ID] = "charspot_base_q8_fast"
        settings.readerTranslationRecModelId("ja") shouldBe "AUTO"
        settings.readerTranslationRecModelId(null) shouldBe "charspot_v2_small_fast"
        settings.readerTranslationRecModelId("en") shouldBe "AUTO"
        settings.readerTranslationRecModelId("ko") shouldBe "AUTO"

        stored[AppSettings.KEY_READER_TRANSLATION_PADDLE_OFFICIAL_MODEL_ID] = "korean_ppocrv3_mobile_rec_onnx"
        settings.readerTranslationRecModelId("ko") shouldBe "korean_ppocrv5_mobile_rec_onnx"
    }

    @Test
    fun `the detector older versions shared applies to every language`() {
        val settings = AppSettings(context)
        stored[AppSettings.KEY_READER_TRANSLATION_PADDLE_DET_MODEL_ID] = "comic_text_detector_onnx"
        listOf("ja", "en", "ko", null).forEach {
            settings.readerTranslationDetModelId(it) shouldBe "comic_text_detector_onnx"
        }
    }

    @Test
    fun `choosing the default again overrides the models older versions shared`() {
        val settings = AppSettings(context)
        stored[AppSettings.KEY_READER_TRANSLATION_PADDLE_OFFICIAL_MODEL_ID] = "manga_48px_ctc_onnx"
        stored[AppSettings.KEY_READER_TRANSLATION_PADDLE_DET_MODEL_ID] = "comic_text_detector_onnx"
        stored[AppSettings.readerTranslationRecModelKey(ReaderOcrLanguageGroup.ENGLISH)] = "AUTO"
        stored[AppSettings.readerTranslationDetModelKey(ReaderOcrLanguageGroup.ENGLISH)] = "AUTO"
        settings.readerTranslationRecModelId("en") shouldBe "AUTO"
        settings.isReaderTranslationDetModelAutomatic("en") shouldBe true
        settings.readerTranslationRecModelId("fr") shouldBe "manga_48px_ctc_onnx"
    }

    @Test
    fun `a removed model falls back to automatic selection`() {
        val settings = AppSettings(context)
        stored[AppSettings.readerTranslationRecModelKey(ReaderOcrLanguageGroup.JAPANESE)] = "removed_model"
        stored[AppSettings.readerTranslationDetModelKey(ReaderOcrLanguageGroup.JAPANESE)] = "removed_model"
        settings.readerTranslationRecModelId("ja") shouldBe "AUTO"
        settings.isReaderTranslationDetModelAutomatic("ja") shouldBe true
    }

    @Test
    fun `the basic mode ignores the chosen models`() {
        val settings = AppSettings(context)
        stored[AppSettings.KEY_READER_TRANSLATION_OCR_MODE] = ReaderOcrMode.BASIC.name
        stored[AppSettings.readerTranslationRecModelKey(ReaderOcrLanguageGroup.JAPANESE)] = "mangaocr_2025_onnx"
        settings.readerTranslationRecModelId("ja") shouldBe "MLKIT"
        settings.readerTranslationDetModelId("ja") shouldBe "MLKIT"
        settings.isReaderTranslationDetModelAutomatic("ja") shouldBe false
    }

    @Test
    fun `choosing a model for any language changes the reader signature`() {
        val settings = AppSettings(context)
        val signatures = mutableSetOf(settings.readerTranslationOcrModelsSignature)
        ReaderOcrLanguageGroup.entries.forEach { group ->
            stored[AppSettings.readerTranslationRecModelKey(group)] = group.recognizerModelIds.first()
            withClue(group) { signatures.add(settings.readerTranslationOcrModelsSignature) shouldBe true }
        }
    }
}
