package org.skepsun.kototoro.settings.support

import android.content.SharedPreferences
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.AppSettings.Companion.KEY_READER_TRANSLATION_API_ENDPOINT
import org.skepsun.kototoro.core.prefs.AppSettings.Companion.KEY_READER_TRANSLATION_API_KEY
import org.skepsun.kototoro.core.prefs.AppSettings.Companion.KEY_READER_TRANSLATION_API_MODEL
import org.skepsun.kototoro.core.prefs.AppSettings.Companion.KEY_READER_TRANSLATION_API_PROVIDER_PRESET
import org.skepsun.kototoro.core.prefs.AppSettings.Companion.KEY_READER_TRANSLATION_MODE
import org.skepsun.kototoro.core.prefs.AppSettings.Companion.KEY_READER_TRANSLATION_ONNX_MODEL_ID
import org.skepsun.kototoro.core.prefs.ReaderTranslationMode
import org.skepsun.kototoro.reader.translate.domain.TranslationApiProviderCatalog
import org.skepsun.kototoro.settings.support.TranslationService.OnDevice
import org.skepsun.kototoro.settings.support.TranslationService.Remote

class TranslationServiceTest {

    private val stored = mutableMapOf<String, String>()
    private val editor = mockk<SharedPreferences.Editor>(relaxed = true).also { editor ->
        every { editor.putString(any(), any()) } answers {
            stored[firstArg()] = secondArg()
            editor
        }
    }
    private val settings = mockk<AppSettings> {
        every { prefs } returns mockk {
            every { edit() } returns editor
            every { getString(any(), any()) } answers { stored[firstArg()] ?: secondArg() }
        }
        every { readerTranslationApiProviderPreset } answers {
            stored[KEY_READER_TRANSLATION_API_PROVIDER_PRESET] ?: "CUSTOM"
        }
        every { readerTranslationOnnxModelId = any() } answers {
            stored[KEY_READER_TRANSLATION_ONNX_MODEL_ID] = firstArg()
        }
    }

    private fun current() = TranslationService.of(
        mode = ReaderTranslationMode.valueOf(stored[KEY_READER_TRANSLATION_MODE] ?: "LOCAL_ONLY"),
        modelId = stored[KEY_READER_TRANSLATION_ONNX_MODEL_ID].orEmpty(),
        providerId = settings.readerTranslationApiProviderPreset,
    )

    @Test
    fun `an untouched app translates with ML Kit`() {
        current() shouldBe OnDevice("")
    }

    @Test
    fun `every answer reads back as itself whatever was chosen before`() {
        val answers = listOf(OnDevice(""), OnDevice("model"), Remote(TranslationService.CUSTOM)) +
            TranslationApiProviderCatalog.onlineProviders.take(2).map { Remote(it.id) } +
            TranslationApiProviderCatalog.providers.take(2).map { Remote(it.id) }
        for (before in answers) for (after in answers) {
            TranslationService.select(settings, before)
            TranslationService.select(settings, after)
            current() shouldBe after
        }
    }

    @Test
    fun `translating on the device keeps the provider that answers questions`() {
        TranslationService.select(settings, Remote("OPENAI"))
        stored[KEY_READER_TRANSLATION_API_KEY] = "key"
        stored[KEY_READER_TRANSLATION_API_MODEL] = "my-model"
        val provider = stored - KEY_READER_TRANSLATION_MODE

        TranslationService.select(settings, OnDevice(""))

        stored - KEY_READER_TRANSLATION_MODE - KEY_READER_TRANSLATION_ONNX_MODEL_ID shouldBe provider
        TranslationService.select(settings, Remote("OPENAI"))
        stored[KEY_READER_TRANSLATION_API_MODEL] shouldBe "my-model"
    }

    @Test
    fun `a provider for questions alone does not move translation off the device`() {
        TranslationService.selectProvider(settings, "DEEPSEEK")

        current() shouldBe OnDevice("")
        val provider = TranslationApiProviderCatalog.find("DEEPSEEK")!!
        stored[KEY_READER_TRANSLATION_API_MODEL] shouldBe provider.defaultModel
        stored[KEY_READER_TRANSLATION_API_ENDPOINT] shouldBe provider.chatEndpoint
    }
}
