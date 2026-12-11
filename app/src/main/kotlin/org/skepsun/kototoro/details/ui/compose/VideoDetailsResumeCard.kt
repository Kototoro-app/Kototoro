package org.skepsun.kototoro.details.ui.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.ui.chapters.stripEpisodeLinePrefix
import org.skepsun.kototoro.core.ui.progress.LinearProgressIndicator
import org.skepsun.kototoro.details.ui.model.VideoDetailsPlayback
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.video.data.VideoEpisodeTimingStore
import java.text.NumberFormat

/** Android presentation for the shared cinema hero's playback slot. */
@Composable
internal fun VideoDetailsResumeCard(
    playback: VideoDetailsPlayback?,
    content: Content?,
    containerColor: Color,
    action: @Composable () -> Unit,
) {
    if (playback == null) {
        action()
        return
    }
    val chapter = playback.chapter

    val remainingMs = if (content != null && playback.history != null && playback.progress != null) {
        val context = LocalContext.current.applicationContext
        val history = playback.history
        key(content.source.name, content.id, content.url, history) {
            produceState<Long?>(initialValue = null) {
                value = withContext(Dispatchers.IO) {
                    VideoEpisodeTimingStore.remainingMs(context, content, history)
                }
            }.value
        }
    } else {
        null
    }
    val number = chapter.numberString()?.let { number ->
        val total = playback.episodeCount
        // A source can use absolute/decimal numbering even when grouped into a season.
        if (total > 1 && chapter.number <= total.toFloat() && chapter.number % 1f == 0f) "$number/$total" else number
    }
    val episodeLabel = number?.let { stringResource(R.string.history_episode_number, it) }
    val seasonLabel = chapter.volume.takeIf { it > 0 }?.let { stringResource(R.string.season_, it) }
    val metadata = listOfNotNull(seasonLabel, episodeLabel).joinToString(" · ")
    val title = chapter.title?.let { stripEpisodeLinePrefix(it, chapter.branch) }?.trim().orEmpty()

    Surface(
        modifier = Modifier
            .widthIn(max = 560.dp)
            .fillMaxWidth()
            .testTag("video-details-resume-card"),
        color = containerColor,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = RoundedCornerShape(20.dp),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (metadata.isNotBlank()) {
                Text(
                    text = metadata,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (title.isNotBlank() && !title.equals(episodeLabel, ignoreCase = true)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            action()
            playback.progress?.let { progress ->
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f),
                )
                val remainingLabel = remainingMs?.let { ms ->
                    val minutes = ((ms - 1L) / 60_000L + 1L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                    val duration = stringResource(R.string.stats_duration_minutes, minutes)
                    stringResource(R.string.details_video_remaining_time, duration)
                }
                val percent = NumberFormat.getPercentInstance().format(progress.toDouble())
                Text(
                    text = listOfNotNull(percent, remainingLabel).joinToString(" · "),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("video-details-resume-progress"),
                )
            }
        }
    }
}
