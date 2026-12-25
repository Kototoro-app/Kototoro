package org.skepsun.kototoro.settings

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
import org.skepsun.kototoro.reader.translate.domain.BaberuOcrReaderTextRecognizer
import org.skepsun.kototoro.reader.translate.domain.BubbleReaderTextDetector
import org.skepsun.kototoro.reader.translate.domain.DefaultDbNetTextDetector
import org.skepsun.kototoro.reader.translate.domain.ComicTextDetectorOnnx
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
import androidx.core.content.edit

internal val READER_TRANSLATION_VISIBLE_DETECTOR_MODEL_IDS = listOf(
    ComicTextDetectorOnnx.MODEL_ID,
    DefaultDbNetTextDetector.MODEL_ID,
    BubbleReaderTextDetector.COMIC_TEXT_RT_DETR_MODEL_ID,
)

internal val READER_TRANSLATION_VISIBLE_RECOGNIZER_MODEL_IDS = linkedSetOf(
    "mangaocr_2025_onnx",
    "charspot_base_q8_fast",
    "hayai_ocr_v27_zh_int4",
    "manga_48px_ctc_onnx",
    "ppocrv6_medium_rec_onnx",
    "latin_ppocrv5_mobile_rec_onnx",
    "korean_ppocrv5_mobile_rec_onnx",
    "thai_ppocrv5_mobile_rec_onnx",
)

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
                // Baberu cannot be selected, so it is only listed where its files still need deleting.
                visibleModelIds = READER_TRANSLATION_VISIBLE_RECOGNIZER_MODEL_IDS +
                    listOf(BaberuOcrReaderTextRecognizer.MODEL_ID).filter(onnxModelManager::isModelDownloaded),
            ),
            buildSection(
                title = context.getString(R.string.reader_translation_onnx_super_resolution_models_title),
                categories = setOf(OnnxModelCategory.IMAGE_SUPER_RESOLUTION),
            ),
        )
    }
    val detectorOptions = buildList {
        add(SettingsChoiceOption("AUTO", context.getString(R.string.reader_translation_ocr_rec_model_auto)))
        READER_TRANSLATION_VISIBLE_DETECTOR_MODEL_IDS
            .mapNotNull(OnnxOfficialModelCatalog::findById)
            .forEach { model -> add(SettingsChoiceOption(model.id, model.title)) }
    }
    val recognizerOptions = buildList {
        add(SettingsChoiceOption("AUTO", context.getString(R.string.reader_translation_ocr_rec_model_auto)))
        READER_TRANSLATION_VISIBLE_RECOGNIZER_MODEL_IDS
            .mapNotNull(OnnxOfficialModelCatalog::findById)
            .forEach { model -> add(SettingsChoiceOption(model.id, model.title)) }
    }
    val selectedDetector = settings.observeAsState(AppSettings.KEY_READER_TRANSLATION_PADDLE_DET_MODEL_ID) {
        settings.readerTranslationDetModelSelection
    }.value
    val selectedRecognizer = settings.observeAsState(AppSettings.KEY_READER_TRANSLATION_PADDLE_OFFICIAL_MODEL_ID) {
        settings.readerTranslationAdvancedRecModelId
    }.value

    fun handleModelClick(modelId: String) {
        val model = OnnxOfficialModelCatalog.findById(modelId) ?: return
        if (onnxModelManager.isModelDownloaded(model.id)) {
            modelPendingDeletion = model
        } else {
            OnnxModelDownloadWorker.enqueue(context, model.id)
            Toast.makeText(context, R.string.reader_translation_model_download_started_background, Toast.LENGTH_LONG).show()
        }
    }

    OcrModelsSettingsScreen(
        sections = sections,
        detectorOptions = detectorOptions,
        recognizerOptions = recognizerOptions,
        selectedDetector = selectedDetector,
        selectedRecognizer = selectedRecognizer,
        onDetectorChange = { modelId ->
            settings.prefs.edit { putString(AppSettings.KEY_READER_TRANSLATION_PADDLE_DET_MODEL_ID, modelId) }
        },
        onRecognizerChange = { modelId ->
            settings.prefs.edit { putString(AppSettings.KEY_READER_TRANSLATION_PADDLE_OFFICIAL_MODEL_ID, modelId) }
        },
        onModelClick = ::handleModelClick,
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
