package org.skepsun.kototoro.history.ui.compose

import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.clearAndSetSemantics
import org.skepsun.kototoro.core.ui.compose.suppressTransitionInput

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.prefs.ListMode
import org.skepsun.kototoro.core.ui.compose.AppLayoutTokens
import org.skepsun.kototoro.core.ui.page.PageSummaryHeader
import org.skepsun.kototoro.main.ui.compose.rememberMainContentFocusAnchorRequester
import org.skepsun.kototoro.core.ui.compose.performSelectionHapticFeedback
import org.skepsun.kototoro.list.ui.ContentListViewModel
import org.skepsun.kototoro.list.ui.compose.KototoroContentListScreen
import org.skepsun.kototoro.list.ui.compose.SelectionAction
import org.skepsun.kototoro.list.ui.compose.rememberRetainedPagingSnapshotState
import org.skepsun.kototoro.list.ui.model.ContentListModel
import org.skepsun.kototoro.list.ui.model.ListModel
import org.skepsun.kototoro.list.ui.model.QuickFilter
import org.skepsun.kototoro.list.domain.ListFilterOption
import androidx.paging.compose.LazyPagingItems
import org.skepsun.kototoro.search.ui.compose.LibrarySearchBanner
import org.skepsun.kototoro.search.ui.compose.LocalTopBarShowsActiveLibraryQuery

@Composable
fun HistoryScreen(
    contentPadding: PaddingValues = PaddingValues(0.dp),
    items: List<ListModel>,
    pagingItems: LazyPagingItems<ListModel>? = null,
    headerQuickFilter: QuickFilter? = null,
    listMode: ListMode,
    isRefreshing: Boolean,
    pullRefreshEnabled: Boolean = true,
    isStatsEnabled: Boolean,
    gridScale: Float,
    selectedItemsIds: Set<Long>,
    rangeSelection: org.skepsun.kototoro.list.ui.compose.GlassListSelection? = null,
    onRefresh: () -> Unit,
    onLoadMore: () -> Unit,
    onPrepareItemTransition: (ContentListModel, Rect?) -> Unit,
    onItemClick: (ContentListModel) -> Unit,
    onItemLongClick: (ContentListModel) -> Unit,
    onClearSelection: () -> Unit,
    onSelectionAction: (SelectionAction) -> Unit,
    onStatsClick: () -> Unit,
    onQuickFilterOptionClick: (ListFilterOption) -> Unit,
    showQuickFilterInline: Boolean = true,
    showInlineSelectionTopBar: Boolean = true,
    viewModel: ContentListViewModel? = null,
    statsSummary: org.skepsun.kototoro.stats.domain.StatsDashboard? = null,
    libraryQuery: String = "",
    onClearLibraryQuery: () -> Unit = {},
    sourcePresetNotice: org.skepsun.kototoro.history.ui.HistorySourcePresetNotice? = null,
    onToggleSourcePreset: () -> Unit = {},
    onEmptyActionClick: () -> Unit = {},
    onHeaderToggle: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val hapticFeedback = LocalHapticFeedback.current
    val quickFilter = remember(items, headerQuickFilter) {
        headerQuickFilter ?: (items.firstOrNull { it is QuickFilter } as? QuickFilter)
    }
    val contentItems = remember(items) {
        items.filterNot { it is QuickFilter }
    }
    // Retained paging snapshot: keep the visible window and realign by anchor item
    // id across a details-page round trip (details refresh invalidates the Room
    // paging source while the list is off-screen; a plain index restore then
    // points at the wrong generation).
    val retainedState = viewModel?.let { vm ->
        rememberRetainedPagingSnapshotState(
            host = vm,
            retainEnabled = true,
            leadingItems = contentItems,
            lazyPagingItems = pagingItems,
            listMode = listMode,
        )
    }
    val listState = retainedState?.listState ?: rememberSaveable(saver = LazyListState.Saver) {
        LazyListState()
    }
    val detailedListState = retainedState?.detailedListState ?: rememberSaveable(saver = LazyListState.Saver) {
        LazyListState()
    }
    val gridState = retainedState?.gridState ?: rememberSaveable(saver = LazyGridState.Saver) {
        LazyGridState()
    }
    KototoroContentListScreen(
        displaySection = org.skepsun.kototoro.list.ui.ListDisplaySection.HISTORY,
        modifier = modifier,
        contentPadding = contentPadding,
        items = retainedState?.displayedItems ?: contentItems,
        pagingItems = retainedState?.displayedPagingItems ?: pagingItems,
        listMode = listMode,
        isRefreshing = isRefreshing ||
            (retainedState?.pagingIsRefreshing == true && retainedState.useRetainedPagingSnapshot == false),
        pullRefreshEnabled = pullRefreshEnabled,
        showScrollbar = true,
        showRemoveOption = true,
        onRefresh = onRefresh,
        onLoadMore = onLoadMore,
        gridScale = gridScale,
        selectedItemsIds = selectedItemsIds,
        rangeSelection = rangeSelection,
        onPrepareItemTransition = onPrepareItemTransition,
        onItemClick = { item ->
            if (rangeSelection?.active == true || selectedItemsIds.isNotEmpty()) {
                hapticFeedback.performSelectionHapticFeedback()
            } else retainedState?.let { state ->
                val (firstVisibleIndex, firstVisibleScrollOffset) = when (listMode) {
                    ListMode.GRID,
                    ListMode.COMPACT_GRID,
                    ListMode.MOVIE_GRID,
                    ListMode.COMPACT_MOVIE_GRID ->
                        state.gridState.firstVisibleItemIndex to state.gridState.firstVisibleItemScrollOffset
                    ListMode.LIST ->
                        state.listState.firstVisibleItemIndex to state.listState.firstVisibleItemScrollOffset
                    ListMode.DETAILED_LIST ->
                        state.detailedListState.firstVisibleItemIndex to state.detailedListState.firstVisibleItemScrollOffset
                }
                val snapshotItems = state.currentRetainedSnapshot
                    ?.takeIf { state.useRetainedPagingSnapshot }
                    ?.items
                    ?: pagingItems?.itemSnapshotList?.items.orEmpty()
                // History renders a section/list header row at layout index 0
                // ahead of any leading `items` and the paging rows.
                val pagingAnchorIndex = (firstVisibleIndex - contentItems.size - 1).coerceAtLeast(0)
                state.captureOnNavigate(
                    item,
                    snapshotItems,
                    firstVisibleIndex,
                    firstVisibleScrollOffset,
                    listMode,
                    pagingAnchorIndex,
                )
            }
            onItemClick(item)
        },
        onItemLongClick = onItemLongClick,
        onClearSelection = onClearSelection,
        onSelectionAction = onSelectionAction,
        onEmptyActionClick = onEmptyActionClick,
        onHeaderToggle = onHeaderToggle,
        showInlineSelectionTopBar = showInlineSelectionTopBar,
        gridState = gridState,
        listState = listState,
        detailedListState = detailedListState,
        listHeader = {
            val inactive = rangeSelection?.active == true
            androidx.compose.foundation.layout.Box(
                Modifier.suppressTransitionInput(inactive)
                    .then(if (inactive) Modifier.alpha(.56f).clearAndSetSemantics { } else Modifier),
            ) {
                HistoryHeader(
                    quickFilter = quickFilter.takeIf { showQuickFilterInline },
                    isStatsEnabled = isStatsEnabled,
                    onStatsClick = if (inactive) ({}) else onStatsClick,
                    onQuickFilterOptionClick = if (inactive) ({}) else onQuickFilterOptionClick,
                    statsSummary = statsSummary,
                    libraryQuery = libraryQuery,
                    onClearLibraryQuery = if (inactive) ({}) else onClearLibraryQuery,
                    sourcePresetNotice = sourcePresetNotice,
                    onToggleSourcePreset = if (inactive) ({}) else onToggleSourcePreset,
                )
            }
        },
    )
}

@Composable
private fun HistoryHeader(
    quickFilter: QuickFilter?,
    isStatsEnabled: Boolean,
    onStatsClick: () -> Unit,
    onQuickFilterOptionClick: (ListFilterOption) -> Unit,
    statsSummary: org.skepsun.kototoro.stats.domain.StatsDashboard?,
    libraryQuery: String,
    onClearLibraryQuery: () -> Unit,
    sourcePresetNotice: org.skepsun.kototoro.history.ui.HistorySourcePresetNotice?,
    onToggleSourcePreset: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
    ) {
        if (libraryQuery.isNotEmpty() && !LocalTopBarShowsActiveLibraryQuery.current) {
            LibrarySearchBanner(
                query = libraryQuery,
                onClear = onClearLibraryQuery,
                modifier = Modifier.padding(horizontal = AppLayoutTokens.screenHorizontalPadding),
            )
            Spacer(modifier = Modifier.height(8.dp))
        }
        if (sourcePresetNotice != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = AppLayoutTokens.screenHorizontalPadding)
                    .testTag(HISTORY_PRESET_NOTICE_TAG),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = if (sourcePresetNotice.isBypassed) {
                        stringResource(R.string.history_language_preset_ignored, sourcePresetNotice.presetTitle)
                    } else {
                        pluralStringResource(
                            R.plurals.history_language_preset_hidden,
                            sourcePresetNotice.hiddenCount,
                            sourcePresetNotice.presetTitle,
                            sourcePresetNotice.hiddenCount,
                        )
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onToggleSourcePreset) {
                    Text(
                        stringResource(
                            if (sourcePresetNotice.isBypassed) R.string.history_language_preset_apply
                            else R.string.history_language_preset_show_all,
                        ),
                    )
                }
            }
        }
        // While searching, the stats card only pushes the matches down.
        val showStats = isStatsEnabled && libraryQuery.isEmpty()
        // TV: whichever summary card is on screen is this page's first stop, so it is what DOWN from the
        // top bar's search controls lands on. Without it that DOWN falls out of the page and lands on the
        // navigation rail instead.
        val firstStopRequester = rememberMainContentFocusAnchorRequester(enabled = showStats)
        if (showStats && statsSummary != null && statsSummary.hasAnyActivity()) {
            HistoryStatsSummaryCard(
                dashboard = statsSummary,
                onClick = onStatsClick,
                modifier = Modifier
                    .padding(horizontal = AppLayoutTokens.screenHorizontalPadding)
                    .focusRequester(firstStopRequester),
            )
            Spacer(modifier = Modifier.height(10.dp))
        } else if (showStats) {
            HistoryStatsPlaceholderCard(
                onClick = onStatsClick,
                modifier = Modifier.focusRequester(firstStopRequester),
            )
            Spacer(modifier = Modifier.height(6.dp))
        }

        if (quickFilter != null) {
            // Sort once per filter change: called inline, withMacroOptionsFirst() built a new
            // QuickFilter and a new sorted items list on every recomposition, so the rail and the
            // list below it saw fresh input forever (re-measured every frame; the comparator was
            // still 1.2% of main-thread CPU on an untouched screen).
            val sortedQuickFilter = remember(quickFilter) { quickFilter.withMacroOptionsFirst() }
            org.skepsun.kototoro.list.ui.compose.QuickFilterSection(
                quickFilter = sortedQuickFilter,
                onQuickFilterOptionClick = onQuickFilterOptionClick,
            )
        }
    }
}

@Composable
private fun HistoryStatsPlaceholderCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    PageSummaryHeader(
        icon = painterResource(R.drawable.ic_bar_chart),
        title = stringResource(R.string.reading_stats),
        subtitle = stringResource(R.string.stats_total_time),
        onClick = onClick,
        modifier = modifier,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_arrow_forward),
            contentDescription = null,
            modifier = Modifier.size(16.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
        )
    }
}

private fun org.skepsun.kototoro.stats.domain.StatsDashboard.hasAnyActivity(): Boolean {
    return totalDuration > 0L || sessionCount > 0 || workCount > 0 || activeDays > 0
}

private fun QuickFilter.withMacroOptionsFirst(): QuickFilter {
    return copy(
        items = items.sortedBy { chip ->
            when (chip.data as? ListFilterOption) {
                ListFilterOption.Downloaded,
                is ListFilterOption.Macro,
                is ListFilterOption.Inverted -> 0
                is ListFilterOption.Tag -> 1
                is ListFilterOption.Source -> 2
                else -> 3
            }
        },
    )
}

internal const val HISTORY_PRESET_NOTICE_TAG = "history_language_preset_notice"
