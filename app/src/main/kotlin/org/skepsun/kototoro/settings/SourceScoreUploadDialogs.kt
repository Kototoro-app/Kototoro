package org.skepsun.kototoro.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import org.skepsun.kototoro.R
import org.skepsun.kototoro.sourcescore.domain.SourceScorePendingUploadState

/**
 * The transparency and withdrawal dialogs of voluntary source-score upload. They only present choices; the state
 * changes happen in [org.skepsun.kototoro.sourcescore.SourceScoreControl] on its process scope, so leaving the page
 * does not cancel enabling, disabling or the seven-day withdrawal.
 */
@Composable
fun SourceScoreUploadDialogs(
    dialog: SourceScoreUploadDialog?,
    onDismiss: () -> Unit,
    onShowPreview: () -> Unit,
    onEnable: () -> Unit,
    onDisableOnly: () -> Unit,
    onDisableAndWithdraw: () -> Unit,
) {
    when (dialog) {
        null -> Unit
        SourceScoreUploadDialog.EnableExplanation -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.source_score_upload_explain_title)) },
            text = {
                Column(
                    Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())
                        .testTag("source-score-upload-explain"),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(stringResource(R.string.source_score_upload_explain_fields))
                    Text(stringResource(R.string.source_score_upload_explain_private))
                    Text(stringResource(R.string.source_score_upload_explain_retention))
                    TextButton(
                        onClick = onShowPreview,
                        modifier = Modifier.testTag("source-score-upload-preview-open"),
                    ) {
                        Text(stringResource(R.string.source_score_upload_view_pending))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = onEnable, modifier = Modifier.testTag("source-score-upload-enable")) {
                    Text(stringResource(R.string.source_score_upload_enable))
                }
            },
            dismissButton = {
                TextButton(onClick = onDismiss, modifier = Modifier.testTag("source-score-upload-cancel")) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
        is SourceScoreUploadDialog.Preview -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.source_score_upload_preview_title)) },
            text = {
                Column(Modifier.fillMaxWidth().testTag("source-score-upload-preview")) {
                    when {
                        dialog.isLoading -> Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.height(20.dp))
                            Spacer(Modifier.weight(1f))
                            Text(stringResource(R.string.source_score_upload_preview_loading))
                        }
                        dialog.failed -> Text(
                            stringResource(R.string.source_score_upload_preview_error),
                            modifier = Modifier.testTag("source-score-upload-preview-error"),
                        )
                        dialog.json != null -> {
                            // Chunked lazy rows keep a 64 KiB JSON body cheap to lay out and preserve its exact text.
                            val chunks = remember(dialog.json) { dialog.json.chunked(PREVIEW_CHUNK_SIZE) }
                            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                                itemsIndexed(chunks) { index, chunk ->
                                    Text(
                                        text = chunk,
                                        fontFamily = FontFamily.Monospace,
                                        modifier = Modifier.testTag("source-score-upload-preview-line-$index"),
                                    )
                                }
                            }
                        }
                        dialog.state == SourceScorePendingUploadState.DISABLED -> Text(
                            stringResource(R.string.source_score_upload_preview_disabled),
                            modifier = Modifier.testTag("source-score-upload-preview-disabled"),
                        )
                        dialog.state == SourceScorePendingUploadState.UNSETTLED -> Text(
                            when {
                                dialog.earliestUploadText != null && dialog.earliestUploadPassed -> stringResource(
                                    R.string.source_score_upload_preview_unsettled_passed,
                                    dialog.earliestUploadText,
                                )
                                dialog.earliestUploadText != null -> stringResource(
                                    R.string.source_score_upload_preview_unsettled,
                                    dialog.earliestUploadText,
                                )
                                else -> stringResource(R.string.source_score_upload_preview_unsettled_no_time)
                            },
                            modifier = Modifier.testTag("source-score-upload-preview-unsettled"),
                        )
                        dialog.state == SourceScorePendingUploadState.ERROR -> Text(
                            stringResource(R.string.source_score_upload_preview_error),
                            modifier = Modifier.testTag("source-score-upload-preview-error"),
                        )
                        dialog.state != null -> Text(
                            stringResource(R.string.source_score_upload_preview_empty_settled),
                            modifier = Modifier.testTag("source-score-upload-preview-empty"),
                        )
                        dialog.expectedStartDay != null -> Text(
                            stringResource(R.string.source_score_upload_preview_empty_expected, dialog.expectedStartDay),
                        )
                        else -> Text(stringResource(R.string.source_score_upload_preview_empty))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = onDismiss, modifier = Modifier.testTag("source-score-upload-preview-close")) {
                    Text(stringResource(R.string.close))
                }
            },
        )
        SourceScoreUploadDialog.DisableConfirm -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.source_score_upload_disable_title)) },
            text = {
                Text(
                    text = stringResource(R.string.source_score_upload_disable_body),
                    modifier = Modifier.testTag("source-score-upload-disable-body"),
                )
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(
                        onClick = onDisableOnly,
                        modifier = Modifier.testTag("source-score-upload-disable-only"),
                    ) {
                        Text(stringResource(R.string.source_score_upload_disable_only))
                    }
                    TextButton(
                        onClick = onDisableAndWithdraw,
                        modifier = Modifier.testTag("source-score-upload-disable-withdraw"),
                    ) {
                        Text(stringResource(R.string.source_score_upload_disable_withdraw))
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = onDismiss, modifier = Modifier.testTag("source-score-upload-disable-cancel")) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
        is SourceScoreUploadDialog.WithdrawPending -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.source_score_upload_withdraw_pending_title)) },
            text = {
                Text(
                    text = stringResource(R.string.source_score_upload_withdraw_pending_body, dialog.days),
                    modifier = Modifier.testTag("source-score-upload-withdraw-pending"),
                )
            },
            confirmButton = {
                TextButton(onClick = onDismiss, modifier = Modifier.testTag("source-score-upload-withdraw-close")) {
                    Text(stringResource(R.string.close))
                }
            },
        )
        SourceScoreUploadDialog.KeyUnavailable -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.source_score_upload_key_unavailable_title)) },
            text = { Text(stringResource(R.string.source_score_upload_key_unavailable_body)) },
            confirmButton = {
                TextButton(onClick = onDismiss, modifier = Modifier.testTag("source-score-upload-key-close")) {
                    Text(stringResource(R.string.close))
                }
            },
        )
    }
}

private const val PREVIEW_CHUNK_SIZE = 1024
