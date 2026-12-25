package org.skepsun.kototoro.main.ui.compose

import kotlin.math.roundToInt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.focus.onFocusChanged
import org.skepsun.kototoro.core.ui.compose.GlassDetailsMotion
import org.skepsun.kototoro.core.ui.compose.LocalGlassDetailsMotion
import org.skepsun.kototoro.core.ui.compose.OriginChromeVisibilityHost
import org.skepsun.kototoro.core.ui.compose.suppressTransitionInput
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.material3.MaterialTheme
import org.skepsun.kototoro.core.ui.compose.KototoroSlider
import org.skepsun.kototoro.core.ui.adaptive.tvSliderDpad
import org.skepsun.kototoro.core.ui.glass.resolveFallbackShadowElevation
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.prefs.FavoritesTabsPosition
import org.skepsun.kototoro.core.prefs.ListMode
import org.skepsun.kototoro.core.prefs.TopBarStyle
import org.skepsun.kototoro.explore.data.SourcePreset
import org.skepsun.kototoro.explore.ui.compose.ExploreSelectionTopBar
import org.skepsun.kototoro.explore.ui.compose.ExploreSourceSelectionTopBarState
import org.skepsun.kototoro.explore.ui.model.SourceTag
import org.skepsun.kototoro.parsers.model.ContentType
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.material3.Text
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import org.skepsun.kototoro.main.ui.compose.CompactFilterRailOverrideState
import org.skepsun.kototoro.main.ui.compose.CompactTabsTopBarOverrideState
import org.skepsun.kototoro.main.ui.compose.LayeredTopBarOverrideState
import org.skepsun.kototoro.list.domain.ListSortOrder
import org.skepsun.kototoro.list.ui.compose.GlassSelectionMotion
import androidx.compose.ui.tooling.preview.Preview
import org.skepsun.kototoro.core.ui.theme.KototoroTheme
import org.skepsun.kototoro.core.ui.theme.LocalInterfaceStyleTokens
import org.skepsun.kototoro.core.ui.edition.LocalUiEditionPolicy

@OptIn(ExperimentalSharedTransitionApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun BoxScope.MainTopChrome(
    effectiveTopBarOverrideState: TopBarOverrideState?,
    selectionMotion: GlassSelectionMotion,
    isLandscapeNavigation: Boolean,
    isLayeredSurface: Boolean,
    chromeSharedTransitionScope: SharedTransitionScope?,
    heroTransitionInProgress: Boolean,
    isDetailsChromeTransitionPending: Boolean,
    visibleStartInsetDp: androidx.compose.ui.unit.Dp,
    navigationInsetEdge: NavigationInsetEdge,
    verticalBarActions: VerticalBarActionsHost?,
    effectiveTopBarOffset: Float,
    autoHidden: Boolean = false,
    chromeAlpha: Float,
    glassOriginChromeActive: Boolean = false,
    searchOverlayFadeProvider: () -> Float = { 1f },
    onChromeFocusChanged: (Boolean) -> Unit = {},
    onTopBarHeightMeasured: (Int) -> Unit,
    query: String,
    titleRes: Int?,
    titleText: String? = null,
    subtitleText: String? = null,
    onSearchClick: () -> Unit,
    onClearSearchQuery: (() -> Unit)? = null,
    hideSearchTrigger: Boolean = false,
    onSearchAnchorBoundsChanged: (androidx.compose.ui.geometry.Rect) -> Unit = {},
    onOpenListOptions: () -> Unit,
    onSettingsClick: () -> Unit,
    onHelpClick: () -> Unit,
    onSourceSettingsClick: () -> Unit,
    onManageSourcesClick: () -> Unit,
    onTrackingAccountsClick: () -> Unit,
    isAppUpdateAvailable: Boolean,
    onAppUpdateClick: () -> Unit,
    isIncognitoModeEnabled: Boolean,
    onIncognitoToggle: () -> Unit,
    isLanguagePresetFilterVisible: Boolean,
    languagePresetEntries: List<SourcePreset>,
    activeLanguagePresetId: Long,
    onLanguagePresetSelected: (Long) -> Unit,
    onManageLanguagePresets: () -> Unit,
    reserveCompactTabsRail: Boolean,
    topTabsOverrideState: CompactTabsTopBarOverrideState?,
    topSegmentedSwitcherState: TopBarSegmentedSwitcherState? = null,
    topFilterRailOverrideState: CompactFilterRailOverrideState?,
    selectedContentType: ContentType?,
    enabledContentTypes: Set<ContentType>,
    isContentTypeFilterVisible: Boolean,
    onContentTypeSelected: (ContentType?) -> Unit,
    selectedSourceTags: Set<SourceTag>,
    sourceTagEntries: List<SourceTag>,
    enabledSourceTags: Set<SourceTag>,
    isSourceTagFilterVisible: Boolean,
    onSourceTagFilterClick: (android.view.View?) -> Boolean,
    onSourceTagSelected: (SourceTag?) -> Unit,
    sourceTagCustomMenuContent: (@Composable ((close: () -> Unit) -> Unit))? = null,
    supportsDisplayModeMenu: Boolean,
    currentListMode: ListMode,
    onListModeSelected: (ListMode) -> Unit,
    supportsGridSizeSlider: Boolean,
    gridSize: Int,
    displaySection: org.skepsun.kototoro.list.ui.ListDisplaySection? = null,
    onGridSizeChange: (Int) -> Unit,
    isBrowseTrackingRecommendationsEnabled: Boolean?,
    onBrowseTrackingRecommendationsChange: ((Boolean) -> Unit)?,
    isBrowseMoreTrackingRecommendationsEnabled: Boolean?,
    onBrowseMoreTrackingRecommendationsChange: ((Boolean) -> Unit)?,
    showSourceSettingsEntry: Boolean,
    showMoreActions: Boolean = true,
    contextualMenuActions: List<KototoroTopBarMenuAction>,
    onDisplayOptionsClick: (() -> Unit)? = null,
    sortOrders: List<org.skepsun.kototoro.list.domain.ListSortOrder> = emptyList(),
    videoSortLabels: Boolean = false,
    selectedSortOrder: org.skepsun.kototoro.list.domain.ListSortOrder? = null,
    onSortOrderSelected: (org.skepsun.kototoro.list.domain.ListSortOrder) -> Unit = {},
    displayOptionsExtraContent: (@Composable (() -> Unit) -> Unit)? = null,
    supportsSourceHealthToggle: Boolean = false,
    topBarStyle: TopBarStyle = TopBarStyle.EXPANDED_SEARCH,
    favoritesTabsPosition: FavoritesTabsPosition = FavoritesTabsPosition.BOTTOM_RAIL,
) {
    val glassMotion = LocalGlassDetailsMotion.current
    val fadeOriginTopChrome = glassOriginChromeActive && glassMotion != null && !glassMotion.reduced
    val selection = selectionMotion.toolbar
    val displayedOverride = selection ?: effectiveTopBarOverrideState
    val topChromeModifier = Modifier
        .align(if (isLandscapeNavigation) Alignment.TopStart else Alignment.TopCenter)
        .then(if (isLandscapeNavigation) Modifier.fillMaxWidth() else Modifier)
        .renderChromeInSharedTransitionOverlay(
            sharedTransitionScope = chromeSharedTransitionScope,
            zIndexInOverlay = 2f,
            renderInOverlay = {
                !fadeOriginTopChrome && (heroTransitionInProgress || isDetailsChromeTransitionPending)
            },
        )
        .suppressTransitionInput(fadeOriginTopChrome)
        // The glass selection header replaces the rail's top controls, including their backdrop.
        .navigationEdgePadding(navigationInsetEdge, if (selection == null) visibleStartInsetDp else 0.dp)
        .offset { androidx.compose.ui.unit.IntOffset(0, if (selection == null) effectiveTopBarOffset.toInt() else 0) }
        .onFocusChanged { focusState -> onChromeFocusChanged(focusState.hasFocus) }
        .graphicsLayer {
            val originAlpha = if (fadeOriginTopChrome) {
                GlassDetailsMotion.originChromeAlpha(glassMotion.revealMillis?.value ?: 0f)
            } else {
                1f
            }
            compositingStrategy = if (fadeOriginTopChrome) {
                CompositingStrategy.ModulateAlpha
            } else {
                CompositingStrategy.Auto
            }
            alpha = chromeAlpha * originAlpha * searchOverlayFadeProvider()
        }
        .onGloballyPositioned { coords -> onTopBarHeightMeasured(coords.size.height) }
        .then(selectionMotion.headerModifier())

    OriginChromeVisibilityHost(isVisible = { selection != null || !autoHidden }) {
        if (
            displayedOverride != null &&
            displayedOverride !is CompactTabsTopBarOverrideState &&
            displayedOverride !is TopBarSegmentedSwitcherState
        ) {
            MainSelectionTopChrome(
                effectiveTopBarOverrideState = displayedOverride,
                modifier = topChromeModifier,
            )
        } else {
            val topContent: @Composable (Modifier) -> Unit = { contentModifier ->
                KototoroTopBar(
                    query = query,
                    verticalBarActions = verticalBarActions,
                    titleRes = titleRes,
                    titleText = titleText,
                    subtitleText = subtitleText,
                    onSearchClick = onSearchClick,
                    onClearQuery = onClearSearchQuery,
                    hideSearchTrigger = hideSearchTrigger,
                    onSearchAnchorBoundsChanged = onSearchAnchorBoundsChanged,
                    onOpenListOptions = onOpenListOptions,
                    onSettingsClick = onSettingsClick,
                    onHelpClick = onHelpClick,
                    onSourceSettingsClick = onSourceSettingsClick,
                    onManageSourcesClick = onManageSourcesClick,
                    onTrackingAccountsClick = onTrackingAccountsClick,
                    isAppUpdateAvailable = isAppUpdateAvailable,
                    onAppUpdateClick = onAppUpdateClick,
                    isIncognitoModeEnabled = isIncognitoModeEnabled,
                    onIncognitoToggle = onIncognitoToggle,
                    isLanguagePresetFilterVisible = isLanguagePresetFilterVisible,
                    languagePresetEntries = languagePresetEntries,
                    activeLanguagePresetId = activeLanguagePresetId,
                    onLanguagePresetSelected = onLanguagePresetSelected,
                    onManageLanguagePresets = onManageLanguagePresets,
                    compactTabsState = topTabsOverrideState,
                    segmentedSwitcherState = topSegmentedSwitcherState,
                    filterRailState = topFilterRailOverrideState,
                    selectedContentType = selectedContentType,
                    enabledContentTypes = enabledContentTypes,
                    isContentTypeFilterVisible = isContentTypeFilterVisible,
                    onContentTypeSelected = onContentTypeSelected,
                    selectedSourceTags = selectedSourceTags,
                    sourceTagEntries = sourceTagEntries,
                    enabledSourceTags = enabledSourceTags,
                    isSourceTagFilterVisible = isSourceTagFilterVisible,
                    onSourceTagFilterClick = onSourceTagFilterClick,
                    onSourceTagSelected = onSourceTagSelected,
                    sourceTagCustomMenuContent = sourceTagCustomMenuContent,
                    supportsDisplayModeMenu = supportsDisplayModeMenu,
                    currentListMode = currentListMode,
                    onListModeSelected = onListModeSelected,
                    supportsGridSizeSlider = supportsGridSizeSlider,
                    gridSize = gridSize,
                    displaySection = displaySection,
                    onGridSizeChange = onGridSizeChange,
                    isBrowseTrackingRecommendationsEnabled = isBrowseTrackingRecommendationsEnabled,
                    onBrowseTrackingRecommendationsChange = onBrowseTrackingRecommendationsChange,
                    isBrowseMoreTrackingRecommendationsEnabled = isBrowseMoreTrackingRecommendationsEnabled,
                    onBrowseMoreTrackingRecommendationsChange = onBrowseMoreTrackingRecommendationsChange,
                    showSourceSettingsEntry = showSourceSettingsEntry,
                    showMoreActions = showMoreActions,
                    contextualMenuActions = contextualMenuActions,
                    onDisplayOptionsClick = onDisplayOptionsClick,
                    sortOrders = sortOrders,
                    videoSortLabels = videoSortLabels,
                    selectedSortOrder = selectedSortOrder,
                    onSortOrderSelected = onSortOrderSelected,
                    topBarStyle = topBarStyle,
                    favoritesTabsPosition = favoritesTabsPosition,
                    displayOptionsExtraContent = displayOptionsExtraContent,
                    supportsSourceHealthToggle = supportsSourceHealthToggle,
                    modifier = contentModifier,
                )
            }
            val useLayeredTopBarSurface = isLayeredSurface && !LocalUiEditionPolicy.current.isPureEdition
            val shouldShowBottomTabsRail = (reserveCompactTabsRail || topTabsOverrideState != null) &&
                favoritesTabsPosition == FavoritesTabsPosition.BOTTOM_RAIL
            if (shouldShowBottomTabsRail) {
                val tokens = LocalInterfaceStyleTokens.current
                val rowHeight = WindowInsets.statusBarsIgnoringVisibility.asPaddingValues().calculateTopPadding() +
                    tokens.mainTopBarHeight
                val rowHeightPx = with(LocalDensity.current) { tokens.mainTopBarHeight.roundToPx() }
                Box(modifier = topChromeModifier.height(rowHeight + tokens.minimumTouchTarget)) {
                    val rowModifier = Modifier.align(Alignment.TopCenter).fillMaxWidth()
                    if (useLayeredTopBarSurface) {
                        LayeredTopBarContainer(modifier = rowModifier) { topContent(Modifier) }
                    } else {
                        topContent(rowModifier)
                    }
                    if (topTabsOverrideState != null) {
                        CompactTopBarTabsRail(
                            state = topTabsOverrideState,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .offset {
                                    androidx.compose.ui.unit.IntOffset(
                                        0,
                                        (-effectiveTopBarOffset.toInt() - rowHeightPx).coerceAtLeast(0),
                                    )
                                },
                        )
                    }
                }
            } else if (useLayeredTopBarSurface) {
                LayeredTopBarContainer(modifier = topChromeModifier) { topContent(Modifier) }
            } else {
                topContent(topChromeModifier)
            }
        }
    }
}

@Composable
private fun LayeredTopBarContainer(modifier: Modifier, content: @Composable () -> Unit) {
    val containerColor = MaterialTheme.colorScheme.surfaceContainer
    Surface(
        shape = RoundedCornerShape(bottomStart = 16.dp, bottomEnd = 16.dp),
        color = containerColor,
        // A translucent artwork container cannot hide its own shadow at the rounded edge.
        shadowElevation = resolveFallbackShadowElevation(
            styleShadowElevation = 4.dp,
            containerAlpha = containerColor.alpha,
            flat = false,
        ),
        modifier = modifier,
        content = content,
    )
}

@Composable
internal fun FeedDisplayOptionsContent(
    feedLimit: Int,
    onFeedLimitChanged: (Int) -> Unit,
    onClearFeed: (() -> Unit)? = null,
) {
    val jumps = remember { listOf(50, 100, 200, 500, 1000, 2000) }
    val limitIndex = remember(feedLimit) { jumps.indexOf(feedLimit).coerceAtLeast(0) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.feed_visible_entries),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = feedLimit.toString(),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }
        KototoroSlider(
            value = limitIndex.toFloat(),
            onValueChange = { index ->
                onFeedLimitChanged(jumps[index.roundToInt()])
            },
            valueRange = 0f..(jumps.size - 1).toFloat(),
            steps = jumps.size - 2,
            modifier = Modifier
                .fillMaxWidth()
                // 遥控器上滑杆自己不带环也不会响应左右键，见 tvSliderDpad（手机上是 no-op）。
                .tvSliderDpad(
                    value = limitIndex.toFloat(),
                    valueRange = 0f..(jumps.size - 1).toFloat(),
                    onValueChange = { index -> onFeedLimitChanged(jumps[index.roundToInt()]) },
                    steps = jumps.size - 2,
                ),
        )
        if (onClearFeed != null) {
            androidx.compose.material3.TextButton(onClick = onClearFeed) {
                Text(stringResource(R.string.clear_updates_feed))
            }
        }
    }
}

@Composable
internal fun MainSelectionTopChrome(
    effectiveTopBarOverrideState: TopBarOverrideState,
    modifier: Modifier = Modifier,
) {
    when (effectiveTopBarOverrideState) {
        is ExploreSourceSelectionTopBarState -> {
            ExploreSelectionTopBar(
                selectedCount = effectiveTopBarOverrideState.selectedCount,
                isSingleSelection = effectiveTopBarOverrideState.isSingleSelection,
                canPin = effectiveTopBarOverrideState.canPin,
                canUnpin = effectiveTopBarOverrideState.canUnpin,
                canDisable = effectiveTopBarOverrideState.canDisable,
                canDelete = effectiveTopBarOverrideState.canDelete,
                markEmptyTitleRes = effectiveTopBarOverrideState.markEmptyTitleRes,
                onClearSelection = effectiveTopBarOverrideState.onClearSelection,
                onSettings = effectiveTopBarOverrideState.onSettings,
                onDisable = effectiveTopBarOverrideState.onDisable,
                onDelete = effectiveTopBarOverrideState.onDelete,
                onShortcut = effectiveTopBarOverrideState.onShortcut,
                onPin = effectiveTopBarOverrideState.onPin,
                onUnpin = effectiveTopBarOverrideState.onUnpin,
                onToggleEmptyAvailability = effectiveTopBarOverrideState.onToggleEmptyAvailability,
                modifier = modifier,
            )
        }

        is ContentSelectionTopBarOverrideState -> {
            if (effectiveTopBarOverrideState.glass != null) {
                org.skepsun.kototoro.list.ui.compose.GlassSelectionHeader(effectiveTopBarOverrideState, modifier)
            } else org.skepsun.kototoro.list.ui.compose.KototoroSelectionTopBar(
                selectedCount = effectiveTopBarOverrideState.selectedCount,
                isAllNonLocal = effectiveTopBarOverrideState.isAllNonLocal,
                isSingleSelection = effectiveTopBarOverrideState.isSingleSelection,
                showRemoveOption = effectiveTopBarOverrideState.showRemoveOption,
                supportedActions = effectiveTopBarOverrideState.supportedActions,
                allPinned = effectiveTopBarOverrideState.allPinned,
                preferredInlineActions = effectiveTopBarOverrideState.preferredInlineActions,
                removeActionIconRes = effectiveTopBarOverrideState.removeActionIconRes,
                removeActionTitleRes = effectiveTopBarOverrideState.removeActionTitleRes,
                fixActionTitleRes = effectiveTopBarOverrideState.fixActionTitleRes,
                includeContextualActions = effectiveTopBarOverrideState.includeContextualActions,
                loadedSelectionCount = effectiveTopBarOverrideState.loadedSelectionCount,
                onClearSelection = effectiveTopBarOverrideState.onClearSelection,
                onActionClick = effectiveTopBarOverrideState.onActionClick,
                modifier = modifier,
            )
        }

        is CompactTabsTopBarOverrideState -> Unit
        is TopBarSegmentedSwitcherState -> Unit
        is LayeredTopBarOverrideState -> Unit
    }
}

@Preview(showBackground = true)
@Composable
private fun FeedDisplayOptionsContentPreview() {
    KototoroTheme {
        FeedDisplayOptionsContent(
            feedLimit = 100,
            onFeedLimitChanged = {},
        )
    }
}
