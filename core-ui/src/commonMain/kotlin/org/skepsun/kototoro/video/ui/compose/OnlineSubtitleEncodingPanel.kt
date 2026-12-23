package org.skepsun.kototoro.video.ui.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.skepsun.kototoro.core.ui.text.uiString

/** Only presented when automatic strict decoding cannot establish the original character encoding. */
@Composable
fun OnlineSubtitleEncodingPanel(
    onChoose: (String) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    busy: Boolean = false,
    message: String? = null,
) {
    Column(modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(uiString("video_subtitle_encoding_title"), style = MaterialTheme.typography.titleLarge)
        Text(uiString("video_subtitle_encoding_hint"), style = MaterialTheme.typography.bodyMedium)
        message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        listOf("UTF-8", "GB18030", "Big5", "UTF-16LE", "UTF-16BE").forEach { encoding ->
            OutlinedButton(onClick = { onChoose(encoding) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                Text(encoding)
            }
        }
        TextButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text(uiString("cancel")) }
    }
}
