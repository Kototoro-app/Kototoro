package org.skepsun.kototoro.list.ui.compose

import org.skepsun.kototoro.list.ui.ListDisplaySection
import org.skepsun.kototoro.core.ui.chips.CompactChoicePill
import coil3.compose.AsyncImage
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DropdownMenu
import org.skepsun.kototoro.core.ui.adaptive.TvTextButton
import org.skepsun.kototoro.core.ui.buttons.Button
import org.skepsun.kototoro.core.ui.theme.popupMenuContainerColor
import androidx.compose.material3.Surface
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalWindowInfo
import dagger.hilt.android.EntryPointAccessors
import androidx.fragment.app.FragmentActivity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlin.math.floor
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.BaseApp
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.InterfaceStyle
import org.skepsun.kototoro.core.prefs.observeAsState
import org.skepsun.kototoro.core.ui.widgets.ChipModel
import org.skepsun.kototoro.core.model.isLocal
import org.skepsun.kototoro.core.prefs.ListMode
import org.skepsun.kototoro.list.domain.ListFilterOption
import org.skepsun.kototoro.core.ui.compose.KototoroLoadingIndicator
import org.skepsun.kototoro.core.ui.compose.KototoroPullToRefreshBox
import org.skepsun.kototoro.core.ui.compose.VerticalRailAnimatedVisibility
import org.skepsun.kototoro.core.ui.compose.AppLayoutTokens
import org.skepsun.kototoro.core.ui.compose.VerticalScrollbar
import org.skepsun.kototoro.core.ui.compose.CompactPosterCardStyle
import org.skepsun.kototoro.core.ui.compose.CompactTopBarHorizontalPadding
import org.skepsun.kototoro.core.ui.compose.gridPosterCardStyle
import org.skepsun.kototoro.core.ui.compose.posterGridRowSpacing
import org.skepsun.kototoro.core.ui.adaptive.LocalUiPresentationConfig
import org.skepsun.kototoro.core.ui.adaptive.tvFocusable
import org.skepsun.kototoro.core.ui.compose.resolveSourceTitleForUi
import org.skepsun.kototoro.core.ui.compose.ScrollToTopEffect
import org.skepsun.kototoro.core.nav.AppRouter
import org.skepsun.kototoro.core.util.ext.getCauseUrl
import org.skepsun.kototoro.core.ui.glass.GlassDefaults
import org.skepsun.kototoro.core.ui.glass.GlassSurface
import org.skepsun.kototoro.core.ui.theme.LocalBackgroundStyle
import org.skepsun.kototoro.core.ui.theme.LocalInterfaceStyle
import org.skepsun.kototoro.list.ui.model.CollapsibleListHeader
import org.skepsun.kototoro.list.ui.model.ContentCompactListModel
import org.skepsun.kototoro.core.ui.chapters.ChapterSectionHeader
import org.skepsun.kototoro.list.ui.model.ContentDetailedListModel
import org.skepsun.kototoro.list.ui.model.ContentGridModel
import org.skepsun.kototoro.list.ui.model.ContentListModel
import org.skepsun.kototoro.list.ui.model.EmptyState
import org.skepsun.kototoro.list.ui.model.ErrorState
import org.skepsun.kototoro.list.ui.model.InfoModel
import org.skepsun.kototoro.list.ui.model.ListHeader
import org.skepsun.kototoro.list.ui.model.ListModel
import org.skepsun.kototoro.list.ui.model.LoadingState
import org.skepsun.kototoro.list.ui.model.toErrorState
import org.skepsun.kototoro.list.ui.model.QuickFilter
import org.skepsun.kototoro.list.ui.model.QuickFilterGroup
import kotlinx.coroutines.flow.first

private const val LoadMoreVisibleThreshold = 4
private const val GridColumnMinFitRatio = 0.94f
private const val TvInitialFocusAttempts = 20

/** TV grid scale multiplier; [compactPosterCardStyle] clamps the result at 1.4x. */
private const val TvGridScaleBoost = 1.4f
private const val MaxGridScale = 1.4f
private val QuickFilterChipIconSize = 16.dp

/** Ring shape for the quick-filter dropdown rows; M3 menu items are full-width rectangles. */
private val QuickFilterMenuItemShape = RoundedCornerShape(8.dp)
internal val GridHorizontalPadding = AppLayoutTokens.compactItemHorizontalPadding
internal val GridSpacing = 8.dp

private data class ContentListScreenPrefs(
    val showSourceOnCards: Boolean,
    val cardUiPrefs: ContentCardUiPrefs,
)

private suspend fun scrollToTopAfterPagingSettles(
    pagingItems: LazyPagingItems<ListModel>?,
    scrollToTop: suspend () -> Unit,
) {
    scrollToTop()
    if (pagingItems == null) return
    snapshotFlow {
        val loadState = pagingItems.loadState
        loadState.refresh !is LoadState.Loading &&
            loadState.append !is LoadState.Loading &&
            loadState.prepend !is LoadState.Loading
    }.first { isIdle -> isIdle }
    withFrameNanos { }
    scrollToTop()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KototoroContentListScreen(
    items: List<ListModel>,
    pagingItems: LazyPagingItems<ListModel>? = null,
    listMode: ListMode,
    isRefreshing: Boolean,
    pullRefreshEnabled: Boolean = true,
    showScrollbar: Boolean = true,
    showRemoveOption: Boolean = false,
    sharedTransitionEnabled: Boolean = true,
    sharedElementInstanceKey: String? = null,
    onRefresh: () -> Unit,
    onLoadMore: () -> Unit,
    hasMoreItems: Boolean = true,
    loadMoreVisibleThreshold: Int = LoadMoreVisibleThreshold,
    gridScale: Float,
    // The page this list belongs to; its extra-card-info switch is stored per page.
    displaySection: ListDisplaySection? = null,
    selectedItemsIds: Set<Long>,
    rangeSelection: GlassListSelection? = null,
    onPrepareItemTransition: (ContentListModel, Rect?) -> Unit = { _, _ -> },
    onItemClick: (ContentListModel) -> Unit,
    onItemLongClick: (ContentListModel) -> Unit,
    onClearSelection: () -> Unit,
    onSelectionAction: (SelectionAction) -> Unit,
    onQuickFilterOptionClick: (ListFilterOption) -> Unit = {},
    onEmptyActionClick: () -> Unit = {},
    onHeaderToggle: (groupId: String) -> Unit = {},
    onRetry: () -> Unit = {},
    onSecondaryAction: ((Throwable) -> Unit)? = null,
    showInlineSelectionTopBar: Boolean = true,
    loadedSelectionCount: Int? = null,
    inlineSelectionBarAnimated: Boolean = true,
    inlineSelectionSupportedActions: Set<SelectionAction>? = null,
    inlineSelectionIncludeContextualActions: Boolean = true,
    showQuickFilterInline: Boolean = true,
    quickFilterLeadingContent: (@Composable () -> Unit)? = null,
    enableItemAnimations: Boolean = true,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    listHeader: (@Composable () -> Unit)? = null,
    gridState: LazyGridState? = null,
    listState: LazyListState? = null,
    detailedListState: LazyListState? = null,
    highlightedItemId: Long? = null,
    tvContentFocusRequester: FocusRequester? = null,
) {
    val leadingItemCount = if (pagingItems == null) 0 else items.size
    val pagingItemCount = pagingItems?.itemCount ?: 0
    val combinedIndex = remember(items.size, pagingItems != null, pagingItemCount) {
        CombinedContentListIndex(
            leadingCount = if (pagingItems == null) items.size else leadingItemCount,
            pagingCount = pagingItemCount,
        )
    }
    val itemCount = combinedIndex.itemCount
    val pagingRefreshState = pagingItems?.loadState?.refresh
    fun peekItem(index: Int): ListModel? {
        if (pagingItems == null) {
            return items.getOrNull(index)
        }
        val pagingSnapshot = pagingItems.itemSnapshotList
        return when (val origin = combinedIndex.origin(index, pagingSnapshot?.size ?: 0)) {
            is ContentListItemOrigin.Leading -> items[origin.index]
            is ContentListItemOrigin.Paging -> pagingSnapshot?.get(origin.index)
            ContentListItemOrigin.OutOfBounds -> null
        }
    }
    fun getItem(index: Int): ListModel? {
        if (pagingItems == null) {
            return items.getOrNull(index)
        }
        val currentPagingItems = pagingItems
        return when (val origin = combinedIndex.origin(index, currentPagingItems.itemCount)) {
            is ContentListItemOrigin.Leading -> items[origin.index]
            is ContentListItemOrigin.Paging -> currentPagingItems.getDuringSnapshotChangeOrNull(origin.index)
            ContentListItemOrigin.OutOfBounds -> null
        }
    }
    fun itemDescriptor(index: Int): ContentListItemDescriptor =
        contentListItemDescriptor(peekItem(index), index)
    fun itemKey(index: Int): Any = contentListItemKey(peekItem(index), index)
    fun itemContentType(index: Int): ContentListItemType = contentListItemContentType(peekItem(index))
    val canLoadMore = remember(items, pagingItems?.itemCount, hasMoreItems) {
        pagingItems == null && hasMoreItems && items.any { it is ContentListModel }
    }
    val context = LocalContext.current
    val isTvPresentation = LocalUiPresentationConfig.current.isTv
    // 10-foot UI: the same user grid scale renders covers ~100dp wide, which reads as postage
    // stamps from a couch. Boost the scale on TV so covers and their title/metadata text grow
    // together (columns then quantize to fewer, larger cells).
    val effectiveGridScale = if (isTvPresentation) {
        (gridScale * TvGridScaleBoost).coerceAtMost(MaxGridScale)
    } else {
        gridScale
    }
    val pagingSnapshotItems = pagingItems?.itemSnapshotList?.items
    val firstContentIndex = remember(itemCount, items, pagingSnapshotItems) {
        (0 until itemCount).firstOrNull { index -> peekItem(index) is ContentListModel }
    }
    var focusedContentId by rememberSaveable { mutableStateOf<Long?>(null) }
    val fallbackContentId = firstContentIndex?.let { index -> (peekItem(index) as? ContentListModel)?.id }
    val focusedContentIndex = remember(itemCount, items, pagingSnapshotItems, focusedContentId) {
        focusedContentId?.let { focusedId ->
            (0 until itemCount).firstOrNull { index ->
                (peekItem(index) as? ContentListModel)?.id == focusedId
            }
        }
    }
    val focusTargetIndex = focusedContentIndex ?: firstContentIndex
    val focusTargetId = focusTargetIndex?.let { index -> (peekItem(index) as? ContentListModel)?.id }
        ?: fallbackContentId
    // The empty Paging refresh-error branch replaces the entire collection, including any
    // leading items; normal (non-paged) source errors are supplementary list items.
    val pagingEmptyError = if (pagingItemCount == 0 && pagingRefreshState is LoadState.Error) {
        pagingRefreshState.error.toErrorState()
    } else null
    val errorFocusIndex = remember(itemCount, items, pagingSnapshotItems, focusTargetId, pagingEmptyError != null) {
        if (focusTargetId != null || pagingEmptyError != null) null else
            (0 until itemCount).firstOrNull { index ->
                val item = peekItem(index) as? ErrorState
                item != null && (item.canRetry || item.secondaryButtonText != 0)
            }
    }
    val hasErrorFocusTarget = pagingEmptyError?.let { it.canRetry || it.secondaryButtonText != 0 }
        ?: (errorFocusIndex != null)
    val hasContentFocusTarget = focusTargetId != null && pagingEmptyError == null
    val firstContentFocusRequester = tvContentFocusRequester ?: remember { FocusRequester() }
    // Moving between cards updates focusTargetId; it must not schedule another focus request.
    // Unlike lazy collections of works, an error action can own its request after its actual
    // button has been placed. ErrorStateCard handles that path using this same requester.
    LaunchedEffect(isTvPresentation, hasContentFocusTarget, listMode) {
        if (isTvPresentation && hasContentFocusTarget) {
            repeat(TvInitialFocusAttempts) {
                withFrameNanos { }
                if (runCatching { firstContentFocusRequester.requestFocus() }.getOrDefault(false)) {
                    return@LaunchedEffect
                }
            }
        }
    }
    val defaultSecondaryAction: (Throwable) -> Unit = remember(context) {
        { error ->
            error.getCauseUrl()?.let { url ->
                (context as? FragmentActivity)?.let { AppRouter(it).openBrowser(url, null, null) }
            }
        }
    }
    val secondaryAction = onSecondaryAction ?: defaultSecondaryAction
    val settings = androidx.compose.runtime.remember(context.applicationContext) { AppSettings(context.applicationContext) }
    val screenPrefs = settings.observeAsState(
        AppSettings.KEY_SHOW_SOURCE_ON_CARDS,
        AppSettings.KEY_CARD_BADGES,
        *AppSettings.extraInfoKeysOf(displaySection).toTypedArray(),
        AppSettings.KEY_CARD_PROGRESS_STYLE,
    ) {
        ContentListScreenPrefs(
            showSourceOnCards = isShowSourceOnCards,
            cardUiPrefs = ContentCardUiPrefs(
                badges = cardBadges,
                showExtraInfo = showExtraInfoOf(displaySection),
                cardProgressStyle = cardProgressStyle,
            ),
        )
    }.value
    val showSourceOnCards = screenPrefs.showSourceOnCards
    val isVerticalCardListAnimationEnabled = false
    val cardUiPrefs = screenPrefs.cardUiPrefs

    val range = rangeSelection?.let {
        RangeSelectionCover(it.active,
            org.skepsun.kototoro.core.ui.glass.LocalGlassPrefs.current?.isReducedVisualEffectsEnabled == true)
    }
    val topBarInset = contentPadding.calculateTopPadding()
    val actionInset = if (range?.active == true) {
        WindowInsets.navigationBarsIgnoringVisibility.asPaddingValues().calculateBottomPadding() + selectionBottomInset
    } else 0.dp
    val innerPadding = remember(contentPadding, topBarInset, actionInset) {
        PaddingValues(
            top = topBarInset,
            bottom = maxOf(actionInset, contentPadding.calculateBottomPadding()),
            start = contentPadding.calculateLeftPadding(LayoutDirection.Ltr),
            end = contentPadding.calculateRightPadding(LayoutDirection.Ltr),
        )
    }
    Box(modifier = modifier.fillMaxSize()) {
        KototoroPullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = onRefresh,
            modifier = Modifier.fillMaxSize(),
            enabled = pullRefreshEnabled,
            indicatorTopInset = innerPadding,
        ) {
            if (pagingItemCount == 0 && pagingRefreshState is LoadState.Loading) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    KototoroLoadingIndicator()
                }
            } else if (pagingEmptyError != null) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    ErrorStateCard(
                        item = pagingEmptyError,
                        onRetry = onRetry,
                        onSecondaryAction = secondaryAction,
                        focusRequester = firstContentFocusRequester.takeIf { isTvPresentation && hasErrorFocusTarget },
                    )
                }
            } else if (itemCount == 0 && !isRefreshing && listHeader == null) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = stringResource(R.string.nothing_found),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                when (listMode) {
                    ListMode.GRID,
                    ListMode.COMPACT_GRID,
                    ListMode.MOVIE_GRID,
                    ListMode.COMPACT_MOVIE_GRID -> {
                        val posterStyle = listMode.gridPosterCardStyle(effectiveGridScale)
                        val actualGridState = gridState ?: rememberLazyGridState()
                        ScrollToTopEffect {
                            scrollToTopAfterPagingSettles(pagingItems) {
                                actualGridState.scrollToItem(0)
                            }
                        }
                        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                            val gridSpacing = GridSpacing
                            val innerHorizontalPadding = innerPadding.calculateLeftPadding(LayoutDirection.Ltr) +
                                innerPadding.calculateRightPadding(LayoutDirection.Ltr)
                            val horizontalPadding = innerHorizontalPadding + GridHorizontalPadding * 2
                            val availableWidth = (maxWidth - horizontalPadding).coerceAtLeast(1.dp)
                            val gridColumns = remember(availableWidth, posterStyle.itemWidth, gridSpacing) {
                                resolveGridColumnCount(
                                    availableWidth = availableWidth,
                                    targetItemWidth = posterStyle.itemWidth,
                                    spacing = gridSpacing,
                                )
                            }
                            val effectivePosterStyle = remember(availableWidth, gridColumns, gridSpacing, posterStyle) {
                                resolveGridPosterCardStyle(
                                    baseStyle = posterStyle,
                                    availableWidth = availableWidth,
                                    columns = gridColumns,
                                    spacing = gridSpacing,
                                )
                            }
                            val returnBuild = rememberGridReturnBuild(actualGridState, constraints.maxWidth)
                            val gridContentPadding = PaddingValues(
                                start = innerPadding.calculateLeftPadding(LayoutDirection.Ltr) + GridHorizontalPadding,
                                top = innerPadding.calculateTopPadding(),
                                end = innerPadding.calculateRightPadding(LayoutDirection.Ltr) + GridHorizontalPadding,
                                bottom = innerPadding.calculateBottomPadding(),
                            )

                            ContentCollectionGrid(
                                count = itemCount,
                                key = ::itemKey,
                                contentType = ::itemContentType,
                                fullSpan = { peekItem(it) !is ContentGridModel },
                                columns = GridCells.Fixed(gridColumns),
                                state = actualGridState,
                                contentPadding = gridContentPadding,
                                horizontalArrangement = Arrangement.spacedBy(gridSpacing),
                                verticalArrangement = Arrangement.spacedBy(
                                    posterGridRowSpacing(titleOnCover = listMode.hasTitleOverlay),
                                ),
                                canLoadMore = canLoadMore,
                                visibleThreshold = loadMoreVisibleThreshold,
                                onLoadMore = onLoadMore,
                                header = listHeader?.let { header -> {
                                    Box(Modifier.fillMaxWidth().horizontalBleed(GridHorizontalPadding)) { header() }
                                } },
                                modifier = Modifier.fillMaxSize()
                                    .rangeGesture(rangeSelection, actualGridState, gridContentPadding)
                                    .then(if (isTvPresentation) Modifier.focusGroup() else Modifier),
                            ) { index ->
                                GridReturnItem(returnBuild, itemKey(index)) {
                                    val listModel = getItem(index) ?: return@GridReturnItem
                                    if (listModel is ContentGridModel) {
                                        Box(
                                            modifier = Modifier.fillMaxWidth(),
                                            contentAlignment = Alignment.TopCenter,
                                        ) {
                                            KototoroContentCardGrid(
                                                item = listModel,
                                                range = range,
                                                isSelected = listModel.id in selectedItemsIds,
                                                isHighlighted = listModel.id == highlightedItemId,
                                                onClick = { coverBounds ->
                                                    returnBuild.onOpen(itemKey(index))
                                                    onPrepareItemTransition(listModel, coverBounds)
                                                    onItemClick(listModel)
                                                },
                                                onLongClick = { onItemLongClick(listModel) },
                                                sharedTransitionEnabled = sharedTransitionEnabled,
                                                sharedElementInstanceKey = sharedElementInstanceKey,
                                                showSourceInfo = showSourceOnCards,
                                                gridScale = effectiveGridScale,
                                                cardStyle = effectivePosterStyle,
                                                compactOverlay = listMode.hasTitleOverlay,
                                                cellContentPadding = PaddingValues(0.dp),
                                                uiPrefs = cardUiPrefs,
                                                focusRequester = firstContentFocusRequester.takeIf {
                                                    isTvPresentation && listModel.id == focusTargetId
                                                },
                                                onFocused = { focusedContentId = listModel.id },
                                                modifier = Modifier.width(effectivePosterStyle.itemWidth),
                                            )
                                        }
                                    } else {
                                        SupplementaryListItem(
                                            item = listModel,
                                            listMode = listMode,
                                            gridScale = effectiveGridScale,
                                            horizontalBleed = GridHorizontalPadding,
                                            onQuickFilterOptionClick = onQuickFilterOptionClick,
                                            showQuickFilterInline = showQuickFilterInline,
                                            leadingContent = quickFilterLeadingContent,
                                            onEmptyActionClick = onEmptyActionClick,
                                            onHeaderToggle = onHeaderToggle,
                                            onRetry = onRetry,
                                            onSecondaryAction = secondaryAction,
                                            errorFocusRequester = firstContentFocusRequester.takeIf {
                                                isTvPresentation && index == errorFocusIndex
                                            },
                                        )
                                    }
                                }
                            }
                            if (showScrollbar) {
                                VerticalScrollbar(
                                    state = actualGridState,
                                    contentPadding = innerPadding,
                                )
                            }
                        }
                    }
                    ListMode.LIST -> {
                        val actualListState = listState ?: rememberLazyListState()
                        ScrollToTopEffect {
                            scrollToTopAfterPagingSettles(pagingItems) {
                                actualListState.scrollToItem(0)
                            }
                        }
                        ContentCollectionColumn(
                            count = itemCount,
                            key = ::itemKey,
                            contentType = ::itemContentType,
                            state = actualListState,
                            contentPadding = innerPadding,
                            header = listHeader,
                            canLoadMore = canLoadMore,
                            visibleThreshold = loadMoreVisibleThreshold,
                            onLoadMore = onLoadMore,
                            modifier = Modifier.fillMaxSize()
                                .rangeGesture(rangeSelection, actualListState, innerPadding)
                                .then(if (isTvPresentation) Modifier.focusGroup() else Modifier),
                        ) { index ->
                            val listModel = getItem(index) ?: return@ContentCollectionColumn
                            VerticalRailAnimatedVisibility(
                                animationKey = itemKey(index),
                                index = index,
                                listState = actualListState,
                                isAnimationEnabled = isVerticalCardListAnimationEnabled,
                            ) { animatedModifier ->
                                if (listModel is ContentCompactListModel) {
                                    KototoroContentCardList(
                                        item = listModel,
                                        showSourceInSubtitle = displaySection == ListDisplaySection.HISTORY,
                                        range = range,
                                        isSelected = listModel.id in selectedItemsIds,
                                        isHighlighted = listModel.id == highlightedItemId,
                                        sharedTransitionEnabled = sharedTransitionEnabled,
                                        sharedElementInstanceKey = sharedElementInstanceKey,
                                        uiPrefs = cardUiPrefs,
                                        focusRequester = firstContentFocusRequester.takeIf {
                                            isTvPresentation && listModel.id == focusTargetId
                                        },
                                        onFocused = { focusedContentId = listModel.id },
                                        onClick = { coverBounds ->
                                            onPrepareItemTransition(listModel, coverBounds)
                                            onItemClick(listModel)
                                        },
                                        onLongClick = { onItemLongClick(listModel) },
                                        modifier = animatedModifier,
                                    )
                                } else {
                                    Box(modifier = animatedModifier) {
                                        SupplementaryListItem(
                                            item = listModel,
                                            listMode = listMode,
                                            gridScale = effectiveGridScale,
                                            onQuickFilterOptionClick = onQuickFilterOptionClick,
                                            showQuickFilterInline = showQuickFilterInline,
                                            leadingContent = quickFilterLeadingContent,
                                            onEmptyActionClick = onEmptyActionClick,
                                            onHeaderToggle = onHeaderToggle,
                                            onRetry = onRetry,
                                            onSecondaryAction = secondaryAction,
                                            errorFocusRequester = firstContentFocusRequester.takeIf {
                                                isTvPresentation && index == errorFocusIndex
                                            },
                                        )
                                    }
                                }
                            }
                        }
                        if (showScrollbar) {
                            VerticalScrollbar(
                                state = actualListState,
                                contentPadding = innerPadding,
                            )
                        }
                    }
                    ListMode.DETAILED_LIST -> {
                        val actualListState = detailedListState ?: rememberLazyListState()
                        ScrollToTopEffect {
                            scrollToTopAfterPagingSettles(pagingItems) {
                                actualListState.scrollToItem(0)
                            }
                        }
                        ContentCollectionColumn(
                            count = itemCount,
                            key = ::itemKey,
                            contentType = ::itemContentType,
                            state = actualListState,
                            contentPadding = innerPadding,
                            header = listHeader,
                            canLoadMore = canLoadMore,
                            visibleThreshold = loadMoreVisibleThreshold,
                            onLoadMore = onLoadMore,
                            modifier = Modifier.fillMaxSize()
                                .rangeGesture(rangeSelection, actualListState, innerPadding)
                                .then(if (isTvPresentation) Modifier.focusGroup() else Modifier),
                        ) { index ->
                            val listModel = getItem(index) ?: return@ContentCollectionColumn
                            VerticalRailAnimatedVisibility(
                                animationKey = itemKey(index),
                                index = index,
                                listState = actualListState,
                                isAnimationEnabled = isVerticalCardListAnimationEnabled,
                            ) { animatedModifier ->
                                if (listModel is ContentDetailedListModel) {
                                    KototoroContentCardDetailedList(
                                        item = listModel,
                                        showSourceInSubtitle = displaySection == ListDisplaySection.HISTORY,
                                        range = range,
                                        isSelected = listModel.id in selectedItemsIds,
                                        isHighlighted = listModel.id == highlightedItemId,
                                        sharedTransitionEnabled = sharedTransitionEnabled,
                                        sharedElementInstanceKey = sharedElementInstanceKey,
                                        uiPrefs = cardUiPrefs,
                                        focusRequester = firstContentFocusRequester.takeIf {
                                            isTvPresentation && listModel.id == focusTargetId
                                        },
                                        onFocused = { focusedContentId = listModel.id },
                                        onClick = { coverBounds ->
                                            onPrepareItemTransition(listModel, coverBounds)
                                            onItemClick(listModel)
                                        },
                                        onLongClick = { onItemLongClick(listModel) },
                                        modifier = animatedModifier,
                                    )
                                } else {
                                    Box(modifier = animatedModifier) {
                                        SupplementaryListItem(
                                            item = listModel,
                                            listMode = listMode,
                                            gridScale = effectiveGridScale,
                                            onQuickFilterOptionClick = onQuickFilterOptionClick,
                                            showQuickFilterInline = showQuickFilterInline,
                                            leadingContent = quickFilterLeadingContent,
                                            onEmptyActionClick = onEmptyActionClick,
                                            onHeaderToggle = onHeaderToggle,
                                            onRetry = onRetry,
                                            onSecondaryAction = secondaryAction,
                                            errorFocusRequester = firstContentFocusRequester.takeIf {
                                                isTvPresentation && index == errorFocusIndex
                                            },
                                        )
                                    }
                                }
                            }
                        }
                        if (showScrollbar) {
                            VerticalScrollbar(
                                state = actualListState,
                                contentPadding = innerPadding,
                            )
                        }
                    }
                }
            }
        }

        // Selection Contextual TopBar overlay
        AnimatedVisibility(
            visible = showInlineSelectionTopBar && selectedItemsIds.isNotEmpty(),
            enter = if (inlineSelectionBarAnimated) {
                slideInVertically(initialOffsetY = { -it })
            } else {
                EnterTransition.None
            },
            exit = if (inlineSelectionBarAnimated) {
                slideOutVertically(targetOffsetY = { -it })
            } else {
                ExitTransition.None
            },
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            val selectedModels = (pagingItems?.itemSnapshotList?.items ?: items)
                .mapNotNull { it as? ContentListModel }
                .filter { it.id in selectedItemsIds }
            val isAllNonLocal = selectedModels.none { it.manga.isLocal }

            KototoroSelectionTopBar(
                selectedCount = selectedItemsIds.size,
                loadedSelectionCount = loadedSelectionCount,
                isAllNonLocal = isAllNonLocal,
                isSingleSelection = selectedItemsIds.size == 1,
                showRemoveOption = showRemoveOption,
                supportedActions = inlineSelectionSupportedActions,
                includeContextualActions = inlineSelectionIncludeContextualActions,
                onClearSelection = onClearSelection,
                onActionClick = onSelectionAction
            )
        }
    }
}

private fun <T : Any> LazyPagingItems<T>.getDuringSnapshotChangeOrNull(index: Int): T? {
    if (index !in 0 until itemCount) return null
    return try {
        this[index]
    } catch (_: IndexOutOfBoundsException) {
        // Paging can publish a shorter snapshot after LazyLayout captured its previous item count.
        null
    }
}

internal fun resolveGridPosterCardStyle(
    baseStyle: CompactPosterCardStyle,
    availableWidth: androidx.compose.ui.unit.Dp,
    columns: Int,
    spacing: androidx.compose.ui.unit.Dp,
): CompactPosterCardStyle {
    val safeColumns = columns.coerceAtLeast(1)
    val cellWidth = (
        availableWidth.value -
            spacing.value * (safeColumns - 1)
        ).coerceAtLeast(1f) / safeColumns
    val stretchedWidth = cellWidth.dp
    if (stretchedWidth == baseStyle.itemWidth) {
        return baseStyle
    }
    val scale = stretchedWidth.value / baseStyle.itemWidth.value
    return baseStyle.copy(
        itemWidth = stretchedWidth,
        posterHeight = (baseStyle.posterHeight.value * scale).dp,
    )
}

internal fun resolveGridColumnCount(
    availableWidth: androidx.compose.ui.unit.Dp,
    targetItemWidth: androidx.compose.ui.unit.Dp,
    spacing: androidx.compose.ui.unit.Dp,
): Int {
    val minCellWidth = targetItemWidth.value * GridColumnMinFitRatio
    return floor(
        ((availableWidth.value + spacing.value) / (minCellWidth + spacing.value)).toDouble(),
    ).toInt().coerceAtLeast(1)
}

private fun Modifier.horizontalBleed(horizontal: androidx.compose.ui.unit.Dp): Modifier {
    if (horizontal <= 0.dp) return this
    return layout { measurable, constraints ->
        val bleedPx = horizontal.roundToPx()
        val placeable = measurable.measure(
            constraints.copy(maxWidth = constraints.maxWidth + bleedPx * 2),
        )
        layout(constraints.maxWidth, placeable.height) {
            placeable.placeRelative(-bleedPx, 0)
        }
    }
}

@Composable
private fun SupplementaryListItem(
    item: ListModel,
    listMode: ListMode,
    gridScale: Float,
    horizontalBleed: androidx.compose.ui.unit.Dp = 0.dp,
    onQuickFilterOptionClick: (ListFilterOption) -> Unit,
    showQuickFilterInline: Boolean,
    leadingContent: (@Composable () -> Unit)? = null,
    onEmptyActionClick: () -> Unit,
    onHeaderToggle: (String) -> Unit,
    onRetry: () -> Unit,
    onSecondaryAction: (Throwable) -> Unit,
    errorFocusRequester: FocusRequester? = null,
) {
    when (item) {
        is CollapsibleListHeader -> ChapterSectionHeader(
            text = item.text.toString(),
            // Same readability plate as the fixed group headers over artwork.
            modifier = Modifier.horizontalBleed(horizontalBleed).then(
                if (LocalBackgroundStyle.current.usesArtworkBackdrop) {
                    Modifier.background(MaterialTheme.colorScheme.surface.copy(alpha = 0.62f))
                } else {
                    Modifier
                },
            ),
            isCollapsible = item.isCollapsible,
            isExpanded = item.isExpanded,
            expandIcon = painterResource(R.drawable.ic_expand_more),
            onClick = { onHeaderToggle(item.groupId) },
        )
        is ListHeader -> ListHeaderItem(item, modifier = Modifier.horizontalBleed(horizontalBleed))
        is QuickFilter -> if (showQuickFilterInline) {
            QuickFilterSection(
                quickFilter = item,
                onQuickFilterOptionClick = onQuickFilterOptionClick,
                leadingContent = leadingContent,
                modifier = Modifier.horizontalBleed(horizontalBleed),
            )
        }
        is InfoModel -> InfoCard(item)
        is EmptyState -> EmptyStateCard(item, onEmptyActionClick)
        is ErrorState -> ErrorStateCard(item, onRetry, onSecondaryAction, errorFocusRequester)
        LoadingState -> LoadingStateItem(listMode = listMode, gridScale = gridScale)
    }
}

@Composable
private fun ListHeaderItem(
    item: ListHeader,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val title = item.getText(context)?.toString().orEmpty()
    if (title.isBlank()) return

    // Group headers (history dates, favourites/updates section labels) sit
    // directly on the page canvas. Over the artwork backdrop they get a
    // lightweight pill so the text stays readable on any image; on plain
    // backgrounds the plain text hierarchy is kept.
    val usesArtworkBackdrop = LocalBackgroundStyle.current.usesArtworkBackdrop

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = AppLayoutTokens.sectionHorizontalPadding, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (usesArtworkBackdrop) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.62f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.22f)),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
        } else {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (item.buttonTextRes != 0) {
            TvTextButton(onClick = {}) {
                Text(stringResource(item.buttonTextRes))
            }
        }
    }
}

@Composable
fun QuickFilterSection(
    quickFilter: QuickFilter,
    onQuickFilterOptionClick: (ListFilterOption) -> Unit,
    leadingContent: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
    appliedOnly: Boolean = false,
    verticalPadding: androidx.compose.ui.unit.Dp = 4.dp,
) {
    val context = LocalContext.current
    val isTvPresentation = LocalUiPresentationConfig.current.isTv
    val listState = rememberLazyListState()
    val entryPoint = remember(context.applicationContext) {
        runCatching {
            EntryPointAccessors.fromApplication(
                context.applicationContext,
                BaseApp.BaseAppEntryPoint::class.java,
            )
        }.getOrNull()
    }
    // Applied chips lead the rail, ahead of the group dropdowns: an applied filter that
    // sat off-screen (e.g. Downloaded, applied automatically while offline) left the page
    // looking empty with no visible reason.
    val railEntries: List<Any> = remember(quickFilter.items, quickFilter.groups, appliedOnly) {
        if (appliedOnly) {
            // The full pickers remain in the filter panel. Surface every selected item here, including
            // selections inside a group, so the reason for a narrowed or empty shelf stays visible.
            (quickFilter.items + quickFilter.groups.flatMap { it.items }).filter { it.isChecked }
        } else {
            val (checked, unchecked) = quickFilter.items.partition { chip -> chip.isChecked }
            checked + quickFilter.groups + unchecked
        }
    }
    // Applying a quick filter re-queries the list, and the rail is rebuilt from the new model: the
    // focus node under the pressed chip no longer exists, so Compose drops the focus to the nearest
    // ancestor. On a TV that ancestor is the nav rail, one CENTER press away from leaving the page.
    // Ask the rail for the focus back, but only when this rail fired the change - walking in from
    // the nav rail must leave the focus where the user put it.
    val rowFocusRequester = remember { FocusRequester() }
    var rowHasFocus by remember { mutableStateOf(false) }
    var restoreFocusTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(restoreFocusTick) {
        if (!isTvPresentation || restoreFocusTick == 0) return@LaunchedEffect
        repeat(20) {
            withFrameNanos { }
            if (rowHasFocus) return@LaunchedEffect
            runCatching { rowFocusRequester.requestFocus() }
        }
    }
    val applyQuickFilter: (ListFilterOption) -> Unit = { option ->
        restoreFocusTick++
        onQuickFilterOptionClick(option)
    }
    LazyRow(
        state = listState,
        contentPadding = PaddingValues(horizontal = AppLayoutTokens.sectionHorizontalPadding, vertical = verticalPadding),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = modifier
            .fillMaxWidth()
            .focusRequester(rowFocusRequester)
            .then(if (isTvPresentation) Modifier.focusGroup() else Modifier)
            .onFocusChanged { rowHasFocus = it.hasFocus },
    ) {
        leadingContent?.let { content ->
            item(key = "quick_filter_leading_content", contentType = "quick_filter_leading_content") {
                androidx.compose.runtime.CompositionLocalProvider(
                    androidx.compose.material3.LocalMinimumInteractiveComponentSize provides 0.dp,
                ) {
                    content()
                }
            }
        }
        items(
            items = railEntries,
            key = { entry ->
                if (entry is QuickFilterGroup) {
                    "filter_group:${entry.key}"
                } else {
                    val chip = entry as ChipModel
                    val option = chip.data as? ListFilterOption
                    option?.let { "${it::class.qualifiedName}:${it.hashCode()}" } ?: chip.hashCode()
                }
            },
            contentType = { entry -> if (entry is QuickFilterGroup) "filter_group" else "filter_chip" },
        ) { entry ->
            if (entry is QuickFilterGroup) {
                QuickFilterGroupChip(
                    group = entry,
                    context = context,
                    entryPoint = entryPoint,
                    onQuickFilterOptionClick = applyQuickFilter,
                )
                return@items
            }
            val chip = entry as ChipModel
            val option = chip.data as? ListFilterOption
            CompactChoicePill(
                selected = chip.isChecked,
                onClick = { option?.let(applyQuickFilter) },
                label = buildChipLabel(context, chip, entryPoint),
                enabled = option != null,
                leadingIcon = chipIcon(chip),
            )
        }
    }
}

@Composable
private fun QuickFilterGroupChip(
    group: QuickFilterGroup,
    context: android.content.Context,
    entryPoint: BaseApp.BaseAppEntryPoint?,
    onQuickFilterOptionClick: (ListFilterOption) -> Unit,
) {
    var expanded by remember(group.key) { mutableStateOf(false) }
    val selectedItems = group.items.filter(ChipModel::isChecked)
    val isSelected = selectedItems.isNotEmpty()
    Box {
        CompactChoicePill(
            selected = isSelected,
            onClick = { expanded = true },
            label = when (selectedItems.size) {
                0 -> stringResource(group.titleResId)
                1 -> buildChipLabel(context, selectedItems.single(), entryPoint)
                else -> stringResource(R.string.filter_group_selected_count,
                    stringResource(group.titleResId), selectedItems.size)
            },
            leadingIcon = {
                Icon(painterResource(group.iconResId), null, Modifier.size(QuickFilterChipIconSize))
            },
            trailingIcon = {
                Icon(painterResource(R.drawable.ic_expand_more), null, Modifier.size(QuickFilterChipIconSize))
            },
        )
        DropdownMenu(
            containerColor = MaterialTheme.colorScheme.popupMenuContainerColor(),
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            group.items.forEach { chip ->
                val option = chip.data as? ListFilterOption ?: return@forEach
                val itemColor = if (chip.isChecked) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurface
                }
                DropdownMenuItem(
                    text = {
                        Text(
                            text = buildChipLabel(context, chip, entryPoint),
                            color = itemColor,
                            fontWeight = if (chip.isChecked) {
                                androidx.compose.ui.text.font.FontWeight.SemiBold
                            } else {
                                androidx.compose.ui.text.font.FontWeight.Normal
                            },
                        )
                    },
                    onClick = {
                        // A remote has no "tap outside" to dismiss the popup with, and a menu that
                        // survives the choice both hides the result and keeps the focus in its own
                        // window, so close it on every pick.
                        expanded = false
                        onQuickFilterOptionClick(option)
                    },
                    // 菜单项是 M3 原生 DropdownMenuItem：遥控器能停上去，但没有任何可见反馈，
                    // 于是"停在菜单里"和"菜单没响应"看起来一模一样。这里补一个环。
                    modifier = Modifier.tvFocusable(shape = QuickFilterMenuItemShape, addFocusTarget = false),
                    leadingIcon = {
                        Icon(
                            painter = painterResource(
                                if (chip.isChecked) R.drawable.ic_check else chip.icon,
                            ),
                            contentDescription = null,
                            tint = itemColor,
                        )
                    },
                )
            }
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text(stringResource(R.string.reset_filter)) },
                onClick = {
                    expanded = false
                    selectedItems.forEach { chip ->
                        (chip.data as? ListFilterOption)?.let(onQuickFilterOptionClick)
                    }
                },
                modifier = Modifier.tvFocusable(
                    enabled = selectedItems.isNotEmpty(),
                    shape = QuickFilterMenuItemShape,
                    addFocusTarget = false,
                ),
                leadingIcon = {
                    Icon(
                        painter = painterResource(R.drawable.ic_clear_all),
                        contentDescription = null,
                    )
                },
                enabled = selectedItems.isNotEmpty(),
            )
        }
    }
}

@Composable
private fun InfoCard(item: InfoModel) {
    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = AppLayoutTokens.sectionHorizontalPadding, vertical = 8.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                painter = painterResource(item.icon),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(item.title),
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = stringResource(item.text),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun EmptyStateCard(
    item: EmptyState,
    onEmptyActionClick: () -> Unit,
) {
    val subtitleText = item.textSecondaryText?.toString()
    ContentCollectionEmpty(
        title = item.textPrimaryText?.toString() ?: stringResource(item.textPrimary),
        subtitle = if (item.textSecondary != 0 || !subtitleText.isNullOrBlank()) {
            subtitleText ?: stringResource(item.textSecondary)
        } else null,
        icon = if (item.icon != 0) ({
            Icon(painterResource(item.icon), contentDescription = null, modifier = Modifier.size(64.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }) else null,
        actionLabel = if (item.actionStringRes != 0) stringResource(item.actionStringRes) else null,
        onAction = onEmptyActionClick,
    )
}

@Composable
private fun ErrorStateCard(
    item: ErrorState,
    onRetry: () -> Unit,
    onSecondaryAction: (Throwable) -> Unit,
    focusRequester: FocusRequester? = null,
) {
    val initialActionModifier = rememberErrorInitialFocus(focusRequester)
    ContentCollectionError(
        title = stringResource(R.string.error_occurred),
        message = item.exception.localizedMessage ?: item.exception.javaClass.simpleName.orEmpty(),
        icon = {
            Icon(
                painter = painterResource(if (item.icon != 0) item.icon else R.drawable.ic_error_large),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
            )
        },
        retryLabel = if (item.canRetry) stringResource(item.buttonText.takeIf { it != 0 } ?: R.string.retry) else null,
        onRetry = onRetry,
        secondaryLabel = if (item.secondaryButtonText != 0) stringResource(item.secondaryButtonText) else null,
        onSecondary = { onSecondaryAction(item.exception) },
        retryModifier = if (item.canRetry) initialActionModifier else Modifier,
        secondaryModifier = if (!item.canRetry) initialActionModifier else Modifier,
    )
}

/**
 * A cold lazy layout can attach a focus node before its real button is placed. Requesting
 * focus from the parent at that point risks losing the focus as the first layout completes.
 * Wait for the actual action, and for keyboard input in a focused window. Confirm the
 * observed button focus across a frame, rather than trusting requestFocus's Boolean.
 */
@Composable
private fun rememberErrorInitialFocus(requester: FocusRequester?): Modifier {
    if (requester == null) return Modifier
    var isPlaced by remember(requester) { mutableStateOf(false) }
    var isFocused by remember(requester) { mutableStateOf(false) }
    var initialFocusSettled by remember(requester) { mutableStateOf(false) }
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    val keyboardMode = LocalInputModeManager.current.inputMode == InputMode.Keyboard
    LaunchedEffect(requester, isPlaced, windowFocused, keyboardMode) {
        if (!isPlaced || !windowFocused || !keyboardMode || initialFocusSettled) return@LaunchedEffect
        repeat(TvInitialFocusAttempts) {
            withFrameNanos { }
            if (!isFocused) runCatching { requester.requestFocus() }
            withFrameNanos { }
            if (isFocused) {
                initialFocusSettled = true
                return@LaunchedEffect
            }
        }
    }
    return Modifier
        .focusRequester(requester)
        .onFocusChanged { isFocused = it.isFocused }
        .onGloballyPositioned { isPlaced = it.size.width > 0 && it.size.height > 0 }
}

@Composable
private fun LoadingStateItem(
    listMode: ListMode,
    gridScale: Float,
) {
    when (listMode) {
        ListMode.GRID,
        ListMode.COMPACT_GRID,
        ListMode.MOVIE_GRID,
        ListMode.COMPACT_MOVIE_GRID -> GridLoadingSkeleton(listMode = listMode, gridScale = gridScale)
        ListMode.LIST,
        ListMode.DETAILED_LIST -> ContentListLoadingSkeleton(
            detailed = listMode == ListMode.DETAILED_LIST,
            contentPadding = PaddingValues(horizontal = AppLayoutTokens.sectionHorizontalPadding, vertical = 8.dp),
        )
    }
}

@Composable
private fun GridLoadingSkeleton(
    listMode: ListMode,
    gridScale: Float,
) {
    val posterStyle = listMode.gridPosterCardStyle(gridScale)
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = GridHorizontalPadding),
    ) {
        ContentGridLoadingSkeleton(
            columns = resolveGridColumnCount(maxWidth, posterStyle.itemWidth, GridSpacing),
            posterAspectRatio = posterStyle.itemWidth / posterStyle.posterHeight,
            spacing = GridSpacing,
            titleBelowPoster = !listMode.hasTitleOverlay,
        )
    }
}

@Composable
internal fun chipIcon(chip: ChipModel): (@Composable () -> Unit)? {
    if (chip.isChecked) {
        return {
            Icon(
                painter = painterResource(R.drawable.ic_check),
                contentDescription = null,
                modifier = Modifier.size(QuickFilterChipIconSize),
            )
        }
    }
    if (chip.iconData == null && chip.icon == 0) {
        return null
    }
    return {
        if (chip.iconData != null) {
            AsyncImage(
                model = chip.iconData,
                contentDescription = null,
                placeholder = painterResource(chip.icon.takeIf { it != 0 } ?: com.google.android.material.R.drawable.navigation_empty_icon),
                error = painterResource(chip.icon.takeIf { it != 0 } ?: com.google.android.material.R.drawable.navigation_empty_icon),
                modifier = Modifier.size(QuickFilterChipIconSize),
            )
        } else {
            Icon(
                painter = painterResource(chip.icon),
                contentDescription = null,
                tint = if (chip.tint == 0) LocalContentColor.current else MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(QuickFilterChipIconSize),
            )
        }
    }
}

@Composable
internal fun buildChipLabel(
    context: android.content.Context,
    chip: ChipModel,
    entryPoint: BaseApp.BaseAppEntryPoint?,
): String {
    val title = when {
        chip.titleResId != 0 -> stringResource(chip.titleResId)
        else -> resolveFilterChipTitle(context, chip, entryPoint)
    }
    return if (chip.counter > 0) {
        "$title ${chip.counter}"
    } else {
        title
    }
}

private fun resolveFilterChipTitle(
    context: android.content.Context,
    chip: ChipModel,
    entryPoint: BaseApp.BaseAppEntryPoint?,
): String {
    val sourceOption = chip.data as? ListFilterOption.Source
    if (sourceOption != null) {
        return resolveSourceTitleForUi(
            context = context,
            source = sourceOption.mangaSource,
            entryPoint = entryPoint,
        )
    }
    return chip.title?.toString().orEmpty()
}
