package org.skepsun.kototoro.settings.support

import androidx.core.content.edit
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.ReaderTranslationMode

/**
 * What translates, as one answer. It is not stored: the translation mode, the model on the device and the provider stay
 * three settings, and [select] writes only those the answer is about.
 */
sealed interface TranslationService {

    /** [modelId] is a downloaded model, or empty for ML Kit. */
    data class OnDevice(val modelId: String) : TranslationService

    /** A provider of `TranslationApiProviderCatalog`, or [CUSTOM]. "Ask AI" uses it too, whatever translates. */
    data class Remote(val providerId: String) : TranslationService

    companion object {

        const val CUSTOM = "CUSTOM"

        fun of(mode: ReaderTranslationMode, modelId: String, providerId: String): TranslationService =
            if (mode == ReaderTranslationMode.API_ONLY) Remote(providerId) else OnDevice(modelId)

        fun select(settings: AppSettings, service: TranslationService) = when (service) {
            is OnDevice -> {
                settings.prefs.edit {
                    putString(AppSettings.KEY_READER_TRANSLATION_MODE, ReaderTranslationMode.LOCAL_ONLY.name)
                }
                settings.readerTranslationOnnxModelId = service.modelId
            }

            is Remote -> {
                selectProvider(settings, service.providerId)
                settings.prefs.edit {
                    putString(AppSettings.KEY_READER_TRANSLATION_MODE, ReaderTranslationMode.API_ONLY.name)
                }
            }
        }

        /** Fills in the address and model of a newly chosen provider; choosing the current one keeps what was typed. */
        fun selectProvider(settings: AppSettings, providerId: String) {
            if (providerId == settings.readerTranslationApiProviderPreset) return
            settings.prefs.edit { putString(AppSettings.KEY_READER_TRANSLATION_API_PROVIDER_PRESET, providerId) }
            TranslationApiSettingsSupport.applyApiProviderPreset(
                sharedPreferences = settings.prefs,
                presetInput = providerId,
                forceOverride = true,
            )
        }
    }
}
