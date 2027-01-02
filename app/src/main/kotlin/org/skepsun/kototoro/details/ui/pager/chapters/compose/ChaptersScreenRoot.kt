package org.skepsun.kototoro.details.ui.pager.chapters.compose

import android.view.View
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.draw.clip
import org.skepsun.kototoro.core.ui.BaseComposeActivity
import org.skepsun.kototoro.core.ui.compose.KototoroGlassDialog
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.android.material.snackbar.Snackbar
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.core.model.getContentType
import org.skepsun.kototoro.core.model.getLocalizedTitle
import org.skepsun.kototoro.core.model.isLocal
import org.skepsun.kototoro.core.nav.AppRouter
import org.skepsun.kototoro.core.nav.ReaderIntent
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.observeAsState
import org.skepsun.kototoro.core.prefs.rememberChapterRowActionPrefs
import org.skepsun.kototoro.core.ui.adaptive.TvTextButton
import org.skepsun.kototoro.core.util.ext.findActivity
import org.skepsun.kototoro.core.util.ext.makeSnackbar
import org.skepsun.kototoro.core.util.ext.printStackTraceDebug
import org.skepsun.kototoro.core.util.ext.observeEvent
import org.skepsun.kototoro.download.ui.worker.VideoDownloadSubtitleSelection
import org.skepsun.kototoro.details.ui.DetailsViewModel
import org.skepsun.kototoro.details.ui.model.ChapterListItem
import org.skepsun.kototoro.details.ui.compose.state.DetailsPaneState
import org.skepsun.kototoro.details.ui.pager.ChaptersPagesViewModel
import org.skepsun.kototoro.details.ui.pager.chapters.ChapterGroupsManager
import org.skepsun.kototoro.details.ui.missingChapterTotal
import org.skepsun.kototoro.details.ui.withVolumeHeaders
import org.skepsun.kototoro.local.ui.LocalChaptersRemoveService
import org.skepsun.kototoro.video.data.ExternalDownloadHelper
import org.skepsun.kototoro.video.domain.formatVideoSize
import org.skepsun.kototoro.video.player.MeasuredVideoSize
import org.skepsun.kototoro.parsers.model.ContentChapter
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.reader.translate.compose.RemoteTranslationConsentDialog
import org.skepsun.kototoro.reader.translate.domain.PendingRemoteTranslationConsent
import org.skepsun.kototoro.reader.translate.domain.RemoteTranslationConsentDecision
import org.skepsun.kototoro.reader.translate.domain.evaluateRemoteTranslationConsent
import org.skepsun.kototoro.reader.ui.ReaderNavigationCallback

@Composable
fun ChaptersScreenRoot(
    viewModel: ChaptersPagesViewModel,
    router: AppRouter,
    viewForSnackbar: View,
    lifecycleOwner: LifecycleOwner,
    isScrollEnabled: Boolean = true,
    requestInitialFocus: Boolean = true,
    detailsPaneState: DetailsPaneState? = null,
    handleSelectionBackPressInternally: Boolean = true,
    onSelectionStateChange: (ChapterSelectionUiState?) -> Unit = {},
    dragModifier: Modifier = Modifier,
    settings: AppSettings? = null,
) {
    val context = LocalContext.current
    val isGridView by viewModel.isChaptersInGridView.collectAsStateWithLifecycle()
    val isLoading by viewModel.isLoading.collectAsStateWithLifecycle()
    val quickFilter by viewModel.quickFilter.collectAsStateWithLifecycle(initialValue = emptyList())
    val emptyReason by viewModel.emptyReason.collectAsStateWithLifecycle()
    val chapters by viewModel.chapters.collectAsStateWithLifecycle()
    val selectedBranch by viewModel.selectedBranch.collectAsStateWithLifecycle()
    val contentDetails by viewModel.mangaDetails.collectAsStateWithLifecycle()
    val mergeRepeated by viewModel.isMergeRepeatedChapters.collectAsStateWithLifecycle()
    val activeBranch = remember(quickFilter, contentDetails, mergeRepeated) {
        val sources = contentDetails?.allChapters.orEmpty().asSequence().map { it.source.name }
        chapterRowFilterLabel(
            quickFilter.filter { it.isChecked }.map {
                (it.data as? org.skepsun.kototoro.list.domain.ListFilterOption.Branch)?.titleText
            },
            mergeRepeated, sources,
        )
    }
    val contentType = contentDetails?.toContent()?.source?.getContentType()
    val canTranslateChapters = !EditionProfile.isPure &&
        contentType != ContentType.VIDEO &&
        contentType != ContentType.HENTAI_VIDEO
    // Super resolution upscales page images, so it only applies to downloaded image chapters.
    val isImageContent = canTranslateChapters && contentType != ContentType.NOVEL &&
        contentType != ContentType.HENTAI_NOVEL
    val activeTranslationChapterIds by viewModel.activeTranslationChapterIds.collectAsStateWithLifecycle()
    var srSelection by remember(contentDetails?.id) { mutableStateOf<Set<Long>?>(null) }
    var qualityProbeResult by remember { mutableStateOf<ChaptersPagesViewModel.QualityProbeResult?>(null) }
    var pendingRemoteTranslationConsent by remember { mutableStateOf<PendingRemoteTranslationConsent?>(null) }

    val appContext = context.applicationContext
    val resolvedSettings = settings ?: remember(appContext) { AppSettings(appContext) }
    val rowActions = rememberChapterRowActionPrefs()
    val gridSize by resolvedSettings.observeAsState(AppSettings.KEY_GRID_SIZE_CHAPTERS) { gridSizeChapters }
    val showMissingChapters by resolvedSettings.observeAsState(AppSettings.KEY_MISSING_CHAPTER_INDICATORS) {
        isMissingChapterIndicatorsEnabled
    }

    val gridScale = (gridSize / 100f)

    val chaptersWithHeaders = remember(chapters, showMissingChapters) {
        chapters.withVolumeHeaders(context, showMissingChapters)
    }
    val missingChapterTotal = remember(chaptersWithHeaders) { chaptersWithHeaders.missingChapterTotal() }

    val groupsManager = remember { ChapterGroupsManager() }

    val collapsedChapters = remember(chaptersWithHeaders, groupsManager.collapsedGroups) {
        groupsManager.applyCollapsedState(chaptersWithHeaders)
    }
    val foldableGroupIds = remember(chaptersWithHeaders) {
        groupsManager.foldableGroupIds(chaptersWithHeaders)
    }
    // Folding moves the rows; once the user folds, the list stays put instead of jumping back to the current chapter.
    var hasFolded by remember { mutableStateOf(false) }

    val selectedItemIds = remember { mutableStateListOf<Long>() }
    var hasShownSelectionHint by remember { mutableStateOf(false) }
    val selectedIds = remember(selectedItemIds.toList()) {
        selectedItemIds.toSet()
    }
    val visibleChapterIds = remember(chapters) {
        chapters.mapTo(linkedSetOf()) { it.chapter.id }
    }
    val visibleSelectableIds = remember(collapsedChapters) {
        collapsedChapters
            .filterIsInstance<ChapterListItem>()
            .map { it.chapter.id }
    }
    val initialCurrentChapterId = remember(collapsedChapters) {
        collapsedChapters
            .filterIsInstance<ChapterListItem>()
            .firstOrNull { it.isCurrent }
            ?.chapter
            ?.id
    }
    val selectedItems = remember(chapters, selectedIds) {
        chapters.filter { it.chapter.id in selectedIds }
    }
    val downloadableChapterIds = remember(selectedItems) {
        selectedItems
            .filterNot { it.isDownloaded || it.chapter.source.isLocal }
            .mapTo(linkedSetOf()) { it.chapter.id }
    }
    val deletableChapterIds = remember(selectedItems) {
        selectedItems
            .filter { it.isDownloaded || it.chapter.source.isLocal }
            .mapTo(linkedSetOf()) { it.chapter.id }
    }

    BackHandler(enabled = selectedIds.isNotEmpty() && handleSelectionBackPressInternally) {
        selectedItemIds.clear()
    }

    DisposableEffect(Unit) {
        viewModel.onShowVideoQualityDialog.observeEvent(lifecycleOwner) { result ->
            qualityProbeResult = result
        }
        viewModel.onShowMessage.observeEvent(lifecycleOwner) { messageResId ->
            viewForSnackbar.makeSnackbar(messageResId, Snackbar.LENGTH_LONG).show()
        }
        onDispose {
            onSelectionStateChange(null)
        }
    }

    LaunchedEffect(chapters, quickFilter, selectedBranch) {
        if (chapters.isNotEmpty()) {
            return@LaunchedEffect
        }
        val branches = quickFilter.mapNotNull { chip ->
            (chip.data as? org.skepsun.kototoro.list.domain.ListFilterOption.Branch)?.titleText
        }
        if (branches.isNotEmpty() && selectedBranch !in branches) {
            viewModel.setSelectedBranch(branches.first())
        }
    }
    LaunchedEffect(visibleChapterIds) {
        selectedItemIds.retainAll(visibleChapterIds)
    }
    LaunchedEffect(selectedIds.isNotEmpty()) {
        if (selectedIds.isNotEmpty() && !hasShownSelectionHint) {
            hasShownSelectionHint = true
            try {
                viewForSnackbar.makeSnackbar(R.string.chapter_range_selection_hint, Snackbar.LENGTH_LONG).show()
            } catch (e: IllegalArgumentException) {
                e.printStackTraceDebug()
                Toast.makeText(
                    context,
                    R.string.chapter_range_selection_hint,
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }
    // Videos ask for a quality first; other content asks about metered networks.
    val startDownload: (Set<Long>) -> Unit = remember(router, viewModel) {
        { chapterIds ->
            val manga = viewModel.mangaDetails.value?.toContent()
            val type = manga?.source?.getContentType()
            if (type == ContentType.VIDEO || type == ContentType.HENTAI_VIDEO) {
                viewModel.probeAndDownload(chapterIds)
            } else {
                router.askForDownloadOverMeteredNetwork { allow ->
                    viewModel.download(chapterIds, allow)
                }
            }
        }
    }
    val startTranslation: (Set<Long>, Boolean) -> Unit = remember(
        context,
        isImageContent,
        router,
        resolvedSettings,
        viewModel,
    ) {
        { chapterIds, isRetranslation ->
            val proceed = {
                router.askForDownloadOverMeteredNetwork { allow ->
                    viewModel.translate(chapterIds, allow, isRetranslation)
                }
            }
            val isConfigured = resolvedSettings.readerTranslationApiEndpoint.isNotBlank() ||
                resolvedSettings.readerTranslationOnnxModelId.isNotBlank()
            if (!isConfigured) {
                proceed()
            } else {
                when (
                    val decision = resolvedSettings.evaluateRemoteTranslationConsent(
                        isNovel = !isImageContent,
                        customProviderLabel = context.getString(R.string.ai_api_provider_custom),
                    )
                ) {
                    RemoteTranslationConsentDecision.Allowed -> proceed()
                    is RemoteTranslationConsentDecision.RequiresConsent -> {
                        pendingRemoteTranslationConsent = PendingRemoteTranslationConsent(
                            request = decision.request,
                            onConfirm = proceed,
                        )
                    }
                }
            }
        }
    }
    val handleSelectionAction: (Int) -> Unit = remember(
        startDownload,
        context,
        deletableChapterIds,
        downloadableChapterIds,
        router,
        selectedIds,
        selectedItems,
        selectedItemIds,
        viewForSnackbar,
        viewModel,
    ) {
        { actionId ->
            if (selectedIds.isEmpty()) {
                Unit
            } else {
                val removeBookmarks = selectedItems.isNotEmpty() && selectedItems.all { it.isBookmarked }
                when (actionId) {
                    R.id.action_save -> startDownload(downloadableChapterIds)

                    R.id.action_mark_current -> {
                        if (selectedIds.size == 1) {
                            viewModel.markChapterAsCurrent(selectedIds.first())
                        }
                    }

                    R.id.action_bookmark -> {
                        viewModel.setBookmarksForChapters(selectedIds, removeExisting = removeBookmarks)
                    }

                    R.id.action_delete -> {
                        val manga = viewModel.getContentOrNull()
                        if (manga != null) {
                            LocalChaptersRemoveService.start(context, manga, deletableChapterIds)
                            try {
                                viewForSnackbar.makeSnackbar(
                                    R.string.chapters_will_removed_background,
                                    Snackbar.LENGTH_LONG,
                                ).show()
                            } catch (e: IllegalArgumentException) {
                                e.printStackTraceDebug()
                                Toast.makeText(
                                    context,
                                    R.string.chapters_will_removed_background,
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        }
                    }
                }
                selectedItemIds.clear()
            }
        }
    }
    val selectionState = remember(
        activeTranslationChapterIds,
        canTranslateChapters,
        deletableChapterIds,
        downloadableChapterIds,
        handleSelectionAction,
        isImageContent,
        router,
        selectedIds,
        selectedItems,
        startTranslation,
        viewModel,
        visibleSelectableIds,
    ) {
        if (selectedIds.isEmpty()) {
            null
        } else {
            ChapterSelectionUiState(
                selectedCount = selectedIds.size,
                canSelectAll = selectedIds.size < visibleSelectableIds.size,
                canDownload = downloadableChapterIds.isNotEmpty(),
                canDelete = deletableChapterIds.isNotEmpty(),
                canMarkCurrent = selectedItems.size == 1 && !selectedItems.first().isCurrent,
                canBookmark = selectedItems.isNotEmpty(),
                isBookmarkRemoveAction = selectedItems.isNotEmpty() && selectedItems.all { it.isBookmarked },
                canTranslate = canTranslateChapters && selectedItems.isNotEmpty(),
                canCancelTranslation = !EditionProfile.isPure && activeTranslationChapterIds.isNotEmpty(),
                canPrepareSuperResolution = isImageContent && resolvedSettings.isReaderSuperResolutionEnabled,
                onClearSelection = { selectedItemIds.clear() },
                onSelectAll = {
                    selectedItemIds.clear()
                    selectedItemIds.addAll(visibleSelectableIds)
                },
                onDownload = { handleSelectionAction(R.id.action_save) },
                onDelete = { handleSelectionAction(R.id.action_delete) },
                onMarkCurrent = { handleSelectionAction(R.id.action_mark_current) },
                onBookmark = { handleSelectionAction(R.id.action_bookmark) },
                onTranslate = { startTranslation(selectedIds, false) },
                onCancelTranslation = { viewModel.cancelTranslation() },
                onPrepareSuperResolution = {
                    if (org.skepsun.kototoro.reader.domain.prepared.preparedSrManagementAvailable) {
                        srSelection = selectedIds.toSet()
                    } else {
                        val ids = selectedIds.toSet()
                        if (downloadableChapterIds.isEmpty()) viewModel.prepareSuperResolution(ids, true)
                        else router.askForDownloadOverMeteredNetwork { allow -> viewModel.prepareSuperResolution(ids, allow) }
                        selectedItemIds.clear()
                    }
                },
            )
        }
    }

    SideEffect {
        onSelectionStateChange(selectionState)
    }

    srSelection?.let { ids ->
        val content = contentDetails?.toContent()
        if (content != null) {
            val chosen = remember(chapters, ids) { chapters.filter { it.chapter.id in ids }.map { it.chapter } }
            org.skepsun.kototoro.reader.domain.prepared.PreparedSrSelectionDialog(
                work = content, chapters = chosen,
                onDismiss = { srSelection = null },
                onTemporary = {
                    srSelection = null
                    if (ids.none { it in downloadableChapterIds }) {
                        viewModel.prepareSuperResolution(ids, isMeteredNetworkAllowed = true)
                    } else {
                        router.askForDownloadOverMeteredNetwork { allow -> viewModel.prepareSuperResolution(ids, allow) }
                    }
                    selectedItemIds.clear()
                },
                onPersistent = { eligible ->
                    srSelection = null
                    viewModel.prepareOfflineSuperResolution(eligible)
                    selectedItemIds.clear()
                },
            )
        }
    }

    qualityProbeResult?.let { result ->
        val qualitySizes by viewModel.videoQualitySizes.collectAsStateWithLifecycle()
        val close = {
            qualityProbeResult = null
            viewModel.cancelVideoQualityMeasurement()
        }
        val downloadInternally: (String?, String?) -> Unit = { quality, subtitleSelection ->
            close()
            router.askForDownloadOverMeteredNetwork { allow ->
                viewModel.download(result.snapshot, allow, quality, subtitleSelection)
            }
        }
        VideoQualityDialog(
            result = result,
            sizes = qualitySizes,
            onDismissRequest = close,
            onConfirm = downloadInternally,
            onExternalDownload = { quality, subtitleSelection ->
                val isOpened = ExternalDownloadHelper.open(
                    context, result.externalByQuality?.get(quality), resolvedSettings.externalDownloaderPackage,
                )
                if (isOpened) {
                    close()
                } else {
                    Toast.makeText(context, R.string.external_download_fallback, Toast.LENGTH_LONG).show()
                    downloadInternally(quality, subtitleSelection)
                }
            },
        )
    }

    if (!EditionProfile.isPure) {
        pendingRemoteTranslationConsent?.let { pending ->
            RemoteTranslationConsentDialog(
                request = pending.request,
                onConfirm = {
                    resolvedSettings.recordRemoteTranslationConsent(pending.request.consentKey)
                    pendingRemoteTranslationConsent = null
                    pending.onConfirm()
                },
                onDismiss = {
                    pendingRemoteTranslationConsent = null
                },
            )
        }
    }

        ChaptersScreen(
            requestInitialFocus = requestInitialFocus,
            items = collapsedChapters,
            isGridView = isGridView,
            isScrollEnabled = isScrollEnabled,
            detailsPaneState = detailsPaneState,
            gridScale = gridScale,
            missingChapterTotal = missingChapterTotal,
            selectedItemIds = selectedIds,
            filterChips = quickFilter,
            activeBranch = activeBranch,
            isLoading = isLoading,
        emptyMessageResId = emptyReason?.msgResId,
        initialChapterId = initialCurrentChapterId.takeUnless { hasFolded },
        onItemDownload = if (rowActions.showDownload) {
            { item -> startDownload(setOf(item.chapter.id)) }
        } else {
            null
        },
        showFirstPageThumbnails = rowActions.showThumbnails,
        onItemTranslate = if (canTranslateChapters && rowActions.showTranslate) {
            { item, isRetranslation -> startTranslation(setOf(item.chapter.id), isRetranslation) }
        } else {
            null
        },
        onItemClick = { item ->
            if (selectedIds.isNotEmpty()) {
                if (selectedIds.contains(item.chapter.id)) {
                    selectedItemIds.remove(item.chapter.id)
                } else {
                    selectedItemIds.add(item.chapter.id)
                }
            } else {
                val manga = viewModel.getContentOrNull() ?: return@ChaptersScreen
                val navigationCallback = (context as? ReaderNavigationCallback)
                    ?: (context.findActivity() as? ReaderNavigationCallback)
                if (navigationCallback?.onChapterSelected(item.chapter) == true) {
                    return@ChaptersScreen
                }
                val targetState = org.skepsun.kototoro.reader.ui.ReaderState(item.chapter.id, 0, 0)
                (viewModel as? DetailsViewModel)?.recordDetailsJump(targetState, "detail_chapter")
                router.openReader(
                    ReaderIntent.Builder(context)
                        .manga(manga)
                        .state(targetState)
                        .build()
                )
            }
        },
        onItemLongClick = { item ->
            val range = resolveVisibleSelectionRange(
                visibleChapterIds = visibleSelectableIds,
                selectedIds = selectedIds,
                targetId = item.chapter.id,
            )
            if (range != null) {
                range.forEach { id ->
                    if (!selectedItemIds.contains(id)) {
                        selectedItemIds.add(id)
                    }
                }
            } else if (selectedItemIds.contains(item.chapter.id)) {
                selectedItemIds.remove(item.chapter.id)
            } else {
                selectedItemIds.add(item.chapter.id)
            }
        },
        onHeaderClick = { header ->
            if (header.isCollapsible) {
                hasFolded = true
                groupsManager.toggleGroup(header.groupId)
            }
        },
        allGroupsCollapsed = groupsManager.areAllCollapsed(foldableGroupIds),
        onToggleAllGroups = {
            hasFolded = true
            groupsManager.toggleAll(foldableGroupIds)
        },
        onFilterChipClick = { chip ->
            val branch = chip.data as? org.skepsun.kototoro.list.domain.ListFilterOption.Branch
            if (branch != null) {
                viewModel.setSelectedBranch(branch.titleText)
            }
        },
        onSelectionActionClick = handleSelectionAction,
        onClearSelection = { selectedItemIds.clear() },
        dragModifier = dragModifier,
    )
}

private fun resolveVisibleSelectionRange(
    visibleChapterIds: List<Long>,
    selectedIds: Set<Long>,
    targetId: Long,
): List<Long>? {
    if (selectedIds.size != 2 || targetId in selectedIds) {
        return null
    }
    val endpointIndexes = selectedIds.map { visibleChapterIds.indexOf(it) }
    if (endpointIndexes.any { it == -1 }) {
        return null
    }
    val targetIndex = visibleChapterIds.indexOf(targetId)
    if (targetIndex == -1) {
        return null
    }
    val start = endpointIndexes.minOrNull() ?: return null
    val end = endpointIndexes.maxOrNull() ?: return null
    if (targetIndex !in start..end) {
        return null
    }
    return visibleChapterIds.subList(start, end + 1)
}

/**
 * The download quality picker. In a compose activity it is drawn in the activity's own window so the panel can use the
 * interface style's glass (see [KototoroGlassDialog]); anywhere else it is the plain platform dialog.
 */
@Composable
private fun VideoQualityDialog(
    result: ChaptersPagesViewModel.QualityProbeResult,
    sizes: Map<String, MeasuredVideoSize?>,
    onDismissRequest: () -> Unit,
    onConfirm: (String?, String?) -> Unit,
    onExternalDownload: (String?, String?) -> Unit,
) {
    val activity = LocalContext.current.findActivity() as? BaseComposeActivity
    if (activity == null) {
        VideoQualityAlertDialog(result, sizes, onDismissRequest, onConfirm, onExternalDownload)
        return
    }
    val latestSizes by rememberUpdatedState(sizes)
    val latestDismiss by rememberUpdatedState(onDismissRequest)
    val latestConfirm by rememberUpdatedState(onConfirm)
    val latestExternalDownload by rememberUpdatedState(onExternalDownload)
    DisposableEffect(activity, result) {
        val key = "video-quality-dialog"
        activity.showComposeModal(key) {
            VideoQualityPanel(
                result = result,
                sizes = latestSizes,
                onDismissRequest = { latestDismiss() },
                onConfirm = { quality, subtitles -> latestConfirm(quality, subtitles) },
                onExternalDownload = { quality, subtitles -> latestExternalDownload(quality, subtitles) },
            )
        }
        onDispose { activity.dismissComposeModal(key) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VideoQualityPanel(
    result: ChaptersPagesViewModel.QualityProbeResult,
    sizes: Map<String, MeasuredVideoSize?>,
    onDismissRequest: () -> Unit,
    onConfirm: (String?, String?) -> Unit,
    onExternalDownload: (String?, String?) -> Unit,
) {
    var quality by remember(result) { mutableStateOf<String?>(null) }
    var subtitleSelection by remember(result, quality) { mutableStateOf<String?>(null) }
    KototoroGlassDialog(onDismissRequest = onDismissRequest) {
        Text(
            text = stringResource(if (result.snapshot.size > 1) R.string.video_download_batch else R.string.video_quality),
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        VideoDownloadChoices(
            result, sizes, quality, subtitleSelection, { quality = it }, { subtitleSelection = it },
            modifier = Modifier.padding(top = 16.dp).weight(1f, fill = false),
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
            horizontalArrangement = Arrangement.End,
        ) {
            TvTextButton(onClick = onDismissRequest) { Text(stringResource(android.R.string.cancel)) }
            if (result.externalByQuality != null) {
                TvTextButton(onClick = { onExternalDownload(quality, subtitleSelection) }) {
                    Text(stringResource(R.string.external_download))
                }
            }
            TvTextButton(onClick = { onConfirm(quality, subtitleSelection) }) { Text(stringResource(R.string.download)) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VideoDownloadChoices(
    result: ChaptersPagesViewModel.QualityProbeResult,
    sizes: Map<String, MeasuredVideoSize?>,
    quality: String?,
    subtitleSelection: String?,
    onQualityChange: (String?) -> Unit,
    onSubtitleChange: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val defaultName = stringResource(R.string.system_default)
    val choices = remember(result.qualities) { listOf<String?>(null) + result.qualities }
    val subtitles = result.subtitlesByQuality[quality].orEmpty()
    Column(
        modifier = modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val stream = quality ?: result.defaultQuality
        val measured = stream?.let(sizes::get)
        val summarySize = when {
            stream != null && stream !in sizes -> stringResource(R.string.loading_)
            measured == null -> stringResource(R.string.video_download_size_unknown)
            measured.isEstimated -> stringResource(R.string.video_download_size_estimated, formatVideoSize(measured.bytes))
            else -> formatVideoSize(measured.bytes)
        }
        if (result.snapshot.size > 1) {
            // Cancel the sample probe on dismissal or when the user changes streams.
            LaunchedEffect(result, quality) { result.measureBatchSample?.invoke(quality) }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                BatchSummaryChip(stringResource(R.string.video_download_batch_count, result.snapshot.size))
                BatchSummaryChip(stream?.takeIf(String::isNotBlank) ?: defaultName)
                BatchSummaryChip(stringResource(R.string.video_download_batch_total_unknown))
            }
            if (result.selectedEpisodes.isNotEmpty()) {
                SelectedDownloadEpisodes(result.selectedEpisodes)
            }
            Text(
                text = stringResource(
                    R.string.video_download_batch_sample,
                    result.episodeTitle?.takeIf(String::isNotBlank) ?: stringResource(R.string.video_download_sample),
                    summarySize,
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = stringResource(R.string.video_download_batch_preferences),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            result.episodeTitle?.takeIf(String::isNotBlank)?.let { title ->
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = stringResource(
                    R.string.video_download_episode_summary,
                    (quality ?: result.defaultQuality)?.takeIf(String::isNotEmpty) ?: defaultName,
                    summarySize,
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Column(modifier = Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            choices.forEach { option ->
                VideoQualityOptionCard(
                    label = option ?: defaultName,
                    size = option?.takeIf { result.snapshot.size == 1 && it in sizes }?.let {
                        sizes[it]?.label ?: stringResource(R.string.video_download_size_unknown)
                    },
                    selected = quality == option,
                    onClick = { onQualityChange(option) },
                )
            }
        }
        if (result.externalByQuality != null) {
            Text(
                text = stringResource(R.string.external_download_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (result.snapshot.size > 1 || subtitles.isNotEmpty()) {
            Text(
                text = stringResource(R.string.video_download_external_subtitles),
                style = MaterialTheme.typography.titleSmall,
            )
            Column(modifier = Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                VideoQualityOptionCard(stringResource(R.string.all), null, subtitleSelection == null) {
                    onSubtitleChange(null)
                }
                VideoQualityOptionCard(
                    stringResource(R.string.none), null, subtitleSelection == VideoDownloadSubtitleSelection.NONE,
                ) { onSubtitleChange(VideoDownloadSubtitleSelection.NONE) }
                subtitles.forEach { option ->
                    VideoQualityOptionCard(option.label, null, subtitleSelection == option.key) {
                        onSubtitleChange(option.key)
                    }
                }
            }
        }
    }
}

@Composable
private fun SelectedDownloadEpisodes(episodes: List<ContentChapter>) {
    var expanded by remember(episodes) { mutableStateOf(false) }
    val resources = LocalContext.current.resources
    val shown = if (expanded) episodes else episodes.take(3)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = stringResource(R.string.video_download_selected_episodes),
            style = MaterialTheme.typography.titleSmall,
        )
        shown.forEach { episode ->
            val title = episode.getLocalizedTitle(resources)
            val branch = episode.scanlator?.takeIf(String::isNotBlank)
                ?: episode.branch?.takeIf(String::isNotBlank)
            Text(
                text = if (branch == null) title else "$title · $branch",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (episodes.size > 3) {
            TvTextButton(onClick = { expanded = !expanded }) {
                Text(stringResource(if (expanded) R.string.show_less else R.string.show_more))
            }
        }
    }
}

@Composable
private fun BatchSummaryChip(label: String) {
    Text(
        text = label,
        modifier = Modifier
            .background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSecondaryContainer,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}

/** One quality or server as its own edged card, so the entries read as separate choices. */
@Composable
private fun VideoQualityOptionCard(
    label: String,
    size: String?,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (selected) colors.primary.copy(alpha = 0.14f) else colors.onSurface.copy(alpha = 0.05f))
            .border(
                width = if (selected) 1.5.dp else 1.dp,
                color = if (selected) colors.primary else colors.onSurface.copy(alpha = 0.18f),
                shape = shape,
            )
            .selectable(selected = selected, onClick = onClick, role = Role.RadioButton)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = colors.onSurface,
            modifier = Modifier.padding(start = 12.dp).weight(1f),
        )
        size?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(start = 12.dp),
            )
        }
    }
}

@Composable
private fun VideoQualityAlertDialog(
    result: ChaptersPagesViewModel.QualityProbeResult,
    sizes: Map<String, MeasuredVideoSize?>,
    onDismissRequest: () -> Unit,
    onConfirm: (String?, String?) -> Unit,
    onExternalDownload: (String?, String?) -> Unit,
) {
    var quality by remember(result) { mutableStateOf<String?>(null) }
    var subtitleSelection by remember(result, quality) { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = {
            Text(stringResource(if (result.snapshot.size > 1) R.string.video_download_batch else R.string.video_quality))
        },
        text = {
            VideoDownloadChoices(
                result, sizes, quality, subtitleSelection, { quality = it }, { subtitleSelection = it },
            )
        },
        confirmButton = {
            if (result.externalByQuality != null) {
                TvTextButton(onClick = { onExternalDownload(quality, subtitleSelection) }) {
                    Text(text = stringResource(R.string.external_download))
                }
            }
            TvTextButton(onClick = { onConfirm(quality, subtitleSelection) }) {
                Text(text = stringResource(R.string.download))
            }
        },
        dismissButton = {
            TvTextButton(onClick = onDismissRequest) {
                Text(text = stringResource(android.R.string.cancel))
            }
        },
    )
}
