package org.skepsun.kototoro.settings.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.ui.adaptive.tvFocusable
import org.skepsun.kototoro.reader.translate.data.OnnxModelSource

/** A model that is not installed yet, with one download button for each of its [sources]. */
@Composable
fun ModelDownloadPreference(
    title: String,
    summary: String,
    sources: List<OnnxModelSource>,
    onDownload: (OnnxModelSource) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        SettingsInfoPreference(title = title, summary = summary, iconRes = R.drawable.ic_script)
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        ) {
            sources.forEach { source ->
                OutlinedButton(
                    onClick = { onDownload(source) },
                    modifier = Modifier.tvFocusable(shape = RoundedCornerShape(20.dp), addFocusTarget = false),
                ) {
                    Text(source.title)
                }
            }
        }
    }
}
