package org.skepsun.kototoro.download.ui.compose

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.model.getTitle
import org.skepsun.kototoro.core.nav.router
import org.skepsun.kototoro.core.ui.adaptive.LocalUiPresentationConfig
import org.skepsun.kototoro.core.ui.adaptive.tvFocusable
import org.skepsun.kototoro.core.ui.buttons.Button
import org.skepsun.kototoro.core.ui.buttons.TextButton
import org.skepsun.kototoro.core.util.ext.findActivity
import org.skepsun.kototoro.download.ui.dialog.DownloadDialogViewModel
import org.skepsun.kototoro.download.ui.dialog.VideoBatchProbe
import org.skepsun.kototoro.download.ui.dialog.VideoBatchRange
import org.skepsun.kototoro.download.ui.dialog.VideoBatchSubtitle
import org.skepsun.kototoro.download.ui.dialog.plan
import org.skepsun.kototoro.download.ui.worker.VideoDownloadSubtitleSelection
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.settings.storage.DirectoryModel
import org.skepsun.kototoro.video.domain.BatchVideoQuality
import org.skepsun.kototoro.video.domain.formatVideoSize

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun VideoBatchDownloadPanel(
    viewModel: DownloadDialogViewModel,
    work: Content,
    explicitChapterIds: Set<Long>?,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val isTv = LocalUiPresentationConfig.current.isTv
    val isLoading by viewModel.isOptionsLoading.collectAsStateWithLifecycle()
    val isScheduling by viewModel.isLoading.collectAsStateWithLifecycle()
    val library by viewModel.videoBatchLibrary.collectAsStateWithLifecycle()
    val destinations by viewModel.availableDestinations.collectAsStateWithLifecycle()
    val selection = library
    val lines = selection?.lines.orEmpty()
    var lineIndex by remember(selection) {
        mutableStateOf(lines.indexOf(selection?.preferredLine).takeIf { it >= 0 } ?: -1)
    }
    var range by remember { mutableStateOf(VideoBatchRange.ALL) }
    var count by remember { mutableStateOf(5) }
    var quality by remember { mutableStateOf(BatchVideoQuality.DEFAULT) }
    var subtitle by remember { mutableStateOf<VideoBatchSubtitle?>(null) }
    var startNow by remember { mutableStateOf(true) }
    var advanced by remember { mutableStateOf(false) }
    var destination by remember { mutableStateOf<DirectoryModel?>(null) }

    val plan = remember(selection, explicitChapterIds, lineIndex, range, count) {
        selection?.plan(explicitChapterIds, lineIndex < 0, lines.getOrNull(lineIndex), range, count)
    }
    val episodeCount = plan?.episodes?.size ?: 0
    val missingSelected = explicitChapterIds?.size?.minus(episodeCount)?.coerceAtLeast(0) ?: 0
    var pulse by remember(plan, quality) { mutableStateOf<VideoBatchProbe?>(null) }
    var freeBytes by remember(destination) { mutableStateOf<Long?>(null) }
    LaunchedEffect(plan, quality) {
        if (plan != null && plan.episodes.isNotEmpty()) pulse = viewModel.loadVideoBatchProbe(plan, quality)
    }
    LaunchedEffect(destination) { freeBytes = viewModel.videoDestinationFreeBytes(destination) }

    val sizes = pulse?.sizes.orEmpty()
    val totalLabel = when {
        episodeCount == 0 -> null
        sizes.size == episodeCount -> {
            val bytes = sizes.sumOf { it.bytes }
            if (sizes.any { it.isEstimated }) {
                stringResource(R.string.video_download_size_estimated, formatVideoSize(bytes))
            } else {
                formatVideoSize(bytes)
            }
        }
        sizes.isNotEmpty() -> stringResource(
            R.string.video_batch_size_partial, sizes.size, episodeCount,
        )
        pulse == null -> stringResource(R.string.video_batch_size_checking)
        else -> stringResource(R.string.video_batch_size_on_start)
    }
    val lineSummary = when {
        plan?.lines.orEmpty().size > 1 -> stringResource(R.string.video_batch_multiple_lines)
        plan?.lines.orEmpty().isEmpty() -> null
        else -> plan?.lines?.singleOrNull() ?: stringResource(R.string.video_batch_default_line)
    }
    val noSubtitle = stringResource(R.string.none)
    val allSubtitles = stringResource(R.string.all)
    val subtitleChoices = (pulse?.subtitles.orEmpty() + listOfNotNull(subtitle?.takeUnless {
        it.key == VideoDownloadSubtitleSelection.NONE
    })).distinctBy(VideoBatchSubtitle::key)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.video_batch_title))
                Text(work.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = if (isTv) 310.dp else 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (!isLoading) VideoBatchSummary(stringResource(R.string.video_batch_episode_count, episodeCount))
                    lineSummary?.let { VideoBatchSummary(it) }
                    VideoBatchSummary(quality.label())
                    totalLabel?.let { VideoBatchSummary(it) }
                    VideoBatchSummary(stringResource(R.string.video_batch_source, work.source.getTitle(context)))
                }
                if (isLoading) {
                    Text(stringResource(R.string.video_batch_loading))
                } else if (missingSelected > 0) {
                    Text(stringResource(R.string.video_batch_missing_selection))
                } else if (episodeCount == 0) {
                    Text(stringResource(R.string.details_no_episodes))
                }
                if (explicitChapterIds == null && selection != null) {
                    if (lines.size > 1) {
                        Text(stringResource(R.string.video_batch_line), style = MaterialTheme.typography.titleSmall)
                        VideoBatchChoices {
                            VideoBatchChoice(stringResource(R.string.video_batch_all_lines), lineIndex == -1) { lineIndex = -1 }
                            lines.forEachIndexed { index, line ->
                                VideoBatchChoice(line ?: stringResource(R.string.video_batch_default_line), lineIndex == index) {
                                    lineIndex = index
                                    if (range == VideoBatchRange.FROM_PROGRESS &&
                                        selection.episodes.none { it.id == selection.resumeEpisodeId && it.branch == line }
                                    ) range = VideoBatchRange.ALL
                                }
                            }
                        }
                    }
                    Text(stringResource(R.string.video_batch_range), style = MaterialTheme.typography.titleSmall)
                    VideoBatchChoices {
                        VideoBatchChoice(stringResource(R.string.all), range == VideoBatchRange.ALL) { range = VideoBatchRange.ALL }
                        VideoBatchChoice(stringResource(R.string.video_batch_first), range == VideoBatchRange.FIRST) {
                            range = VideoBatchRange.FIRST
                        }
                        if (selection.episodes.any {
                                it.id == selection.resumeEpisodeId && (lineIndex < 0 || it.branch == lines.getOrNull(lineIndex))
                            }
                        ) {
                            VideoBatchChoice(stringResource(R.string.video_batch_from_progress), range == VideoBatchRange.FROM_PROGRESS) {
                                range = VideoBatchRange.FROM_PROGRESS
                            }
                        }
                    }
                    if (range == VideoBatchRange.FIRST) {
                        VideoBatchChoices {
                            listOf(5, 10, 25, 50).forEach { limit ->
                                VideoBatchChoice(stringResource(R.string.video_batch_first_count, limit), count == limit) {
                                    count = limit
                                }
                            }
                        }
                    }
                }
                Text(stringResource(R.string.video_quality), style = MaterialTheme.typography.titleSmall)
                VideoBatchChoices {
                    BatchVideoQuality.entries.forEach { option ->
                        VideoBatchChoice(option.label(), quality == option) { quality = option }
                    }
                }
                if (quality.maxHeight != null && (pulse?.sampleWithoutMatch ?: 0) > 0) {
                    Text(stringResource(R.string.video_batch_sample_no_match, pulse?.sampleWithoutMatch ?: 0))
                }
                Text(stringResource(R.string.video_download_external_subtitles), style = MaterialTheme.typography.titleSmall)
                VideoBatchChoices {
                    VideoBatchChoice(allSubtitles, subtitle == null) { subtitle = null }
                    VideoBatchChoice(noSubtitle, subtitle?.key == VideoDownloadSubtitleSelection.NONE) {
                        subtitle = VideoBatchSubtitle(VideoDownloadSubtitleSelection.NONE, noSubtitle)
                    }
                    subtitleChoices.forEach { option ->
                        VideoBatchChoice(option.label, subtitle?.key == option.key) { subtitle = option }
                    }
                }
                if (subtitleChoices.isNotEmpty()) {
                    Text(stringResource(R.string.video_batch_subtitle_availability), style = MaterialTheme.typography.bodySmall)
                }

                Text(
                    stringResource(R.string.more_options),
                    modifier = Modifier.fillMaxWidth().tvFocusable(addFocusTarget = false)
                        .clickable { advanced = !advanced }.padding(vertical = 6.dp),
                    style = MaterialTheme.typography.titleSmall,
                )
                if (advanced) {
                    Text(stringResource(R.string.destination_directory), style = MaterialTheme.typography.titleSmall)
                    VideoBatchChoices {
                        destinations.forEach { option ->
                            val label = option.title ?: stringResource(R.string.system_default)
                            VideoBatchChoice(label, destination?.root == option.root) {
                                destination = option.takeIf { it.root != null }
                            }
                        }
                    }
                    freeBytes?.let { Text(stringResource(R.string.local_download_storage_free, formatVideoSize(it))) }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        VideoBatchChoice(stringResource(R.string.start_download), startNow) { startNow = true }
                        VideoBatchChoice(stringResource(R.string.video_batch_queue_only), !startNow) { startNow = false }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = episodeCount > 0 && missingSelected == 0 && !isScheduling,
                onClick = {
                    val snapshot = plan ?: return@Button
                    val schedule = { allow: Boolean ->
                        viewModel.confirmVideoBatch(snapshot, quality, subtitle?.key, startNow, destination, allow)
                    }
                    val activity = context.findActivity() as? FragmentActivity
                    if (activity != null) activity.router.askForDownloadOverMeteredNetwork(schedule) else schedule(true)
                },
            ) { Text(stringResource(if (startNow) R.string.download else R.string.video_batch_queue_only)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VideoBatchChoices(content: @Composable () -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        content()
    }
}

@Composable
private fun VideoBatchChoice(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        modifier = Modifier.tvFocusable(shape = RoundedCornerShape(8.dp), addFocusTarget = false),
    )
}

@Composable
internal fun VideoBatchSummary(label: String) {
    Surface(
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Text(label, Modifier.padding(horizontal = 10.dp, vertical = 5.dp), style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun BatchVideoQuality.label(): String = when (this) {
    BatchVideoQuality.DEFAULT -> stringResource(R.string.system_default)
    BatchVideoQuality.BEST -> stringResource(R.string.video_batch_best)
    else -> stringResource(R.string.video_batch_up_to, checkNotNull(maxHeight))
}
