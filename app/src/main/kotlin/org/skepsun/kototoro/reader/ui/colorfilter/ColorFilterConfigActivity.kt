package org.skepsun.kototoro.reader.ui.colorfilter

import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.AndroidEntryPoint
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.ui.BaseComposeActivity
import org.skepsun.kototoro.core.ui.adaptive.TvTextButton
import org.skepsun.kototoro.core.ui.buttons.Button
import org.skepsun.kototoro.core.ui.theme.KototoroTheme
import org.skepsun.kototoro.core.util.ext.observeEvent
import org.skepsun.kototoro.reader.domain.ReaderColorFilter

@AndroidEntryPoint
class ColorFilterConfigActivity : BaseComposeActivity() {

    private val viewModel: ColorFilterConfigViewModel by viewModels()
    private var saveDialogVisible by mutableStateOf(false)
    private var discardDialogVisible by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        viewModel.onDismiss.observeEvent(this) {
            finishAfterTransition()
        }
        setContent {
            KototoroTheme {
                val colorFilter by viewModel.colorFilter.collectAsStateWithLifecycle()
                val comparisonMode by viewModel.comparisonMode.collectAsStateWithLifecycle()
                val previewModel by viewModel.previewModel.collectAsStateWithLifecycle()
                val previewSourceSize by viewModel.previewSourceSize.collectAsStateWithLifecycle()
                val isLoading by viewModel.isLoading.collectAsStateWithLifecycle()
                BackHandler { handleNavigateBack() }
                ColorFilterScreen(
                    previewModel = previewModel,
                    previewSourceSize = previewSourceSize,
                    colorFilter = colorFilter,
                    comparisonMode = comparisonMode,
                    isLoading = isLoading,
                    onComparisonModeChanged = viewModel::setComparisonMode,
                    onClose = ::handleNavigateBack,
                    onDone = { saveDialogVisible = true },
                    onReset = viewModel::reset,
                )
                if (saveDialogVisible) SaveTargetDialog()
                if (discardDialogVisible) UnsavedChangesDialog()
            }
        }
    }

    private fun handleNavigateBack() {
        if (viewModel.isChanged) {
            discardDialogVisible = true
        } else {
            finishAfterTransition()
        }
    }

    @Composable
    private fun ColorFilterScreen(
        previewModel: Any,
        previewSourceSize: androidx.compose.ui.unit.IntSize?,
        colorFilter: ReaderColorFilter?,
        comparisonMode: ReaderComparisonMode,
        isLoading: Boolean,
        onComparisonModeChanged: (ReaderComparisonMode) -> Unit,
        onClose: () -> Unit,
        onDone: () -> Unit,
        onReset: () -> Unit,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            ) {
                TvTextButton(onClick = onClose) { Text(stringResource(R.string.close)) }
                Text(stringResource(R.string.color_correction), style = MaterialTheme.typography.titleLarge)
                Button(onClick = onDone, enabled = !isLoading) { Text(stringResource(R.string.done)) }
            }
            HorizontalDivider()
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
            ) {
                ReaderColorCorrectionEditor(
                    originalPreviewModel = previewModel,
                    colorFilter = colorFilter,
                    isLoading = isLoading,
                    onColorFilterChange = viewModel::setColorFilter,
                    onReset = onReset,
                    comparisonMode = comparisonMode,
                    onComparisonModeChanged = onComparisonModeChanged,
                    standaloneWindow = true,
                    authoritativeSourceSize = previewSourceSize,
                )
            }
        }
    }

    @Composable
    private fun SaveTargetDialog() {
        AlertDialog(
            onDismissRequest = { saveDialogVisible = false },
            title = { Text(stringResource(R.string.apply)) },
            text = { Text(stringResource(R.string.color_correction_apply_text)) },
            confirmButton = {
                TvTextButton(onClick = {
                    saveDialogVisible = false
                    viewModel.save()
                }) { Text(stringResource(R.string.this_manga)) }
            },
            dismissButton = {
                Row {
                    TvTextButton(onClick = {
                        saveDialogVisible = false
                        viewModel.saveGlobally()
                    }) { Text(stringResource(R.string.globally)) }
                    TvTextButton(onClick = { saveDialogVisible = false }) {
                        Text(stringResource(android.R.string.cancel))
                    }
                }
            },
        )
    }

    @Composable
    private fun UnsavedChangesDialog() {
        AlertDialog(
            onDismissRequest = { discardDialogVisible = false },
            title = { Text(stringResource(R.string.color_correction)) },
            text = { Text(stringResource(R.string.text_unsaved_changes_prompt)) },
            confirmButton = {
                TvTextButton(onClick = {
                    discardDialogVisible = false
                    saveDialogVisible = true
                }) { Text(stringResource(R.string.save)) }
            },
            dismissButton = {
                Row {
                    TvTextButton(onClick = {
                        discardDialogVisible = false
                        finishAfterTransition()
                    }) { Text(stringResource(R.string.discard)) }
                    TvTextButton(onClick = { discardDialogVisible = false }) {
                        Text(stringResource(android.R.string.cancel))
                    }
                }
            },
        )
    }
}
