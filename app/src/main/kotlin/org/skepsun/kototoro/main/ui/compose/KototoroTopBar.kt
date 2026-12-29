package org.skepsun.kototoro.main.ui.compose

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.foundation.shape.RoundedCornerShape
import com.kyant.shapes.Capsule
import com.kyant.shapes.RoundedRectangle
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberTooltipState
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.foundation.layout.width
import org.skepsun.kototoro.core.ui.adaptive.TabletVerticalBarControlWidth
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.material3.Surface
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt
import org.skepsun.kototoro.core.prefs.InterfaceStyle
import org.skepsun.kototoro.core.prefs.FavoritesTabsPosition
import org.skepsun.kototoro.core.prefs.TopBarStyle
import org.skepsun.kototoro.core.ui.buttons.IconButton
import org.skepsun.kototoro.core.ui.compose.LocalLiquidGlassBackdrop
import org.skepsun.kototoro.core.ui.glass.rememberGlassControlPressIndication
import org.skepsun.kototoro.core.ui.glass.rememberGlassPressIndication
import kotlinx.coroutines.delay
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.prefs.ListMode
import org.skepsun.kototoro.core.ui.compose.CompactTopBarHorizontalPadding
import org.skepsun.kototoro.core.ui.compose.CompactTopBarItemSpacing
import org.skepsun.kototoro.core.ui.compose.CompactTopBarPillHeight
import org.skepsun.kototoro.core.ui.compose.CompactTopBarPillShape
import org.skepsun.kototoro.core.ui.compose.ContentSourceIcon
import org.skepsun.kototoro.core.ui.adaptive.LocalUiPresentationConfig
import org.skepsun.kototoro.core.ui.adaptive.tvDownFocusLink
import org.skepsun.kototoro.core.ui.adaptive.tvFocusable
import org.skepsun.kototoro.core.ui.topbar.EnsureRailItemFullyVisible
import org.skepsun.kototoro.core.ui.topbar.RailSurface
import org.skepsun.kototoro.core.ui.topbar.TopBarFilterRail
import org.skepsun.kototoro.core.ui.topbar.TopBarSearchPillContent
import org.skepsun.kototoro.core.ui.topbar.TopBarTabsRail
import org.skepsun.kototoro.core.ui.topbar.TopBarTitleBlock
import org.skepsun.kototoro.core.ui.topbar.TopBarIconAction
import org.skepsun.kototoro.core.ui.topbar.SourceTypeMenuEntry
import org.skepsun.kototoro.core.ui.topbar.SourceTypeMenuItems
import org.skepsun.kototoro.core.ui.compose.rememberSafePainter
import org.skepsun.kototoro.core.ui.topbar.compactRailEdgeFade
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import org.skepsun.kototoro.core.ui.glass.GlassDefaults
import org.skepsun.kototoro.core.ui.glass.GlassComponentRole
import org.skepsun.kototoro.core.ui.glass.GlassSurface
import org.skepsun.kototoro.core.ui.glass.glassContainerShadow
import org.skepsun.kototoro.core.ui.edition.LocalUiEditionPolicy
import org.skepsun.kototoro.core.ui.menu.MorphingAnchorAlignment
import org.skepsun.kototoro.core.ui.menu.MorphingAnchorMenuStyle
import org.skepsun.kototoro.core.ui.theme.LocalBackgroundStyle
import org.skepsun.kototoro.core.ui.theme.LocalMaterialExpressiveComponentsEnabled
import org.skepsun.kototoro.core.ui.theme.LocalInterfaceStyle
import org.skepsun.kototoro.core.ui.theme.LocalInterfaceStyleTokens
import org.skepsun.kototoro.explore.data.SourcePreset
import org.skepsun.kototoro.list.domain.ListSortOrder
import org.skepsun.kototoro.explore.ui.model.SourceTag
import org.skepsun.kototoro.explore.ui.model.iconRes
import org.skepsun.kototoro.explore.ui.model.titleRes
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.model.ContentTag
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.search.ui.suggestion.model.SearchSuggestionItem
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlin.math.floor

/** Rails, title and search pill content are shared with the Windows host; this file adds glass and menus. */
private val glassRailSurface: RailSurface = { modifier -> TopBarControlSurface(modifier = modifier) {} }

/** A phone title needs a hard cap; a TV has room to spare, so the label must not be clipped to a stub. */
private val TopBarTitleMaxWidth = 120.dp
private val TopBarTitleCompactMaxWidth = 160.dp
private val TopBarTitleTvMaxWidth = 360.dp

data class KototoroTopBarMenuAction(
    val titleRes: Int,
    val iconRes: Int? = null,
    val onClick: () -> Unit,
)

/** The page's own [actions] as bar buttons when the bar has no ⋮ menu to hold them. */
internal fun inlineTopBarActions(
    showMoreActions: Boolean,
    actions: List<KototoroTopBarMenuAction>,
): List<TopBarSegmentedAction> = if (showMoreActions) {
    emptyList()
} else {
    actions.mapNotNull { action ->
        action.iconRes?.let { icon ->
            TopBarSegmentedAction(
                id = "inline_${action.titleRes}",
                iconRes = icon,
                contentDescriptionRes = action.titleRes,
                onClick = action.onClick,
            )
        }
    }
}

@Composable
private fun UpdateBadgeDot(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(8.dp)
            .background(MaterialTheme.colorScheme.error, RoundedCornerShape(percent = 50)),
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun KototoroTopBar(
    query: String,
    titleRes: Int? = null,
    titleText: String? = null,
    subtitleText: String? = null,
    onSearchClick: () -> Unit = {},
    onClearQuery: (() -> Unit)? = null,
    hideSearchTrigger: Boolean = false,
    onSearchAnchorBoundsChanged: (Rect) -> Unit = {},
    onOpenListOptions: () -> Unit = {},
    onSettingsClick: () -> Unit = {},
    onHelpClick: () -> Unit = {},
    onSourceSettingsClick: () -> Unit = {},
    onManageSourcesClick: () -> Unit = onSourceSettingsClick,
    onTrackingAccountsClick: () -> Unit = {},
    isAppUpdateAvailable: Boolean = false,
    onAppUpdateClick: () -> Unit = {},
    isLanguagePresetFilterVisible: Boolean = false,
    languagePresetEntries: List<SourcePreset> = emptyList(),
    activeLanguagePresetId: Long = -1L,
    onLanguagePresetSelected: (Long) -> Unit = {},
    onManageLanguagePresets: () -> Unit = {},
    compactTabsState: CompactTabsTopBarOverrideState? = null,
    segmentedSwitcherState: TopBarSegmentedSwitcherState? = null,
    filterRailState: CompactFilterRailOverrideState? = null,
    selectedContentType: ContentType? = null,
    enabledContentTypes: Set<ContentType> = setOf(ContentType.MANGA, ContentType.NOVEL, ContentType.VIDEO),
    isContentTypeFilterVisible: Boolean = true,
    onContentTypeSelected: (ContentType?) -> Unit = {},
    selectedSourceTags: Set<SourceTag> = emptySet(),
    sourceTagEntries: List<SourceTag> = SourceTag.quickFilterEntries,
    enabledSourceTags: Set<SourceTag> = sourceTagEntries.toSet(),
    isSourceTagFilterVisible: Boolean = true,
    onSourceTagFilterClick: (android.view.View?) -> Boolean = { false },
    onSourceTagSelected: (SourceTag?) -> Unit = {},
    /**
     * Optional page-provided content for the source-tag filter popup. When non-null it
     * replaces the default single-tag menu; [close] dismisses the popup.
     */
    sourceTagCustomMenuContent: (@Composable ((close: () -> Unit) -> Unit))? = null,
    supportsDisplayModeMenu: Boolean = false,
    currentListMode: ListMode = ListMode.GRID,
    onListModeSelected: (ListMode) -> Unit = {},
    supportsGridSizeSlider: Boolean = false,
    gridSize: Int = 100,
    displaySection: org.skepsun.kototoro.list.ui.ListDisplaySection? = null,
    onGridSizeChange: (Int) -> Unit = {},
    isBrowseTrackingRecommendationsEnabled: Boolean? = null,
    onBrowseTrackingRecommendationsChange: ((Boolean) -> Unit)? = null,
    isBrowseMoreTrackingRecommendationsEnabled: Boolean? = null,
    onBrowseMoreTrackingRecommendationsChange: ((Boolean) -> Unit)? = null,
    showSourceSettingsEntry: Boolean = false,
    // Without ⋮ the page's own actions become buttons; nothing else from that menu is shown.
    showMoreActions: Boolean = true,
    contextualMenuActions: List<KototoroTopBarMenuAction> = emptyList(),
    // When set, the "display options" menu item routes to a destination-owned
    // panel instead of the generic DisplayOptionsSheet (used by home to open
    // its three-section paged config).
    onDisplayOptionsClick: (() -> Unit)? = null,
    isIncognitoModeEnabled: Boolean = false,
    onIncognitoToggle: () -> Unit = {},
    isCollapsedFullyTransparent: Boolean = false,
    sortOrders: List<ListSortOrder> = emptyList(),
    videoSortLabels: Boolean = false,
    selectedSortOrder: ListSortOrder? = null,
    onSortOrderSelected: (ListSortOrder) -> Unit = {},
    displayOptionsExtraContent: (@Composable (() -> Unit) -> Unit)? = null,
    supportsSourceHealthToggle: Boolean = false,
    supportsExtraInfoToggle: Boolean = true,
    topBarStyle: TopBarStyle = TopBarStyle.EXPANDED_SEARCH,
    favoritesTabsPosition: FavoritesTabsPosition = FavoritesTabsPosition.BOTTOM_RAIL,
    verticalBarActions: VerticalBarActionsHost? = null,
    modifier: Modifier = Modifier,
) {
    var isMoreMenuExpanded by rememberSaveable { mutableStateOf(false) }
    var isLanguagePresetMenuExpanded by rememberSaveable { mutableStateOf(false) }
    // The segmented bar folds its filters into ⋮ when they do not fit beside the centred capsule;
    // these are the menus those folded entries open, hung off the same ⋮ button.
    var isOverflowContentTypeMenuExpanded by rememberSaveable { mutableStateOf(false) }
    var isOverflowSourceTagMenuExpanded by rememberSaveable { mutableStateOf(false) }
    var topBarMenuAnchorBounds by remember { mutableStateOf<Rect?>(null) }
    // The menus render in the root overlay, so when one closes nothing brings the ring back to the
    // button that opened it; on a remote the user then has to walk from the rail again.
    val moreMenuAnchorFocus = remember { FocusRequester() }
    val languagePresetAnchorFocus = remember { FocusRequester() }
    var showDisplayOptionsSheet by rememberSaveable { mutableStateOf(false) }
    var pendingListMode by remember(showDisplayOptionsSheet) { mutableStateOf(currentListMode) }
    var pendingGridSize by remember(showDisplayOptionsSheet) { mutableIntStateOf(gridSize) }

    if (!showDisplayOptionsSheet) {
        pendingListMode = currentListMode
        pendingGridSize = gridSize
    }

    val statusBarPadding = WindowInsets.statusBarsIgnoringVisibility.asPaddingValues()
    val tokens = LocalInterfaceStyleTokens.current
    val topBarControlHeight = tokens.topBarButtonSize
    val topBarIconSize = tokens.topBarIconSize
    val collapsedAlpha by animateFloatAsState(
        targetValue = if (isCollapsedFullyTransparent) 0f else 1f,
        label = "top_bar_alpha",
    )
    val uiPolicy = LocalUiEditionPolicy.current
    val isPureEdition = uiPolicy.isPureEdition
    val rootMenuHost = LocalRootGlassMenuHost.current
    val moreMenuMorphGroupKey = remember { Any() }
    val moreMenuMorphSpec = if (isPureEdition) {
        RootMorphMenuSpec(
            alignment = if (verticalBarActions?.isBarOnLeft == true) {
                MorphingAnchorAlignment.TopStart
            } else {
                MorphingAnchorAlignment.TopEnd
            },
            groupKey = moreMenuMorphGroupKey,
            style = MorphingAnchorMenuStyle(
                minWidth = 228.dp,
                startCornerRadius = topBarControlHeight / 2f,
                endCornerRadius = 22.dp,
                startShadowElevation = GlassDefaults.navigationShadowElevation,
                endShadowElevation = 8.dp,
            ),
            anchorContent = {
                Box(
                    modifier = Modifier.size(topBarControlHeight),
                    contentAlignment = Alignment.Center,
                ) {
                    Box {
                        Icon(
                            painter = painterResource(R.drawable.ic_more_vert),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(topBarIconSize),
                        )
                        if (isAppUpdateAvailable) {
                            UpdateBadgeDot(modifier = Modifier.align(Alignment.TopEnd))
                        }
                    }
                }
            },
        )
    } else {
        null
    }
    val useOverflowRootOverlay = LocalInterfaceStyle.current == InterfaceStyle.IOS || isPureEdition
    val omitTopBarSearchTrigger = uiPolicy.useFourTabWithDetachedSearch
    val topBarTitle = titleText ?: titleRes?.let { stringResource(it) }
    val isTvPresentation = LocalUiPresentationConfig.current.isTv
    // TV: the page under the bar publishes its first stop, so DOWN on a search control can leave the
    // chrome overlay instead of jumping out to the navigation rail (null off TV or before registration).
    val pageDownFocus = LocalMainContentFocusAnchor.current?.requester
    val switcherPlacement = segmentedSwitcherPlacement(segmentedSwitcherState, topBarStyle)
    // In expanded search, leave DOWN within the chrome to spatial search first. Linking the
    // search pill straight to the page would skip the switcher and make it unreachable.
    val contentDownFocus = pageDownFocus.takeUnless { switcherPlacement == SegmentedSwitcherPlacement.BELOW_BAR }
    var areCompactTabsExpanded by rememberSaveable { mutableStateOf(false) }
    val isInlineTabs = compactTabsState != null && favoritesTabsPosition == FavoritesTabsPosition.INLINE_RAIL
    val hidePrimaryControlsForTabs = isInlineTabs && areCompactTabsExpanded

    LaunchedEffect(compactTabsState, favoritesTabsPosition) {
        if (!isInlineTabs) {
            areCompactTabsExpanded = false
        }
    }

    val effectiveContentTypeFilterVisible = isContentTypeFilterVisible &&
        segmentedSwitcherState?.hideSourceFilters != true
    val effectiveSourceTagFilterVisible = isSourceTagFilterVisible &&
        segmentedSwitcherState?.hideSourceFilters != true
    val extraSegmentedActions = segmentedSwitcherState?.leadingExtraActions.orEmpty() +
        inlineTopBarActions(showMoreActions, contextualMenuActions)
    // Optional buttons left of ⋮, in order: page actions, content type, source tags. The segmented
    // bar keeps the first ones that fit beside its capsule and folds the rest into ⋮.
    val contentTypeFilterSlot = extraSegmentedActions.size
    val sourceTagFilterSlot = contentTypeFilterSlot + if (effectiveContentTypeFilterVisible) 1 else 0
    val optionalButtonCount = sourceTagFilterSlot + if (effectiveSourceTagFilterVisible) 1 else 0
    val hasRightActions = showMoreActions || optionalButtonCount > 0

    // The filter and ⋮ buttons. On the tablet's vertical bar they leave this row and the bar draws
    // them as its upper group (iPhone Duo puts the top bar's symbol items there); the menus and
    // their state stay here either way.
    // [shownOptional]: how many optional buttons stay in the bar; the others are entries of ⋮.
    val actionButtons: @Composable (Int, Boolean) -> Unit = { shownOptional, isLoneButtonHorizontal ->
        val contentTypeFolded = sourceTagFilterSlot > contentTypeFilterSlot && contentTypeFilterSlot >= shownOptional
        val sourceTagFolded = optionalButtonCount > sourceTagFilterSlot && sourceTagFilterSlot >= shownOptional
        val foldedActions = extraSegmentedActions.drop(shownOptional)
        extraSegmentedActions.take(shownOptional).forEach { action ->
            TopBarIconAction(
                icon = painterResource(action.iconRes),
                contentDescription = stringResource(action.contentDescriptionRes),
                onClick = action.onClick,
                modifier = Modifier.tvDownFocusLink(contentDownFocus),
                size = topBarControlHeight,
                iconSize = topBarIconSize,
                inactiveTint = MaterialTheme.colorScheme.onSurface,
            )
        }
        if (effectiveContentTypeFilterVisible && !contentTypeFolded) {
            SwipeableFilterChip(
                selectedType = selectedContentType,
                enabledTypes = enabledContentTypes,
                onTypeSelected = onContentTypeSelected,
                controlSize = topBarControlHeight,
                iconSize = topBarIconSize,
                modifier = Modifier.zIndex(1f),
                downFocusLink = contentDownFocus,
            )
        }
        if (effectiveSourceTagFilterVisible && !sourceTagFolded) {
            SourceTagDropdown(
                selectedTags = selectedSourceTags,
                entries = sourceTagEntries,
                enabledTags = enabledSourceTags,
                onButtonClickIntercept = onSourceTagFilterClick,
                onTagSelected = onSourceTagSelected,
                buttonSize = topBarControlHeight,
                iconSize = topBarIconSize,
                downFocusLink = contentDownFocus,
                customMenuContent = sourceTagCustomMenuContent,
            )
        }
        if (showMoreActions) {
            Box(
                modifier = Modifier.onGloballyPositioned {
                    topBarMenuAnchorBounds = it.boundsInRoot()
                },
            ) {
                TopBarIconAction(
                    icon = painterResource(R.drawable.ic_more_vert),
                    contentDescription = stringResource(R.string.more),
                    onClick = {
                        // The dismiss layer above leaves a hole
                        // over this anchor, so a tap lands here
                        // even while a menu is open: close any
                        // open menu, otherwise open the more menu.
                        if (
                            isMoreMenuExpanded || isLanguagePresetMenuExpanded ||
                            isOverflowContentTypeMenuExpanded || isOverflowSourceTagMenuExpanded
                        ) {
                            isMoreMenuExpanded = false
                            isLanguagePresetMenuExpanded = false
                            isOverflowContentTypeMenuExpanded = false
                            isOverflowSourceTagMenuExpanded = false
                        } else {
                            isMoreMenuExpanded = true
                        }
                    },
                    modifier = Modifier
                        .focusRequester(moreMenuAnchorFocus)
                        .tvDownFocusLink(contentDownFocus)
                        .then(
                            if (isPureEdition && !isLoneButtonHorizontal) {
                                Modifier.graphicsLayer {
                                    alpha = if (rootMenuHost?.isMorphActiveForGroup(moreMenuMorphGroupKey) == true) {
                                        0f
                                    } else {
                                        1f
                                    }
                                }
                            } else {
                                Modifier
                            },
                        ),
                    badge = isAppUpdateAvailable,
                    size = topBarControlHeight,
                    iconSize = topBarIconSize,
                    inactiveTint = MaterialTheme.colorScheme.onSurface,
                )
                GlassDropdownMenu(
                    expanded = isMoreMenuExpanded,
                    onDismissRequest = { isMoreMenuExpanded = false },
                    offset = androidx.compose.ui.unit.DpOffset(x = 0.dp, y = 4.dp),
                    alignToAnchorEnd = verticalBarActions?.isBarOnLeft != true,
                    useRootOverlay = useOverflowRootOverlay,
                    // Keep the toggle button's press gloss when the
                    // menu is dismissed by tapping it again.
                    anchorTapThrough = true,
                    anchorBounds = topBarMenuAnchorBounds,
                    anchorFocusRequester = moreMenuAnchorFocus,
                    shape = CompactTopBarPillShape,
                    style = GlassDefaults.subtleStyle(),
                    morphSpec = moreMenuMorphSpec,
                ) {
                if (shownOptional < optionalButtonCount) {
                    foldedActions.forEach { action ->
                        CompactDropdownMenuItem(
                            text = { CompactDropdownMenuText(stringResource(action.contentDescriptionRes)) },
                            leadingIcon = {
                                Icon(
                                    painter = painterResource(action.iconRes),
                                    contentDescription = null,
                                )
                            },
                            onClick = {
                                isMoreMenuExpanded = false
                                action.onClick()
                            },
                        )
                    }
                    if (contentTypeFolded) {
                        CompactDropdownMenuItem(
                            text = { CompactDropdownMenuText(stringResource(R.string.content_type_filter)) },
                            leadingIcon = {
                                Icon(
                                    painter = painterResource(R.drawable.ic_filter_content_type),
                                    contentDescription = null,
                                )
                            },
                            onClick = {
                                isMoreMenuExpanded = false
                                isOverflowContentTypeMenuExpanded = true
                            },
                        )
                    }
                    if (sourceTagFolded) {
                        CompactDropdownMenuItem(
                            text = { CompactDropdownMenuText(stringResource(R.string.filter)) },
                            leadingIcon = {
                                Icon(
                                    painter = rememberSafePainter(
                                        selectedSourceTags.singleOrNull()?.iconRes ?: R.drawable.ic_filter_menu,
                                    ),
                                    contentDescription = null,
                                )
                            },
                            onClick = {
                                isMoreMenuExpanded = false
                                if (!onSourceTagFilterClick(null)) {
                                    isOverflowSourceTagMenuExpanded = true
                                }
                            },
                        )
                    }
                    CompactDropdownMenuDivider()
                }
                if (supportsDisplayModeMenu || supportsGridSizeSlider || displayOptionsExtraContent != null) {
                    CompactDropdownMenuItem(
                        text = { CompactDropdownMenuText(stringResource(R.string.display_options)) },
                        leadingIcon = {
                            Icon(
                                painter = painterResource(R.drawable.ic_grid),
                                contentDescription = null,
                            )
                        },
                        onClick = {
                            isMoreMenuExpanded = false
                            val override = onDisplayOptionsClick
                            if (override != null) {
                                override()
                            } else {
                                showDisplayOptionsSheet = true
                            }
                        },
                    )

                    CompactDropdownMenuDivider()
                }
                if (isLanguagePresetFilterVisible) {
                    CompactDropdownMenuItem(
                        text = { CompactDropdownMenuText(stringResource(R.string.show_language_preset_filter)) },
                        leadingIcon = {
                            Icon(
                                painter = painterResource(R.drawable.ic_language),
                                contentDescription = null,
                            )
                        },
                        onClick = {
                            isMoreMenuExpanded = false
                            isLanguagePresetMenuExpanded = true
                        },
                    )
                    CompactDropdownMenuDivider()
                }
                if (showSourceSettingsEntry) {
                    CompactDropdownMenuItem(
                        text = { CompactDropdownMenuText(stringResource(R.string.extension_management)) },
                        leadingIcon = {
                            Icon(
                                painter = painterResource(R.drawable.ic_extension),
                                contentDescription = null,
                            )
                        },
                        onClick = {
                            isMoreMenuExpanded = false
                            onManageSourcesClick()
                        },
                    )
                    if (!isPureEdition) {
                        CompactDropdownMenuItem(
                            // Named after the page it opens. It used to read "Manage content sources",
                            // the same words as the extension manager entry right above it.
                            text = { CompactDropdownMenuText(stringResource(R.string.source_preferences)) },
                            leadingIcon = {
                                Icon(
                                    painter = painterResource(R.drawable.ic_manga_source),
                                    contentDescription = null,
                                )
                            },
                            onClick = {
                                isMoreMenuExpanded = false
                                onSourceSettingsClick()
                            },
                        )
                    }
                    CompactDropdownMenuItem(
                        text = { CompactDropdownMenuText(stringResource(R.string.tracking_accounts)) },
                        leadingIcon = {
                            Icon(
                                painter = painterResource(R.drawable.ic_user),
                                contentDescription = null,
                            )
                        },
                        onClick = {
                            isMoreMenuExpanded = false
                            onTrackingAccountsClick()
                        },
                    )
                    CompactDropdownMenuDivider()
                }
                contextualMenuActions.forEach { action ->
                    CompactDropdownMenuItem(
                        text = { CompactDropdownMenuText(stringResource(action.titleRes)) },
                        leadingIcon = action.iconRes?.let { iconRes ->
                            {
                                Icon(
                                    painter = painterResource(iconRes),
                                    contentDescription = null,
                                )
                            }
                        },
                        onClick = {
                            isMoreMenuExpanded = false
                            action.onClick()
                        },
                    )
                }
                if (contextualMenuActions.isNotEmpty()) {
                    CompactDropdownMenuDivider()
                }
                if (!isPureEdition) {
                    CompactDropdownMenuItem(
                        text = { CompactDropdownMenuText(stringResource(R.string.settings)) },
                        leadingIcon = {
                            Icon(
                                painter = painterResource(R.drawable.ic_settings),
                                contentDescription = null,
                            )
                        },
                        onClick = {
                            isMoreMenuExpanded = false
                            onSettingsClick()
                        },
                    )
                    CompactDropdownMenuItem(
                        text = { CompactDropdownMenuText(stringResource(R.string.help_and_feedback)) },
                        leadingIcon = {
                            Icon(
                                painter = painterResource(R.drawable.ic_info_outline),
                                contentDescription = null,
                            )
                        },
                        trailingIcon = if (isAppUpdateAvailable) {
                            { UpdateBadgeDot() }
                        } else {
                            null
                        },
                        onClick = {
                            isMoreMenuExpanded = false
                            onHelpClick()
                        },
                    )
                }
                CompactDropdownMenuItem(
                    text = { CompactDropdownMenuText(stringResource(R.string.incognito_mode)) },
                    leadingIcon = {
                        Icon(
                            painter = painterResource(R.drawable.ic_incognito),
                            contentDescription = null,
                        )
                    },
                    trailingIcon = {
                        Checkbox(
                            checked = isIncognitoModeEnabled,
                            onCheckedChange = null,
                        )
                    },
                    onClick = {
                        isMoreMenuExpanded = false
                        onIncognitoToggle()
                    },
                )
                }
            }
            GlassDropdownMenu(
                expanded = isLanguagePresetMenuExpanded,
                onDismissRequest = { isLanguagePresetMenuExpanded = false },
                offset = DpOffset(x = 0.dp, y = 4.dp),
                alignToAnchorEnd = verticalBarActions?.isBarOnLeft != true,
                useRootOverlay = useOverflowRootOverlay,
                // Keep the toggle button's press gloss when the
                // menu is dismissed by tapping it again.
                anchorTapThrough = true,
                anchorBounds = topBarMenuAnchorBounds,
                // The language presets hang off the same ⋮ button.
                anchorFocusRequester = moreMenuAnchorFocus,
                shape = CompactTopBarPillShape,
                style = GlassDefaults.subtleStyle(),
                morphSpec = moreMenuMorphSpec,
            ) {
                CompactDropdownMenuItem(
                    text = { CompactDropdownMenuText(stringResource(R.string.all)) },
                    onClick = {
                        onLanguagePresetSelected(-1L)
                        isLanguagePresetMenuExpanded = false
                    },
                    leadingIcon = {
                        Checkbox(
                            checked = activeLanguagePresetId <= 0L,
                            onCheckedChange = null,
                        )
                    },
                )
                languagePresetEntries.forEach { preset ->
                    CompactDropdownMenuItem(
                        text = { CompactDropdownMenuText(preset.title) },
                        onClick = {
                            onLanguagePresetSelected(preset.id)
                            isLanguagePresetMenuExpanded = false
                        },
                        leadingIcon = {
                            Checkbox(
                                checked = activeLanguagePresetId == preset.id,
                                onCheckedChange = null,
                            )
                        },
                    )
                }
                CompactDropdownMenuDivider()
                CompactDropdownMenuItem(
                    text = { CompactDropdownMenuText(stringResource(R.string.manage_language_presets)) },
                    leadingIcon = {
                        Icon(
                            painter = painterResource(R.drawable.ic_edit),
                            contentDescription = null,
                        )
                    },
                    onClick = {
                        isLanguagePresetMenuExpanded = false
                        onManageLanguagePresets()
                    },
                )
            }
            if (contentTypeFolded) {
                GlassDropdownMenu(
                    expanded = isOverflowContentTypeMenuExpanded,
                    onDismissRequest = { isOverflowContentTypeMenuExpanded = false },
                    offset = DpOffset(x = 0.dp, y = 4.dp),
                    alignToAnchorEnd = true,
                    useRootOverlay = useOverflowRootOverlay,
                    anchorTapThrough = true,
                    anchorBounds = topBarMenuAnchorBounds,
                    anchorFocusRequester = moreMenuAnchorFocus,
                    shape = CompactTopBarPillShape,
                    style = GlassDefaults.subtleStyle(),
                    morphSpec = moreMenuMorphSpec,
                ) {
                    OverflowContentTypeEntries.forEach { (type, labelRes) ->
                        val enabled = type == null || type in enabledContentTypes
                        CompactDropdownMenuItem(
                            text = { CompactDropdownMenuText(stringResource(labelRes)) },
                            enabled = enabled,
                            onClick = {
                                isOverflowContentTypeMenuExpanded = false
                                onContentTypeSelected(type)
                            },
                            leadingIcon = {
                                Checkbox(
                                    checked = selectedContentType.isOverflowContentType(type),
                                    onCheckedChange = null,
                                    enabled = enabled,
                                )
                            },
                        )
                    }
                }
            }
            if (sourceTagFolded) {
                val sortedSourceTags = remember(sourceTagEntries, selectedSourceTags) {
                    SourceTag.menuOrder(sourceTagEntries, selectedSourceTags)
                }
                GlassDropdownMenu(
                    expanded = isOverflowSourceTagMenuExpanded,
                    onDismissRequest = { isOverflowSourceTagMenuExpanded = false },
                    offset = DpOffset(x = 0.dp, y = 4.dp),
                    alignToAnchorEnd = true,
                    style = if (sourceTagCustomMenuContent != null) {
                        GlassDefaults.prominentStyle()
                    } else {
                        GlassDefaults.subtleStyle()
                    },
                    useRootOverlay = useOverflowRootOverlay,
                    anchorTapThrough = true,
                    anchorBounds = topBarMenuAnchorBounds,
                    anchorFocusRequester = moreMenuAnchorFocus,
                    morphSpec = moreMenuMorphSpec,
                ) {
                    val customContent = sourceTagCustomMenuContent
                    if (customContent != null) {
                        customContent { isOverflowSourceTagMenuExpanded = false }
                    } else {
                        SourceTypeMenuItems(
                            allLabel = stringResource(R.string.all),
                            entries = sortedSourceTags.map { tag ->
                                SourceTypeMenuEntry(
                                    key = tag,
                                    title = stringResource(tag.titleRes),
                                    icon = rememberSafePainter(tag.iconRes),
                                    selected = tag in selectedSourceTags,
                                    enabled = tag in enabledSourceTags,
                                )
                            },
                            onSelect = { tag ->
                                isOverflowSourceTagMenuExpanded = false
                                onSourceTagSelected(tag)
                            },
                        )
                    }
                }
            }

        }
    }
    val actionGroup: @Composable (Boolean, Int) -> Unit = { vertical, shownOptional ->
        val visibleButtons = (if (showMoreActions) 1 else 0) + minOf(optionalButtonCount, shownOptional)
        val isLoneButtonHorizontal = !vertical && visibleButtons <= 1
        TopBarControlSurface(
            // The right-side action group is a PillControl capsule like
            // the compact tab rails; it used to hard-disable the lens,
            // which made it inconsistent with every other pill (no lens
            // under any preset). Pill tuning (Control Center: refraction
            // 8/12) now keeps it safe on small capsules, so restore it.
            pressFeedbackEnabled = false,
            modifier = if (isPureEdition && isLoneButtonHorizontal) {
                Modifier.graphicsLayer {
                    alpha = if (rootMenuHost?.isMorphActiveForGroup(moreMenuMorphGroupKey) == true) 0f else 1f
                }
            } else {
                Modifier
            },
        ) {
            CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides topBarControlHeight) {
                if (vertical) {
                    Column(
                        modifier = Modifier
                            .width(TabletVerticalBarControlWidth)
                            .padding(vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        actionButtons(Int.MAX_VALUE, false)
                    }
                } else {
                    // A lone button fills the capsule exactly; the side padding would make it wider than tall.
                    Row(
                        modifier = Modifier
                            .widthIn(min = topBarControlHeight)
                            .height(topBarControlHeight)
                            .padding(horizontal = if (isLoneButtonHorizontal) 0.dp else 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        actionButtons(shownOptional, isLoneButtonHorizontal)
                    }
                }
            }
        }
    }
    if (verticalBarActions != null) {
        val latestActionGroup = rememberUpdatedState(actionGroup)
        DisposableEffect(verticalBarActions, hasRightActions) {
            if (!hasRightActions) {
                verticalBarActions.content = null
                onDispose { }
            } else {
                val slot: @Composable () -> Unit = { latestActionGroup.value(true, Int.MAX_VALUE) }
                verticalBarActions.content = slot
                onDispose {
                    if (verticalBarActions.content === slot) verticalBarActions.content = null
                }
            }
        }
    }

    val searchTriggerAnchorModifier = Modifier
        .onGloballyPositioned { coords ->
            if (!hideSearchTrigger) {
                onSearchAnchorBoundsChanged(coords.boundsInRoot())
            }
        }
        .graphicsLayer { alpha = if (hideSearchTrigger) 0f else 1f }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = statusBarPadding.calculateTopPadding())
    ) {
        if (segmentedSwitcherState != null && switcherPlacement == SegmentedSwitcherPlacement.IN_BAR) {
            CenteredTopBarRow(
                spacing = CompactTopBarItemSpacing,
                minSideWidth = topBarControlHeight,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(tokens.mainTopBarHeight)
                    .padding(horizontal = CompactTopBarHorizontalPadding)
                    .graphicsLayer { alpha = collapsedAlpha },
                startContent = {
                    if (omitTopBarSearchTrigger) {
                        Spacer(modifier = Modifier.size(topBarControlHeight))
                    } else {
                        TopBarControlSurface(
                            modifier = Modifier
                                .size(topBarControlHeight)
                                .then(searchTriggerAnchorModifier),
                        ) {
                            TopBarSearchTriggerButton(
                                onClick = onSearchClick,
                                tint = if (query.isNotBlank()) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                iconSize = topBarIconSize,
                                contentDownFocus = contentDownFocus,
                            )
                        }
                    }
                },
                centerContent = {
                    FloatingTopBarSegmentedCapsule(
                        state = segmentedSwitcherState,
                        height = topBarControlHeight,
                        iconSize = topBarIconSize,
                        downFocusLink = contentDownFocus,
                    )
                },
                endButtonCount = if (verticalBarActions == null && hasRightActions) {
                    (if (showMoreActions) 1 else 0) + optionalButtonCount
                } else {
                    0
                },
                endButtonSize = topBarControlHeight,
                endContent = { shownButtons ->
                    if (verticalBarActions == null && hasRightActions) {
                        actionGroup(false, if (showMoreActions) shownButtons - 1 else shownButtons)
                    }
                },
            )
        } else {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(tokens.mainTopBarHeight)
                .padding(horizontal = CompactTopBarHorizontalPadding)
                .graphicsLayer { alpha = collapsedAlpha },
            horizontalArrangement = Arrangement.spacedBy(CompactTopBarItemSpacing),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (isInlineTabs) {
                if (!omitTopBarSearchTrigger) {
                    AnimatedVisibility(
                        visible = !hidePrimaryControlsForTabs,
                        enter = fadeIn() + expandHorizontally(),
                        exit = shrinkHorizontally() + fadeOut(),
                    ) {
                        TopBarControlSurface(
                            modifier = Modifier
                                .size(topBarControlHeight)
                                .then(searchTriggerAnchorModifier),
                        ) {
                            TopBarSearchTriggerButton(
                                onClick = onSearchClick,
                                tint = if (query.isNotBlank()) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                iconSize = topBarIconSize,
                                contentDownFocus = contentDownFocus,
                            )
                        }
                    }
                }
                if (!topBarTitle.isNullOrBlank() && !hidePrimaryControlsForTabs) {
                    Text(
                        text = topBarTitle,
                        // A television has room for the whole name next to the tabs; 72 dp clipped
                        // "Favorites" into "Favo…" while the row had hundreds of pixels to spare.
                        modifier = Modifier.widthIn(max = if (isTvPresentation) 200.dp else 72.dp),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                InlineCompactTopBarTabsRail(
                    state = compactTabsState,
                    modifier = Modifier
                        .weight(1f, fill = true)
                        .widthIn(max = if (hidePrimaryControlsForTabs) Dp.Unspecified else 196.dp),
                    onExpandedChange = { areCompactTabsExpanded = it },
                )
            } else if (topBarStyle == TopBarStyle.COMPACT) {
                if (!omitTopBarSearchTrigger) {
                    TopBarControlSurface(
                        modifier = Modifier
                            .size(topBarControlHeight)
                            .then(searchTriggerAnchorModifier),
                    ) {
                        TopBarSearchTriggerButton(
                            onClick = onSearchClick,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            iconSize = topBarIconSize,
                            contentDownFocus = contentDownFocus,
                        )
                    }
                }
                if (!topBarTitle.isNullOrBlank()) {
                    if (compactTabsState != null && favoritesTabsPosition == FavoritesTabsPosition.TITLE_DROPDOWN) {
                        CompactCategoryTitle(
                            title = topBarTitle,
                            state = compactTabsState,
                            modifier = Modifier.widthIn(max = 140.dp),
                        )
                    } else {
                        TopBarTitleBlock(
                            topBarTitle,
                            subtitle = subtitleText,
                            maxWidth = if (isTvPresentation) TopBarTitleTvMaxWidth else TopBarTitleCompactMaxWidth,
                        )
                    }
                }
                Spacer(modifier = Modifier.weight(1f))
            } else {
                if (!topBarTitle.isNullOrBlank()) {
                    val maxWidth = if (isTvPresentation) TopBarTitleTvMaxWidth else TopBarTitleMaxWidth
                    if (compactTabsState != null && favoritesTabsPosition == FavoritesTabsPosition.TITLE_DROPDOWN) {
                        CompactCategoryTitle(
                            title = topBarTitle,
                            state = compactTabsState,
                            modifier = Modifier.widthIn(max = maxWidth),
                        )
                    } else {
                        TopBarTitleBlock(topBarTitle, subtitle = subtitleText, maxWidth = maxWidth)
                    }
                }
                TopBarControlSurface(
                    modifier = Modifier
                        .weight(1f)
                        .height(topBarControlHeight)
                        .then(searchTriggerAnchorModifier),
                ) {
                    TopBarSearchPillContent(
                        query = query,
                        placeholder = stringResource(R.string.search_bar_placeholder),
                        searchIcon = rememberVectorPainter(Icons.Filled.Search),
                        onClick = onSearchClick,
                        modifier = Modifier
                            .tvFocusable(shape = Capsule(), addFocusTarget = false)
                            .tvDownFocusLink(contentDownFocus),
                        iconSize = topBarIconSize,
                        searchLabel = stringResource(R.string.search),
                        onClearClick = onClearQuery,
                        clearIcon = rememberVectorPainter(Icons.Filled.Clear),
                        clearLabel = stringResource(R.string.clear),
                    )
                }
            }
            if (verticalBarActions == null && hasRightActions) {
                AnimatedVisibility(
                    visible = !hidePrimaryControlsForTabs,
                    enter = fadeIn() + expandHorizontally(expandFrom = Alignment.End),
                    exit = shrinkHorizontally(shrinkTowards = Alignment.End) + fadeOut(),
                ) {
                    actionGroup(false, Int.MAX_VALUE)
                }
            }
            }
        }
        if (segmentedSwitcherState != null && switcherPlacement == SegmentedSwitcherPlacement.BELOW_BAR) {
            // The search pill takes the bar's middle, so the switcher hangs centred just under it as a
            // smaller member of the same floating group; it sits in this column, so the bar's measured
            // height (and with it the content's top inset) includes it.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = BelowBarSwitcherBottomGap)
                    .graphicsLayer { alpha = collapsedAlpha },
                contentAlignment = Alignment.Center,
            ) {
                FloatingTopBarSegmentedCapsule(
                    state = segmentedSwitcherState,
                    height = BelowBarSwitcherHeight,
                    iconSize = 20.dp,
                    downFocusLink = pageDownFocus,
                )
            }
        }
        filterRailState?.let { state ->
            CompactTopBarFilterRail(
                state = state,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (
            showDisplayOptionsSheet &&
            (
                supportsDisplayModeMenu ||
                    supportsGridSizeSlider ||
                    onBrowseTrackingRecommendationsChange != null ||
                    sortOrders.isNotEmpty() ||
                    displayOptionsExtraContent != null
                )
        ) {
            org.skepsun.kototoro.list.ui.compose.DisplayOptionsSheet(
                supportsDisplayModeMenu = supportsDisplayModeMenu,
                supportsSourceHealthToggle = supportsSourceHealthToggle,
                supportsExtraInfoToggle = supportsExtraInfoToggle,
                currentListMode = pendingListMode,
                onListModeSelected = {
                    pendingListMode = it
                    onListModeSelected(it)
                },
                supportsGridSizeSlider = supportsGridSizeSlider,
                section = displaySection,
                gridSize = pendingGridSize,
                onGridSizeChange = {
                    pendingGridSize = it
                    onGridSizeChange(it)
                },
                sortOrders = sortOrders,
                videoSortLabels = videoSortLabels,
                selectedSortOrder = selectedSortOrder,
                onSortOrderSelected = onSortOrderSelected,
                extraContent = if (
                    displayOptionsExtraContent != null ||
                    (onBrowseTrackingRecommendationsChange != null && isBrowseTrackingRecommendationsEnabled != null)
                ) {
                    {
                        Column {
                            if (onBrowseTrackingRecommendationsChange != null && isBrowseTrackingRecommendationsEnabled != null) {
                                DisplayOptionsSwitchRow(
                                    title = stringResource(R.string.browse_tracking_recommendations),
                                    summary = stringResource(R.string.browse_tracking_recommendations_summary),
                                    checked = isBrowseTrackingRecommendationsEnabled,
                                    onCheckedChange = onBrowseTrackingRecommendationsChange,
                                )
                                if (
                                    isBrowseTrackingRecommendationsEnabled &&
                                    isBrowseMoreTrackingRecommendationsEnabled != null &&
                                    onBrowseMoreTrackingRecommendationsChange != null
                                ) {
                                    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                                    DisplayOptionsSwitchRow(
                                        title = stringResource(R.string.browse_more_tracking_recommendations),
                                        summary = stringResource(R.string.browse_more_tracking_recommendations_summary),
                                        checked = isBrowseMoreTrackingRecommendationsEnabled,
                                        onCheckedChange = onBrowseMoreTrackingRecommendationsChange,
                                    )
                                }
                            }
                            displayOptionsExtraContent?.let { content ->
                                if (onBrowseTrackingRecommendationsChange != null && isBrowseTrackingRecommendationsEnabled != null) {
                                    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                                }
                                content { showDisplayOptionsSheet = false }
                            }
                        }
                    }
                } else {
                    null
                },
                onDismissRequest = { showDisplayOptionsSheet = false },
            )
        }
    }
}

/**
 * Where the main top bar hands its action group when the tablet's vertical bar shows it. The bar
 * reads [content]; the top bar keeps owning the buttons' state and menus.
 */
@Stable
class VerticalBarActionsHost(val isBarOnLeft: Boolean = false) {
    var content: (@Composable () -> Unit)? by mutableStateOf(null)
}

private val TopBarControlCapsuleShape = Capsule()
private val InlineTopBarTabShape = RoundedCornerShape(8.dp)

@Composable
private fun TopBarSearchTriggerButton(
    onClick: () -> Unit,
    tint: Color,
    iconSize: Dp,
    contentDownFocus: FocusRequester?,
) {
    val searchLabel = stringResource(R.string.search)
    if (LocalInterfaceStyle.current == InterfaceStyle.IOS) {
        val pressIndication = rememberGlassControlPressIndication(
            componentRole = GlassComponentRole.PillControl,
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .tvFocusable(shape = TopBarControlCapsuleShape, addFocusTarget = false)
                .tvDownFocusLink(contentDownFocus)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = pressIndication,
                    role = Role.Button,
                    onClickLabel = searchLabel,
                    onClick = onClick,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Filled.Search,
                contentDescription = searchLabel,
                tint = tint,
                modifier = Modifier.size(iconSize),
            )
        }
    } else {
        IconButton(
            onClick = onClick,
            modifier = Modifier
                .fillMaxSize()
                .tvFocusable(shape = TopBarControlCapsuleShape, addFocusTarget = false)
                .tvDownFocusLink(contentDownFocus),
            colors = IconButtonDefaults.iconButtonColors(
                containerColor = Color.Transparent,
                contentColor = tint,
            ),
        ) {
            Icon(
                Icons.Filled.Search,
                contentDescription = searchLabel,
                modifier = Modifier.size(iconSize),
            )
        }
    }
}

@Composable
internal fun TopBarControlSurface(
    allowBackdrop: Boolean = true,
    lensEnabled: Boolean = true,
    pressFeedbackEnabled: Boolean = true,
    fallbackContainerColor: Color? = null,
    shadowElevation: Dp = GlassDefaults.navigationShadowElevation,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val expressive = LocalMaterialExpressiveComponentsEnabled.current
    // iOS top bar controls are fully pill-shaped (the upstream LiquidBottomTabs
    // track is a Capsule); capsule corners look correct for the 40–48.dp buttons.
    val shape = TopBarControlCapsuleShape
    val style = if (expressive) {
            GlassDefaults.topBarChromeStyle().copy(
                containerAlpha = 0.90f,
                borderAlpha = 0.24f,
                shadowElevation = shadowElevation,
            )
        } else {
            GlassDefaults.topBarChromeStyle().copy(shadowElevation = shadowElevation)
    }
    val backdrop = LocalLiquidGlassBackdrop.current
    val isIosStyle = LocalInterfaceStyle.current == InterfaceStyle.IOS
    val isArtworkBackground = LocalBackgroundStyle.current.usesArtworkBackdrop
    val useBackdrop = allowBackdrop &&
        isIosStyle &&
        backdrop != null
    if (useBackdrop) {
        GlassSurface(
            modifier = modifier,
            shape = shape,
            style = style,
            // Floating pill buttons are objects (not a bar), so they get the
            // PillControl role: uniform hairline chrome without the persistent
            // specular highlight that bars also avoid.
            componentRole = GlassComponentRole.PillControl,
            lensEnabled = lensEnabled,
            pressFeedbackEnabled = pressFeedbackEnabled,
            content = content,
        )
    } else if (fallbackContainerColor != null) {
        val effectiveFallbackContainerColor = if (!isIosStyle && isArtworkBackground) {
            fallbackContainerColor.copy(alpha = 1f)
        } else {
            fallbackContainerColor
        }
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
            Box(
                modifier = modifier
                    .glassContainerShadow(shape, shadowElevation)
                    .background(effectiveFallbackContainerColor, shape),
                content = content,
            )
        }
    } else {
        GlassSurface(
            modifier = modifier,
            shape = shape,
            style = style,
            // Floating pill buttons are objects (not a bar), so they get the
            // PillControl role: uniform hairline chrome without the persistent
            // specular highlight that bars also avoid.
            componentRole = GlassComponentRole.PillControl,
            lensEnabled = lensEnabled,
            pressFeedbackEnabled = pressFeedbackEnabled,
            content = content,
        )
    }
}

@Composable
fun CompactTopBarTabsRail(
    state: CompactTabsTopBarOverrideState,
    modifier: Modifier = Modifier,
) = TopBarTabsRail(
    items = state.items,
    selectedItemId = state.selectedItemId,
    onItemSelected = state.onItemSelected,
    surface = glassRailSurface,
    modifier = modifier,
    horizontalPadding = CompactTopBarHorizontalPadding,
    pagePosition = state.pagePosition,
    downFocusRequester = state.downFocusRequester,
)

@Composable
private fun CompactCategoryTitle(
    title: String,
    state: CompactTabsTopBarOverrideState,
    modifier: Modifier = Modifier,
) {
    val selectedTitle = state.items.firstOrNull { it.id == state.selectedItemId }?.title.orEmpty()
    var expanded by rememberSaveable { mutableStateOf(false) }
    var anchorBounds by remember { mutableStateOf<Rect?>(null) }
    val categoryMenuAnchorFocus = remember { FocusRequester() }

    Box(modifier = modifier.onGloballyPositioned { anchorBounds = it.boundsInRoot() }) {
        Column(
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .focusRequester(categoryMenuAnchorFocus)
                .clickable { expanded = !expanded }
                .padding(vertical = 2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = selectedTitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Icon(
                    painter = painterResource(R.drawable.ic_expand_more),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
        GlassDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            offset = DpOffset(x = 0.dp, y = 4.dp),
            useRootOverlay = LocalInterfaceStyle.current == InterfaceStyle.IOS,
            anchorTapThrough = true,
            anchorBounds = anchorBounds,
            anchorFocusRequester = categoryMenuAnchorFocus,
            style = GlassDefaults.subtleStyle(),
        ) {
            state.items.forEach { item ->
                CompactDropdownMenuItem(
                    text = { CompactDropdownMenuText(item.title) },
                    onClick = {
                        expanded = false
                        state.onItemSelected(item.id)
                    },
                    trailingIcon = {
                        if (item.id == state.selectedItemId) {
                            Icon(
                                painter = painterResource(R.drawable.ic_check),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun InlineCompactTopBarTabsRail(
    state: CompactTabsTopBarOverrideState,
    modifier: Modifier = Modifier,
    onExpandedChange: (Boolean) -> Unit = {},
) {
    val tokens = LocalInterfaceStyleTokens.current
    val density = LocalDensity.current
    val listState = rememberLazyListState()
    var restoreRequest by remember { mutableIntStateOf(0) }
    var previousSelectedItemId by remember { mutableStateOf<Long?>(null) }
    val selectedIndex = state.items.indexOfFirst { it.id == state.selectedItemId }
    EnsureRailItemFullyVisible(listState = listState, targetIndex = selectedIndex)
    val isScrollInProgress = listState.isScrollInProgress
    LaunchedEffect(isScrollInProgress) {
        if (isScrollInProgress) {
            onExpandedChange(true)
        } else {
            delay(900)
            onExpandedChange(false)
        }
    }
    LaunchedEffect(restoreRequest) {
        if (restoreRequest <= 0) {
            return@LaunchedEffect
        }
        onExpandedChange(true)
        delay(1600)
        if (!listState.isScrollInProgress) {
            onExpandedChange(false)
        }
    }
    LaunchedEffect(state.selectedItemId, selectedIndex) {
        val previous = previousSelectedItemId
        previousSelectedItemId = state.selectedItemId
        if (previous == null || previous == state.selectedItemId) {
            return@LaunchedEffect
        }
        if (selectedIndex < 0) {
            return@LaunchedEffect
        }
        if (state.autoExpandOnSelection) {
            onExpandedChange(true)
        }
        listState.animateScrollToItem(index = selectedIndex, scrollOffset = -with(density) { 24.dp.roundToPx() })
        if (state.autoExpandOnSelection) {
            delay(1600)
            if (!listState.isScrollInProgress) {
                onExpandedChange(false)
            }
        }
    }
    Box(
        modifier = modifier.height(tokens.minimumTouchTarget),
    ) {
        TopBarControlSurface(
            modifier = Modifier
                .fillMaxWidth()
                .height(tokens.topBarButtonSize)
                .align(Alignment.Center),
        ) {}
        val isIosTabStyle = LocalInterfaceStyle.current == InterfaceStyle.IOS
        val tabPressIndication = if (isIosTabStyle) {
            rememberGlassPressIndication(shape = InlineTopBarTabShape)
        } else {
            LocalIndication.current
        }
        LazyRow(
            state = listState,
            modifier = Modifier
                .fillMaxWidth()
                .height(tokens.minimumTouchTarget)
                .compactRailEdgeFade(
                    fadeStart = listState.canScrollBackward,
                    fadeEnd = listState.canScrollForward,
                )
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(1.dp),
            verticalAlignment = Alignment.CenterVertically,
            contentPadding = PaddingValues(horizontal = 1.dp),
        ) {
            items(items = state.items, key = { it.id }) { item ->
                val selected = item.id == state.selectedItemId
                Box(
                    modifier = Modifier
                        .height(tokens.minimumTouchTarget)
                        // A remote stops on the click below anyway, and the only feedback was the state
                        // layer Material draws for it, which from a sofa is no change at all. Same
                        // treatment as the shared TopBarTabsRail: ring on this node, before the click.
                        .tvFocusable(shape = InlineTopBarTabShape, addFocusTarget = false)
                        .tvDownFocusLink(state.downFocusRequester)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = tabPressIndication,
                        ) {
                            restoreRequest += 1
                            state.onItemSelected(item.id)
                        }
                        .padding(horizontal = 5.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (selected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        fontWeight = if (selected) {
                            androidx.compose.ui.text.font.FontWeight.SemiBold
                        } else {
                            androidx.compose.ui.text.font.FontWeight.Normal
                        },
                    )
                }
            }
        }
    }
}

@Composable
fun CompactTopBarFilterRail(
    state: CompactFilterRailOverrideState,
    modifier: Modifier = Modifier,
) = TopBarFilterRail(
    items = state.items,
    key = { it.id },
    title = { it.title },
    isSelected = { it.isSelected },
    onClick = { it.onClick() },
    surface = glassRailSurface,
    modifier = modifier,
    leading = { item, loadEnabled ->
        item.source?.let { source ->
            ContentSourceIcon(
                source = source,
                loadEnabled = loadEnabled,
                throttleNetworkLoad = loadEnabled,
                modifier = Modifier.size(16.dp),
                contentDescription = null,
            )
        }
    },
)

/**
 * Lays the segmented bar out around a capsule centred on the whole row, so the capsule does not move
 * when the pages under it publish a different number of actions. The capsule keeps room for one
 * button on each side; [endContent] gets how many of its [endButtonCount] buttons (⋮ included, last)
 * fit in the half left beside the capsule, and folds the others into ⋮.
 */
@Composable
private fun CenteredTopBarRow(
    spacing: Dp,
    endButtonCount: Int,
    endButtonSize: Dp,
    minSideWidth: Dp,
    modifier: Modifier = Modifier,
    startContent: @Composable () -> Unit,
    centerContent: @Composable () -> Unit,
    endContent: @Composable (shownButtons: Int) -> Unit,
) {
    SubcomposeLayout(modifier = modifier) { constraints ->
        val width = constraints.maxWidth
        val spacingPx = spacing.roundToPx()
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val reservedSidePx = minSideWidth.roundToPx() + spacingPx
        val centerPlaceable = subcompose(CenteredTopBarSlot.Center, centerContent).firstOrNull()?.measure(
            loose.copy(maxWidth = (width - 2 * reservedSidePx).coerceAtLeast(0)),
        )
        val placement = centeredTopBarPlacement(
            width = width,
            centerWidth = centerPlaceable?.width ?: 0,
            endButtonCount = endButtonCount,
            spacing = spacingPx,
            groupWidth = { count -> segmentedActionGroupWidth(count, endButtonSize).roundToPx() },
        )
        val sideConstraints = loose.copy(maxWidth = placement.sideWidth)
        val startPlaceable = subcompose(CenteredTopBarSlot.Start, startContent).firstOrNull()?.measure(sideConstraints)
        // With the actions moved to the tablet's vertical bar, the end slot emits nothing.
        val endPlaceable = subcompose(CenteredTopBarSlot.End) { endContent(placement.shownEndButtons) }
            .firstOrNull()
            ?.measure(sideConstraints)
        val height = if (constraints.hasFixedHeight) {
            constraints.maxHeight
        } else {
            maxOf(startPlaceable?.height ?: 0, centerPlaceable?.height ?: 0, endPlaceable?.height ?: 0)
        }
        layout(width, height) {
            startPlaceable?.placeRelative(x = 0, y = (height - startPlaceable.height) / 2)
            endPlaceable?.placeRelative(
                x = (width - endPlaceable.width).coerceAtLeast(0),
                y = (height - endPlaceable.height) / 2,
            )
            centerPlaceable?.placeRelative(x = placement.centerX, y = (height - centerPlaceable.height) / 2)
        }
    }
}

// Icon-only segments stay narrow so the bar keeps three buttons beside the capsule on ~410dp phones.
private val IconSegmentWidth = 40.dp

// Under the search pill the switcher is a size smaller than the bar's 44dp buttons.
private val BelowBarSwitcherHeight = 38.dp
private val BelowBarSwitcherBottomGap = 8.dp

/** Height the below-bar switcher adds to the top bar (and so to the content's top inset). */
internal val ExploreBelowBarSwitcherInset: Dp = BelowBarSwitcherHeight + BelowBarSwitcherBottomGap

internal enum class SegmentedSwitcherPlacement { IN_BAR, BELOW_BAR }

/**
 * Where the page switcher goes: centred in the bar, or, when the bar is the long search pill (which
 * needs the middle for itself), centred just below the bar. Null without a switcher.
 */
internal fun segmentedSwitcherPlacement(
    switcher: TopBarSegmentedSwitcherState?,
    topBarStyle: TopBarStyle,
): SegmentedSwitcherPlacement? = when {
    switcher == null -> null
    topBarStyle == TopBarStyle.EXPANDED_SEARCH -> SegmentedSwitcherPlacement.BELOW_BAR
    else -> SegmentedSwitcherPlacement.IN_BAR
}

private enum class CenteredTopBarSlot { Start, Center, End }

internal data class CenteredTopBarPlacement(
    val centerX: Int,
    val sideWidth: Int,
    /** Buttons of the end group that stay in the bar, ⋮ included; never fewer than one. */
    val shownEndButtons: Int,
)

/** The capsule's x depends only on the row and capsule widths, never on what sits beside it. */
internal fun centeredTopBarPlacement(
    width: Int,
    centerWidth: Int,
    endButtonCount: Int,
    spacing: Int,
    groupWidth: (Int) -> Int,
): CenteredTopBarPlacement {
    val centerX = (width - centerWidth) / 2
    val sideWidth = (centerX - spacing).coerceAtLeast(0)
    var shown = endButtonCount
    while (shown > 1 && groupWidth(shown) > sideWidth) shown--
    return CenteredTopBarPlacement(
        centerX = centerX,
        sideWidth = sideWidth,
        shownEndButtons = shown,
    )
}

/** Width of the right action capsule laid out by `actionGroup`: buttons, 2dp gaps and 2dp side padding. */
internal fun segmentedActionGroupWidth(buttonCount: Int, buttonSize: Dp): Dp = when {
    buttonCount <= 0 -> 0.dp
    buttonCount == 1 -> buttonSize
    else -> buttonSize * buttonCount + 2.dp * (buttonCount - 1) + 4.dp
}

private val OverflowContentTypeEntries: List<Pair<ContentType?, Int>> = listOf(
    null to R.string.all,
    ContentType.VIDEO to R.string.content_type_video,
    ContentType.MANGA to R.string.content_type_manga,
    ContentType.NOVEL to R.string.content_type_novel,
)

private fun ContentType?.isOverflowContentType(type: ContentType?): Boolean = when (type) {
    null -> this == null
    ContentType.VIDEO -> this == ContentType.VIDEO || this == ContentType.HENTAI_VIDEO
    ContentType.MANGA -> this == ContentType.MANGA || this == ContentType.HENTAI_MANGA
    ContentType.NOVEL -> this == ContentType.NOVEL || this == ContentType.HENTAI_NOVEL
    else -> this == type
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FloatingTopBarSegmentedCapsule(
    state: TopBarSegmentedSwitcherState,
    height: Dp,
    modifier: Modifier = Modifier,
    iconSize: Dp = 20.dp,
    downFocusLink: FocusRequester? = null,
) {
    if (state.items.isEmpty()) return
    val selectedIndex = state.items
        .indexOfFirst { it.id == state.selectedItemId }
        .coerceAtLeast(0)
    val animatedSelectedIndex by animateFloatAsState(
        targetValue = selectedIndex.toFloat(),
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "topbar_segmented_indicator",
    )
    val isIosStyle = LocalInterfaceStyle.current == InterfaceStyle.IOS
    val isPureEdition = LocalUiEditionPolicy.current.isPureEdition
    val indicatorColor = when {
        isIosStyle -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f)
        isPureEdition -> MaterialTheme.colorScheme.primaryContainer
        else -> MaterialTheme.colorScheme.secondaryContainer
    }
    val selectedTextColor = when {
        isIosStyle -> MaterialTheme.colorScheme.onSurface
        isPureEdition -> MaterialTheme.colorScheme.onPrimaryContainer
        else -> MaterialTheme.colorScheme.onSecondaryContainer
    }
    val unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
    val innerPadding = 3.dp

    TopBarControlSurface(
        pressFeedbackEnabled = false,
        modifier = modifier.height(height),
    ) {
        Layout(
            modifier = Modifier
                .fillMaxHeight()
                .padding(innerPadding),
            content = {
                Box(
                    modifier = Modifier
                        .clip(Capsule())
                        .background(indicatorColor),
                )
                state.items.forEach { item ->
                    val isSelected = item.id == state.selectedItemId
                    val interactionSource = remember(item.id) { MutableInteractionSource() }
                    val segment: @Composable () -> Unit = {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .then(if (item.iconRes != null) Modifier.fillMaxWidth() else Modifier)
                                .clip(Capsule())
                                .semantics {
                                    selected = isSelected
                                }
                                .tvFocusable(shape = Capsule(), addFocusTarget = false)
                                .tvDownFocusLink(downFocusLink)
                                .clickable(
                                    interactionSource = interactionSource,
                                    indication = null,
                                    role = Role.Tab,
                                ) {
                                    if (!isSelected) {
                                        state.onItemSelected(item.id)
                                    }
                                }
                                .padding(horizontal = if (item.iconRes != null) 0.dp else 14.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (item.iconRes != null) {
                                Icon(
                                    painter = painterResource(item.iconRes),
                                    contentDescription = item.title,
                                    tint = if (isSelected) selectedTextColor else unselectedTextColor,
                                    modifier = Modifier.size(iconSize),
                                )
                            } else {
                                Text(
                                    text = item.title,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = if (isSelected) {
                                        androidx.compose.ui.text.font.FontWeight.SemiBold
                                    } else {
                                        androidx.compose.ui.text.font.FontWeight.Medium
                                    },
                                    color = if (isSelected) selectedTextColor else unselectedTextColor,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    if (item.iconRes != null) {
                        // An icon-only segment names itself on long press, like a toolbar icon button.
                        TooltipBox(
                            positionProvider = TooltipDefaults.rememberTooltipPositionProvider(
                                TooltipAnchorPosition.Below,
                            ),
                            tooltip = { PlainTooltip { Text(item.title) } },
                            state = rememberTooltipState(),
                        ) {
                            segment()
                        }
                    } else {
                        segment()
                    }
                }
            },
        ) { measurables, constraints ->
            val count = state.items.size
            val indicatorMeasurable = measurables[0]
            val segmentMeasurables = measurables.subList(1, measurables.size)
            val minSegmentWidthPx = if (state.items.all { it.iconRes != null }) {
                IconSegmentWidth.roundToPx()
            } else {
                60.dp.roundToPx()
            }
            val maxAllowedSegmentWidth = if (constraints.hasBoundedWidth) {
                (constraints.maxWidth / count).coerceAtLeast(1)
            } else {
                Int.MAX_VALUE
            }
            val naturalMaxWidth = segmentMeasurables.maxOf { it.maxIntrinsicWidth(constraints.maxHeight) }
            val segmentWidth = maxOf(naturalMaxWidth, minSegmentWidthPx)
                .coerceAtMost(maxAllowedSegmentWidth)
            val heightPx = constraints.maxHeight
            val segmentConstraints = Constraints.fixed(segmentWidth, heightPx)
            val segmentPlaceables = segmentMeasurables.map { it.measure(segmentConstraints) }
            val indicatorPlaceable = indicatorMeasurable.measure(segmentConstraints)
            val totalWidth = segmentWidth * count
            layout(totalWidth, heightPx) {
                val indicatorPosition = state.selectionPosition?.invoke() ?: animatedSelectedIndex
                val indicatorX = (indicatorPosition.coerceIn(0f, (count - 1).toFloat()) * segmentWidth).roundToInt()
                indicatorPlaceable.placeRelative(x = indicatorX, y = 0)
                segmentPlaceables.forEachIndexed { index, placeable ->
                    placeable.placeRelative(x = index * segmentWidth, y = 0)
                }
            }
        }
    }
}

@Composable
private fun DisplayOptionsSwitchRow(
    title: String,
    summary: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = summary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
        )
    }
}
