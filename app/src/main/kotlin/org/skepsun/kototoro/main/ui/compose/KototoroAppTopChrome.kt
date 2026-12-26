package org.skepsun.kototoro.main.ui.compose

import kotlin.math.roundToInt
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.Bookmarks
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalAbsoluteTonalElevation
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import com.kyant.shapes.Capsule
import org.skepsun.kototoro.core.ui.glass.GlassDefaults
import org.skepsun.kototoro.core.ui.menu.MorphingAnchorAlignment
import org.skepsun.kototoro.core.ui.menu.MorphingAnchorMenuGeometry
import org.skepsun.kototoro.core.ui.menu.MorphingAnchorMenuStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.observeAsState
import org.skepsun.kototoro.core.ui.compose.CompactTopBarHorizontalPadding
import org.skepsun.kototoro.core.ui.compose.rememberSafePainter
import org.skepsun.kototoro.explore.domain.PureBrowseHomeMode
import org.skepsun.kototoro.explore.domain.PureBrowseHomePolicy
import org.skepsun.kototoro.explore.ui.PureLocalBrowseViewModel
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import org.skepsun.kototoro.scrobbling.common.ui.scrobblerIconTint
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
    supportsExtraInfoToggle: Boolean = true,
    topBarStyle: TopBarStyle = TopBarStyle.EXPANDED_SEARCH,
    favoritesTabsPosition: FavoritesTabsPosition = FavoritesTabsPosition.BOTTOM_RAIL,
    topBarLeadingContent: (@Composable () -> Unit)? = null,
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
                    titleRes = if (topBarLeadingContent != null) null else titleRes,
                    titleText = if (topBarLeadingContent != null) null else titleText,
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
                    supportsExtraInfoToggle = supportsExtraInfoToggle,
                    modifier = contentModifier,
                )
            }
            val tokens = LocalInterfaceStyleTokens.current
            val statusBarTopPadding = WindowInsets.statusBarsIgnoringVisibility.asPaddingValues().calculateTopPadding()
            val topBarWithOptionalLeading: @Composable (Modifier) -> Unit = { rowModifier ->
                if (topBarLeadingContent != null) {
                    Box(modifier = rowModifier) {
                        topContent(Modifier.fillMaxWidth())
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(
                                    top = statusBarTopPadding,
                                    start = CompactTopBarHorizontalPadding,
                                )
                                .height(tokens.mainTopBarHeight),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            topBarLeadingContent()
                        }
                    }
                } else {
                    topContent(rowModifier)
                }
            }
            val useLayeredTopBarSurface = isLayeredSurface && !LocalUiEditionPolicy.current.isPureEdition
            val shouldShowBottomTabsRail = (reserveCompactTabsRail || topTabsOverrideState != null) &&
                favoritesTabsPosition == FavoritesTabsPosition.BOTTOM_RAIL
            if (shouldShowBottomTabsRail) {
                val rowHeight = statusBarTopPadding + tokens.mainTopBarHeight
                val rowHeightPx = with(LocalDensity.current) { tokens.mainTopBarHeight.roundToPx() }
                Box(modifier = topChromeModifier.height(rowHeight + tokens.minimumTouchTarget)) {
                    val rowModifier = Modifier.align(Alignment.TopCenter).fillMaxWidth()
                    if (useLayeredTopBarSurface) {
                        LayeredTopBarContainer(modifier = rowModifier) { topBarWithOptionalLeading(Modifier) }
                    } else {
                        topBarWithOptionalLeading(rowModifier)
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
                LayeredTopBarContainer(modifier = topChromeModifier) { topBarWithOptionalLeading(Modifier) }
            } else {
                topBarWithOptionalLeading(topChromeModifier)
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

/**
 * Interactive top-bar site/mode switcher pill (`本地推荐 ▾` / `<tracker> ▾`) for Kototoro Pure's
 * Browse route, aligned to the exact height, capsule shape, border, and shadow metrics of the
 * right-side `TopBarControlSurface` and expanding in place via a 120Hz container morph.
 */
@Composable
internal fun PureBrowseTopBarSiteSwitcher(
    appSettings: AppSettings,
    modifier: Modifier = Modifier,
) {
    val storedBrowseChoice by appSettings.observeAsState(
        AppSettings.KEY_PURE_BROWSE_HOME_CHOICE,
    ) { pureBrowseHomeChoice }
    val preferredSite by appSettings.observeAsState(
        AppSettings.KEY_PREFERRED_TRACKING_SITE,
    ) { preferredTrackingSite }
    val localBrowseState by hiltViewModel<PureLocalBrowseViewModel>().uiState.collectAsStateWithLifecycle()
    val mangaServices = remember {
        PureBrowseHomePolicy.resolveMangaTrackingServices(ScrobblerService.entries)
    }
    val effectiveMode = PureBrowseHomePolicy.resolveEffectiveMode(
        storedChoice = storedBrowseChoice,
        hasReadingHistory = localBrowseState.hasReadingHistory,
    )
    val activeService = preferredSite.takeIf { it in mangaServices }
        ?: mangaServices.firstOrNull()
        ?: ScrobblerService.BANGUMI
    val tokens = LocalInterfaceStyleTokens.current
    val rootMenuHost = LocalRootGlassMenuHost.current
    val morphGroupKey = remember { Any() }
    var menuExpanded by remember { mutableStateOf(false) }
    var anchorBounds by remember { mutableStateOf<Rect?>(null) }

    Box(modifier = modifier) {
        CompositionLocalProvider(
            LocalMinimumInteractiveComponentSize provides tokens.topBarButtonSize,
            LocalAbsoluteTonalElevation provides 0.dp,
        ) {
            Surface(
                onClick = { menuExpanded = true },
                modifier = Modifier
                    .height(tokens.topBarButtonSize)
                    .onGloballyPositioned { coords ->
                        anchorBounds = coords.boundsInRoot()
                    }
                    .graphicsLayer {
                        alpha = if (rootMenuHost?.isMorphActiveForGroup(morphGroupKey) == true) 0f else 1f
                    },
                shape = Capsule(),
                color = MaterialTheme.colorScheme.surfaceContainer,
                contentColor = MaterialTheme.colorScheme.onSurface,
                border = BorderStroke(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.24f),
                ),
                tonalElevation = 0.dp,
                shadowElevation = GlassDefaults.navigationShadowElevation,
            ) {
                PureBrowseSiteSwitcherLabel(
                    effectiveMode = effectiveMode,
                    activeService = activeService,
                )
            }
        }

        GlassDropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = { menuExpanded = false },
            useRootOverlay = true,
            anchorBounds = anchorBounds,
            morphSpec = RootMorphMenuSpec(
                alignment = MorphingAnchorAlignment.TopStart,
                groupKey = morphGroupKey,
                style = MorphingAnchorMenuStyle(
                    minWidth = 228.dp,
                    startCornerRadius = tokens.topBarButtonSize / 2f,
                    endCornerRadius = 22.dp,
                    startShadowElevation = GlassDefaults.navigationShadowElevation,
                    endShadowElevation = 8.dp,
                ),
                anchorContent = { progressProvider ->
                    PureBrowseSiteSwitcherLabel(
                        effectiveMode = effectiveMode,
                        activeService = activeService,
                        arrowProgressProvider = progressProvider,
                    )
                },
            ),
        ) {
            DropdownMenuItem(
                text = {
                    Column {
                        Text(
                            text = stringResource(R.string.pure_browse_local_home),
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = if (effectiveMode == PureBrowseHomeMode.LOCAL) {
                                FontWeight.SemiBold
                            } else {
                                FontWeight.Normal
                            },
                        )
                        Text(
                            text = stringResource(R.string.pure_browse_local_home_subtitle),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.AutoStories,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                },
                trailingIcon = if (effectiveMode == PureBrowseHomeMode.LOCAL) {
                    {
                        Icon(
                            imageVector = Icons.Filled.Check,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                } else {
                    null
                },
                onClick = {
                    menuExpanded = false
                    appSettings.pureBrowseHomeChoice = PureBrowseHomePolicy.CHOICE_LOCAL
                },
            )

            if (mangaServices.isNotEmpty()) {
                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 4.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                )
                mangaServices.forEach { candidate ->
                    val isSelected = effectiveMode == PureBrowseHomeMode.TRACKING && candidate == activeService
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = stringResource(candidate.titleResId),
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            )
                        },
                        leadingIcon = {
                            Icon(
                                painter = rememberSafePainter(candidate.iconResId),
                                contentDescription = null,
                                tint = scrobblerIconTint(candidate.iconResId),
                                modifier = Modifier.size(20.dp),
                            )
                        },
                        trailingIcon = if (isSelected) {
                            {
                                Icon(
                                    imageVector = Icons.Filled.Check,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        } else {
                            null
                        },
                        onClick = {
                            menuExpanded = false
                            appSettings.pureBrowseHomeChoice = PureBrowseHomePolicy.CHOICE_SITE
                            appSettings.preferredTrackingSite = candidate
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun PureBrowseSiteSwitcherLabel(
    effectiveMode: PureBrowseHomeMode,
    activeService: ScrobblerService,
    arrowProgressProvider: (() -> Float)? = null,
) {
    Row(
        modifier = Modifier.padding(start = 14.dp, end = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (effectiveMode == PureBrowseHomeMode.LOCAL) {
            Icon(
                imageVector = Icons.Rounded.AutoStories,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = stringResource(R.string.pure_browse_local_home),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        } else {
            Icon(
                painter = rememberSafePainter(activeService.iconResId),
                contentDescription = null,
                tint = scrobblerIconTint(activeService.iconResId),
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = stringResource(activeService.titleResId),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            imageVector = Icons.Filled.ArrowDropDown,
            contentDescription = stringResource(R.string.pure_browse_site_picker_desc),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .size(20.dp)
                .then(
                    if (arrowProgressProvider != null) {
                        Modifier.graphicsLayer {
                            val vp = MorphingAnchorMenuGeometry.clampVisualProgress(arrowProgressProvider())
                            rotationZ = 180f * (vp / 0.28f).coerceIn(0f, 1f)
                        }
                    } else {
                        Modifier
                    },
                ),
        )
    }
}

/**
 * Interactive top-bar favorites category switcher pill (`所有收藏 ▾` / `<category> ▾`) for Kototoro
 * Pure's Favorites route, aligned to the exact height, capsule shape, border, shadow, and 120Hz
 * in-place `TopStart` container morph of [PureBrowseTopBarSiteSwitcher].
 */
@Composable
internal fun PureFavoritesTopBarCategorySwitcher(
    state: TopBarLeadingPickerState,
    modifier: Modifier = Modifier,
) {
    if (state.items.isEmpty()) return
    val activeItem = state.items.firstOrNull { it.id == state.selectedItemId } ?: state.items.first()
    val tokens = LocalInterfaceStyleTokens.current
    val rootMenuHost = LocalRootGlassMenuHost.current
    val morphGroupKey = remember { Any() }
    var menuExpanded by remember { mutableStateOf(false) }
    var anchorBounds by remember { mutableStateOf<Rect?>(null) }

    Box(modifier = modifier) {
        CompositionLocalProvider(
            LocalMinimumInteractiveComponentSize provides tokens.topBarButtonSize,
            LocalAbsoluteTonalElevation provides 0.dp,
        ) {
            Surface(
                onClick = { menuExpanded = true },
                modifier = Modifier
                    .height(tokens.topBarButtonSize)
                    .onGloballyPositioned { coords ->
                        anchorBounds = coords.boundsInRoot()
                    }
                    .graphicsLayer {
                        alpha = if (rootMenuHost?.isMorphActiveForGroup(morphGroupKey) == true) 0f else 1f
                    },
                shape = Capsule(),
                color = MaterialTheme.colorScheme.surfaceContainer,
                contentColor = MaterialTheme.colorScheme.onSurface,
                border = BorderStroke(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.24f),
                ),
                tonalElevation = 0.dp,
                shadowElevation = GlassDefaults.navigationShadowElevation,
            ) {
                PureFavoritesCategorySwitcherLabel(
                    title = activeItem.title,
                )
            }
        }

        GlassDropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = { menuExpanded = false },
            useRootOverlay = true,
            anchorBounds = anchorBounds,
            morphSpec = RootMorphMenuSpec(
                alignment = MorphingAnchorAlignment.TopStart,
                groupKey = morphGroupKey,
                style = MorphingAnchorMenuStyle(
                    minWidth = 220.dp,
                    startCornerRadius = tokens.topBarButtonSize / 2f,
                    endCornerRadius = 22.dp,
                    startShadowElevation = GlassDefaults.navigationShadowElevation,
                    endShadowElevation = 8.dp,
                ),
                anchorContent = { progressProvider ->
                    PureFavoritesCategorySwitcherLabel(
                        title = activeItem.title,
                        arrowProgressProvider = progressProvider,
                    )
                },
            ),
        ) {
            state.items.forEach { item ->
                val isSelected = item.id == activeItem.id
                DropdownMenuItem(
                    text = {
                        Text(
                            text = item.title,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    trailingIcon = if (isSelected) {
                        {
                            Icon(
                                imageVector = Icons.Filled.Check,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    } else {
                        null
                    },
                    onClick = {
                        menuExpanded = false
                        if (!isSelected) {
                            state.onItemSelected(item.id)
                        }
                    },
                )
            }

            val manageTitleRes = state.manageActionTitleRes
            val onManageClick = state.onManageActionClick
            if (manageTitleRes != null && onManageClick != null) {
                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 4.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                )
                DropdownMenuItem(
                    text = {
                        Text(
                            text = stringResource(manageTitleRes),
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Tune,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    },
                    onClick = {
                        menuExpanded = false
                        onManageClick()
                    },
                )
            }
        }
    }
}

@Composable
private fun PureFavoritesCategorySwitcherLabel(
    title: String,
    arrowProgressProvider: (() -> Float)? = null,
) {
    Row(
        modifier = Modifier.padding(start = 14.dp, end = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Rounded.Bookmarks,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 152.dp),
        )
        Icon(
            imageVector = Icons.Filled.ArrowDropDown,
            contentDescription = stringResource(R.string.favourites_categories),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .size(20.dp)
                .then(
                    if (arrowProgressProvider != null) {
                        Modifier.graphicsLayer {
                            val vp = MorphingAnchorMenuGeometry.clampVisualProgress(arrowProgressProvider())
                            rotationZ = 180f * (vp / 0.28f).coerceIn(0f, 1f)
                        }
                    } else {
                        Modifier
                    },
                ),
        )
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
