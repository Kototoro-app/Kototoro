package org.skepsun.kototoro.details.ui.compose

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.model.getContentType
import org.skepsun.kototoro.core.nav.router
import org.skepsun.kototoro.core.nav.AppRouter
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.ui.adaptive.rememberTvTextFieldReadOnlyState
import org.skepsun.kototoro.core.ui.adaptive.tvChipRing
import org.skepsun.kototoro.core.ui.compose.ContentSourceIcon
import org.skepsun.kototoro.core.ui.compose.rememberResolvedSourceTitle
import org.skepsun.kototoro.core.ui.theme.LocalMaterialExpressiveComponentsEnabled
import org.skepsun.kototoro.core.ui.adaptive.tvTabRing
import org.skepsun.kototoro.core.ui.buttons.Button
import org.skepsun.kototoro.core.ui.adaptive.tvTextInputFocusEscape
import org.skepsun.kototoro.details.ui.model.DetailsChapterSourceTab
import org.skepsun.kototoro.details.ui.compose.state.DetailsPaneState
import org.skepsun.kototoro.details.ui.model.toListItem
import org.skepsun.kototoro.details.ui.pager.ChaptersPagesViewModel
import org.skepsun.kototoro.details.ui.pager.bookmarks.BookmarksViewModel
import org.skepsun.kototoro.details.ui.pager.chapters.compose.ChapterSelectionUiState
import org.skepsun.kototoro.details.ui.pager.bookmarks.compose.BookmarksScreenRoot
import org.skepsun.kototoro.details.ui.pager.chapters.compose.ChaptersScreen
import org.skepsun.kototoro.details.ui.pager.chapters.ChapterGroupsManager
import org.skepsun.kototoro.details.ui.pager.chapters.compose.ChaptersScreenRoot
import org.skepsun.kototoro.details.ui.pager.pages.PagesViewModel
import org.skepsun.kototoro.details.ui.pager.pages.compose.PagesScreenRoot
import org.skepsun.kototoro.core.prefs.observeAsState
import org.skepsun.kototoro.details.ui.missingChapterTotal
import org.skepsun.kototoro.details.ui.withVolumeHeaders
import org.skepsun.kototoro.list.ui.model.ListModel
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.reader.ui.PageSaveHelper
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import org.skepsun.kototoro.scrobbling.common.ui.scrobblerIconTint

const val DETAILS_TAB_CHAPTERS = 0
const val DETAILS_TAB_PAGES = 1
const val DETAILS_TAB_BOOKMARKS = 2

private data class DetailsTabSpec(
    val tabId: Int,
    val titleResId: Int,
    val iconResId: Int,
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChaptersPagesTabsContent(
    viewModel: ChaptersPagesViewModel,
    pagesViewModel: PagesViewModel,
    bookmarksViewModel: BookmarksViewModel,
    settings: AppSettings,
    appRouter: AppRouter,
    pageSaveHelper: PageSaveHelper,
    metadataChapterTabs: List<DetailsChapterSourceTab> = emptyList(),
    readingChapterTabs: List<DetailsChapterSourceTab> = emptyList(),
    onSelectMetadataChapterTab: (DetailsChapterSourceTab) -> Unit = {},
    onSelectReadingChapterTab: (DetailsChapterSourceTab) -> Unit = {},
    onChooseReadingSource: (() -> Unit)? = null,
    initialPage: Int = 0,
    selectedTabId: Int? = null,
    showTabStrip: Boolean = true,
    isSheetFullyExpanded: Boolean = true,
    isChapterListScrollEnabled: Boolean = true,
    requestInitialFocus: Boolean = true,
    handleSelectionBackPressInternally: Boolean = true,
    detailsPaneState: DetailsPaneState? = null,
    pageThumbnailAspectRatio: Float = 0.7f,
    chapterQuery: String = "",
    isChapterSearchVisible: Boolean = false,
    onChapterQueryChange: ((String) -> Unit)? = null,
    onChapterSelectionStateChange: (ChapterSelectionUiState?) -> Unit = {},
    onSelectedTabIdChange: ((Int) -> Unit)? = null,
    isMergeRepeatedChapters: Boolean = false,
    dragModifier: Modifier = Modifier,
) {
    val mangaDetails by viewModel.mangaDetails.collectAsStateWithLifecycle()
    val source = mangaDetails?.toContent()?.source
    val contentType = source?.getContentType()
    val emptyReason by viewModel.emptyReason.collectAsStateWithLifecycle()

    val isNovel = contentType == ContentType.NOVEL || contentType == ContentType.HENTAI_NOVEL
    val isVideo = contentType == ContentType.VIDEO || contentType == ContentType.HENTAI_VIDEO

    val isPagesTabEnabled = settings.isPagesTabEnabled && !isNovel && !isVideo
    val isBookmarksTabEnabled = true
    val isDownloadedFilterVisible = mangaDetails?.local != null

    val tabsList = remember(isPagesTabEnabled, isBookmarksTabEnabled, isNovel) {
        buildList {
            add(DetailsTabSpec(tabId = DETAILS_TAB_CHAPTERS, titleResId = R.string.chapters, iconResId = R.drawable.ic_list))
            if (isPagesTabEnabled) {
                add(DetailsTabSpec(tabId = DETAILS_TAB_PAGES, titleResId = R.string.pages, iconResId = R.drawable.ic_grid))
            }
            if (isBookmarksTabEnabled) {
                val titleRes = if (isNovel) R.string.notes else R.string.bookmarks
                add(DetailsTabSpec(tabId = DETAILS_TAB_BOOKMARKS, titleResId = titleRes, iconResId = R.drawable.ic_bookmark))
            }
        }
    }

    val router = appRouter
    val viewForSnackbar = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val coroutineScope = rememberCoroutineScope()

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = Color.Transparent,
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            if (tabsList.isEmpty()) return@Column

            val requestedIndex = selectedTabId?.let { requestedId ->
                tabsList.indexOfFirst { it.tabId == requestedId }.takeIf { it >= 0 }
            }
            val validInitialPage = (requestedIndex ?: initialPage).coerceIn(0, tabsList.lastIndex)
            val pagerState = rememberPagerState(
                initialPage = validInitialPage,
                pageCount = { tabsList.size },
            )
            val safeCurrentPage = pagerState.currentPage.coerceIn(0, tabsList.lastIndex)
            val currentTabId = tabsList[safeCurrentPage].tabId

            LaunchedEffect(tabsList) {
                if (pagerState.currentPage !in tabsList.indices) {
                    pagerState.scrollToPage(safeCurrentPage)
                }
            }

            LaunchedEffect(selectedTabId, tabsList) {
                if (selectedTabId == null) {
                    return@LaunchedEffect
                }
                val targetIndex = tabsList.indexOfFirst { it.tabId == selectedTabId }
                if (targetIndex >= 0 && targetIndex != pagerState.currentPage) {
                    pagerState.scrollToPage(targetIndex)
                }
            }

            // With a caller-owned selection the pager only reports pages the user settles on. Its programmatic scrolls
            // always land on the selection, and the first settled page may be a stale one restored from saved state;
            // reporting either fed the effect above its own result, so a restored pager and the caller's selection
            // rewrote each other every frame and the panel kept flipping between chapters and pages (#633).
            val latestSelectedTabId by rememberUpdatedState(selectedTabId)
            val latestOnSelectedTabIdChange by rememberUpdatedState(onSelectedTabIdChange)
            if (selectedTabId == null) {
                LaunchedEffect(safeCurrentPage, tabsList) {
                    latestOnSelectedTabIdChange?.invoke(tabsList[safeCurrentPage].tabId)
                }
            } else {
                LaunchedEffect(pagerState, tabsList) {
                    snapshotFlow { pagerState.settledPage }.drop(1).collect { page ->
                        val tabId = tabsList.getOrNull(page)?.tabId ?: return@collect
                        if (tabId != latestSelectedTabId) latestOnSelectedTabIdChange?.invoke(tabId)
                    }
                }
            }

            LaunchedEffect(currentTabId) {
                if (currentTabId != DETAILS_TAB_CHAPTERS && chapterQuery.isNotEmpty()) {
                    onChapterQueryChange?.invoke("")
                }
            }

            if (showTabStrip && tabsList.size > 1) {
                DetailsTabsRow(
                    selectedTabIndex = safeCurrentPage,
                    tabs = tabsList,
                    dragModifier = dragModifier,
                    onTabClick = { index ->
                        if (selectedTabId != null) {
                            tabsList.getOrNull(index)?.let { onSelectedTabIdChange?.invoke(it.tabId) }
                        }
                        coroutineScope.launch {
                            pagerState.scrollToPage(index)
                        }
                    },
                )
            }

            ChaptersPagesToolbar(
                currentTabId = currentTabId,
                chapterQuery = chapterQuery,
                onChapterQueryChange = onChapterQueryChange ?: {},
                isChapterSearchVisible = isChapterSearchVisible,
                isSearchVisible = emptyReason == null,
                dragModifier = dragModifier,
            )

            HorizontalPager(
                state = pagerState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) { page ->
                when (tabsList.getOrNull(page)?.tabId ?: return@HorizontalPager) {
                    DETAILS_TAB_CHAPTERS -> DetailsChapterPanels(
                        requestInitialFocus = requestInitialFocus && page == safeCurrentPage,
                        viewModel = viewModel,
                        settings = settings,
                        router = router,
                        viewForSnackbar = viewForSnackbar,
                        lifecycleOwner = lifecycleOwner,
                        metadataChapterTabs = metadataChapterTabs,
                        readingChapterTabs = readingChapterTabs,
                        chapterQuery = chapterQuery,
                        onSelectMetadataChapterTab = onSelectMetadataChapterTab,
                        onSelectReadingChapterTab = onSelectReadingChapterTab,
                        onChooseReadingSource = onChooseReadingSource,
                        contentType = contentType,
                        isScrollEnabled = isChapterListScrollEnabled,
                        detailsPaneState = detailsPaneState,
                        handleSelectionBackPressInternally = handleSelectionBackPressInternally,
                        onChapterSelectionStateChange = onChapterSelectionStateChange,
                        isMergeRepeatedChapters = isMergeRepeatedChapters,
                        dragModifier = dragModifier,
                    )
                    DETAILS_TAB_PAGES -> PagesScreenRoot(
                        activityViewModel = viewModel,
                        router = router,
                        pageSaveHelper = pageSaveHelper,
                        viewForSnackbar = viewForSnackbar,
                        lifecycleOwner = lifecycleOwner,
                        viewModel = pagesViewModel,
                        detailsPaneState = detailsPaneState,
                        isScrollEnabled = isChapterListScrollEnabled,
                        thumbnailAspectRatio = pageThumbnailAspectRatio,
                    )
                    DETAILS_TAB_BOOKMARKS -> BookmarksScreenRoot(
                        activityViewModel = viewModel,
                        router = router,
                        viewModel = bookmarksViewModel,
                        detailsPaneState = detailsPaneState,
                    )
                }
            }
        }
    }
}

internal enum class ChapterPanelMode {
    METADATA,
    READING,
}

internal fun resolveChapterPanelMode(
    chosenModeName: String?,
    hasReadingSource: Boolean,
    hasMetadataSource: Boolean,
): ChapterPanelMode = when {
    !hasMetadataSource -> ChapterPanelMode.READING
    chosenModeName == ChapterPanelMode.METADATA.name -> ChapterPanelMode.METADATA
    chosenModeName == ChapterPanelMode.READING.name || hasReadingSource -> ChapterPanelMode.READING
    else -> ChapterPanelMode.METADATA
}

@Composable
private fun DetailsChapterPanels(
    requestInitialFocus: Boolean,
    viewModel: ChaptersPagesViewModel,
    settings: AppSettings,
    router: AppRouter,
    viewForSnackbar: android.view.View,
    lifecycleOwner: androidx.lifecycle.LifecycleOwner,
    metadataChapterTabs: List<DetailsChapterSourceTab>,
    readingChapterTabs: List<DetailsChapterSourceTab>,
    chapterQuery: String,
    onSelectMetadataChapterTab: (DetailsChapterSourceTab) -> Unit,
    onSelectReadingChapterTab: (DetailsChapterSourceTab) -> Unit,
    onChooseReadingSource: (() -> Unit)?,
    contentType: ContentType?,
    isScrollEnabled: Boolean,
    detailsPaneState: DetailsPaneState? = null,
    handleSelectionBackPressInternally: Boolean,
    onChapterSelectionStateChange: (ChapterSelectionUiState?) -> Unit,
    isMergeRepeatedChapters: Boolean,
    dragModifier: Modifier,
) {
    val hasMetadataSource = metadataChapterTabs.isNotEmpty()
    val availableModes = remember(hasMetadataSource) {
        buildList {
            if (hasMetadataSource) {
                add(ChapterPanelMode.METADATA)
            }
            add(ChapterPanelMode.READING)
        }
    }
    // Save only a user's choice. A pager first measured after metadata arrives must
    // open the same source as one measured while the title is still loading.
    var chosenModeName by rememberSaveable { mutableStateOf<String?>(null) }
    val selectedMode = resolveChapterPanelMode(chosenModeName, readingChapterTabs.isNotEmpty(), hasMetadataSource)
    // Without a reading source the work's own kind decides, which the metadata chapters carry.
    val isPlayback = remember(readingChapterTabs, metadataChapterTabs, contentType) {
        val readingContentType = (readingChapterTabs.firstOrNull { it.isSelected } ?: readingChapterTabs.firstOrNull())
            ?.source?.getContentType()
            ?: (metadataChapterTabs.firstOrNull { it.isSelected } ?: metadataChapterTabs.firstOrNull())
                ?.source?.getContentType()
            ?: contentType
        readingContentType == ContentType.VIDEO || readingContentType == ContentType.HENTAI_VIDEO
    }
    val readingChapterTitleRes = if (isPlayback) R.string.details_playback_episodes else R.string.details_reading_chapters
    // A work opened from a tracking site has metadata chapters but nothing to read them from: its own chapter list
    // is the metadata's again, and none of it opens.
    val hasNoReadingSource = readingChapterTabs.isEmpty() && metadataChapterTabs.isNotEmpty()

    Column(modifier = Modifier.fillMaxSize()) {
        if (availableModes.size > 1) {
            ChapterModeTabsRow(
                availableModes = availableModes,
                selectedMode = selectedMode,
                readingChapterTitleRes = readingChapterTitleRes,
                metadataChapterTitleRes = if (isPlayback) R.string.details_metadata_episodes else R.string.details_metadata_chapters,
                onSelectMode = { chosenModeName = it.name },
                dragModifier = dragModifier,
            )
        }

        when (selectedMode) {
            ChapterPanelMode.METADATA -> MetadataChapterPanel(
                requestInitialFocus = requestInitialFocus,
                tabs = metadataChapterTabs,
                chapterQuery = chapterQuery,
                onSelectTab = onSelectMetadataChapterTab,
                onOpenBrowser = { url -> router.openBrowser(url, null, null) },
                isScrollEnabled = isScrollEnabled,
                dragModifier = dragModifier,
            )

            ChapterPanelMode.READING -> if (hasNoReadingSource) {
                NoReadingSourcePanel(
                    isPlayback = isPlayback,
                    onChooseReadingSource = onChooseReadingSource,
                    dragModifier = dragModifier,
                )
            } else {
                if (readingChapterTabs.size > 1 && !isMergeRepeatedChapters) {
                    ChapterSourceTabsRow(
                        tabs = readingChapterTabs,
                        onSelectTab = onSelectReadingChapterTab,
                        dragModifier = dragModifier,
                    )
                }
                ChaptersScreenRoot(
                    requestInitialFocus = requestInitialFocus,
                    viewModel = viewModel,
                    router = router,
                    viewForSnackbar = viewForSnackbar,
                    lifecycleOwner = lifecycleOwner,
                    isScrollEnabled = isScrollEnabled,
                    detailsPaneState = detailsPaneState,
                    handleSelectionBackPressInternally = handleSelectionBackPressInternally,
                    onSelectionStateChange = onChapterSelectionStateChange,
                    dragModifier = dragModifier,
                    settings = settings,
                )
            }
        }
    }
}

@Composable
private fun NoReadingSourcePanel(
    isPlayback: Boolean,
    onChooseReadingSource: (() -> Unit)?,
    dragModifier: Modifier,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .then(dragModifier)
            .padding(horizontal = 32.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(
                if (isPlayback) R.string.details_no_playback_source_title else R.string.details_no_reading_source_title,
            ),
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
        Text(
            text = stringResource(
                if (isPlayback) R.string.details_no_playback_source_text else R.string.details_no_reading_source_text,
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (onChooseReadingSource != null) {
            Button(
                onClick = onChooseReadingSource,
                modifier = Modifier.padding(top = 8.dp),
            ) {
                Text(
                    stringResource(
                        if (isPlayback) R.string.details_choose_playback_source else R.string.details_choose_reading_source,
                    ),
                )
            }
        }
    }
}

@Composable
private fun DetailsTabsRow(
    selectedTabIndex: Int,
    tabs: List<DetailsTabSpec>,
    onTabClick: (Int) -> Unit,
    dragModifier: Modifier = Modifier,
) {
    val expressive = LocalMaterialExpressiveComponentsEnabled.current
    val shape = RoundedCornerShape(if (expressive) 24.dp else 0.dp)
    val modifier = Modifier
        .fillMaxWidth()
        .then(dragModifier)
        .padding(horizontal = 12.dp, vertical = 8.dp)
        .then(
            if (expressive) {
                Modifier
                    .background(MaterialTheme.colorScheme.surfaceContainerLow, shape)
                    .padding(4.dp)
            } else {
                Modifier
            },
        )
    SecondaryTabRow(
        selectedTabIndex = selectedTabIndex,
        containerColor = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.primary,
        modifier = modifier,
    ) {
        tabs.forEachIndexed { index, tab ->
            Tab(
                modifier = Modifier.tvTabRing(),
                selected = selectedTabIndex == index,
                onClick = { onTabClick(index) },
                icon = {
                    Icon(
                        painter = painterResource(tab.iconResId),
                        contentDescription = stringResource(tab.titleResId),
                    )
                },
            )
        }
    }
}

@Composable
private fun ChapterModeTabsRow(
    availableModes: List<ChapterPanelMode>,
    selectedMode: ChapterPanelMode,
    readingChapterTitleRes: Int,
    metadataChapterTitleRes: Int,
    onSelectMode: (ChapterPanelMode) -> Unit,
    dragModifier: Modifier = Modifier,
) {
    SecondaryTabRow(
        selectedTabIndex = availableModes.indexOf(selectedMode),
        containerColor = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .fillMaxWidth()
            .then(dragModifier)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        availableModes.forEachIndexed { index, mode ->
            Tab(
                modifier = Modifier.tvTabRing(),
                selected = mode == selectedMode,
                onClick = { onSelectMode(mode) },
                text = {
                    Text(
                        stringResource(
                            if (index == 0 && mode == ChapterPanelMode.METADATA) {
                                metadataChapterTitleRes
                            } else if (mode == ChapterPanelMode.READING) {
                                readingChapterTitleRes
                            } else {
                                metadataChapterTitleRes
                            },
                        ),
                    )
                },
            )
        }
    }
}

@Composable
private fun MetadataChapterPanel(
    requestInitialFocus: Boolean,
    tabs: List<DetailsChapterSourceTab>,
    chapterQuery: String,
    onSelectTab: (DetailsChapterSourceTab) -> Unit,
    onOpenBrowser: (String) -> Unit,
    isScrollEnabled: Boolean,
    dragModifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val viewModel = remember { mutableStateOf<org.skepsun.kototoro.parsers.model.ContentChapter?>(null) }
    val selectedTab = tabs.firstOrNull { it.isSelected } ?: tabs.firstOrNull()
    val chapters = selectedTab?.chapters.orEmpty()
    val isGridView = false
    val filteredChapters = remember(chapters, chapterQuery) {
        if (chapterQuery.isBlank()) {
            chapters
        } else {
            chapters.filter { chapter ->
                chapter.title?.contains(chapterQuery, ignoreCase = true) == true ||
                    chapter.numberString()?.contains(chapterQuery, ignoreCase = true) == true ||
                    chapter.url.contains(chapterQuery, ignoreCase = true)
            }
        }
    }
    val appSettings = remember(context) { org.skepsun.kototoro.core.prefs.AppSettings(context.applicationContext) }
    val showMissingChapters by appSettings.observeAsState(
        org.skepsun.kototoro.core.prefs.AppSettings.KEY_MISSING_CHAPTER_INDICATORS,
    ) { isMissingChapterIndicatorsEnabled }
    val items = remember(filteredChapters, context, showMissingChapters) {
        filteredChapters.map {
            it.toListItem(
                isCurrent = false,
                isUnread = true,
                isNew = false,
                isDownloaded = false,
                isBookmarked = false,
                isGrid = isGridView,
            )
        }.withVolumeHeaders(context, showMissingChapters)
    }
    val missingChapterTotal = remember(items) { items.missingChapterTotal() }
    val groupsManager = remember { ChapterGroupsManager() }
    val visibleItems = remember(items, groupsManager.collapsedGroups) { groupsManager.applyCollapsedState(items) }
    val foldableGroupIds = remember(items) { groupsManager.foldableGroupIds(items) }

    Column(modifier = Modifier.fillMaxSize()) {
        if (tabs.size > 1) {
            ChapterSourceTabsRow(
                tabs = tabs,
                onSelectTab = onSelectTab,
                dragModifier = dragModifier,
            )
        }
        ChaptersScreen(
            requestInitialFocus = requestInitialFocus,
            items = visibleItems,
            missingChapterTotal = missingChapterTotal,
            isGridView = isGridView,
            isScrollEnabled = isScrollEnabled,
            gridScale = 1.0f,
            selectedItemIds = emptySet(),
            filterChips = emptyList(),
            isLoading = false,
            emptyMessageResId = R.string.no_chapters,
            initialChapterId = null,
            onItemClick = { viewModel.value = it.chapter },
            onItemLongClick = {},
            onHeaderClick = { header -> if (header.isCollapsible) groupsManager.toggleGroup(header.groupId) },
            allGroupsCollapsed = groupsManager.areAllCollapsed(foldableGroupIds),
            onToggleAllGroups = { groupsManager.toggleAll(foldableGroupIds) },
            onFilterChipClick = {},
            onSelectionActionClick = {},
            onClearSelection = {},
        )
    }

    viewModel.value?.let { chapter ->
        MetadataChapterDialog(
            chapter = chapter,
            sourceTab = selectedTab,
            onDismissRequest = { viewModel.value = null },
            onOpenBrowser = {
                viewModel.value = null
                onOpenBrowser(chapter.url)
            },
        )
    }
}

@Composable
private fun ChapterSourceTabsRow(
    tabs: List<DetailsChapterSourceTab>,
    onSelectTab: (DetailsChapterSourceTab) -> Unit,
    dragModifier: Modifier = Modifier,
) {
    val expressive = LocalMaterialExpressiveComponentsEnabled.current
    LazyRow(
        modifier = dragModifier.fillMaxWidth(),
        contentPadding = PaddingValues(
            horizontal = if (expressive) 12.dp else 16.dp,
            vertical = if (expressive) 8.dp else 10.dp,
        ),
        horizontalArrangement = Arrangement.spacedBy(if (expressive) 6.dp else 8.dp),
    ) {
        items(tabs, key = { it.key }) { tab ->
            val labelText = when {
                tab.trackingService != null -> stringResource(tab.trackingService.titleResId)
                tab.source != null -> rememberResolvedSourceTitle(tab.source)
                else -> tab.key
            }
            FilterChip(
                selected = tab.isSelected,
                onClick = { onSelectTab(tab) },
                shape = RoundedCornerShape(if (expressive) 18.dp else 8.dp),
                colors = if (expressive) {
                    FilterChipDefaults.filterChipColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                        labelColor = MaterialTheme.colorScheme.onSurface,
                        selectedLabelColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        iconColor = MaterialTheme.colorScheme.onSurface,
                        selectedLeadingIconColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                } else {
                    FilterChipDefaults.filterChipColors()
                },
                label = {
                    Text(text = labelText)
                },
                leadingIcon = {
                    when {
                        tab.trackingService != null -> {
                            Icon(
                                painter = painterResource(tab.trackingService.iconResId),
                                contentDescription = null,
                                tint = scrobblerIconTint(tab.trackingService.iconResId),
                                modifier = Modifier.size(24.dp),
                            )
                        }

                        tab.source != null -> {
                            ContentSourceIcon(
                                source = tab.source,
                                modifier = Modifier.size(18.dp),
                                styleResId = R.style.FaviconDrawable_Chip,
                            )
                        }
                    }
                },
                modifier = Modifier.tvChipRing(RoundedCornerShape(if (expressive) 18.dp else 8.dp)),
            )
        }
    }
}

@Composable
private fun MetadataChapterDialog(
    chapter: org.skepsun.kototoro.parsers.model.ContentChapter,
    sourceTab: DetailsChapterSourceTab?,
    onDismissRequest: () -> Unit,
    onOpenBrowser: () -> Unit,
) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismissRequest,
        title = {
            Text(chapter.title ?: stringResource(R.string.chapters))
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                sourceTab?.trackingService?.let { service ->
                    Text(
                        text = stringResource(R.string.details_metadata_source_label, stringResource(service.titleResId)),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                chapter.numberString()?.let { number ->
                    Text(
                        text = stringResource(R.string.details_chapter_number_label, number),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                Text(
                    text = stringResource(R.string.details_metadata_chapter_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (chapter.url.isNotBlank()) {
                    Text(
                        text = chapter.url,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        },
        confirmButton = {
            if (chapter.url.isNotBlank()) {
                org.skepsun.kototoro.core.ui.buttons.TextButton(onClick = onOpenBrowser) {
                    Icon(
                        painter = painterResource(R.drawable.ic_open_external),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.open_in_browser))
                }
            }
        },
        dismissButton = {
            org.skepsun.kototoro.core.ui.buttons.TextButton(onClick = onDismissRequest) {
                Text(stringResource(android.R.string.cancel))
            }
        },
    )
}

@Composable
private fun ChaptersPagesToolbar(
    currentTabId: Int,
    chapterQuery: String,
    onChapterQueryChange: (String) -> Unit,
    isChapterSearchVisible: Boolean,
    isSearchVisible: Boolean,
    dragModifier: Modifier = Modifier,
) {
    Column(modifier = dragModifier.fillMaxWidth()) {
        if (currentTabId == DETAILS_TAB_CHAPTERS && isSearchVisible && isChapterSearchVisible) {
            // A focused editable field raises the keyboard by itself, and while the IME is open it owns
            // the D-pad: the escape below never ran, so down did nothing and the filtered list stayed
            // out of reach. Hold the field read-only until the centre key asks to type - up/down then
            // always move (to the toolbar above, to the chapters below) and the keyboard becomes
            // something the viewer asked for instead of something that greeted them.
            val tvEditing = rememberTvTextFieldReadOnlyState()
            OutlinedTextField(
                value = chapterQuery,
                onValueChange = onChapterQueryChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .then(tvEditing.fieldModifier)
                    // A text field keeps the arrow keys for the caret, so on a TV the list below was
                    // only reachable by pressing back out of the whole panel.
                    .tvTextInputFocusEscape(),
                readOnly = tvEditing.isReadOnly,
                singleLine = true,
                label = { Text(stringResource(R.string.search_chapters)) },
            )
        }
        if (currentTabId != DETAILS_TAB_CHAPTERS || (isSearchVisible && isChapterSearchVisible)) {
            HorizontalDivider()
        }
    }
}
