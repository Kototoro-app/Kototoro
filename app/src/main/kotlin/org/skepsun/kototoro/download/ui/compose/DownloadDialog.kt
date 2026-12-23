package org.skepsun.kototoro.download.ui.compose

import android.widget.Toast
import org.skepsun.kototoro.video.data.ExternalDownloadHelper
import org.skepsun.kototoro.video.player.MeasuredVideoSize
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.fragment.app.FragmentActivity
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.launch
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.model.getContentType
import org.skepsun.kototoro.core.model.getSaveTitleResId
import org.skepsun.kototoro.core.model.getWholeWorkOptionResId
import org.skepsun.kototoro.core.model.looksLikeLocalVideoContent
import org.skepsun.kototoro.core.nav.router
import org.skepsun.kototoro.core.prefs.DownloadFormat
import org.skepsun.kototoro.core.ui.adaptive.LocalUiPresentationConfig
import org.skepsun.kototoro.core.ui.adaptive.tvFocusable
import org.skepsun.kototoro.core.ui.adaptive.tvIconButtonRing
import org.skepsun.kototoro.core.ui.buttons.Button
import org.skepsun.kototoro.core.ui.buttons.IconButton
import org.skepsun.kototoro.core.ui.buttons.TextButton
import org.skepsun.kototoro.core.ui.compose.TvDropdownMenuItem
import org.skepsun.kototoro.core.ui.progress.LinearProgressIndicator
import org.skepsun.kototoro.core.util.ext.findActivity
import org.skepsun.kototoro.core.util.ext.joinToStringWithLimit
import org.skepsun.kototoro.core.util.ext.makeSnackbar
import org.skepsun.kototoro.download.ui.dialog.ChapterSelectOptions
import org.skepsun.kototoro.download.ui.dialog.DownloadDialogViewModel
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.parsers.util.format
import org.skepsun.kototoro.settings.storage.DirectoryModel

private enum class SelectedMode {
    WHOLE_MANGA, WHOLE_BRANCH, FIRST_CHAPTERS, UNREAD_CHAPTERS
}

/**
 * A television is 540dp tall at 1080p, and this dialog's stock content is taller than that once
 * "More options" is expanded: the surface then grows past the window, the title row leaves the
 * screen and the rounded top edge is cut. Capping the scrolling body keeps the title and the button
 * row pinned inside the window and leaves the overscan margin the phone layout never needed.
 */
private val DownloadDialogTvBodyMaxHeight = 332.dp

private val DownloadDialogRowShape = RoundedCornerShape(12.dp)

@Composable
fun DownloadDialog(
    mangaList: List<Content>,
    snackbarHostState: SnackbarHostState? = null,
    snackbarHostView: android.view.View? = null,
    onOpenDownloads: (() -> Unit)? = null,
    viewModel: DownloadDialogViewModel = hiltViewModel(key = "download-dialog-${mangaList.hashCode()}"),
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val isTv = LocalUiPresentationConfig.current.isTv
    LaunchedEffect(mangaList) {
        viewModel.initialize(mangaList)
    }

    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        viewModel.onScheduled.collect { event ->
            event?.consume { isStarted ->
                if (snackbarHostState != null) {
                    scope.launch {
                        val msg = if (isStarted) R.string.download_started else R.string.download_added
                        val result = snackbarHostState.showSnackbar(
                            message = context.getString(msg),
                            actionLabel = context.getString(R.string.downloads),
                            withDismissAction = true,
                        )
                        if (result == androidx.compose.material3.SnackbarResult.ActionPerformed) {
                            onOpenDownloads?.invoke()
                        }
                    }
                } else if (snackbarHostView != null) {
                    showDownloadResultSnackbar(
                        snackbarHostView = snackbarHostView,
                        isStarted = isStarted,
                        onOpenDownloads = onOpenDownloads,
                    )
                }
                onDismiss()
            }
        }
    }

    val isOptionsLoading by viewModel.isOptionsLoading.collectAsStateWithLifecycle()
    val chaptersSelectOptions by viewModel.chaptersSelectOptions.collectAsStateWithLifecycle()
    val isVideoContent by viewModel.isVideoContent.collectAsStateWithLifecycle()
    val isVideoQualitiesLoading by viewModel.isVideoQualitiesLoading.collectAsStateWithLifecycle()
    val videoQualities by viewModel.videoQualities.collectAsStateWithLifecycle()
    val videoQualitySizes by viewModel.videoQualitySizes.collectAsStateWithLifecycle()
    val isExternalDownloadAvailable by viewModel.isExternalDownloadAvailable.collectAsStateWithLifecycle()
    val defaultFormat by viewModel.defaultFormat.collectAsStateWithLifecycle()
    val availableDestinations by viewModel.availableDestinations.collectAsStateWithLifecycle()

    var showMoreOptions by remember { mutableStateOf(false) }
    var startNow by remember { mutableStateOf(true) }
    var selectedMode by remember { mutableStateOf(SelectedMode.WHOLE_MANGA) }
    var selectedFormat by remember { mutableStateOf<DownloadFormat?>(null) }
    var selectedDestination by remember { mutableStateOf<DirectoryModel?>(null) }
    var selectedVideoQuality by remember { mutableStateOf<String?>(null) }
    var includeNovelImages by remember { mutableStateOf(viewModel.isDownloadNovelImagesEnabled()) }
    var showDestinationMenu by remember { mutableStateOf(false) }
    var showFormatMenu by remember { mutableStateOf(false) }
    var showVideoQualityMenu by remember { mutableStateOf(false) }
    var showWholeBranchMenu by remember { mutableStateOf(false) }
    var showFirstChaptersMenu by remember { mutableStateOf(false) }
    var showUnreadChaptersMenu by remember { mutableStateOf(false) }

    LaunchedEffect(defaultFormat) {
        selectedFormat = defaultFormat
    }
    LaunchedEffect(availableDestinations) {
        selectedDestination = availableDestinations.firstOrNull { it.isChecked }
            ?: availableDestinations.firstOrNull()
    }
    LaunchedEffect(videoQualities) {
        if (videoQualities != null) viewModel.measureVideoQualities()
    }
    LaunchedEffect(videoQualities, isVideoContent) {
        if (!isVideoContent || selectedVideoQuality !in videoQualities.orEmpty()) {
            selectedVideoQuality = null
        }
    }

    val firstManga = mangaList.firstOrNull()
    // A mixed batch must not label its manga/novel chapters as episodes.
    val onlyVideos = mangaList.isNotEmpty() && mangaList.all { it.looksLikeLocalVideoContent() }
    val contentType = firstManga?.source?.getContentType() ?: ContentType.MANGA
    val displayType = if (onlyVideos) ContentType.VIDEO else contentType
    val countResId = if (onlyVideos) R.plurals.download_episode_count else R.plurals.chapters
    val allUnreadResId = if (onlyVideos) R.string.download_all_unwatched_episodes else R.string.download_option_all_unread

    val downloadInternally: () -> Unit = internal@{
        val chaptersMacro = when (selectedMode) {
            SelectedMode.WHOLE_MANGA -> chaptersSelectOptions.wholeContent
            SelectedMode.WHOLE_BRANCH -> chaptersSelectOptions.wholeBranch ?: return@internal
            SelectedMode.FIRST_CHAPTERS -> chaptersSelectOptions.firstChapters ?: return@internal
            SelectedMode.UNREAD_CHAPTERS -> chaptersSelectOptions.unreadChapters ?: return@internal
        }
        val schedule: (Boolean) -> Unit = { allowMetered ->
            viewModel.confirm(
                startNow = startNow,
                chaptersMacro = chaptersMacro,
                format = selectedFormat,
                destination = selectedDestination,
                allowMetered = allowMetered,
                preferredQuality = selectedVideoQuality,
                includeNovelImages = includeNovelImages,
            )
        }
        val activity = context.findActivity() as? FragmentActivity
        if (activity != null) {
            activity.router.askForDownloadOverMeteredNetwork(schedule)
        } else {
            schedule(true)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(text = stringResource(id = displayType.getSaveTitleResId()))
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (isTv) {
                            Modifier.heightIn(max = DownloadDialogTvBodyMaxHeight)
                        } else {
                            Modifier
                        },
                    )
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = mangaList.joinToStringWithLimit(context, 120) { it.title },
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(bottom = 8.dp)
                )

                // Whole Manga
                SelectableListItem(
                    title = stringResource(id = displayType.getWholeWorkOptionResId()),
                    subtitle = if (chaptersSelectOptions.wholeContent.chaptersCount > 0) {
                        pluralStringResource(id = countResId, count = chaptersSelectOptions.wholeContent.chaptersCount, chaptersSelectOptions.wholeContent.chaptersCount)
                    } else null,
                    selected = selectedMode == SelectedMode.WHOLE_MANGA,
                    onClick = { selectedMode = SelectedMode.WHOLE_MANGA }
                )

                // Whole Branch
                if (chaptersSelectOptions.wholeBranch != null) {
                    val branchOptions = chaptersSelectOptions.wholeBranch!!
                    SelectableDropdownItem(
                        title = stringResource(
                            id = if (onlyVideos) R.string.download_all_branch_episodes else R.string.download_option_all_chapters,
                            branchOptions.selectedBranch ?: stringResource(id = R.string.system_default),
                        ),
                        subtitle = if (branchOptions.chaptersCount > 0) {
                            pluralStringResource(id = countResId, count = branchOptions.chaptersCount, branchOptions.chaptersCount)
                        } else null,
                        selected = selectedMode == SelectedMode.WHOLE_BRANCH,
                        onClick = { selectedMode = SelectedMode.WHOLE_BRANCH },
                        isDropdownExpanded = showWholeBranchMenu,
                        onDismissDropdown = { showWholeBranchMenu = false },
                        onDropdownClick = {
                            val branches = branchOptions.branches.keys.toList()
                            if (branches.size > 1) {
                                selectedMode = SelectedMode.WHOLE_BRANCH
                                showWholeBranchMenu = true
                            }
                        },
                        dropdownContent = {
                            branchOptions.branches.forEach { (branch, count) ->
                                TvDropdownMenuItem(
                                    text = {
                                        Text(
                                            text = buildString {
                                                append(branch ?: context.getString(R.string.system_default))
                                                append(" (")
                                                append(count)
                                                append(")")
                                            },
                                        )
                                    },
                                    onClick = {
                                        viewModel.setSelectedBranch(branch)
                                        selectedMode = SelectedMode.WHOLE_BRANCH
                                        showWholeBranchMenu = false
                                    },
                                )
                            }
                        },
                    )
                }

                // First N Chapters
                if (chaptersSelectOptions.firstChapters != null) {
                    val firstOptions = chaptersSelectOptions.firstChapters!!
                    SelectableDropdownItem(
                        title = if (onlyVideos) {
                            pluralStringResource(
                                R.plurals.download_first_episodes, firstOptions.chaptersCount, firstOptions.chaptersCount,
                            )
                        } else {
                            stringResource(
                                R.string.download_option_first_n_chapters,
                                pluralStringResource(countResId, firstOptions.chaptersCount, firstOptions.chaptersCount),
                            )
                        },
                        subtitle = firstOptions.branch ?: stringResource(id = R.string.system_default),
                        selected = selectedMode == SelectedMode.FIRST_CHAPTERS,
                        onClick = { selectedMode = SelectedMode.FIRST_CHAPTERS },
                        isDropdownExpanded = showFirstChaptersMenu,
                        onDismissDropdown = { showFirstChaptersMenu = false },
                        onDropdownClick = {
                            selectedMode = SelectedMode.FIRST_CHAPTERS
                            showFirstChaptersMenu = true
                        },
                        dropdownContent = {
                            rememberDownloadCountOptions(firstOptions.maxAvailableCount).forEach { count ->
                                TvDropdownMenuItem(
                                    text = {
                                        Text(
                                            text = pluralStringResource(
                                                id = countResId,
                                                count = count,
                                                count,
                                            ),
                                        )
                                    },
                                    onClick = {
                                        viewModel.setFirstChaptersCount(count)
                                        selectedMode = SelectedMode.FIRST_CHAPTERS
                                        showFirstChaptersMenu = false
                                    },
                                )
                            }
                        },
                    )
                }

                // Unread Chapters
                if (chaptersSelectOptions.unreadChapters != null) {
                    val unreadOptions = chaptersSelectOptions.unreadChapters!!
                    val title = if (unreadOptions.chaptersCount == Int.MAX_VALUE) {
                        stringResource(allUnreadResId)
                    } else if (onlyVideos) {
                        pluralStringResource(
                            R.plurals.download_next_unwatched_episodes,
                            unreadOptions.chaptersCount,
                            unreadOptions.chaptersCount,
                        )
                    } else {
                        stringResource(
                            R.string.download_option_next_unread_n_chapters,
                            pluralStringResource(countResId, unreadOptions.chaptersCount, unreadOptions.chaptersCount),
                        )
                    }
                    SelectableDropdownItem(
                        title = title,
                        subtitle = null,
                        selected = selectedMode == SelectedMode.UNREAD_CHAPTERS,
                        onClick = { selectedMode = SelectedMode.UNREAD_CHAPTERS },
                        isDropdownExpanded = showUnreadChaptersMenu,
                        onDismissDropdown = { showUnreadChaptersMenu = false },
                        onDropdownClick = {
                            selectedMode = SelectedMode.UNREAD_CHAPTERS
                            showUnreadChaptersMenu = true
                        },
                        dropdownContent = {
                            rememberDownloadCountOptions(unreadOptions.maxAvailableCount).forEach { count ->
                                TvDropdownMenuItem(
                                    text = {
                                        Text(
                                            text = pluralStringResource(
                                                id = countResId,
                                                count = count,
                                                count,
                                            ),
                                        )
                                    },
                                    onClick = {
                                        viewModel.setUnreadChaptersCount(count)
                                        selectedMode = SelectedMode.UNREAD_CHAPTERS
                                        showUnreadChaptersMenu = false
                                    },
                                )
                            }
                            if (unreadOptions.maxAvailableCount > 0) {
                                TvDropdownMenuItem(
                                    text = { Text(text = stringResource(allUnreadResId)) },
                                    onClick = {
                                        viewModel.setUnreadChaptersCount(Int.MAX_VALUE)
                                        selectedMode = SelectedMode.UNREAD_CHAPTERS
                                        showUnreadChaptersMenu = false
                                    },
                                )
                            }
                        },
                    )
                }

                if (isOptionsLoading) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
                }

                if (mangaList.size == 1) {
                    Row(
                        modifier = Modifier.padding(vertical = if (isTv) 4.dp else 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(painterResource(id = R.drawable.ic_tap), contentDescription = null, modifier = Modifier.padding(end = 8.dp))
                        Text(
                            text = stringResource(
                                id = when {
                                    onlyVideos && isTv -> R.string.download_episode_selection_hint_tv
                                    onlyVideos -> R.string.download_episode_selection_hint
                                    isTv -> R.string.chapter_selection_hint_tv
                                    else -> R.string.chapter_selection_hint
                                },
                            ),
                            style = if (isTv) {
                                MaterialTheme.typography.bodyMedium
                            } else {
                                MaterialTheme.typography.bodySmall
                            },
                        )
                    }
                }

                // Start Switch
                val onStartNowChange: ((Boolean) -> Unit)? = if (isTv) null else ({ startNow = it })
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .tvFocusable(shape = DownloadDialogRowShape, addFocusTarget = false)
                        .then(if (isTv) Modifier.clickable { startNow = !startNow } else Modifier)
                        .padding(vertical = if (isTv) 4.dp else 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(text = stringResource(id = R.string.start_download), modifier = Modifier.weight(1f))
                    Switch(checked = startNow, onCheckedChange = onStartNowChange)
                }

                // Video Quality
                if (isVideoContent) {
                    Text(text = stringResource(id = R.string.video_quality), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 16.dp))
                    SelectableValueCard(
                        value = if (isVideoQualitiesLoading) {
                            stringResource(id = R.string.fetching_video_quality)
                        } else {
                            selectedVideoQuality?.let { videoQualityLabel(it, videoQualitySizes) }
                                ?: stringResource(id = R.string.system_default)
                        },
                        expanded = showVideoQualityMenu,
                        enabled = !isVideoQualitiesLoading,
                        onClick = { showVideoQualityMenu = true },
                        onDismissRequest = { showVideoQualityMenu = false },
                        modifier = Modifier.padding(top = 8.dp),
                    ) {
                        DropdownMenuItem(
                            text = { Text(text = stringResource(id = R.string.system_default)) },
                            onClick = {
                                selectedVideoQuality = null
                                showVideoQualityMenu = false
                            },
                        )
                        videoQualities.orEmpty().forEach { quality ->
                            DropdownMenuItem(
                                text = { Text(text = videoQualityLabel(quality, videoQualitySizes)) },
                                onClick = {
                                    selectedVideoQuality = quality
                                    showVideoQualityMenu = false
                                },
                            )
                        }
                    }
                }

                if (isExternalDownloadAvailable) {
                    Text(
                        text = stringResource(id = R.string.external_download_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }

                if (contentType == ContentType.NOVEL || contentType == ContentType.HENTAI_NOVEL) {
                    val onIncludeNovelImagesChange: ((Boolean) -> Unit)? = if (isTv) null else ({ includeNovelImages = it })
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .tvFocusable(shape = DownloadDialogRowShape, addFocusTarget = false)
                            .then(
                                if (isTv) {
                                    Modifier.clickable { includeNovelImages = !includeNovelImages }
                                } else {
                                    Modifier
                                },
                            )
                            .padding(top = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(id = R.string.download_novel_images),
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                text = stringResource(id = R.string.download_novel_images_summary),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = includeNovelImages,
                            onCheckedChange = onIncludeNovelImagesChange,
                        )
                    }
                }

                // More Options Toggle
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .tvFocusable(shape = DownloadDialogRowShape, addFocusTarget = false)
                        .clickable { showMoreOptions = !showMoreOptions }
                        .padding(vertical = if (isTv) 8.dp else 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(text = stringResource(id = R.string.more_options), modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Icon(
                        imageVector = if (showMoreOptions) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                        contentDescription = null
                    )
                }

                AnimatedVisibility(visible = showMoreOptions) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        // Destinations
                        Text(text = stringResource(id = R.string.destination_directory), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
                        SelectableValueCard(
                            value = selectedDestination?.displayTitle() ?: stringResource(id = R.string.system_default),
                            expanded = showDestinationMenu,
                            enabled = availableDestinations.isNotEmpty(),
                            onClick = { showDestinationMenu = true },
                            onDismissRequest = { showDestinationMenu = false },
                            modifier = Modifier.padding(top = 8.dp),
                        ) {
                            availableDestinations.forEach { destination ->
                                TvDropdownMenuItem(
                                    text = {
                                        DestinationMenuItem(destination = destination)
                                    },
                                    onClick = {
                                        selectedDestination = destination
                                        showDestinationMenu = false
                                    },
                                )
                            }
                        }

                        // Format
                        Text(text = stringResource(id = R.string.preferred_download_format), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 16.dp))
                        val formatLabels = stringArrayResource(id = R.array.download_formats)
                        SelectableValueCard(
                            value = selectedFormat.formatTitle(formatLabels),
                            expanded = showFormatMenu,
                            onClick = { showFormatMenu = true },
                            onDismissRequest = { showFormatMenu = false },
                            modifier = Modifier.padding(top = 8.dp),
                        ) {
                            DownloadFormat.entries.forEach { format ->
                                DropdownMenuItem(
                                    text = { Text(text = format.formatTitle(formatLabels)) },
                                    onClick = {
                                        selectedFormat = format
                                        showFormatMenu = false
                                    },
                                )
                            }
                        }

                        Text(
                            text = stringResource(id = R.string.download_automatic_strategy_summary),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 16.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {
            if (isExternalDownloadAvailable) {
                TextButton(
                    onClick = {
                        val isOpened = ExternalDownloadHelper.open(
                            context, viewModel.externalDownload(selectedVideoQuality), viewModel.externalDownloaderPackage,
                        )
                        if (isOpened) {
                            onDismiss()
                        } else {
                            Toast.makeText(context, R.string.external_download_fallback, Toast.LENGTH_LONG).show()
                            downloadInternally()
                        }
                    },
                    modifier = Modifier.tvFocusable(shape = CircleShape, addFocusTarget = false),
                ) {
                    Text(text = stringResource(id = R.string.external_download))
                }
            }
            Button(
                enabled = !isOptionsLoading,
                modifier = Modifier.tvFocusable(
                    shape = CircleShape,
                    addFocusTarget = false,
                    ringColor = MaterialTheme.colorScheme.onPrimary,
                ),
                onClick = downloadInternally,
            ) {
                Text(text = stringResource(id = R.string.save))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.tvFocusable(shape = CircleShape, addFocusTarget = false),
            ) {
                Text(text = stringResource(id = android.R.string.cancel))
            }
        }
    )
}

@Composable
private fun SelectableValueCard(
    value: String,
    expanded: Boolean,
    onClick: () -> Unit,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    dropdownContent: @Composable ColumnScope.() -> Unit,
) {
    Box(
        modifier = modifier.fillMaxWidth(),
    ) {
        OutlinedCard(
            modifier = Modifier
                .fillMaxWidth()
                .tvFocusable(shape = DownloadDialogRowShape, addFocusTarget = false)
                .clickable(enabled = enabled, onClick = onClick),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = value,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Icon(
                    imageVector = Icons.Default.KeyboardArrowDown,
                    contentDescription = null,
                )
            }
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = onDismissRequest,
            content = dropdownContent,
        )
    }
}

@Composable
private fun SelectableListItem(
    title: String,
    subtitle: String?,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val isTv = LocalUiPresentationConfig.current.isTv
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .tvFocusable(shape = DownloadDialogRowShape, addFocusTarget = false)
            .clickable(onClick = onClick)
            .padding(vertical = if (isTv) 4.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = selected, onClick = if (isTv) null else onClick)
        Spacer(modifier = Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) {
                Text(text = subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun SelectableDropdownItem(
    title: String,
    subtitle: String?,
    selected: Boolean,
    onClick: () -> Unit,
    onDropdownClick: () -> Unit,
    isDropdownExpanded: Boolean = false,
    onDismissDropdown: () -> Unit = {},
    dropdownContent: @Composable ColumnScope.() -> Unit = {},
) {
    val isTv = LocalUiPresentationConfig.current.isTv
    // D-pad traversal never enters the trailing arrow, so on a television the row itself has to open
    // the variant menu: picking "First N chapters" invites picking N right away.
    val onRowClick: () -> Unit = if (isTv) {
        {
            onClick()
            onDropdownClick()
        }
    } else {
        onClick
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .tvFocusable(shape = DownloadDialogRowShape, addFocusTarget = false)
            .clickable(onClick = onRowClick)
            .padding(vertical = if (isTv) 4.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = selected, onClick = if (isTv) null else onClick)
        Spacer(modifier = Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) {
                Text(text = subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Box {
            if (isTv) {
                Icon(
                    painter = painterResource(id = R.drawable.ic_expand_more),
                    contentDescription = null,
                    modifier = Modifier.padding(horizontal = 12.dp),
                )
            } else {
                IconButton(onClick = onDropdownClick, modifier = Modifier.tvIconButtonRing()) {
                    Icon(
                        painter = painterResource(id = R.drawable.ic_expand_more),
                        contentDescription = null,
                    )
                }
            }
            DropdownMenu(
                expanded = isDropdownExpanded,
                onDismissRequest = onDismissDropdown,
                content = dropdownContent,
            )
        }
    }
}

private fun showDownloadResultSnackbar(
    snackbarHostView: android.view.View,
    isStarted: Boolean,
    onOpenDownloads: (() -> Unit)?,
) {
    snackbarHostView.makeSnackbar(
        if (isStarted) R.string.download_started else R.string.download_added,
        Snackbar.LENGTH_LONG,
    ).apply {
        if (onOpenDownloads != null) {
            setAction(R.string.downloads) { onOpenDownloads() }
        }
    }.show()
}

@Composable
private fun DirectoryModel.displayTitle(): String {
    return title ?: stringResource(id = titleRes.takeIf { it != 0 } ?: R.string.system_default)
}

@Composable
private fun DestinationMenuItem(destination: DirectoryModel) {
    Column {
        Text(
            text = destination.displayTitle(),
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        destination.root?.displayPath?.let { path ->
            Text(
                text = path,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun DownloadFormat?.formatTitle(formatLabels: Array<String>): String {
    return formatLabels.getOrNull(this?.ordinal ?: 0) ?: stringResource(id = R.string.system_default)
}

@Composable
private fun rememberDownloadCountOptions(maxAvailableCount: Int): List<Int> {
    return remember(maxAvailableCount) {
        buildList {
            listOf(1, 3, 5, 10, 20, 50).forEach { preset ->
                if (preset in 1 until maxAvailableCount) {
                    add(preset)
                }
            }
            if (maxAvailableCount > 0) {
                add(maxAvailableCount)
            }
        }.distinct()
    }
}

/** A quality option's title, followed by its size once measured ("~" marks an estimate). */
@Composable
private fun videoQualityLabel(quality: String, sizes: Map<String, MeasuredVideoSize?>): String {
    if (quality !in sizes) return quality
    return quality + " · " + (sizes[quality]?.label ?: stringResource(id = R.string.video_download_size_unknown))
}
