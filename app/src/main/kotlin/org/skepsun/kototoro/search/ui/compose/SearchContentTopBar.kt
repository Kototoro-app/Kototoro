package org.skepsun.kototoro.search.ui.compose


import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.prefs.ListMode
import org.skepsun.kototoro.core.ui.compose.ImmersiveEdge
import org.skepsun.kototoro.core.ui.compose.ImmersiveEdgeBlur
import org.skepsun.kototoro.core.ui.compose.ImmersiveEdgeBlurTintScale
import org.skepsun.kototoro.core.ui.compose.ImmersiveEdgeGradient
import org.skepsun.kototoro.core.ui.compose.immersiveEdgeBlurRadius
import org.skepsun.kototoro.core.ui.compose.resolveTopImmersiveAlpha
import org.skepsun.kototoro.core.ui.glass.rememberGlassPrefsOrFallback

import org.skepsun.kototoro.list.domain.ListFilterOption
import org.skepsun.kototoro.list.ui.model.ContentListModel
import org.skepsun.kototoro.list.ui.model.QuickFilter
import org.skepsun.kototoro.space.domain.SpaceId
import org.skepsun.kototoro.parsers.model.ContentTag

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SearchContentTopBar(
    searchMode: Boolean,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    onSearchOpen: () -> Unit,
    onSearchClose: () -> Unit,
    onSearchSubmit: () -> Unit,
    focusRequester: FocusRequester,
    sourceTitle: String,
    activeQuery: String?,
    currentSortLabel: String,
    isFilterApplied: Boolean,
    quickFilter: QuickFilter?,
    contentItems: List<ContentListModel>,
    selectedTags: Set<ContentTag>,
    availableTags: List<ContentTag>,
    listMode: ListMode,
    gridSize: Int,
    topActionsHeight: Dp,
    collapseOffsetPx: Float,
    isRandomLoading: Boolean,
    activeSpaceId: SpaceId?,
    onBackClick: () -> Unit,
    onSpaceSwitcherClick: () -> Unit,
    onRandomClick: () -> Unit,
    onFilterClick: () -> Unit,
    onResetFilterClick: () -> Unit,
    onSettingsClick: () -> Unit,
    onListModeChange: (ListMode) -> Unit,
    onGridSizeChange: (Int) -> Unit,
    onClearActiveQuery: () -> Unit,
    onQuickFilterOptionClick: (ListFilterOption) -> Unit,
    onToggleTag: (ContentTag, Boolean) -> Unit,
    currentPage: Int? = null,
    pageControlsEnabled: Boolean = true,
    showPreviousPage: Boolean = false,
    onLoadPreviousPage: () -> Unit = {},
    onJumpToPage: () -> Unit = {},
    edgeBackdrop: Backdrop? = null,
    pinnedRowModifier: Modifier = Modifier,
) {
    val extractedTags = remember(contentItems, selectedTags, availableTags) {
        buildSourcePinnedTags(
            contentItems = contentItems,
            selectedTags = selectedTags,
            availableTags = availableTags,
        )
    }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val topActionsHeightPx = with(density) { topActionsHeight.toPx() }
    val topActionsCollapsedPx = collapseOffsetPx.coerceIn(0f, topActionsHeightPx)
    val topActionsVisibleHeight = with(density) { (topActionsHeightPx - topActionsCollapsedPx).coerceAtLeast(0f).toDp() }
    val compactTopBarAlpha = if (topActionsHeightPx == 0f) 1f else {
        ((topActionsHeightPx - topActionsCollapsedPx) / topActionsHeightPx).coerceIn(0f, 1f)
    }
    val topGradientAlpha = resolveTopImmersiveAlpha(
        contentScrollAlpha = (1f - compactTopBarAlpha).coerceIn(0f, 1f),
        chromeAlpha = compactTopBarAlpha,
    )
    val statusBarPadding = WindowInsets.statusBarsIgnoringVisibility.asPaddingValues()
    val statusBarTopPadding = statusBarPadding.calculateTopPadding()
    val glassPrefs = rememberGlassPrefsOrFallback()
    val immersiveStrength = (glassPrefs.immersiveStrengthPercent.coerceIn(0, 100)) / 100f
    val immersiveBaseColor = MaterialTheme.colorScheme.surface.copy(alpha = 1f)
    val isTopImmersiveEdge = glassPrefs.isTopImmersiveEdgeEnabled
    val edgeBlurRadius = if (edgeBackdrop != null) immersiveEdgeBlurRadius() else 0.dp
    val edgeTintScale = if (edgeBlurRadius > 0.dp) ImmersiveEdgeBlurTintScale else 1f
    // End at the bottom of the pinned chrome, where the list's content inset begins.
    var chromeHeightPx by remember { mutableIntStateOf(0) }
    val topEdgeHeight = with(density) { chromeHeightPx.toDp() }.coerceAtLeast(statusBarTopPadding)

    Box(
        modifier = Modifier.fillMaxWidth(),
    ) {
        if (isTopImmersiveEdge) {
            if (edgeBackdrop != null && edgeBlurRadius > 0.dp) {
                ImmersiveEdgeBlur(
                    backdrop = edgeBackdrop,
                    edge = ImmersiveEdge.TOP,
                    height = topEdgeHeight,
                    radius = edgeBlurRadius,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            ImmersiveEdgeGradient(
                height = topEdgeHeight,
                color = immersiveBaseColor.copy(
                    alpha = lerpFloat(0.72f, 0.98f, immersiveStrength) * edgeTintScale,
                ),
                edge = ImmersiveEdge.TOP,
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer { alpha = topGradientAlpha },
            )
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .onSizeChanged { chromeHeightPx = it.height }
                .padding(top = statusBarTopPadding),
        ) {
            if (searchMode) {
                SearchInputRow(
                    value = searchQuery,
                    onValueChange = onSearchQueryChange,
                    onClose = onSearchClose,
                    onSubmit = onSearchSubmit,
                    focusRequester = focusRequester,
                )
            } else {
                CollapsingBarSlot(
                    visibleHeight = topActionsVisibleHeight,
                    fullHeight = topActionsHeight,
                ) {
                    var showDisplayOptionsSheet by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }

                    SourceListTopActionsRow(
                        sourceTitle = sourceTitle,
                        currentSortLabel = currentSortLabel,
                        topBarAlpha = compactTopBarAlpha,
                        listMode = listMode,
                        gridSize = gridSize,
                        isFilterApplied = isFilterApplied,
                        isRandomLoading = isRandomLoading,
                        activeSpaceId = activeSpaceId,
                        onBackClick = onBackClick,
                        onSpaceSwitcherClick = onSpaceSwitcherClick,
                        onSearchClick = onSearchOpen,
                        onRandomClick = onRandomClick,
                        onFilterClick = onFilterClick,
                        onResetFilterClick = onResetFilterClick,
                        onSettingsClick = onSettingsClick,
                        onListModeChange = onListModeChange,
                        onGridSizeChange = onGridSizeChange,
                        onShowDisplayOptionsSheet = { showDisplayOptionsSheet = true }
                    )

                    if (showDisplayOptionsSheet) {
                        org.skepsun.kototoro.list.ui.compose.DisplayOptionsSheet(
                            supportsDisplayModeMenu = true,
                            currentListMode = listMode,
                            onListModeSelected = onListModeChange,
                            supportsGridSizeSlider = true,
                            gridSize = gridSize,
                            onGridSizeChange = onGridSizeChange,
                            // The results grid may sit in a split layout beside the
                            // filter panel, so a window-width column estimate lies.
                            supportsGridColumnsHint = false,
                            section = org.skepsun.kototoro.list.ui.ListDisplaySection.SEARCH,
                            onDismissRequest = { showDisplayOptionsSheet = false },
                        )
                    }
                }
            }

            if (!searchMode) {
                if (currentPage != null) {
                    Row(
                        modifier = pinnedRowModifier
                            .fillMaxWidth()
                            .height(SourcePageControlsHeight)
                            .padding(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(onClick = onJumpToPage, enabled = pageControlsEnabled) {
                            Text(stringResource(R.string.source_current_page, currentPage))
                        }
                        if (showPreviousPage) {
                            TextButton(onClick = onLoadPreviousPage, enabled = pageControlsEnabled) {
                                Text(stringResource(R.string.source_load_previous_page))
                            }
                        }
                    }
                }
                if (quickFilter != null) {
                    QuickFilterPinnedRow(
                        modifier = pinnedRowModifier,
                        quickFilter = quickFilter,
                        activeQuery = activeQuery,
                        onClearActiveQuery = onClearActiveQuery,
                        onQuickFilterOptionClick = onQuickFilterOptionClick,
                    )
                } else {
                    SourceTagsPinnedRow(
                        modifier = pinnedRowModifier,
                        tags = extractedTags,
                        selectedTags = selectedTags,
                        activeQuery = activeQuery,
                        onClearActiveQuery = onClearActiveQuery,
                        onToggleTag = onToggleTag,
                    )
                }
            }
        }
    }
}


internal val SourcePageControlsHeight = 48.dp
