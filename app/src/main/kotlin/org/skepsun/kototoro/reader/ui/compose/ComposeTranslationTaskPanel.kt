package org.skepsun.kototoro.reader.ui.compose

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.dictionary.GlossarySuggestions
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.ui.adaptive.TvTextButton
import org.skepsun.kototoro.core.ui.adaptive.tvChipRing
import org.skepsun.kototoro.core.util.ext.copyToClipboard
import org.skepsun.kototoro.reader.domain.TranslationLayerState
import org.skepsun.kototoro.reader.novel.compose.TranslationTextEditorDialog
import org.skepsun.kototoro.reader.translate.compose.RemoteTranslationConsentDialog
import org.skepsun.kototoro.reader.translate.domain.PendingRemoteTranslationConsent
import org.skepsun.kototoro.reader.translate.domain.RemoteTranslationConsentDecision
import org.skepsun.kototoro.reader.translate.domain.evaluateRemoteTranslationConsent
import org.skepsun.kototoro.reader.translate.ui.BookGlossaryViewModel
import org.skepsun.kototoro.reader.translate.ui.GlossaryTerm
import org.skepsun.kototoro.reader.translate.ui.GlossaryTermDialog
import org.skepsun.kototoro.reader.ui.ReaderViewModel
import org.skepsun.kototoro.reader.ui.TranslationTaskBenchmarkFormatter

@Composable
internal fun ComposeTranslationTaskPanelContent(
    viewModel: ReaderViewModel,
    modifier: Modifier = Modifier,
    showTitle: Boolean = true,
) {
    val glossary: BookGlossaryViewModel = hiltViewModel()
    val version by viewModel.translationTaskPanelVersion.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val settings = remember(context.applicationContext) { AppSettings(context.applicationContext) }
    val snapshots = remember(version) { viewModel.getCurrentChapterTranslationTaskSnapshots() }
    val benchmark = remember(snapshots, context) { TranslationTaskBenchmarkFormatter(context).format(snapshots) }
    var filter by remember { mutableStateOf(TranslationTaskFilter.ALL) }
    var detail by remember { mutableStateOf<ReaderViewModel.TranslationPageTaskSnapshot?>(null) }
    var benchmarkVisible by remember { mutableStateOf(false) }
    var pendingRemoteTranslationConsent by remember { mutableStateOf<PendingRemoteTranslationConsent?>(null) }
    val runWithRemoteConsent: (() -> Unit) -> Unit = remember(context, settings) {
        { onAllowed ->
            when (
                val decision = settings.evaluateRemoteTranslationConsent(
                    isNovel = false,
                    customProviderLabel = context.getString(R.string.ai_api_provider_custom),
                )
            ) {
                RemoteTranslationConsentDecision.Allowed -> onAllowed()
                is RemoteTranslationConsentDecision.RequiresConsent -> {
                    pendingRemoteTranslationConsent = PendingRemoteTranslationConsent(
                        request = decision.request,
                        onConfirm = onAllowed,
                    )
                }
            }
        }
    }
    val filtered = remember(snapshots, filter) { snapshots.filter(filter::matches) }
    val ready = filtered.count { it.state == TranslationLayerState.READY }
    val generating = filtered.count { it.state == TranslationLayerState.GENERATING }
    val failed = filtered.count { it.state == TranslationLayerState.FAILED }

    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        if (showTitle) {
            Text(
                text = stringResource(R.string.reader_translation_task_panel_title),
                style = MaterialTheme.typography.titleMedium,
            )
        }
        Text(
            text = if (snapshots.isEmpty()) {
                stringResource(R.string.reader_translation_task_panel_empty)
            } else {
                stringResource(
                    R.string.reader_translation_task_panel_summary,
                    filtered.size,
                    ready,
                    generating,
                    failed,
                )
            },
            style = MaterialTheme.typography.bodyMedium,
        )
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth().heightIn(max = 72.dp),
        ) {
            items(TranslationTaskFilter.entries) { item ->
                FilterChip(
                    selected = filter == item,
                    onClick = { filter = item },
                    label = { Text(stringResource(item.label)) },
                    modifier = Modifier.tvChipRing(),
                )
            }
        }
        Row(
            horizontalArrangement = Arrangement.End,
            modifier = Modifier.fillMaxWidth(),
        ) {
            TvTextButton(onClick = { runWithRemoteConsent(viewModel::retranslateFailedInCurrentChapter) }) {
                Text(stringResource(R.string.reader_translation_retry_failed_pages))
            }
        }
        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            if (benchmark.isNotBlank()) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { benchmarkVisible = true }
                            .padding(vertical = 10.dp),
                    ) {
                        Text(
                            stringResource(R.string.reader_translation_task_benchmark_title),
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            benchmark.lineSequence().drop(1).firstOrNull().orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
            if (filtered.isEmpty() && snapshots.isNotEmpty()) {
                item {
                    Text(
                        text = stringResource(
                            R.string.reader_translation_task_panel_empty_for_filter,
                            stringResource(filter.label),
                        ),
                        modifier = Modifier.padding(vertical = 16.dp),
                    )
                }
            }
            items(filtered, key = { it.pageId }) { snapshot ->
                TranslationTaskRow(snapshot = snapshot, onClick = { detail = snapshot })
            }
        }
    }

    detail?.let { snapshot ->
        val bubbleTexts by produceState(emptyList(), snapshot.pageId, version) {
            value = viewModel.editableBubbleTexts(snapshot.pageId)
        }
        var bubbleIndex by remember(snapshot.pageId) { mutableStateOf<Int?>(null) }
        val index = bubbleIndex
        if (index != null && index in bubbleTexts.indices) {
            val original = remember(snapshot.pageId, index) { bubbleTexts[index] }
            val book = remember(snapshot.pageId) { viewModel.glossaryBook() }
            var glossaryText by remember(snapshot.pageId, index) { mutableStateOf<String?>(null) }
            var draft by remember(snapshot.pageId, index) { mutableStateOf(original) }
            TranslationTextEditorDialog(
                title = stringResource(R.string.reader_translation_edit_bubble),
                value = draft,
                onValueChange = { draft = it },
                saveLabel = stringResource(R.string.reader_translation_retranslate_bubble),
                dismissLabel = stringResource(R.string.cancel),
                onSave = {
                    runWithRemoteConsent {
                        viewModel.retranslateBubble(snapshot.pageId, index, original, draft)
                        detail = null
                    }
                },
                onDismiss = { bubbleIndex = null },
                canSave = draft.isNotBlank(),
                actions = {
                    TvTextButton(
                        onClick = {
                            glossary.open(book ?: return@TvTextButton)
                            glossaryText = draft
                        },
                        enabled = book != null,
                    ) {
                        Icon(painterResource(R.drawable.ic_book_page), null, Modifier.size(18.dp))
                        Text(stringResource(R.string.book_glossary_add_from_bubble), Modifier.padding(start = 8.dp))
                    }
                },
            )
            glossaryText?.let { text ->
                val words = remember(text) { GlossarySuggestions.wordsIn(text) }
                GlossaryTermDialog(
                    initial = words.singleOrNull()?.let { GlossaryTerm(it, glossary.defaultTranslation(it)) },
                    title = stringResource(R.string.book_glossary_add),
                    words = words,
                    defaultTranslation = glossary::defaultTranslation,
                    onSave = {
                        glossary.save(null, it)
                        glossaryText = null
                        Toast.makeText(context, R.string.book_glossary_added, Toast.LENGTH_SHORT).show()
                    },
                    onDismiss = { glossaryText = null },
                )
            }
        } else TranslationTaskDetailDialog(
            snapshot = snapshot,
            bubbleTexts = bubbleTexts,
            onBubbleSelected = { bubbleIndex = it },
            onDismiss = { detail = null },
            onRetry = {
                runWithRemoteConsent {
                    viewModel.retryTranslationForPage(snapshot.pageId)
                    detail = null
                }
            },
        )
    }
    pendingRemoteTranslationConsent?.let { pending ->
        RemoteTranslationConsentDialog(
            request = pending.request,
            onConfirm = {
                settings.recordRemoteTranslationConsent(pending.request.consentKey)
                pendingRemoteTranslationConsent = null
                pending.onConfirm()
            },
            onDismiss = {
                pendingRemoteTranslationConsent = null
            },
        )
    }
    if (benchmarkVisible) {
        TranslationBenchmarkDialog(
            message = benchmark,
            onDismiss = { benchmarkVisible = false },
        )
    }
}

@Composable
private fun TranslationBenchmarkDialog(message: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val title = stringResource(R.string.reader_translation_task_benchmark_title)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            LazyColumn(modifier = Modifier.heightIn(max = 480.dp)) {
                item { Text(message) }
            }
        },
        confirmButton = {
            TvTextButton(onClick = { context.copyToClipboard(title, message) }) {
                Text(stringResource(androidx.preference.R.string.copy))
            }
        },
        dismissButton = {
            TvTextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) }
        },
    )
}

@Composable
private fun TranslationTaskRow(
    snapshot: ReaderViewModel.TranslationPageTaskSnapshot,
    onClick: () -> Unit,
) {
    val state = translationStateLabel(snapshot.state)
    val stateColor = when (snapshot.state) {
        TranslationLayerState.READY -> MaterialTheme.colorScheme.primary
        TranslationLayerState.FAILED -> MaterialTheme.colorScheme.error
        TranslationLayerState.GENERATING -> MaterialTheme.colorScheme.tertiary
        TranslationLayerState.IDLE -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val preview = snapshot.log.lineSequence().lastOrNull().orEmpty().ifBlank {
        stringResource(R.string.reader_translation_page_log_empty)
    }
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = "P${snapshot.pageIndex + 1}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = state,
                    style = MaterialTheme.typography.labelSmall,
                    color = stateColor,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Text(
                text = preview,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun TranslationTaskDetailDialog(
    snapshot: ReaderViewModel.TranslationPageTaskSnapshot,
    bubbleTexts: List<String>,
    onBubbleSelected: (Int) -> Unit,
    onDismiss: () -> Unit,
    onRetry: () -> Unit,
) {
    val context = LocalContext.current
    val title = stringResource(
        R.string.reader_translation_task_detail_title,
        snapshot.pageIndex + 1,
        translationStateLabel(snapshot.state),
    )
    val rawLog = snapshot.log.ifBlank { stringResource(R.string.reader_translation_page_log_empty) }
    val report = remember(snapshot.log, context) {
        TranslationTaskBenchmarkFormatter(context).formatPageDetail(snapshot.log)
    }
    val message = if (report.isBlank()) rawLog else "$report\n\n----------------\n$rawLog"
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            LazyColumn(modifier = Modifier.heightIn(max = 480.dp)) {
                if (bubbleTexts.isNotEmpty()) {
                    item { Text(stringResource(R.string.reader_translation_edit_bubble)) }
                    items(bubbleTexts.size) { index ->
                        TvTextButton(onClick = { onBubbleSelected(index) }) {
                            Text("${index + 1}. ${bubbleTexts[index]}")
                        }
                    }
                } else if (snapshot.state == TranslationLayerState.READY) {
                    item { Text(stringResource(R.string.reader_translation_bubble_unavailable)) }
                }
                item { Text(message) }
            }
        },
        confirmButton = {
            TvTextButton(onClick = onRetry) {
                Text(stringResource(R.string.reader_translation_retry_this_page))
            }
        },
        dismissButton = {
            Row {
                TvTextButton(onClick = { context.copyToClipboard(title, message) }) {
                    Text(stringResource(androidx.preference.R.string.copy))
                }
                TvTextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) }
            }
        },
    )
}

@Composable
private fun translationStateLabel(state: TranslationLayerState): String = when (state) {
    TranslationLayerState.IDLE -> stringResource(R.string.reader_translation_task_state_idle)
    TranslationLayerState.GENERATING -> stringResource(R.string.reader_translation_task_state_generating)
    TranslationLayerState.READY -> stringResource(R.string.reader_translation_task_state_ready)
    TranslationLayerState.FAILED -> stringResource(R.string.reader_translation_task_state_failed)
}

private enum class TranslationTaskFilter(val label: Int) {
    ALL(R.string.reader_translation_task_filter_all),
    FAILED(R.string.reader_translation_task_filter_failed),
    OCR_EMPTY(R.string.reader_translation_task_filter_ocr_empty),
    OCR_ENGINE_FAILED(R.string.reader_translation_task_filter_ocr_engine),
    TRANSLATE_EMPTY(R.string.reader_translation_task_filter_translate_empty),
    RENDER_FILTERED(R.string.reader_translation_task_filter_render_filtered),
    PROCESS_EXCEPTION(R.string.reader_translation_task_filter_exception),
    ;

    fun matches(item: ReaderViewModel.TranslationPageTaskSnapshot): Boolean = when (this) {
        ALL -> true
        FAILED -> item.state == TranslationLayerState.FAILED
        OCR_EMPTY -> item.failCode == "OCR_EMPTY"
        OCR_ENGINE_FAILED -> item.failCode == "OCR_ENGINE_FAILED"
        TRANSLATE_EMPTY -> item.failCode == "TRANSLATE_EMPTY"
        RENDER_FILTERED -> item.failCode == "RENDER_FILTERED"
        PROCESS_EXCEPTION -> item.failCode == "PROCESS_EXCEPTION"
    }
}
