package org.skepsun.kototoro.details.ui.compose


import org.skepsun.kototoro.core.ui.buttons.IconButton
import org.skepsun.kototoro.core.ui.chapters.ChapterGridSizeRange
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.anchoredDraggable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import org.skepsun.kototoro.core.ui.adaptive.tvFocusable
import org.skepsun.kototoro.core.ui.adaptive.tvIconButtonRing
import org.skepsun.kototoro.core.ui.adaptive.tvSliderDpad
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState

import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.prefs.InterfaceStyle
import org.skepsun.kototoro.core.prefs.rememberChapterRowActionPrefs
import org.skepsun.kototoro.core.ui.compose.KototoroMotion
import org.skepsun.kototoro.core.ui.compose.KototoroSlider
import org.skepsun.kototoro.core.ui.compose.rememberSafePainter
import org.skepsun.kototoro.core.ui.adaptive.LocalUiPresentationConfig
import org.skepsun.kototoro.core.ui.glass.rememberGlassPrefsOrFallback
import org.skepsun.kototoro.core.ui.theme.LocalInterfaceStyle
import org.skepsun.kototoro.details.ui.model.ContentBranch
import org.skepsun.kototoro.details.ui.model.HistoryInfo
import org.skepsun.kototoro.details.ui.compose.state.CompactDetailsPaneAnchor
import org.skepsun.kototoro.details.ui.compose.state.rememberDetailsPaneFlingBehavior
import org.skepsun.kototoro.details.ui.compose.state.DetailsPaneTopBarMode
import org.skepsun.kototoro.details.ui.compose.state.DetailsPaneState
import org.skepsun.kototoro.details.ui.pager.chapters.compose.ChapterSelectionUiState
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.model.ContentTag
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.main.ui.compose.GlassDropdownMenu
import org.skepsun.kototoro.main.ui.compose.CompactDropdownMenuItem
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService

private val DockActionButtonSize = 42.dp

@Composable
internal fun DetailsPaneActionsRow(
    modifier: Modifier = Modifier,
    detailsPaneState: DetailsPaneState,
    isModernDockEnabled: Boolean,
    isModernDockCompact: Boolean,
    selectedTabId: Int,
    isSheetFullyExpanded: Boolean,
    sheetExpansionProgress: Float,
    isChapterSearchAvailable: Boolean,
    isChaptersReversed: Boolean,
    isChaptersInGridView: Boolean,
    isHideReadChapters: Boolean,
    isKeepReadChaptersDimmed: Boolean,
    isMergeRepeatedChapters: Boolean,
    showMergeRepeatedChapters: Boolean,
    isDownloadedOnly: Boolean,
    isDownloadedFilterVisible: Boolean,
    pageGridSizeValue: Float,
    chapterGridSizeValue: Float,
    pageThumbnailAspectRatio: Float,
    isPageThumbnailsFitPreview: Boolean,
    onChapterSearchToggle: () -> Unit,
    onToggleChaptersReversed: () -> Unit,
    onToggleChaptersGrid: () -> Unit,
    onToggleHideReadChapters: () -> Unit,
    onToggleKeepReadChaptersDimmed: () -> Unit,
    onToggleMergeRepeatedChapters: () -> Unit,
    onToggleDownloadedOnly: () -> Unit,
    onPageGridSizeChange: (Float) -> Unit,
    onChapterGridSizeChange: (Float) -> Unit,
    onPageThumbnailAspectRatioChange: (Float) -> Unit,
    onTogglePageThumbnailsFitPreview: () -> Unit,
    showCollapsedHandle: Boolean,
    handleTopInset: androidx.compose.ui.unit.Dp,
    contentType: ContentType?,
    historyInfo: HistoryInfo,
    branches: List<ContentBranch>,
    isLoading: Boolean,
    hidePrimaryReadDock: Boolean = false,
    onActionClick: (DetailsAction) -> Unit,
) {
    val isChapterSearchVisible = detailsPaneState.isChapterSearchVisible
    val chapterSelectionState = detailsPaneState.chapterSelectionState
    val paneOpacityProgress = easedOpacityProgress(sheetExpansionProgress)
    val isVideo = contentType == ContentType.VIDEO || contentType == ContentType.HENTAI_VIDEO
    val showPagesTab = !isVideo && contentType != ContentType.NOVEL && contentType != ContentType.HENTAI_NOVEL
    val showBookmarksTab = true
    val compactModernDock = isModernDockEnabled && isModernDockCompact
    val showAllDockTabs = !compactModernDock
    val modernDragHandleRevealProgress = modernDockDragHandleRevealProgress(
        isModernDockEnabled = isModernDockEnabled,
        paneOpacityProgress = paneOpacityProgress,
    )
    val paneFlingBehavior = rememberDetailsPaneFlingBehavior(detailsPaneState)
    val shouldShowPaneDragHandle = showCollapsedHandle && modernDragHandleRevealProgress > 0.01f
    val dragHandleAlpha by animateFloatAsState(
        targetValue = if (
            isModernDockEnabled && detailsPaneState.anchor == CompactDetailsPaneAnchor.Collapsed
        ) {
            0f
        } else {
            lerpFloat(0.68f, 1f, paneOpacityProgress) * modernDragHandleRevealProgress
        },
        animationSpec = KototoroMotion.fadeDefault(),
        label = "detailsPaneDragHandleAlpha",
    )
    val dockItemEnter = fadeIn(KototoroMotion.fadeDefault()) + expandHorizontally(
        animationSpec = tween(ModernDetailsDockAnimationDurationMillis, easing = FastOutSlowInEasing),
        expandFrom = Alignment.Start,
    )
    val dockItemExit = fadeOut(KototoroMotion.fadeFast()) + shrinkHorizontally(
        animationSpec = KototoroMotion.tweenEaseOut(320),
        shrinkTowards = Alignment.Start,
    )
    val modernDockDragModifier = if (isModernDockEnabled) {
        Modifier.anchoredDraggable(
            state = detailsPaneState.anchoredState,
            orientation = Orientation.Vertical,
            enabled = detailsPaneState.isPaneTopBarDragEnabled,
            flingBehavior = paneFlingBehavior,
        )
    } else {
        Modifier
    }

    LaunchedEffect(selectedTabId, isSheetFullyExpanded) {
        detailsPaneState.syncTopBarContext(
            selectedTabId = selectedTabId,
            chaptersTabId = DETAILS_TAB_CHAPTERS,
            isSheetFullyExpanded = isSheetFullyExpanded,
        )
    }
    val topBarMode = detailsPaneState.topBarMode(
        selectedTabId = selectedTabId,
        chaptersTabId = DETAILS_TAB_CHAPTERS,
        isCompactLayout = showCollapsedHandle,
    )

    Column(
        modifier = Modifier
            .then(modifier)
            .fillMaxWidth()
            .then(
                if (isModernDockEnabled) {
                    Modifier
                } else {
                    Modifier.anchoredDraggable(
                        state = detailsPaneState.anchoredState,
                        orientation = Orientation.Vertical,
                        enabled = detailsPaneState.isPaneTopBarDragEnabled,
                        flingBehavior = paneFlingBehavior,
                    )
                },
            )
            .padding(
                start = DetailsDockContentHorizontalPadding,
                end = DetailsDockContentHorizontalPadding,
                top = if (showCollapsedHandle) {
                    modernDockActionsTopPadding(
                        handleTopInset = handleTopInset,
                        handleRevealProgress = modernDragHandleRevealProgress,
                    )
                } else {
                    7.dp
                },
                bottom = 2.dp,
            ),
        verticalArrangement = Arrangement.spacedBy(
            if (showCollapsedHandle) {
                modernDockDragHandleGap(modernDragHandleRevealProgress)
            } else {
                4.dp
            },
        ),
        horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
    ) {
        if (shouldShowPaneDragHandle) {
            Box(
                modifier = Modifier
                    .height(modernDockDragHandleHeight(modernDragHandleRevealProgress))
                    .then(
                        if (isModernDockEnabled) {
                            Modifier
                                .width(64.dp)
                                .then(
                                    if (detailsPaneState.anchor == CompactDetailsPaneAnchor.Collapsed) {
                                        Modifier
                                    } else {
                                        Modifier.clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null,
                                        ) {
                                            detailsPaneState.animateTo(
                                                when (detailsPaneState.anchor) {
                                                    CompactDetailsPaneAnchor.Collapsed -> CompactDetailsPaneAnchor.Hovered
                                                    CompactDetailsPaneAnchor.Hovered -> CompactDetailsPaneAnchor.Full
                                                    CompactDetailsPaneAnchor.Full -> CompactDetailsPaneAnchor.Collapsed
                                                },
                                            )
                                        }
                                    },
                                )
                                .anchoredDraggable(
                                    state = detailsPaneState.anchoredState,
                                    orientation = Orientation.Vertical,
                                    enabled = detailsPaneState.isPaneTopBarDragEnabled,
                                    flingBehavior = paneFlingBehavior,
                                )
                        } else {
                            Modifier.fillMaxWidth()
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                DetailsPaneDragHandle(
                    modifier = Modifier
                        .alpha(dragHandleAlpha),
                )
            }
        }
        when (topBarMode) {
            DetailsPaneTopBarMode.ChapterSelection -> {
                ChapterSelectionTopBar(
                    state = chapterSelectionState ?: return@Column,
                    modernStyle = isModernDockEnabled,
                    modifier = Modifier.fillMaxWidth(),
                )
                return@Column
            }

            DetailsPaneTopBarMode.GridSizeControls -> {
                // The chapter grid has its own size and no thumbnail shape; pages keep both.
                val isChaptersTab = selectedTabId == DETAILS_TAB_CHAPTERS
                PageGridSizeControlsRow(
                    sizeValue = if (isChaptersTab) chapterGridSizeValue else pageGridSizeValue,
                    aspectRatio = pageThumbnailAspectRatio,
                    showAspectRatio = !isChaptersTab,
                    sizeRange = if (isChaptersTab) ChapterGridSizeRange else PageGridSizeRange,
                    onSizeValueChange = if (isChaptersTab) onChapterGridSizeChange else onPageGridSizeChange,
                    onAspectRatioChange = onPageThumbnailAspectRatioChange,
                    onBackClick = detailsPaneState::hideGridSizeControls,
                    modifier = Modifier.fillMaxWidth(),
                )
                return@Column
            }

            else -> Unit
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (LocalUiPresentationConfig.current.isTv) {
                        Modifier.focusGroup()
                    } else if (isModernDockEnabled) {
                        Modifier
                    } else {
                        Modifier.clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {},
                        )
                    },
                ),
        ) {
            BoxWithConstraints(
                modifier = Modifier.fillMaxWidth(),
            ) {
                val visibleDockTabCount = 1 +
                    (if (showPagesTab) 1 else 0) +
                    (if (showBookmarksTab) 1 else 0)
                val tabsDockPadding = if (isModernDockEnabled) 10.dp else 4.dp
                val dockGap = if (isModernDockEnabled) 8.dp else 4.dp
                val tabButtonWidth = if (isModernDockEnabled) ModernDetailsDockTabButtonWidth else 52.dp
                val tabSpacing = if (isModernDockEnabled) ModernDetailsDockTabSpacing else 0.dp
                val expandedTabsDockWidth = tabsDockPadding +
                    (tabButtonWidth * visibleDockTabCount) +
                    (tabSpacing * (visibleDockTabCount - 1))
                val isDualPaneChapterTools = !showCollapsedHandle &&
                    topBarMode == DetailsPaneTopBarMode.ExpandedChapterTools
                val minimumTabsDockWidth = tabsDockPadding + tabButtonWidth
                val desiredTabsDockWidth = if (showAllDockTabs) {
                    expandedTabsDockWidth
                } else {
                    minimumTabsDockWidth
                }
                val isExpandedToolsMode = isModernDockEnabled &&
                    (topBarMode == DetailsPaneTopBarMode.ExpandedChapterTools ||
                        topBarMode == DetailsPaneTopBarMode.ExpandedGridTools)
                val hideCollapsedReadDock = hidePrimaryReadDock && !isExpandedToolsMode && !isDualPaneChapterTools
                val primaryDockMinWidth = when {
                    hideCollapsedReadDock -> 0.dp
                    isDualPaneChapterTools -> DualPaneDetailsPrimaryDockMinWidth
                    else -> ModernDetailsDockCompactPrimaryWidth
                }
                val effectiveDockGap = if (hideCollapsedReadDock) 0.dp else dockGap
                val tabsDockTargetWidth = desiredTabsDockWidth.coerceAtMost(
                    (maxWidth - primaryDockMinWidth - effectiveDockGap).coerceAtLeast(minimumTabsDockWidth),
                )
                val tabsDockWidth by animateDpAsState(
                    targetValue = tabsDockTargetWidth,
                    animationSpec = tween(
                        durationMillis = ModernDetailsDockAnimationDurationMillis,
                        easing = FastOutSlowInEasing,
                    ),
                    label = "detailsTabsDockWidth",
                )
                val expandedPrimaryDockWidth = (maxWidth - tabsDockTargetWidth - effectiveDockGap).coerceAtLeast(0.dp)
                val primaryDockWidth by animateDpAsState(
                    targetValue = when {
                        hideCollapsedReadDock -> 0.dp
                        compactModernDock -> ModernDetailsDockCompactPrimaryWidth
                        isModernDockEnabled &&
                            topBarMode == DetailsPaneTopBarMode.ExpandedChapterTools &&
                            !isDualPaneChapterTools -> {
                            ModernDetailsDockToolsWidth
                        }
                        isModernDockEnabled && topBarMode == DetailsPaneTopBarMode.ExpandedGridTools -> {
                            ModernDetailsDockToolsWidth
                        }
                        else -> expandedPrimaryDockWidth
                    },
                    animationSpec = tween(
                        durationMillis = ModernDetailsDockAnimationDurationMillis,
                        easing = FastOutSlowInEasing,
                    ),
                    label = "detailsPrimaryDockWidth",
                )
                val tabsScrollState = rememberScrollState()
                val selectedDockTabIndex = when (selectedTabId) {
                    DETAILS_TAB_PAGES -> if (showPagesTab) 1 else 0
                    DETAILS_TAB_BOOKMARKS -> visibleDockTabCount - 1
                    else -> 0
                }
                val tabScrollStepPx = with(LocalDensity.current) {
                    // Collapsed tabs have no spacing, so scrolling must use the same button step.
                    (tabButtonWidth + if (showAllDockTabs) tabSpacing else 0.dp).roundToPx()
                }
                LaunchedEffect(selectedDockTabIndex, tabsScrollState.maxValue, tabScrollStepPx) {
                    tabsScrollState.animateScrollTo(
                        (selectedDockTabIndex * tabScrollStepPx).coerceAtMost(tabsScrollState.maxValue),
                    )
                }

                DetailsDockContainer(
                    modernStyle = isModernDockEnabled,
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .then(modernDockDragModifier)
                        .width(tabsDockWidth),
                ) {
                    Row(
                        modifier = Modifier
                            .horizontalScroll(tabsScrollState)
                            .padding(
                                horizontal = if (isModernDockEnabled) 5.dp else 2.dp,
                                vertical = if (isModernDockEnabled) 5.dp else 0.dp,
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AnimatedVisibility(
                            visible = true,
                            enter = dockItemEnter,
                            exit = dockItemExit,
                        ) {
                            DetailsDockActionButton(
                                iconRes = R.drawable.ic_list,
                                contentDescription = stringResource(R.string.chapters),
                                isSelected = selectedTabId == DETAILS_TAB_CHAPTERS,
                                modernStyle = isModernDockEnabled,
                                spacingAfter = if (isModernDockEnabled && showAllDockTabs && (showPagesTab || showBookmarksTab)) {
                                    2.dp
                                } else {
                                    0.dp
                                },
                                onClick = { onActionClick(DetailsAction.ToggleList) },
                            )
                        }
                        AnimatedVisibility(
                            visible = showPagesTab,
                            enter = dockItemEnter,
                            exit = dockItemExit,
                        ) {
                            DetailsDockActionButton(
                                iconRes = R.drawable.ic_grid,
                                contentDescription = stringResource(R.string.pages),
                                isSelected = selectedTabId == DETAILS_TAB_PAGES,
                                modernStyle = isModernDockEnabled,
                                spacingAfter = if (isModernDockEnabled && showAllDockTabs && showBookmarksTab) {
                                    2.dp
                                } else {
                                    0.dp
                                },
                                onClick = { onActionClick(DetailsAction.ToggleGrid) },
                            )
                        }
                        AnimatedVisibility(
                            visible = showBookmarksTab,
                            enter = dockItemEnter,
                            exit = dockItemExit,
                        ) {
                            DetailsDockActionButton(
                                iconRes = R.drawable.ic_bookmark,
                                contentDescription = stringResource(R.string.bookmarks),
                                isSelected = selectedTabId == DETAILS_TAB_BOOKMARKS,
                                modernStyle = isModernDockEnabled,
                                spacingAfter = 0.dp,
                                onClick = { onActionClick(DetailsAction.ToggleBookmarkView) },
                            )
                        }
                    }
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .then(modernDockDragModifier)
                        .width(primaryDockWidth),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        when (topBarMode) {
                            DetailsPaneTopBarMode.ExpandedChapterTools -> {
                                if (showCollapsedHandle) {
                                    ExpandedPaneUtilityDock(
                                        modifier = Modifier.weight(1f),
                                        modernStyle = isModernDockEnabled,
                                        sheetExpansionProgress = paneOpacityProgress,
                                        isSearchEnabled = isChapterSearchAvailable,
                                        isSearchActive = isChapterSearchVisible,
                                        isChaptersReversed = isChaptersReversed,
                                        isChaptersInGridView = isChaptersInGridView,
                                        isHideReadChapters = isHideReadChapters,
                                        isKeepReadChaptersDimmed = isKeepReadChaptersDimmed,
                                        isVideo = isVideo,
                                        isMergeRepeatedChapters = isMergeRepeatedChapters,
                                        showMergeRepeatedChapters = showMergeRepeatedChapters,
                                        isDownloadedOnly = isDownloadedOnly,
                                        isDownloadedFilterVisible = isDownloadedFilterVisible,
                                        onSearchClick = onChapterSearchToggle,
                                        onToggleChaptersReversed = onToggleChaptersReversed,
                                        onToggleChaptersGrid = onToggleChaptersGrid,
                                        onToggleHideReadChapters = onToggleHideReadChapters,
                                        onToggleKeepReadChaptersDimmed = onToggleKeepReadChaptersDimmed,
                                        onToggleMergeRepeatedChapters = onToggleMergeRepeatedChapters,
                                        onToggleDownloadedOnly = onToggleDownloadedOnly,
                                        onShowGridSizeControls = detailsPaneState::showGridSizeControls,
                                    )
                                } else {
                                    ReadDock(
                                        modifier = Modifier.weight(1f),
                                        modernStyle = isModernDockEnabled,
                                        compact = compactModernDock,
                                        readLabel = resolveReadActionLabel(
                                            contentType = contentType,
                                            historyInfo = historyInfo,
                                            isLoading = isLoading,
                                        ),
                                        contentType = contentType,
                                        branches = branches,
                                        historyInfo = historyInfo,
                                        isDownloadAvailable = historyInfo.canDownload,
                                        isEnabled = !isLoading && historyInfo.isValid,
                                        isMergeRepeatedChapters = isMergeRepeatedChapters,
                                        showMergeRepeatedChapters = showMergeRepeatedChapters,
                                        onToggleMergeRepeatedChapters = onToggleMergeRepeatedChapters,
                                        onReadClick = { onActionClick(DetailsAction.Resume) },
                                        onIncognitoClick = { onActionClick(DetailsAction.ResumeIncognito) },
                                        onForgetClick = { onActionClick(DetailsAction.ForgetHistory) },
                                        onDownloadClick = { onActionClick(DetailsAction.Download) },
                                        onBranchSelected = { onActionClick(DetailsAction.SelectBranch(it)) },
                                    )
                                    Spacer(modifier = Modifier.width(DualPaneDetailsDockGap))
                                    ExpandedPaneUtilityDock(
                                        modifier = Modifier.width(ModernDetailsDockToolsWidth),
                                        modernStyle = isModernDockEnabled,
                                        sheetExpansionProgress = paneOpacityProgress,
                                        isSearchEnabled = isChapterSearchAvailable,
                                        isSearchActive = isChapterSearchVisible,
                                        isChaptersReversed = isChaptersReversed,
                                        isChaptersInGridView = isChaptersInGridView,
                                        isHideReadChapters = isHideReadChapters,
                                        isKeepReadChaptersDimmed = isKeepReadChaptersDimmed,
                                        isVideo = isVideo,
                                        isMergeRepeatedChapters = isMergeRepeatedChapters,
                                        showMergeRepeatedChapters = showMergeRepeatedChapters,
                                        isDownloadedOnly = isDownloadedOnly,
                                        isDownloadedFilterVisible = isDownloadedFilterVisible,
                                        onSearchClick = onChapterSearchToggle,
                                        onToggleChaptersReversed = onToggleChaptersReversed,
                                        onToggleChaptersGrid = onToggleChaptersGrid,
                                        onToggleHideReadChapters = onToggleHideReadChapters,
                                        onToggleKeepReadChaptersDimmed = onToggleKeepReadChaptersDimmed,
                                        onToggleMergeRepeatedChapters = onToggleMergeRepeatedChapters,
                                        onToggleDownloadedOnly = onToggleDownloadedOnly,
                                        onShowGridSizeControls = detailsPaneState::showGridSizeControls,
                                    )
                                }
                            }

                            DetailsPaneTopBarMode.ExpandedGridTools -> {
                                if (!showCollapsedHandle) {
                                    // The two-column layout has no other read button: keep it next to
                                    // the grid tools rather than dropping it on the pages/bookmarks tabs.
                                    ReadDock(
                                        modifier = Modifier.weight(1f),
                                        modernStyle = isModernDockEnabled,
                                        compact = compactModernDock,
                                        readLabel = resolveReadActionLabel(
                                            contentType = contentType,
                                            historyInfo = historyInfo,
                                            isLoading = isLoading,
                                        ),
                                        contentType = contentType,
                                        branches = branches,
                                        historyInfo = historyInfo,
                                        isDownloadAvailable = historyInfo.canDownload,
                                        isEnabled = !isLoading && historyInfo.isValid,
                                        isMergeRepeatedChapters = isMergeRepeatedChapters,
                                        showMergeRepeatedChapters = showMergeRepeatedChapters,
                                        onToggleMergeRepeatedChapters = onToggleMergeRepeatedChapters,
                                        onReadClick = { onActionClick(DetailsAction.Resume) },
                                        onIncognitoClick = { onActionClick(DetailsAction.ResumeIncognito) },
                                        onForgetClick = { onActionClick(DetailsAction.ForgetHistory) },
                                        onDownloadClick = { onActionClick(DetailsAction.Download) },
                                        onBranchSelected = { onActionClick(DetailsAction.SelectBranch(it)) },
                                    )
                                    Spacer(modifier = Modifier.width(DualPaneDetailsDockGap))
                                }
                                Box(
                                    modifier = if (showCollapsedHandle) Modifier.weight(1f) else Modifier,
                                    contentAlignment = Alignment.CenterEnd,
                                ) {
                                    DetailsDockContainer(
                                        modernStyle = isModernDockEnabled,
                                    ) {
                                        Row(
                                            // Same chrome height as the tab switcher and the chapter tools.
                                            modifier = Modifier
                                                .height(ModernDetailsDockChromeHeight)
                                                .padding(horizontal = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            DetailsChromeButton(
                                                onClick = onTogglePageThumbnailsFitPreview,
                                                modifier = Modifier.size(42.dp),
                                            ) {
                                                Icon(
                                                    painter = rememberSafePainter(R.drawable.ic_aspect_ratio),
                                                    contentDescription = stringResource(R.string.fit_page_thumbnails),
                                                    tint = if (isPageThumbnailsFitPreview) {
                                                        MaterialTheme.colorScheme.primary
                                                    } else {
                                                        MaterialTheme.colorScheme.onSurface
                                                    },
                                                )
                                            }
                                            DetailsChromeButton(
                                                onClick = detailsPaneState::showGridSizeControls,
                                                modifier = Modifier.size(42.dp),
                                            ) {
                                                Icon(
                                                    painter = rememberSafePainter(R.drawable.ic_size_large),
                                                    contentDescription = stringResource(R.string.grid_size),
                                                    tint = MaterialTheme.colorScheme.onSurface,
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            else -> {
                                if (!hideCollapsedReadDock) {
                                    ReadDock(
                                        modifier = Modifier.weight(1f),
                                        modernStyle = isModernDockEnabled,
                                        compact = compactModernDock,
                                        readLabel = resolveReadActionLabel(
                                            contentType = contentType,
                                            historyInfo = historyInfo,
                                            isLoading = isLoading,
                                        ),
                                        contentType = contentType,
                                        branches = branches,
                                        historyInfo = historyInfo,
                                        isDownloadAvailable = historyInfo.canDownload,
                                        isEnabled = !isLoading && historyInfo.isValid,
                                        isMergeRepeatedChapters = isMergeRepeatedChapters,
                                        showMergeRepeatedChapters = showMergeRepeatedChapters,
                                        onToggleMergeRepeatedChapters = onToggleMergeRepeatedChapters,
                                        onReadClick = { onActionClick(DetailsAction.Resume) },
                                        onIncognitoClick = { onActionClick(DetailsAction.ResumeIncognito) },
                                        onForgetClick = { onActionClick(DetailsAction.ForgetHistory) },
                                        onDownloadClick = { onActionClick(DetailsAction.Download) },
                                        onBranchSelected = { onActionClick(DetailsAction.SelectBranch(it)) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailsPaneDragHandle(
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .width(28.dp)
            .height(4.dp)
            .background(
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.42f),
                shape = RoundedCornerShape(999.dp),
            ),
    )
}

@Composable
private fun ChapterSelectionTopBar(
    state: ChapterSelectionUiState,
    modernStyle: Boolean,
    modifier: Modifier = Modifier,
) {
    var isMoreExpanded by remember { mutableStateOf(false) }
    val hasOverflowActions = state.canBookmark || state.canMarkCurrent || state.canPrepareSuperResolution
    Row(
        modifier = modifier.height(ModernDetailsDockChromeHeight),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DetailsDockContainer(modernStyle = modernStyle) {
                IconButton(
                    onClick = state.onClearSelection,
                    modifier = Modifier
                        .size(ModernDetailsDockChromeHeight)
                        // The selection bar is pure icons; a bare IconButton stops without a ring.
                        .tvFocusable(shape = RoundedCornerShape(12.dp), addFocusTarget = false),
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = stringResource(R.string.close),
                    )
                }
            }
            Text(
                text = state.selectedCount.toString(),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = 12.dp),
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        DetailsDockContainer(
            modernStyle = modernStyle,
            modifier = Modifier.weight(1f, fill = false),
        ) {
            Row(
                modifier = Modifier
                    .height(ModernDetailsDockChromeHeight)
                    .padding(horizontal = 5.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (state.canDownload) {
                    ChapterSelectionActionButton(onClick = state.onDownload) {
                        Icon(
                            painter = rememberSafePainter(R.drawable.ic_download),
                            contentDescription = stringResource(R.string.download),
                        )
                    }
                }
                if (state.canTranslate) {
                    ChapterSelectionActionButton(onClick = state.onTranslate) {
                        Icon(
                            painter = rememberSafePainter(R.drawable.ic_translate),
                            contentDescription = stringResource(R.string.translate_chapter),
                        )
                    }
                }
                if (state.canCancelTranslation) {
                    ChapterSelectionActionButton(onClick = state.onCancelTranslation) {
                        Icon(
                            painter = rememberSafePainter(R.drawable.ic_cancel_multiple),
                            contentDescription = stringResource(R.string.cancel_translation),
                        )
                    }
                }
                if (state.canDelete) {
                    ChapterSelectionActionButton(onClick = state.onDelete) {
                        Icon(
                            painter = rememberSafePainter(R.drawable.ic_delete),
                            contentDescription = stringResource(R.string.delete),
                        )
                    }
                }
                if (state.canSelectAll) {
                    ChapterSelectionActionButton(onClick = state.onSelectAll) {
                        Icon(
                            painter = rememberSafePainter(R.drawable.ic_select_all),
                            contentDescription = stringResource(R.string.select_all),
                        )
                    }
                }
                if (hasOverflowActions) {
                    Box {
                        ChapterSelectionActionButton(onClick = { isMoreExpanded = true }) {
                            Icon(
                                imageVector = Icons.Default.MoreVert,
                                contentDescription = stringResource(R.string.options),
                            )
                        }
                        GlassDropdownMenu(
                            expanded = isMoreExpanded,
                            onDismissRequest = { isMoreExpanded = false },
                            offset = androidx.compose.ui.unit.DpOffset(x = 0.dp, y = 4.dp),
                            useRootOverlay = LocalInterfaceStyle.current == InterfaceStyle.IOS,
                        ) {
                            if (state.canBookmark) {
                                CompactDropdownMenuItem(
                                    text = {
                                        Text(
                                            stringResource(
                                                if (state.isBookmarkRemoveAction) {
                                                    R.string.bookmark_remove
                                                } else {
                                                    R.string.bookmark_add
                                                },
                                            ),
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(
                                            painter = rememberSafePainter(R.drawable.ic_bookmark),
                                            contentDescription = null,
                                        )
                                    },
                                    onClick = {
                                        isMoreExpanded = false
                                        state.onBookmark()
                                    },
                                )
                            }
                            if (state.canMarkCurrent) {
                                CompactDropdownMenuItem(
                                    text = { Text(stringResource(R.string.mark_as_current)) },
                                    leadingIcon = {
                                        Icon(
                                            painter = rememberSafePainter(R.drawable.ic_current_chapter),
                                            contentDescription = null,
                                        )
                                    },
                                    onClick = {
                                        isMoreExpanded = false
                                        state.onMarkCurrent()
                                    },
                                )
                            }
                            if (state.canPrepareSuperResolution) {
                                CompactDropdownMenuItem(
                                    text = { Text(stringResource(R.string.prepare_super_resolution)) },
                                    leadingIcon = {
                                        Icon(
                                            painter = rememberSafePainter(R.drawable.ic_auto_fix),
                                            contentDescription = null,
                                        )
                                    },
                                    onClick = {
                                        isMoreExpanded = false
                                        state.onPrepareSuperResolution()
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChapterSelectionActionButton(
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    IconButton(
        onClick = onClick,
        modifier = Modifier
            .size(42.dp)
            // Bare IconButtons keep the stop but draw no outline, which leaves the whole
            // selection bar invisible to a remote.
            .tvFocusable(shape = RoundedCornerShape(12.dp), addFocusTarget = false),
    ) {
        content()
    }
}

@Composable
private fun PageGridSizeControlsRow(
    sizeValue: Float,
    aspectRatio: Float,
    onSizeValueChange: (Float) -> Unit,
    onAspectRatioChange: (Float) -> Unit,
    onBackClick: () -> Unit,
    showAspectRatio: Boolean = true,
    sizeRange: IntRange = PageGridSizeRange,
    modifier: Modifier = Modifier,
) {
    val heightRatio = 1f / aspectRatio.coerceIn(PageThumbnailAspectRatioMin, PageThumbnailAspectRatioMax)
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            modifier = Modifier.padding(start = 4.dp, end = 6.dp),
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
            contentColor = MaterialTheme.colorScheme.onSurface,
            border = BorderStroke(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.42f),
            ),
        ) {
            IconButton(onClick = onBackClick, modifier = Modifier.tvIconButtonRing(RoundedCornerShape(12.dp))) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.back),
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            LabeledGridSlider(
                label = stringResource(R.string.grid_size),
                value = sizeValue,
                onValueChange = onSizeValueChange,
                valueRange = sizeRange.first.toFloat()..sizeRange.last.toFloat(),
            )
            if (showAspectRatio) LabeledGridSlider(
                label = stringResource(R.string.grid_aspect_ratio),
                value = heightRatio,
                onValueChange = { heightRatioValue ->
                    onAspectRatioChange(1f / heightRatioValue.coerceIn(PageThumbnailHeightRatioMin, PageThumbnailHeightRatioMax))
                },
                valueRange = PageThumbnailHeightRatioMin..PageThumbnailHeightRatioMax,
            )
        }
    }
}

@Composable
private fun LabeledGridSlider(
    label: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(40.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.width(112.dp),
        )
        KototoroSlider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            modifier = Modifier
                .weight(1f)
                // 遥控器上滑杆自己不带环也不会响应左右键，见 tvSliderDpad（手机上是 no-op）。
                .tvSliderDpad(
                    value = value,
                    valueRange = valueRange,
                    onValueChange = onValueChange,
                ),
        )
    }
}

@Composable
private fun ExpandedPaneUtilityDock(
    modifier: Modifier = Modifier,
    modernStyle: Boolean,
    sheetExpansionProgress: Float,
    isSearchEnabled: Boolean,
    isSearchActive: Boolean,
    isChaptersReversed: Boolean,
    isChaptersInGridView: Boolean,
    isHideReadChapters: Boolean,
    isKeepReadChaptersDimmed: Boolean,
    isVideo: Boolean,
    isMergeRepeatedChapters: Boolean,
    showMergeRepeatedChapters: Boolean,
    isDownloadedOnly: Boolean,
    isDownloadedFilterVisible: Boolean,
    onSearchClick: () -> Unit,
    onToggleChaptersReversed: () -> Unit,
    onToggleChaptersGrid: () -> Unit,
    onToggleHideReadChapters: () -> Unit,
    onToggleKeepReadChaptersDimmed: () -> Unit,
    onToggleMergeRepeatedChapters: () -> Unit,
    onToggleDownloadedOnly: () -> Unit,
    onShowGridSizeControls: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }

    DetailsDockContainer(
        modernStyle = modernStyle,
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier
                .height(ModernDetailsDockChromeHeight)
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = onSearchClick,
                enabled = isSearchEnabled,
                modifier = Modifier
                    .width(42.dp)
                    .height(42.dp).tvIconButtonRing(RoundedCornerShape(12.dp)),
            ) {
                Icon(
                    imageVector = Icons.Default.Search,
                    contentDescription = stringResource(R.string.search_chapters),
                    tint = if (isSearchActive) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                )
            }
            Box {
                IconButton(
                    onClick = { expanded = true },
                    modifier = Modifier
                        .width(42.dp)
                        .height(42.dp).tvIconButtonRing(RoundedCornerShape(12.dp)),
                ) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = stringResource(R.string.options),
                        tint = MaterialTheme.colorScheme.onSurface,
                    )
                }
                GlassDropdownMenu(
                    expanded = expanded,
                    onDismissRequest = { expanded = false },
                    offset = androidx.compose.ui.unit.DpOffset(x = 0.dp, y = 4.dp),
                ) {
                    CompactDropdownMenuItem(
                        text = { Text(stringResource(R.string.reverse)) },
                        leadingIcon = {
                            DetailsMenuIcon(R.drawable.ic_sort_desc)
                        },
                        trailingIcon = {
                            MenuSelectionIndicator(selected = isChaptersReversed)
                        },
                        onClick = {
                            expanded = false
                            onToggleChaptersReversed()
                        },
                    )
                    CompactDropdownMenuItem(
                        text = { Text(stringResource(R.string.chapters_grid_view)) },
                        leadingIcon = {
                            DetailsMenuIcon(R.drawable.ic_grid)
                        },
                        trailingIcon = {
                            MenuSelectionIndicator(selected = isChaptersInGridView)
                        },
                        onClick = {
                            expanded = false
                            onToggleChaptersGrid()
                        },
                    )
                    CompactDropdownMenuItem(
                        text = { Text(stringResource(R.string.hide_read_chapters)) },
                        leadingIcon = {
                            DetailsMenuIcon(R.drawable.ic_eye_off)
                        },
                        trailingIcon = {
                            MenuSelectionIndicator(selected = isHideReadChapters)
                        },
                        onClick = {
                            expanded = false
                            onToggleHideReadChapters()
                        },
                    )
                    val keepDimmedLabel = if (isVideo) {
                        R.string.keep_watched_episodes_dimmed
                    } else {
                        R.string.keep_read_chapters_dimmed
                    }
                    CompactDropdownMenuItem(
                        text = { Text(stringResource(keepDimmedLabel)) },
                        modifier = Modifier.semantics {
                            role = Role.Checkbox
                            toggleableState = ToggleableState(isKeepReadChaptersDimmed)
                        },
                        leadingIcon = { DetailsMenuIcon(R.drawable.ic_history) },
                        trailingIcon = { MenuSelectionIndicator(selected = isKeepReadChaptersDimmed) },
                        onClick = {
                            expanded = false
                            onToggleKeepReadChaptersDimmed()
                        },
                    )
                    if (showMergeRepeatedChapters) {
                        CompactDropdownMenuItem(
                            text = { Text(stringResource(R.string.merge_branch_chapters)) },
                            leadingIcon = {
                                DetailsMenuIcon(R.drawable.ic_list_group)
                            },
                            trailingIcon = {
                                MenuSelectionIndicator(selected = isMergeRepeatedChapters)
                            },
                            onClick = {
                                expanded = false
                                onToggleMergeRepeatedChapters()
                            },
                        )
                    }
                    if (isChaptersInGridView) {
                        CompactDropdownMenuItem(
                            text = { Text(stringResource(R.string.display_options)) },
                            leadingIcon = {
                                DetailsMenuIcon(R.drawable.ic_settings)
                            },
                            onClick = {
                                expanded = false
                                onShowGridSizeControls()
                            },
                        )
                    }
                    if (isDownloadedFilterVisible) {
                        CompactDropdownMenuItem(
                            text = { Text(stringResource(R.string.downloaded)) },
                            leadingIcon = {
                                DetailsMenuIcon(R.drawable.ic_download)
                            },
                            trailingIcon = {
                                MenuSelectionIndicator(selected = isDownloadedOnly)
                            },
                            onClick = {
                                expanded = false
                                onToggleDownloadedOnly()
                            },
                        )
                    }
                    val rowActions = rememberChapterRowActionPrefs()
                    CompactDropdownMenuItem(
                        text = { Text(stringResource(R.string.chapter_show_download_button)) },
                        leadingIcon = {
                            DetailsMenuIcon(R.drawable.ic_download)
                        },
                        trailingIcon = {
                            MenuSelectionIndicator(selected = rowActions.showDownload)
                        },
                        onClick = {
                            expanded = false
                            rowActions.setShowDownload(!rowActions.showDownload)
                        },
                    )
                    CompactDropdownMenuItem(
                        text = { Text(stringResource(R.string.chapter_show_translate_button)) },
                        leadingIcon = {
                            DetailsMenuIcon(R.drawable.ic_translate)
                        },
                        trailingIcon = {
                            MenuSelectionIndicator(selected = rowActions.showTranslate)
                        },
                        onClick = {
                            expanded = false
                            rowActions.setShowTranslate(!rowActions.showTranslate)
                        },
                    )
                    CompactDropdownMenuItem(
                        text = { Text(stringResource(R.string.chapter_show_thumbnails)) },
                        leadingIcon = {
                            DetailsMenuIcon(R.drawable.ic_images)
                        },
                        trailingIcon = {
                            MenuSelectionIndicator(selected = rowActions.showThumbnails)
                        },
                        onClick = {
                            expanded = false
                            rowActions.setShowThumbnails(!rowActions.showThumbnails)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun MenuSelectionIndicator(
    selected: Boolean,
) {
    val strokeColor = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.48f)
    }
    Box(
        modifier = Modifier
            .size(18.dp)
            .border(
                width = 1.5.dp,
                color = strokeColor,
                shape = RoundedCornerShape(5.dp),
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Icon(
                imageVector = Icons.Default.Check,
                contentDescription = null,
                tint = strokeColor,
                modifier = Modifier.size(12.dp),
            )
        }
    }
}

@Composable
internal fun DetailsMenuIcon(
    iconRes: Int,
    modifier: Modifier = Modifier,
) {
    Icon(
        painter = rememberSafePainter(iconRes),
        contentDescription = null,
        modifier = modifier.size(20.dp),
    )
}

@Composable
internal fun DetailsDockActionButton(
    iconRes: Int,
    contentDescription: String,
    isSelected: Boolean,
    modernStyle: Boolean = false,
    spacingAfter: androidx.compose.ui.unit.Dp = if (modernStyle) 0.dp else 4.dp,
    onClick: () -> Unit,
) {
    val contentColor by animateColorAsState(
        targetValue = when {
            modernStyle && isSelected -> MaterialTheme.colorScheme.primary
            modernStyle -> MaterialTheme.colorScheme.onSurface
            isSelected -> MaterialTheme.colorScheme.primary
            else -> MaterialTheme.colorScheme.onSurface
        },
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
        label = "detailsDockSelectionContentColor",
    )
    val shape = RoundedCornerShape(if (modernStyle) 18.dp else 16.dp)
    if (modernStyle && LocalInterfaceStyle.current == InterfaceStyle.IOS) {
        val interactionSource = remember { MutableInteractionSource() }
        val isPressed by interactionSource.collectIsPressedAsState()
        val pressAlphaState = animateFloatAsState(
            targetValue = if (isPressed) 0.14f else 0f,
            animationSpec = tween(durationMillis = if (isPressed) 80 else 160),
            label = "detailsDockPressAlpha",
        )
        val pressTint = MaterialTheme.colorScheme.onSurface
        // Use Compose-driven press feedback on the iOS glass dock instead of Material's
        // RenderThread RippleDrawable, whose +1.7 ms asynchronous redraw callback preempts
        // normal 4-6 ms UI frames on 120 Hz displays with Frame skipped: AlreadyDrawn.
        Box(
            modifier = Modifier
                .padding(end = spacingAfter)
                .width(DockActionButtonSize)
                .height(DockActionButtonSize)
                .tvIconButtonRing(shape)
                .clip(shape)
                .drawBehind {
                    val alpha = pressAlphaState.value
                    if (alpha > 0f) {
                        drawRect(pressTint.copy(alpha = alpha))
                    }
                }
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    role = Role.Button,
                    onClick = onClick,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = rememberSafePainter(iconRes),
                contentDescription = contentDescription,
                tint = contentColor,
            )
        }
    } else {
        // A tab only gets a 42 dp slot in the dock, but Material3 pulls every icon button out to its
        // 48 dp touch target, so the button overflowed its slot and the dock clipped it back: the focus
        // outline is drawn on the button's own edge and therefore fell entirely outside that clip, which
        // is why these three tabs never showed a ring on the remote. Capping the minimum keeps the
        // button - and its ring - exactly on the slot the dock lays out.
        CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides DockActionButtonSize) {
            IconButton(
                onClick = onClick,
                modifier = Modifier
                    .padding(end = spacingAfter)
                    .width(DockActionButtonSize)
                    .height(DockActionButtonSize)
                    .tvIconButtonRing(shape),
            ) {
                Icon(
                    painter = rememberSafePainter(iconRes),
                    contentDescription = contentDescription,
                    tint = contentColor,
                )
            }
        }
    }
}

sealed interface DetailsAction {
    data object OpenCover : DetailsAction
    data class OpenContent(val content: Content) : DetailsAction
    data class OpenSource(val source: ContentSource) : DetailsAction
    data class OpenTrackingDiscover(
        val service: ScrobblerService,
        val forceLoad: Boolean = false,
    ) : DetailsAction
    data class SearchAuthorOnSource(val author: String, val source: ContentSource) : DetailsAction
    data class SearchAuthorEverywhere(val author: String) : DetailsAction
    data class SearchTagOnSource(val tag: ContentTag) : DetailsAction
    data class SearchTagEverywhere(val tagTitle: String) : DetailsAction
    /** A plain title search across every source, e.g. for a community work the index knows only by name. */
    data class SearchTitleEverywhere(val title: String) : DetailsAction
    data class OpenWebUrl(val url: String) : DetailsAction
    data class SelectBranch(val branch: String?) : DetailsAction
    data object ManageCategories : DetailsAction
    data object ManageDownloads : DetailsAction
    data object Favorite : DetailsAction
    data object Share : DetailsAction
    data class ShareLink(val title: String, val link: String) : DetailsAction
    data object Download : DetailsAction
    data object DeleteLocal : DetailsAction
    data object EditOverride : DetailsAction
    data object CreateShortcut : DetailsAction
    data object Translate : DetailsAction
    data object ToggleTranslation : DetailsAction
    data object FindSimilar : DetailsAction
    data object OpenAlternatives : DetailsAction
    data object OpenOnlineVariant : DetailsAction
    data class OpenBrowserPage(
        val url: String,
        val source: ContentSource?,
        val title: String?,
    ) : DetailsAction
    data object OpenMetadataInBrowser : DetailsAction
    data object OpenLocalSourceInBrowser : DetailsAction
    data object OpenReadingRecord : DetailsAction
    data object ToggleSafe : DetailsAction
    data object ToggleList : DetailsAction
    data object ShowTrackerComments : DetailsAction
    data object ShowTrackerReviews : DetailsAction
    data object ToggleGrid : DetailsAction
    data object ToggleBookmarkView : DetailsAction
    data object Resume : DetailsAction
    data object ResumeIncognito : DetailsAction
    data object ForgetHistory : DetailsAction
    data class OpenTrackingDetails(
        val service: org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService,
        val remoteId: Long,
        val url: String?,
    ) : DetailsAction
    data class ManageTrackingBinding(
        val service: org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService,
        val remoteId: Long,
        val title: String,
        val url: String?,
        val showSuggestions: Boolean = false,
    ) : DetailsAction
    data class BindTrackingMatch(
        val match: org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteMatchResult,
    ) : DetailsAction
    data class IgnoreTrackingSuggestion(
        val scope: org.skepsun.kototoro.details.ui.SuggestionDismissal,
        val match: org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteMatchResult,
    ) : DetailsAction
    data class RemoveTrackingMatch(
        val match: org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteMatchResult,
    ) : DetailsAction
}

internal fun DetailsAction.isWorkOnlyAction(): Boolean = when (this) {
    is DetailsAction.SelectBranch,
    DetailsAction.ManageCategories,
    DetailsAction.ManageDownloads,
    DetailsAction.Favorite,
    DetailsAction.Download,
    DetailsAction.DeleteLocal,
    DetailsAction.EditOverride,
    DetailsAction.CreateShortcut,
    DetailsAction.FindSimilar,
    DetailsAction.OpenAlternatives,
    DetailsAction.OpenOnlineVariant,
    DetailsAction.OpenLocalSourceInBrowser,
    DetailsAction.OpenReadingRecord,
    DetailsAction.ToggleList,
    DetailsAction.ToggleGrid,
    DetailsAction.ToggleBookmarkView,
    DetailsAction.Resume,
    DetailsAction.ResumeIncognito,
    DetailsAction.ForgetHistory,
    is DetailsAction.ManageTrackingBinding,
    is DetailsAction.BindTrackingMatch,
    is DetailsAction.IgnoreTrackingSuggestion,
    is DetailsAction.RemoveTrackingMatch -> true
    else -> false
}

internal data class BrowserTarget(
    val url: String,
    val source: ContentSource?,
    val title: String?,
)

@Composable
private fun ReadDock(
    modifier: Modifier = Modifier,
    modernStyle: Boolean = false,
    compact: Boolean = false,
    readLabel: String,
    contentType: ContentType?,
    branches: List<ContentBranch>,
    historyInfo: HistoryInfo,
    isDownloadAvailable: Boolean,
    isEnabled: Boolean,
    isMergeRepeatedChapters: Boolean,
    showMergeRepeatedChapters: Boolean,
    onToggleMergeRepeatedChapters: () -> Unit,
    onReadClick: () -> Unit,
    onIncognitoClick: () -> Unit,
    onForgetClick: () -> Unit,
    onDownloadClick: () -> Unit,
    onBranchSelected: (String?) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    var menuAnchorBounds by remember { mutableStateOf<Rect?>(null) }
    var isReadButtonFocused by remember { mutableStateOf(false) }
    var isMoreButtonFocused by remember { mutableStateOf(false) }
    val isTvPresentation = LocalUiPresentationConfig.current.isTv
    val view = LocalView.current
    val readButtonFocusRequester = remember { FocusRequester() }
    val moreMenuAnchorFocus = remember { FocusRequester() }
    var hasRequestedInitialFocus by remember { mutableStateOf(false) }
    LaunchedEffect(isTvPresentation, isEnabled) {
        if (isTvPresentation && isEnabled && !hasRequestedInitialFocus) {
            withFrameNanos { }
            hasRequestedInitialFocus = runCatching { readButtonFocusRequester.requestFocus() }.getOrDefault(false)
        }
    }
    // Coming back from the reader (a different activity) restores nothing: the window ends up with
    // no focused node at all, so the first remote press looks like it did nothing. Park focus back
    // on the primary action instead of waiting for the user to discover that.
    var resumeTick by remember { mutableStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (isTvPresentation && isEnabled && view.findFocus() == null) {
            resumeTick++
        }
    }
    LaunchedEffect(resumeTick) {
        if (resumeTick > 0) {
            view.requestFocusFromTouch()
            withFrameNanos { }
            runCatching { readButtonFocusRequester.requestFocus() }
        }
    }
    val hasBranchOptions = branches.size > 1
    val canOpenIncognito = !historyInfo.isIncognitoMode
    val canForgetHistory = historyInfo.history != null
    val hasQuickActions = canOpenIncognito || canForgetHistory || isDownloadAvailable
    val hasMenuActions = hasQuickActions || hasBranchOptions

    val shapeRadiusPercent by androidx.compose.animation.core.animateIntAsState(targetValue = if (expanded) 50 else 0)
    val optionGap by androidx.compose.animation.core.animateDpAsState(
        targetValue = when {
            expanded -> 8.dp
            modernStyle -> 0.dp
            else -> 2.dp
        },
    )
    val dividerAlpha by animateFloatAsState(
        targetValue = if (modernStyle && !expanded) 0.22f else 0f,
        animationSpec = KototoroMotion.fadeFast(),
        label = "readDockDividerAlpha",
    )
    val actionIconRes = when (contentType) {
        ContentType.VIDEO, ContentType.HENTAI_VIDEO -> R.drawable.ic_play
        else -> R.drawable.ic_read
    }
    val readButtonShape = androidx.compose.foundation.shape.RoundedCornerShape(
        topStartPercent = 50,
        bottomStartPercent = 50,
        topEndPercent = shapeRadiusPercent,
        bottomEndPercent = shapeRadiusPercent,
    )
    val trailingButtonShape = androidx.compose.foundation.shape.RoundedCornerShape(
        topEndPercent = 50,
        bottomEndPercent = 50,
        topStartPercent = shapeRadiusPercent,
        bottomStartPercent = shapeRadiusPercent,
    )

    Row(
        modifier = modifier
            .height(if (modernStyle) 52.dp else 50.dp)
            .padding(
                all = if (modernStyle) 0.dp else 4.dp,
            ),
        horizontalArrangement = Arrangement.spacedBy(optionGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            shape = readButtonShape,
            color = if (modernStyle) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.96f)
            } else {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.96f)
            },
            contentColor = if (modernStyle) {
                MaterialTheme.colorScheme.onPrimary
            } else {
                MaterialTheme.colorScheme.onPrimaryContainer
            },
            tonalElevation = 0.dp,
            shadowElevation = if (modernStyle) 4.dp else 0.dp,
            border = if (isTvPresentation && isReadButtonFocused) {
                BorderStroke(
                    3.dp,
                    if (modernStyle) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onPrimaryContainer,
                )
            } else {
                null
            },
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(readButtonShape)
                    .focusRequester(readButtonFocusRequester)
                    .onFocusChanged { isReadButtonFocused = it.isFocused }
                    .clickable(enabled = isEnabled, onClick = onReadClick)
                    .padding(horizontal = if (modernStyle) 6.dp else 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (modernStyle) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Icon(
                            painter = rememberSafePainter(actionIconRes),
                            contentDescription = if (compact) readLabel else null,
                            modifier = Modifier.size(22.dp),
                        )
                        AnimatedVisibility(
                            visible = !compact,
                            enter = fadeIn(KototoroMotion.fadeDefault()) + expandHorizontally(
                                animationSpec = tween(
                                    ModernDetailsDockAnimationDurationMillis,
                                    easing = FastOutSlowInEasing,
                                ),
                                expandFrom = Alignment.Start,
                            ),
                            exit = fadeOut(KototoroMotion.fadeFast()) + shrinkHorizontally(
                                animationSpec = KototoroMotion.tweenEaseOut(320),
                                shrinkTowards = Alignment.Start,
                            ),
                        ) {
                            Text(
                                text = readLabel,
                                modifier = Modifier.padding(start = 8.dp),
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                } else {
                    Text(
                        text = readLabel,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .width(ModernDetailsDockMoreButtonWidth)
                .fillMaxHeight()
                .onGloballyPositioned { menuAnchorBounds = it.boundsInRoot() },
        ) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                shape = trailingButtonShape,
                color = if (modernStyle) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.96f)
                } else {
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.96f)
                },
                contentColor = if (modernStyle) {
                    MaterialTheme.colorScheme.onPrimary
                } else {
                    MaterialTheme.colorScheme.onPrimaryContainer
                },
                tonalElevation = 0.dp,
                shadowElevation = if (modernStyle) 4.dp else 0.dp,
                border = if (isTvPresentation && isMoreButtonFocused) {
                    BorderStroke(
                        3.dp,
                        if (modernStyle) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                } else {
                    null
                },
            ) {
                Box(
                    modifier = Modifier
                        .focusRequester(moreMenuAnchorFocus)
                        .fillMaxSize()
                        .clip(trailingButtonShape)
                        .onFocusChanged { isMoreButtonFocused = it.isFocused }
                        .clickable(enabled = hasMenuActions, onClick = { expanded = true }),
                    contentAlignment = Alignment.Center,
                ) {
                    if (modernStyle) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterStart)
                                .width(1.dp)
                                .height(24.dp)
                                .background(MaterialTheme.colorScheme.onPrimary.copy(alpha = dividerAlpha)),
                        )
                    }
                    Icon(
                        imageVector = Icons.Default.KeyboardArrowDown,
                        contentDescription = if (hasBranchOptions) {
                            stringResource(R.string.system_default)
                        } else {
                            stringResource(R.string.options)
                        },
                    )
                }
            }
            GlassDropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
                offset = androidx.compose.ui.unit.DpOffset(x = 0.dp, y = 4.dp),
                useRootOverlay = LocalInterfaceStyle.current == InterfaceStyle.IOS,
                anchorBounds = menuAnchorBounds,
                openAboveAnchor = true,
                // The root overlay has no focus restore of its own.
                anchorFocusRequester = moreMenuAnchorFocus,
            ) {
                if (canOpenIncognito) {
                    CompactDropdownMenuItem(
                        text = { Text(stringResource(R.string.incognito_mode)) },
                        leadingIcon = {
                            DetailsMenuIcon(R.drawable.ic_incognito)
                        },
                        onClick = {
                            expanded = false
                            onIncognitoClick()
                        },
                    )
                }
                if (canForgetHistory) {
                    CompactDropdownMenuItem(
                        text = { Text(stringResource(R.string.remove_from_history)) },
                        leadingIcon = {
                            DetailsMenuIcon(R.drawable.ic_delete)
                        },
                        onClick = {
                            expanded = false
                            onForgetClick()
                        },
                    )
                }
                if (isDownloadAvailable) {
                    CompactDropdownMenuItem(
                        text = { Text(stringResource(R.string.download)) },
                        leadingIcon = {
                            DetailsMenuIcon(R.drawable.ic_download)
                        },
                        onClick = {
                            expanded = false
                            onDownloadClick()
                        },
                    )
                }
                if (hasQuickActions && (showMergeRepeatedChapters || hasBranchOptions)) {
                    HorizontalDivider()
                }
                if (showMergeRepeatedChapters) {
                    CompactDropdownMenuItem(
                        text = { Text(stringResource(R.string.merge_branch_chapters)) },
                        leadingIcon = {
                            DetailsMenuIcon(R.drawable.ic_list_group)
                        },
                        trailingIcon = {
                            MenuSelectionIndicator(selected = isMergeRepeatedChapters)
                        },
                        onClick = {
                            expanded = false
                            onToggleMergeRepeatedChapters()
                        },
                    )
                    if (!isMergeRepeatedChapters && hasBranchOptions) {
                        HorizontalDivider()
                    }
                }
                if (!isMergeRepeatedChapters) {
                    branches.forEach { branch ->
                        CompactDropdownMenuItem(
                            text = {
                                Text(
                                    text = buildString {
                                        append(branch.name ?: stringResource(R.string.system_default))
                                        append(" / ")
                                        append(branch.count)
                                    },
                                )
                            },
                            leadingIcon = {
                                DetailsMenuIcon(R.drawable.ic_source_empty)
                            },
                            trailingIcon = {
                                if (branch.isSelected) {
                                    Icon(
                                        imageVector = Icons.Default.Check,
                                        contentDescription = null,
                                    )
                                }
                            },
                            onClick = {
                                expanded = false
                                onBranchSelected(branch.name)
                            },
                        )
                    }
                }
            }
        }
    }
}

private fun lerpFloat(start: Float, stop: Float, fraction: Float): Float {
    return start + (stop - start) * fraction.coerceIn(0f, 1f)
}

internal fun modernDockDragHandleRevealProgress(
    isModernDockEnabled: Boolean,
    paneOpacityProgress: Float,
): Float {
    return if (isModernDockEnabled) {
        ((1f - paneOpacityProgress) / 0.32f).coerceIn(0f, 1f)
    } else {
        1f
    }
}

internal fun modernDockActionsTopPadding(
    handleTopInset: androidx.compose.ui.unit.Dp,
    handleRevealProgress: Float,
): androidx.compose.ui.unit.Dp {
    val handleSpace = modernDockDragHandleHeight(handleRevealProgress) +
        modernDockDragHandleGap(handleRevealProgress)
    val reservedTopSpace = maxOf(
        handleTopInset,
        modernDockDragHandleHeight(1f) + modernDockDragHandleGap(1f),
    )
    return reservedTopSpace - handleSpace
}

internal fun modernDockDragHandleHeight(revealProgress: Float): androidx.compose.ui.unit.Dp {
    return 18.dp * revealProgress.coerceIn(0f, 1f)
}

internal fun modernDockDragHandleGap(revealProgress: Float): androidx.compose.ui.unit.Dp {
    return 4.dp * revealProgress.coerceIn(0f, 1f)
}

@Composable
internal fun rememberDetailsSheetGlassPrefs() =
    rememberGlassPrefsOrFallback()

@androidx.compose.ui.tooling.preview.Preview(showBackground = true)
@Composable
private fun DetailsMenuIconPreview() {
    org.skepsun.kototoro.core.ui.theme.KototoroTheme {
        DetailsMenuIcon(iconRes = R.drawable.ic_info_outline)
    }
}

private val PageGridSizeRange = 50..150
