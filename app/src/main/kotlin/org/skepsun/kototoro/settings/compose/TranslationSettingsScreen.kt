package org.skepsun.kototoro.settings.compose

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.ReaderOcrMode
import org.skepsun.kototoro.core.prefs.ReaderOcrQuality
import org.skepsun.kototoro.core.prefs.observeAsState
import org.skepsun.kototoro.reader.translate.domain.TranslationApiProviderCatalog
import org.skepsun.kototoro.settings.support.TranslationService

@Composable
fun TranslationSettingsScreen(
    settings: AppSettings,
    /** Models on this device that can translate now; an empty value is ML Kit. */
    usableModels: List<SettingsChoiceOption<String>>,
    onOcrModeChange: (ReaderOcrMode) -> Unit,
    onOpenOcrModels: () -> Unit,
    onOpenApiSettings: () -> Unit,
    onFetchModelsClick: () -> Unit,
    modelDownloads: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    val prefs = settings.prefs

    val sourceLangNames = stringArrayResource(R.array.values_reader_translation_source_languages).toList()
    val targetLangNames = stringArrayResource(R.array.values_reader_translation_target_languages).toList()
    val renderStyleNames = stringArrayResource(R.array.values_reader_translation_render_styles).toList()
    val currentMode = settings.observeAsState(AppSettings.KEY_READER_TRANSLATION_MODE) {
        settings.readerTranslationMode
    }.value
    val currentModelId = settings.observeAsState(AppSettings.KEY_READER_TRANSLATION_ONNX_MODEL_ID) {
        settings.readerTranslationOnnxModelId
    }.value
    val currentProvider = settings.observeAsState(AppSettings.KEY_READER_TRANSLATION_API_PROVIDER_PRESET) {
        settings.readerTranslationApiProviderPreset
    }.value
    val service = TranslationService.of(
        mode = currentMode,
        // A model that is gone leaves the work to ML Kit.
        modelId = currentModelId.takeIf { id -> usableModels.any { it.value == id } }.orEmpty(),
        providerId = currentProvider,
    )
    val currentOcrMode = settings.observeAsState(AppSettings.KEY_READER_TRANSLATION_OCR_MODE) {
        settings.readerTranslationOcrMode
    }.value

    Surface(
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(top = settingsContentTopInset())
                .padding(horizontal = SettingsContentHorizontalPadding, vertical = 20.dp),
        ) {
            SettingsPreferenceGroup(
                title = "",
                modifier = Modifier.fillMaxWidth(),
            ) {
                item(searchKey = "reader_translation_service") {
                    TranslationServicePreference(
                        service = service,
                        usableModels = usableModels,
                        onOpenApiSettings = onOpenApiSettings,
                        onServiceChange = { TranslationService.select(settings, it) },
                    )
                }
                if (service is TranslationService.Remote) {
                    translationApiFields(settings, service.providerId, onFetchModelsClick)
                }
            }
            SettingsPreferenceGroup(
                title = stringResource(R.string.reader_translation_section_general),
                modifier = Modifier.fillMaxWidth(),
            ) {
                item {
                    SettingsChoicePreference(
                        title = stringResource(R.string.reader_translation_ocr_mode),
                        iconRes = R.drawable.ic_script,
                        options = listOf(
                            SettingsChoiceOption(
                                ReaderOcrMode.BASIC,
                                stringResource(R.string.reader_translation_ocr_mode_basic),
                            ),
                            SettingsChoiceOption(
                                ReaderOcrMode.ADVANCED,
                                stringResource(R.string.reader_translation_ocr_mode_advanced),
                            ),
                        ),
                        value = currentOcrMode,
                        onSettingsClick = onOpenOcrModels.takeIf { currentOcrMode == ReaderOcrMode.ADVANCED },
                        settingsContentDescription =
                            stringResource(R.string.reader_translation_ocr_advanced_settings),
                        onValueChange = onOcrModeChange,
                    )
                }
                item {
                    SettingsChoicePreference(
                        title = stringResource(R.string.reader_ocr_quality),
                        iconRes = R.drawable.ic_script,
                        options = listOf(
                            SettingsChoiceOption(ReaderOcrQuality.FAST, stringResource(R.string.reader_ocr_fast)),
                            SettingsChoiceOption(ReaderOcrQuality.BALANCED, stringResource(R.string.reader_ocr_balanced)),
                            SettingsChoiceOption(ReaderOcrQuality.DETAILED, stringResource(R.string.reader_ocr_detailed)),
                        ),
                        value = settings.observeAsState(AppSettings.KEY_READER_TRANSLATION_OCR_QUALITY) {
                            settings.readerTranslationOcrQuality
                        }.value,
                        onValueChange = { settings.readerTranslationOcrQuality = it },
                    )
                }
                item {
                    SettingsChoicePreference(
                        title = stringResource(R.string.reader_translation_render_style),
                        iconRes = R.drawable.ic_palette,
                        options = stringArrayResource(R.array.reader_translation_render_styles)
                            .mapIndexed { index, label -> SettingsChoiceOption(renderStyleNames[index], label) },
                        value = settings.observeAsState(AppSettings.KEY_READER_TRANSLATION_RENDER_STYLE) {
                            settings.readerTranslationRenderStyle
                        }.value,
                        onValueChange = {
                            prefs.edit { putString(AppSettings.KEY_READER_TRANSLATION_RENDER_STYLE, it) }
                        },
                    )
                }
                item { TranslationLetteringPreference(settings) }
                item {
                    SettingsChoicePreference(
                        title = stringResource(R.string.reader_translation_source_lang),
                        iconRes = R.drawable.ic_language,
                        options = stringArrayResource(R.array.reader_translation_source_languages)
                            .mapIndexed { index, label -> SettingsChoiceOption(sourceLangNames[index], label) },
                        value = settings.observeAsState(AppSettings.KEY_READER_TRANSLATION_SOURCE_LANG) {
                            prefs.getString(AppSettings.KEY_READER_TRANSLATION_SOURCE_LANG, "auto") ?: "auto"
                        }.value,
                        onValueChange = {
                            settings.prefs.edit { putString(AppSettings.KEY_READER_TRANSLATION_SOURCE_LANG, it) }
                        },
                    )
                }
                item {
                    SettingsChoicePreference(
                        title = stringResource(R.string.reader_translation_target_lang),
                        iconRes = R.drawable.ic_language,
                        options = stringArrayResource(R.array.reader_translation_target_languages)
                            .mapIndexed { index, label -> SettingsChoiceOption(targetLangNames[index], label) },
                        value = settings.observeAsState(AppSettings.KEY_READER_TRANSLATION_TARGET_LANG) {
                            prefs.getString(AppSettings.KEY_READER_TRANSLATION_TARGET_LANG, "zh") ?: "zh"
                        }.value,
                        onValueChange = {
                            settings.prefs.edit { putString(AppSettings.KEY_READER_TRANSLATION_TARGET_LANG, it) }
                        },
                    )
                }

                item {
                    SettingsSwitchPreference(
                        title = stringResource(R.string.reader_translation_debug_logs),
                        iconRes = R.drawable.ic_code,
                        summary = stringResource(R.string.reader_translation_debug_logs_summary),
                        checked = settings.observeAsState(AppSettings.KEY_READER_TRANSLATION_DEBUG_LOGS) {
                            settings.isReaderTranslationDebugLogsEnabled
                        }.value,
                        onCheckedChange = {
                            prefs.edit { putBoolean(AppSettings.KEY_READER_TRANSLATION_DEBUG_LOGS, it) }
                        },
                    )
                }
            }
            // Only downloaded models can be chosen above; this is where they come from.
            if (service is TranslationService.OnDevice) modelDownloads()
        }
    }
}

/** Everything that can translate in one list, the easiest first; the gear leads to what a provider rarely needs. */
@Composable
private fun TranslationServicePreference(
    service: TranslationService,
    usableModels: List<SettingsChoiceOption<String>>,
    onOpenApiSettings: () -> Unit,
    onServiceChange: (TranslationService) -> Unit,
) {
    val onDevice = stringResource(R.string.reader_translation_group_on_device)
    val online = stringResource(R.string.reader_translation_group_online)
    val ai = stringResource(R.string.reader_translation_group_ai)
    val custom = stringResource(R.string.reader_translation_api_provider_custom)
    val options = buildList<SettingsChoiceOption<TranslationService>> {
        usableModels.forEach { add(SettingsChoiceOption(TranslationService.OnDevice(it.value), it.label, onDevice)) }
        TranslationApiProviderCatalog.onlineProviders.forEach {
            add(SettingsChoiceOption(TranslationService.Remote(it.id), it.name, online))
        }
        TranslationApiProviderCatalog.providers.forEach {
            add(SettingsChoiceOption(TranslationService.Remote(it.id), it.name, ai))
        }
        add(SettingsChoiceOption(TranslationService.Remote(TranslationService.CUSTOM), custom, ai))
    }
    SettingsChoicePreference(
        title = stringResource(R.string.reader_translation_service),
        iconRes = R.drawable.ic_translate,
        options = options,
        value = service,
        summary = stringResource(R.string.reader_offline_model_fallback).takeIf {
            service is TranslationService.OnDevice
        },
        onSettingsClick = onOpenApiSettings.takeIf {
            service is TranslationService.Remote && !TranslationApiProviderCatalog.isOnline(service.providerId)
        },
        settingsContentDescription = stringResource(R.string.ai_api_settings),
        onValueChange = onServiceChange,
    )
}
