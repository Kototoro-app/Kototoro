package org.skepsun.kototoro.core.ui.crashlog

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp

data class DiagnosticSessionLabels(
    val summary: String, val start: String, val reproduce: String, val stop: String,
    val preview: String, val save: String, val share: String, val discard: String,
)

/** Hosts provide only allowlisted report text and platform-specific save/share actions. */
@Composable
fun DiagnosticSessionContent(
    recording: Boolean, report: String?, labels: DiagnosticSessionLabels,
    onStart: () -> Unit, onStop: () -> Unit, onSave: (String) -> Unit,
    onShare: (String) -> Unit, onDiscard: () -> Unit, modifier: Modifier = Modifier,
) {
    Column(modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(labels.summary)
        when {
            recording -> {
                Text(labels.reproduce)
                Button(onClick = onStop) { Text(labels.stop) }
            }
            report != null -> {
                Text(labels.preview, style = MaterialTheme.typography.titleMedium)
                SelectionContainer {
                    Text(report, Modifier.fillMaxWidth().heightIn(max = 240.dp).verticalScroll(rememberScrollState()),
                        fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                }
                Button(onClick = { onSave(report) }) { Text(labels.save) }
                OutlinedButton(onClick = { onShare(report) }) { Text(labels.share) }
                TextButton(onClick = onDiscard) { Text(labels.discard) }
            }
            else -> Button(onClick = onStart) { Text(labels.start) }
        }
    }
}
