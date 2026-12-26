package org.skepsun.kototoro.settings.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.skepsun.kototoro.R
import org.skepsun.kototoro.reader.translate.data.OnnxModelSource
import org.skepsun.kototoro.reader.translate.domain.ReaderOcrLanguageGroup

data class OcrModelItemUiState(
    val id: String,
    val title: String,
    val summary: String,
    val enabled: Boolean,
    val isDownloaded: Boolean,
    val sources: List<OnnxModelSource>,
)

data class OcrModelSectionUiState(
    val title: String,
    val items: List<OcrModelItemUiState>,
)

/** The models used for one group of languages. */
data class OcrLanguageUiState(
    val group: ReaderOcrLanguageGroup,
    val title: String,
    val recognizer: String,
    val recognizerOptions: List<SettingsChoiceOption<String>>,
    val detector: String,
    val detectorOptions: List<SettingsChoiceOption<String>>,
) {
    val summary: String
        get() = listOfNotNull(
            recognizerOptions.firstOrNull { it.value == recognizer }?.label,
            detectorOptions.firstOrNull { it.value == detector }?.label,
        ).joinToString("\n")
}

@Composable
fun OcrModelsSettingsScreen(
    sections: List<OcrModelSectionUiState>,
    languages: List<OcrLanguageUiState>,
    onRecognizerChange: (ReaderOcrLanguageGroup, String) -> Unit,
    onDetectorChange: (ReaderOcrLanguageGroup, String) -> Unit,
    onModelClick: (String) -> Unit,
    onDownload: (String, OnnxModelSource) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expandedGroup by rememberSaveable { mutableStateOf<ReaderOcrLanguageGroup?>(null) }

    Surface(
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(top = settingsContentTopInset())
                .padding(horizontal = SettingsContentHorizontalPadding, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SettingsPreferenceGroup(title = stringResource(R.string.reader_translation_ocr_language_models_title)) {
                languages.forEach { language ->
                    val isExpanded = language.group == expandedGroup
                    item {
                        SettingsActionPreference(
                            title = language.title,
                            summary = language.summary.takeUnless { isExpanded },
                            iconRes = R.drawable.ic_language,
                            showChevron = false,
                            onClick = { expandedGroup = language.group.takeUnless { isExpanded } },
                        )
                    }
                    if (isExpanded) {
                        item {
                            SettingsChoicePreference(
                                title = stringResource(R.string.reader_translation_ocr_recognizer_model_selection),
                                iconRes = R.drawable.ic_script,
                                options = language.recognizerOptions,
                                value = language.recognizer,
                                onValueChange = { onRecognizerChange(language.group, it) },
                            )
                        }
                        item {
                            SettingsChoicePreference(
                                title = stringResource(R.string.reader_translation_ocr_det_model_selection),
                                iconRes = R.drawable.ic_eye_check,
                                options = language.detectorOptions,
                                value = language.detector,
                                onValueChange = { onDetectorChange(language.group, it) },
                            )
                        }
                    }
                }
            }
            sections.forEach { section ->
                SettingsPreferenceGroup(title = section.title) {
                    section.items.forEach { model ->
                        item {
                            if (model.isDownloaded || !model.enabled) {
                                SettingsActionPreference(
                                    title = model.title,
                                    summary = model.summary,
                                    iconRes = R.drawable.ic_script,
                                    enabled = model.enabled,
                                    showChevron = false,
                                    onClick = { onModelClick(model.id) },
                                )
                            } else {
                                ModelDownloadPreference(
                                    title = model.title,
                                    summary = model.summary,
                                    sources = model.sources,
                                    onDownload = { source -> onDownload(model.id, source) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
