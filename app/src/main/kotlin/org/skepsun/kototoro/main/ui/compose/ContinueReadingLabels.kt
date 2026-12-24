package org.skepsun.kototoro.main.ui.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.ui.continuebar.formatContinueReadingProgress
import org.skepsun.kototoro.core.util.ext.takeIfUsableImageUri
import org.skepsun.kototoro.details.ui.compose.rememberCoverDominantColor
import org.skepsun.kototoro.history.data.HistoryRepository
import org.skepsun.kototoro.history.data.ResumeHistoryMetadata
import org.skepsun.kototoro.history.domain.historyChapterLabel
import org.skepsun.kototoro.parsers.model.Content

@EntryPoint
@InstallIn(SingletonComponent::class)
internal interface ContinueReadingEntryPoint {
    val historyRepository: HistoryRepository
}

/** What the Continue Reading button and its preview panel both say about the reading position. */
@Immutable
internal data class ContinueReadingLabels(
    val title: String,
    val chapterLabel: String?,
    val progressLabel: String?,
)

/** Observes the reading position of [content] for as long as the caller is composed. */
@Composable
internal fun rememberResumeMetadata(
    content: Content,
    initial: ResumeHistoryMetadata? = null,
): ResumeHistoryMetadata? {
    val context = LocalContext.current
    val historyRepository = remember(context.applicationContext) {
        EntryPointAccessors
            .fromApplication<ContinueReadingEntryPoint>(context.applicationContext)
            .historyRepository
    }
    val metadata by produceState(initial, content.id, historyRepository) {
        historyRepository.observeResumeMetadata(content.id).collect { value = it }
    }
    return metadata?.takeIf { it.contentId == content.id }
}

@Composable
internal fun rememberContinueReadingLabels(
    content: Content,
    metadata: ResumeHistoryMetadata?,
    isVideo: Boolean,
): ContinueReadingLabels {
    val context = LocalContext.current
    val untitled = stringResource(R.string.untitled_content)
    val belowOnePercentLabel = stringResource(R.string.details_progress_below_one_percent)
    return remember(content.title, metadata, isVideo, context, untitled, belowOnePercentLabel) {
        ContinueReadingLabels(
            title = content.title.ifBlank { untitled },
            chapterLabel = metadata?.let { meta ->
                historyChapterLabel(
                    title = meta.chapterTitle,
                    number = meta.chapterNumber,
                    volume = meta.chapterVolume,
                ) { volume, number ->
                    when {
                        isVideo -> context.getString(R.string.history_episode_number, number)
                        volume != null -> context.getString(R.string.chapter_volume_number, volume.toString(), number)
                        else -> context.getString(R.string.chapter_number, number)
                    }
                }
            },
            progressLabel = formatContinueReadingProgress(
                percent = metadata?.progressPercent,
                belowOnePercentLabel = belowOnePercentLabel,
            ),
        )
    }
}

@Composable
internal fun rememberContinueReadingCoverColor(content: Content, reducedVisualEffects: Boolean): Color? {
    if (reducedVisualEffects) return null
    val coverUrl = remember(content.coverUrl, content.largeCoverUrl) {
        content.coverUrl?.takeIfUsableImageUri() ?: content.largeCoverUrl?.takeIfUsableImageUri()
    }
    return rememberCoverDominantColor(content = content, coverUrl = coverUrl)
}
