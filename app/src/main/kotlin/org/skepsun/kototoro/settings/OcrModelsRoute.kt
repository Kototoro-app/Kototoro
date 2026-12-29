package org.skepsun.kototoro.settings

import android.content.Context
import android.widget.Toast
import androidx.annotation.Keep
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.work.WorkManager
import org.skepsun.kototoro.R
import org.skepsun.kototoro.reader.translate.data.OnnxModelCategory
import org.skepsun.kototoro.reader.translate.data.OnnxModelDownloadWorker
import org.skepsun.kototoro.reader.translate.data.OnnxModelManager
import org.skepsun.kototoro.reader.translate.data.OnnxOfficialModel
import org.skepsun.kototoro.reader.translate.data.OnnxOfficialModelCatalog
import org.skepsun.kototoro.reader.translate.data.sources
import org.skepsun.kototoro.reader.translate.domain.BaberuOcrReaderTextRecognizer
import org.skepsun.kototoro.reader.translate.domain.BubbleReaderTextDetector
import org.skepsun.kototoro.reader.translate.domain.CharSpotOcrReaderTextRecognizer
import org.skepsun.kototoro.reader.translate.domain.HayaiOcrReaderTextRecognizer
import org.skepsun.kototoro.reader.translate.domain.DefaultDbNetTextDetector
import org.skepsun.kototoro.reader.translate.domain.ComicTextDetectorOnnx
import org.skepsun.kototoro.reader.translate.domain.ReaderOcrLanguageGroup
import org.skepsun.kototoro.reader.translate.domain.needsLinesInsideBlocks
import org.skepsun.kototoro.reader.translate.domain.resolveAutomaticReaderDetectorModelId
import org.skepsun.kototoro.reader.translate.domain.resolveAutomaticReaderRecognizerModelId
import org.skepsun.kototoro.settings.compose.OcrLanguageUiState
import org.skepsun.kototoro.settings.compose.OcrModelItemUiState
import org.skepsun.kototoro.settings.compose.OcrModelSectionUiState
import org.skepsun.kototoro.settings.compose.OcrModelsSettingsScreen
import org.skepsun.kototoro.settings.compose.SettingsChoiceOption
import org.skepsun.kototoro.settings.compose.SettingsAlertDialog
import org.skepsun.kototoro.settings.compose.SettingsDialogActionButton
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.observeAsState
import org.skepsun.kototoro.core.prefs.ReaderOcrMode
import org.skepsun.kototoro.reader.translate.data.AdvancedOcrModelPackWorker
import org.skepsun.kototoro.parsers.util.toTitleCase
import java.util.Locale

internal val READER_TRANSLATION_VISIBLE_DETECTOR_MODEL_IDS = listOf(
    ComicTextDetectorOnnx.MODEL_ID,
    DefaultDbNetTextDetector.MODEL_ID,
    BubbleReaderTextDetector.COMIC_TEXT_RT_DETR_MODEL_ID,
)

internal val READER_TRANSLATION_VISIBLE_RECOGNIZER_MODEL_IDS: Set<String> =
    ReaderOcrLanguageGroup.entries.flatMapTo(linkedSetOf()) { it.recognizerModelIds }

@Keep
@Composable
fun OcrModelsRoute(
    onnxModelManager: OnnxModelManager,
    settings: AppSettings,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var refreshKey by remember { mutableStateOf(0) }
    var modelPendingDeletion by remember { mutableStateOf<OnnxOfficialModel?>(null) }

    val workManager = remember(context) { WorkManager.getInstance(context) }
    val downloads by remember(workManager) {
        workManager.getWorkInfosByTagFlow(OnnxModelDownloadWorker.WORK_TAG)
    }.collectAsStateWithLifecycle(initialValue = emptyList())
    val packDownloads by remember(workManager) {
        workManager.getWorkInfosForUniqueWorkFlow(AdvancedOcrModelPackWorker.UNIQUE_WORK_NAME)
    }.collectAsStateWithLifecycle(initialValue = emptyList())
    val finishedDownloads = downloads.filter { it.state.isFinished }.map { it.id to it.state }
    val packStage = packDownloads.map { it.state to it.progress.getInt(AdvancedOcrModelPackWorker.KEY_MODEL_INDEX, -1) }
    // Checks files on disk, so refresh only when a download has finished or a model was deleted.
    val downloadedModelIds = remember(refreshKey, finishedDownloads, packStage, onnxModelManager) {
        OnnxOfficialModelCatalog.models.map { it.id }.filterTo(HashSet(), onnxModelManager::isModelDownloaded)
    }

    val sections = remember(downloadedModelIds, downloads, context) {
        fun buildItemState(model: OnnxOfficialModel): OcrModelItemUiState {
            val activeDownload = downloads.firstOrNull {
                !it.state.isFinished && OnnxModelDownloadWorker.uniqueWorkName(model.id) in it.tags
            }
            val statusText = if (activeDownload != null) {
                OnnxModelDownloadWorker.progressPercent(activeDownload)
                    ?.let { context.getString(R.string.reader_translation_model_downloading_percent, it) }
                    ?: context.getString(R.string.reader_translation_paddle_download_starting)
            } else {
                context.getString(
                    if (model.id in downloadedModelIds) R.string.reader_translation_ocr_model_status_downloaded
                    else R.string.reader_translation_ocr_model_status_not_downloaded,
                ) + " (${model.version})"
            }

            return OcrModelItemUiState(
                id = model.id,
                title = model.title,
                summary = "${model.description}\n$statusText",
                enabled = activeDownload == null,
                isDownloaded = model.id in downloadedModelIds,
                sources = model.sources,
            )
        }

        fun buildSection(
            title: String,
            categories: Set<OnnxModelCategory>,
            visibleModelIds: Set<String>? = null,
        ): OcrModelSectionUiState {
            return OcrModelSectionUiState(
                title = title,
                items = OnnxOfficialModelCatalog.models
                    .filter { model ->
                        model.category in categories &&
                            (visibleModelIds == null || model.id in visibleModelIds)
                    }
                    .map(::buildItemState),
            )
        }

        listOf(
            buildSection(
                title = context.getString(R.string.reader_translation_ocr_detector_models_title),
                categories = setOf(OnnxModelCategory.OCR_DETECTOR, OnnxModelCategory.BUBBLE_DETECTION),
                visibleModelIds = READER_TRANSLATION_VISIBLE_DETECTOR_MODEL_IDS.toSet(),
            ),
            buildSection(
                title = context.getString(R.string.reader_translation_ocr_recognizer_models_title),
                categories = setOf(OnnxModelCategory.OCR_RECOGNIZER),
                // These cannot be selected, so they are only listed where their files still need deleting.
                visibleModelIds = READER_TRANSLATION_VISIBLE_RECOGNIZER_MODEL_IDS +
                    listOf(
                        BaberuOcrReaderTextRecognizer.MODEL_ID,
                        CharSpotOcrReaderTextRecognizer.FORMER_MODEL_ID,
                        HayaiOcrReaderTextRecognizer.FORMER_MODEL_ID,
                    ).filter(onnxModelManager::isModelDownloaded),
            ),
            buildSection(
                title = context.getString(R.string.reader_translation_onnx_super_resolution_models_title),
                categories = setOf(OnnxModelCategory.IMAGE_SUPER_RESOLUTION),
            ),
        )
    }
    val languageModels = settings.observeAsState(*AppSettings.READER_TRANSLATION_OCR_MODEL_KEYS.toTypedArray()) {
        ReaderOcrLanguageGroup.entries.map { group ->
            Triple(group, getReaderTranslationRecModelSelection(group), getReaderTranslationDetModelSelection(group))
        }
    }.value.map { (group, recognizer, detector) ->
        buildOcrLanguageUiState(context, group, recognizer, detector, downloadedModelIds)
    }

    fun downloadModel(modelId: String) {
        OnnxModelDownloadWorker.enqueue(context, modelId)
        Toast.makeText(context, R.string.reader_translation_model_download_started_background, Toast.LENGTH_LONG).show()
    }

    /** Downloads what [group] now uses, including the default models. */
    fun downloadMissing(group: ReaderOcrLanguageGroup) {
        val recognizer = settings.getReaderTranslationRecModelSelection(group)
            .takeUnless { it == AppSettings.OCR_MODEL_AUTO }
            ?: resolveAutomaticReaderRecognizerModelId(group.representativeLanguage)
        val detector = settings.getReaderTranslationDetModelSelection(group)
            .takeUnless { it == AppSettings.OCR_MODEL_AUTO }
            ?: resolveAutomaticReaderDetectorModelId(recognizer)
        val lineDetector = DefaultDbNetTextDetector.MODEL_ID.takeIf { needsLinesInsideBlocks(recognizer, detector) }
        listOfNotNull(recognizer, detector, lineDetector).filterNot(onnxModelManager::isModelDownloaded).forEach(::downloadModel)
    }

    fun handleModelClick(modelId: String) {
        val model = OnnxOfficialModelCatalog.findById(modelId) ?: return
        if (onnxModelManager.isModelDownloaded(model.id)) modelPendingDeletion = model
    }

    OcrModelsSettingsScreen(
        sections = sections,
        languages = languageModels,
        onRecognizerChange = { group, modelId ->
            settings.setReaderTranslationRecModelSelection(group, modelId)
            downloadMissing(group)
        },
        onDetectorChange = { group, modelId ->
            settings.setReaderTranslationDetModelSelection(group, modelId)
            downloadMissing(group)
        },
        onModelClick = ::handleModelClick,
        onDownload = { modelId, source ->
            settings.onnxModelSource = source
            downloadModel(modelId)
        },
        modifier = modifier,
    )

    modelPendingDeletion?.let { model ->
        SettingsAlertDialog(
            title = stringResource(R.string.delete),
            onDismissRequest = { modelPendingDeletion = null },
            text = {
                Text(stringResource(R.string.reader_translation_model_delete_confirm, model.title))
            },
            confirmButton = {
                SettingsDialogActionButton(
                    text = stringResource(android.R.string.ok),
                    onClick = {
                        modelPendingDeletion = null
                        OnnxModelDownloadWorker.cancel(context, model.id)
                        if (onnxModelManager.deleteModel(model.id)) {
                            if (model.id in AdvancedOcrModelPackWorker.REQUIRED_MODEL_IDS) {
                                settings.readerTranslationOcrMode = ReaderOcrMode.BASIC
                            }
                            refreshKey += 1
                            Toast.makeText(
                                context,
                                context.getString(R.string.reader_translation_model_deleted, model.title),
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    },
                )
            },
            dismissButton = {
                SettingsDialogActionButton(
                    text = stringResource(android.R.string.cancel),
                    onClick = { modelPendingDeletion = null },
                )
            },
        )
    }
}

private fun buildOcrLanguageUiState(
    context: Context,
    group: ReaderOcrLanguageGroup,
    recognizer: String,
    detector: String,
    downloadedModelIds: Set<String>,
): OcrLanguageUiState {
    fun title(modelId: String): String {
        val suffix = if (modelId in downloadedModelIds) {
            ""
        } else {
            context.getString(R.string.reader_translation_ocr_model_selection_not_downloaded_suffix)
        }
        return (OnnxOfficialModelCatalog.findById(modelId)?.title ?: modelId) + suffix
    }

    fun options(defaultModelId: String, modelIds: List<String>) = buildList {
        add(
            SettingsChoiceOption(
                AppSettings.OCR_MODEL_AUTO,
                context.getString(R.string.reader_translation_ocr_model_default, title(defaultModelId)),
            ),
        )
        modelIds.mapTo(this) { modelId -> SettingsChoiceOption(modelId, title(modelId)) }
    }

    val defaultRecognizer = resolveAutomaticReaderRecognizerModelId(group.representativeLanguage)
    val activeRecognizer = recognizer.takeUnless { it == AppSettings.OCR_MODEL_AUTO } ?: defaultRecognizer
    return OcrLanguageUiState(
        group = group,
        title = when (group) {
            ReaderOcrLanguageGroup.LATIN -> context.getString(R.string.reader_translation_ocr_language_latin)
            ReaderOcrLanguageGroup.OTHER -> context.getString(R.string.reader_translation_ocr_language_other)
            else -> {
                val locale = context.resources.configuration.locales[0]
                Locale.forLanguageTag(group.key).getDisplayLanguage(locale).toTitleCase(locale)
            }
        },
        recognizer = recognizer,
        recognizerOptions = options(defaultRecognizer, group.recognizerModelIds),
        detector = detector,
        detectorOptions = options(
            resolveAutomaticReaderDetectorModelId(activeRecognizer),
            READER_TRANSLATION_VISIBLE_DETECTOR_MODEL_IDS,
        ),
    )
}
