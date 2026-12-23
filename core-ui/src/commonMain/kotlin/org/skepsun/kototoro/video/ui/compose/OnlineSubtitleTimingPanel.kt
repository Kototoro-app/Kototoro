package org.skepsun.kototoro.video.ui.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.skepsun.kototoro.core.ui.text.uiString

/** Host owns actual track identity, offset application and export; null means unsupported for this track. */
@Composable
fun OnlineSubtitleTimingPanel(
    offsetMillis: Long?,
    busy: Boolean,
    onAdjust: (Long?) -> Unit,
    onSaveOriginal: () -> Unit,
    onSaveAdjusted: () -> Unit,
    modifier: Modifier = Modifier,
    requestedOffsetMillis: Long? = null,
    saveBusy: Boolean = false,
    action: @Composable (String, Boolean, Modifier, () -> Unit) -> Unit = { label, enabled, itemModifier, onClick ->
        OutlinedButton(onClick = onClick, enabled = enabled, modifier = itemModifier) { Text(label) }
    },
) {
    Column(modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (offsetMillis == null) {
            Text(uiString("video_subtitle_timing_external_only"), style = MaterialTheme.typography.bodySmall)
            return@Column
        }
        val shown = requestedOffsetMillis ?: offsetMillis
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(uiString("video_subtitle_timing"), style = MaterialTheme.typography.titleSmall)
            Text(formatSubtitleOffset(shown), style = MaterialTheme.typography.titleSmall)
        }
        Text(uiString("video_subtitle_timing_hint"), style = MaterialTheme.typography.bodySmall)
        listOf(
            uiString("video_subtitle_timing_earlier") to listOf(-500L, -100L),
            uiString("video_subtitle_timing_later") to listOf(100L, 500L),
        ).forEach { (title, deltas) ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                deltas.forEach { delta -> action(formatSubtitleOffset(delta), !busy, Modifier.weight(1f)) { onAdjust(delta) } }
            }
        }
        action(uiString("video_subtitle_timing_reset"), !busy && shown != 0L, Modifier.fillMaxWidth()) { onAdjust(null) }
        val canSave = !busy && !saveBusy && requestedOffsetMillis == null
        action(uiString("video_subtitle_save_original"), canSave, Modifier.fillMaxWidth(), onSaveOriginal)
        action(uiString("video_subtitle_save_adjusted"), canSave && offsetMillis != 0L, Modifier.fillMaxWidth(), onSaveAdjusted)
    }
}

private fun formatSubtitleOffset(offsetMillis: Long): String {
    val tenths = kotlin.math.abs(offsetMillis / 100)
    return (if (offsetMillis < 0) "-" else "+") + (tenths / 10) + "." + (tenths % 10) + " s"
}
