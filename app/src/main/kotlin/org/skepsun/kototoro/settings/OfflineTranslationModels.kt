package org.skepsun.kototoro.settings

import android.os.Build
import android.os.Process
import android.widget.Toast
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.work.WorkManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.observeAsState
import org.skepsun.kototoro.reader.translate.data.OfflineTranslationModel
import org.skepsun.kototoro.reader.translate.data.OnnxModelDownloadWorker
import org.skepsun.kototoro.reader.translate.data.OnnxModelManager
import org.skepsun.kototoro.reader.translate.data.OnnxModelSource
import org.skepsun.kototoro.reader.translate.data.OnnxOfficialModelCatalog
import org.skepsun.kototoro.reader.translate.data.sources
import org.skepsun.kototoro.settings.compose.ModelDownloadPreference
import org.skepsun.kototoro.settings.compose.SettingsActionPreference
import org.skepsun.kototoro.settings.compose.SettingsAlertDialog
import org.skepsun.kototoro.settings.compose.SettingsChoiceOption
import org.skepsun.kototoro.settings.compose.SettingsChoicePreference
import org.skepsun.kototoro.settings.compose.SettingsDialogActionButton
import org.skepsun.kototoro.settings.compose.SettingsPreferenceGroup
import java.util.Locale

@Composable
internal fun OfflineTranslationModels(settings: AppSettings, manager: OnnxModelManager) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val selected by settings.observeAsState(AppSettings.KEY_READER_TRANSLATION_ONNX_MODEL_ID) {
        settings.readerTranslationOnnxModelId
    }
    var deleting by remember { mutableStateOf<OfflineTranslationModel?>(null) }
    var licensing by remember { mutableStateOf<Pair<OfflineTranslationModel, OnnxModelSource>?>(null) }
    var revision by remember { mutableStateOf(0) }
    fun download(model: OfflineTranslationModel, source: OnnxModelSource) {
        settings.onnxModelSource = source
        OnnxModelDownloadWorker.enqueue(context, model.id)
    }
    val languageCodes = stringArrayResource(R.array.values_reader_translation_target_languages)
    val locale = context.resources.configuration.locales[0]
    val options = mutableListOf(SettingsChoiceOption("", stringResource(R.string.reader_translation_local_model_mlkit)))
    val models = OfflineTranslationModel.entries.mapNotNull { model ->
        val official = checkNotNull(OnnxOfficialModelCatalog.findById(model.id))
        val title = official.title
        val work by remember(context, model) {
            WorkManager.getInstance(context).getWorkInfosForUniqueWorkFlow(
                OnnxModelDownloadWorker.uniqueWorkName(model.id),
            )
        }.collectAsStateWithLifecycle(initialValue = emptyList())
        val active = work.firstOrNull { !it.state.isFinished }
        val installed by produceState<Boolean?>(null, model, revision, work.map { it.state }) {
            value = withContext(Dispatchers.IO) { manager.isModelDownloaded(model.id) }
        }
        if (model.needs64Bit && !Process.is64Bit()) return@mapNotNull null
        if (model.needsArm64 && !(Process.is64Bit() && "arm64-v8a" in Build.SUPPORTED_ABIS)) return@mapNotNull null
        if (model.isRetired && installed != true && active == null) return@mapNotNull null
        if (installed == true) options += SettingsChoiceOption(model.id, title)
        val languages = remember(model, locale) {
            languageCodes.filter(model::supports).joinToString(", ") { Locale.forLanguageTag(it).getDisplayLanguage(locale) }
        }
        val action = when {
            active != null -> android.R.string.cancel
            else -> R.string.delete
        }
        val total = active?.progress?.getLong(OnnxModelDownloadWorker.KEY_TOTAL_BYTES, 0L) ?: 0L
        val done = active?.progress?.getLong(OnnxModelDownloadWorker.KEY_DOWNLOADED_BYTES, 0L) ?: 0L
        val progress = if (total > 0) " · ${(done * 100 / total).coerceIn(0, 100)}%" else ""
        val label = stringResource(action)
        val hint = when (model) {
            OfflineTranslationModel.GEMMA_4 -> stringResource(R.string.reader_translation_page_model_hint) + "\n"
            OfflineTranslationModel.PLAMO_3_08B, OfflineTranslationModel.PLAMO_3_2B ->
                stringResource(R.string.reader_translation_plamo_hint) + "\n"
            else -> ""
        }
        val summary = "≈ ${model.downloadMiB} MiB$progress\n$hint$languages"
        @Composable {
            if (active == null && installed == false) {
                ModelDownloadPreference(title = title, summary = summary, sources = official.sources) { source ->
                    if (model.licenseAsset != null) licensing = model to source else download(model, source)
                }
            } else SettingsActionPreference(
                title = "$title · $label",
                summary = summary,
                enabled = installed != null,
                showChevron = false,
            ) {
                when {
                    active != null -> OnnxModelDownloadWorker.cancel(context, model.id)
                    installed == true -> deleting = model
                }
            }
        }
    }
    SettingsPreferenceGroup(title = stringResource(R.string.reader_translation_onnx_models_title)) {
        item {
            SettingsChoicePreference(
                title = stringResource(R.string.reader_translation_onnx_model_selection),
                value = selected.takeIf { id -> options.any { it.value == id } }.orEmpty(),
                options = options,
                dialogFooter = { Text(stringResource(R.string.reader_offline_model_fallback)) },
                onValueChange = { settings.readerTranslationOnnxModelId = it },
            )
        }
        models.forEach { item(it) }
    }
    licensing?.let { (model, source) ->
        val license by produceState<String?>(null, model) {
            value = withContext(Dispatchers.IO) {
                context.assets.open(checkNotNull(model.licenseAsset)).bufferedReader().use { it.readText() }
            }
        }
        SettingsAlertDialog(
            title = checkNotNull(OnnxOfficialModelCatalog.findById(model.id)).title,
            onDismissRequest = { licensing = null },
            text = {
                Text(
                    text = stringResource(R.string.reader_translation_model_license) + "\n\n" + license.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState()),
                )
            },
            confirmButton = {
                SettingsDialogActionButton(
                    text = stringResource(R.string.reader_translation_model_license_accept),
                    enabled = license != null,
                    onClick = {
                        licensing = null
                        download(model, source)
                    },
                )
            },
            dismissButton = {
                SettingsDialogActionButton(text = stringResource(android.R.string.cancel), onClick = { licensing = null })
            },
        )
    }
    deleting?.let { model ->
        val title = checkNotNull(OnnxOfficialModelCatalog.findById(model.id)).title
        SettingsAlertDialog(
            title = stringResource(R.string.delete),
            onDismissRequest = { deleting = null },
            text = { Text(stringResource(R.string.reader_translation_model_delete_confirm, title)) },
            confirmButton = {
                SettingsDialogActionButton(text = stringResource(R.string.delete), onClick = {
                    deleting = null
                    scope.launch {
                        if (settings.readerTranslationOnnxModelId == model.id) settings.readerTranslationOnnxModelId = ""
                        val success = withContext(Dispatchers.IO) { manager.deleteModel(model.id) }
                        revision++
                        val message = if (success) context.getString(R.string.reader_translation_model_deleted, title)
                            else context.getString(R.string.error_occurred)
                        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                    }
                })
            },
            dismissButton = {
                SettingsDialogActionButton(text = stringResource(android.R.string.cancel), onClick = { deleting = null })
            },
        )
    }
}
