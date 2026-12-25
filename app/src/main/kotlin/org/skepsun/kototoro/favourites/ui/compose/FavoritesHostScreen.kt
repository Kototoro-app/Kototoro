package org.skepsun.kototoro.favourites.ui.compose

import androidx.compose.animation.EnterExitState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.model.FavouriteCategory.Companion.NO_ID
import org.skepsun.kototoro.core.nav.AppRouter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import org.skepsun.kototoro.core.ui.adaptive.LocalUiPresentationConfig
import org.skepsun.kototoro.core.ui.buttons.TextButton
import org.skepsun.kototoro.core.ui.compose.LocalGlassDetailsMotion
import org.skepsun.kototoro.core.ui.compose.LocalNavAnimatedVisibilityScope
import org.skepsun.kototoro.core.ui.edition.LocalUiEditionPolicy
import org.skepsun.kototoro.core.ui.progress.CircularProgressIndicator
import org.skepsun.kototoro.explore.ui.model.BrowseGroupTab
import org.skepsun.kototoro.explore.ui.model.SourceTag
import org.skepsun.kototoro.favourites.ui.container.FavouriteTabModel
import org.skepsun.kototoro.favourites.ui.container.FavouritesContainerViewModel
import org.skepsun.kototoro.favourites.ui.list.FavouritesListHost
import org.skepsun.kototoro.list.domain.ListSortOrder
import org.skepsun.kototoro.main.ui.LocalMainChromeController
import org.skepsun.kototoro.main.ui.SearchBarFilterCallback
import org.skepsun.kototoro.main.ui.compose.CompactTabsTopBarOverrideState
import org.skepsun.kototoro.main.ui.compose.CompactTopBarTabItem
import org.skepsun.kototoro.main.ui.compose.ContentSelectionTopBarOverrideState
import org.skepsun.kototoro.main.ui.compose.LayeredTopBarOverrideState
import org.skepsun.kototoro.main.ui.compose.PublishMainContentFocusAnchor
import org.skepsun.kototoro.main.ui.compose.TopBarOverrideState
import org.skepsun.kototoro.list.ui.model.ContentListModel
import org.skepsun.kototoro.list.ui.model.QuickFilter
import org.skepsun.kototoro.details.ui.model.DetailsOrigin
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.space.ui.LocalBrowseSpaceId

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KototoroFavoritesHostRoute(
    appRouter: AppRouter,
    contentPadding: PaddingValues,
    initialCategoryId: Long = NO_ID,
    initialCategoryTitle: String? = null,
    onNavigateToDetails: ((Content, String?) -> Unit)? = null,
    onNavigateToDetailsOrigin: ((DetailsOrigin, String?) -> Unit)? = null,
    registerFilterCallback: Boolean = true,
    refreshGeneration: Int = 0,
    onTopBarOverrideChanged: (TopBarOverrideState?) -> Unit = {},
    onBulkTrackingLinkSelection: ((Set<Long>) -> Unit)? = null,
    viewModel: FavouritesContainerViewModel = hiltViewModel(),
    /**
     * When the favourites page is hosted inside the main shell, the shell registers the
     * filter callback itself and owns the popup panel, so it passes in its own stable
     * reference for the active category's list view model. Standalone hosts (e.g.
     * [org.skepsun.kototoro.favourites.ui.FavouritesActivity]) leave this null and keep a
     * private ref instead.
     */
    activeFavouritesHostRef: androidx.compose.runtime.MutableState<FavouritesListHost?>? = null,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val uiPolicy = LocalUiEditionPolicy.current
    val mainChromeController = LocalMainChromeController.current
    val context = LocalContext.current
    val spaceId = LocalBrowseSpaceId.current
    // The container is the screen's only state holder, so it also carries the browse space:
    // the shell binds it when it owns the ViewModel, standalone hosts bind it here. Setting
    // the same id again is a no-op.
    LaunchedEffect(viewModel, spaceId) {
        viewModel.bindSpace(spaceId)
    }
    val globalState = viewModel.globalFavoritesState
    val selectedGroupTab by viewModel.currentGroupTab.collectAsStateWithLifecycle()
    val selectedSourceTags by globalState.selectedSourceTags.collectAsStateWithLifecycle()
    val allFavoritesSortOrder by viewModel.allFavoritesSortOrder.collectAsStateWithLifecycle()
    val libraryQuery by viewModel.libraryQuery.collectAsStateWithLifecycle()
    val isVideoScope by viewModel.isVideoScope.collectAsStateWithLifecycle()

    // The top-bar filter popup is opened from the shared shell chrome, outside this route,
    // so the active category's list host (already created by the pager page) is handed over
    // through a stable state ref.
    val resolvedActiveFavouritesHostRef = remember {
        activeFavouritesHostRef ?: mutableStateOf<FavouritesListHost?>(null)
    }
    val filterPanelContent: (@Composable (close: () -> Unit) -> Unit)? = remember(viewModel) {
        { close ->
            FavoritesFilterPanelRoute(
                containerViewModel = viewModel,
                activeHostRef = resolvedActiveFavouritesHostRef,
                close = close,
            )
        }
    }

    DisposableEffect(
        mainChromeController,
        globalState,
        selectedGroupTab,
        selectedSourceTags,
        registerFilterCallback,
        filterPanelContent,
    ) {
        if (!registerFilterCallback) {
            onDispose { }
        } else {
            val callback = object : SearchBarFilterCallback {
                override fun isContentTypeFilterVisible() = !uiPolicy.mangaOnly

                override fun isSourceTagFilterVisible() = true

                override fun getSourceTagEntries() = if (uiPolicy.isPureEdition) {
                    SourceTag.pureQuickFilterEntries
                } else {
                    SourceTag.quickFilterEntries
                }

                override fun getSelectedContentType() = selectedGroupTab

                override fun onContentTypeSelected(tab: BrowseGroupTab) {
                    viewModel.setSelectedGroupTab(tab)
                }

                override fun getSelectedSourceTags() = selectedSourceTags

                override fun onSourceTagSelected(tag: SourceTag?) {
                    when {
                        tag == null -> globalState.clearSourceTags()
                        tag in selectedSourceTags -> globalState.setSelectedSourceTags(selectedSourceTags - tag)
                        else -> globalState.setSelectedSourceTags(selectedSourceTags + tag)
                    }
                }

                override fun getFilterPanelContent(): (@Composable (close: () -> Unit) -> Unit)? = filterPanelContent
            }
            mainChromeController?.setActiveFilterCallback(callback)
            onDispose { mainChromeController?.clearActiveFilterCallback(callback) }
        }
    }

    SideEffect {
        if (registerFilterCallback) {
            mainChromeController?.refreshFilters()
        }
    }

    val displayCategories = remember(uiState.categories, initialCategoryId, initialCategoryTitle) {
        val categories = uiState.categories
        if (categories.any { it.id == initialCategoryId }) {
            categories
        } else if (initialCategoryId != NO_ID) {
            categories + FavouriteTabModel(id = initialCategoryId, title = initialCategoryTitle)
        } else {
            categories
        }
    }
    val initialPage = remember(displayCategories, initialCategoryId) {
        displayCategories.indexOfFirst { it.id == initialCategoryId }.takeIf { it >= 0 } ?: 0
    }
    val pagerState = rememberPagerState(
        initialPage = initialPage,
        pageCount = { displayCategories.size },
    )
    val coroutineScope = rememberCoroutineScope()
    val isTvPresentation = LocalUiPresentationConfig.current.isTv
    var initialSelectionApplied by rememberSaveable(initialCategoryId) { mutableStateOf(false) }
    var childTopBarOverrideState by remember { mutableStateOf<TopBarOverrideState?>(null) }
    var childTopBarOverrideGeneration by remember { mutableIntStateOf(-1) }
    var activeChildOverrideGeneration by remember { mutableIntStateOf(0) }
    var lastActiveCategoryId by remember { mutableStateOf<Long?>(null) }
    val allFavouritesLabel = stringResource(R.string.all_favourites)
    val activePage = pagerState.settledPage.coerceIn(0, (displayCategories.size - 1).coerceAtLeast(0))
    val activeCategoryId = displayCategories.getOrNull(activePage)?.id
    val activeCategory = displayCategories.getOrNull(activePage)
    val selectedSortOrder = if (activeCategoryId == NO_ID) {
        allFavoritesSortOrder
    } else {
        activeCategory?.order ?: allFavoritesSortOrder
    }

    // TV only: the category tabs live in the top-bar overlay, whose DOWN press cannot reach into the
    // page (the list column starts at the top of the window). This requester is handed to the tabs
    // through the override state and anchored on the sort control that heads the quick-filter row.
    val contentTopFocusRequester = remember { if (isTvPresentation) FocusRequester() else null }
    // The same stop is what the shell chrome's search, filter and overflow buttons have to reach, so it
    // doubles as this page's main-content anchor; without it their DOWN fell to the navigation rail.
    PublishMainContentFocusAnchor(requester = contentTopFocusRequester)
    val activeListHost = activeCategoryId?.let { categoryId -> viewModel.listHost(categoryId) }
    val videoSortLabels = activeListHost?.isVideoContent?.collectAsStateWithLifecycle()?.value ?: isVideoScope
    LaunchedEffect(activeListHost) {
        if (activeListHost != null && resolvedActiveFavouritesHostRef.value !== activeListHost) {
            resolvedActiveFavouritesHostRef.value = activeListHost
        }
    }

    LaunchedEffect(uiState.isLoading, displayCategories, initialCategoryId, initialSelectionApplied) {
        if (uiState.isLoading || initialSelectionApplied || displayCategories.isEmpty()) {
            return@LaunchedEffect
        }
        val targetPage = displayCategories.indexOfFirst { it.id == initialCategoryId }.takeIf { it >= 0 } ?: 0
        if (pagerState.currentPage != targetPage) {
            pagerState.scrollToPage(targetPage)
        }
        initialSelectionApplied = true
    }

    LaunchedEffect(activeCategoryId) {
        val previousActiveCategoryId = lastActiveCategoryId
        if (previousActiveCategoryId == activeCategoryId) {
            return@LaunchedEffect
        }
        lastActiveCategoryId = activeCategoryId
        if (previousActiveCategoryId == null) {
            return@LaunchedEffect
        }
        activeChildOverrideGeneration += 1
        childTopBarOverrideState = null
    }

    val compactTabsState = remember(displayCategories, activePage, allFavouritesLabel, contentTopFocusRequester) {
        CompactTabsTopBarOverrideState(
            items = displayCategories.map {
                CompactTopBarTabItem(
                    id = it.id,
                    title = if (it.id == NO_ID) allFavouritesLabel else (it.title ?: ""),
                )
            },
            selectedItemId = displayCategories.getOrNull(activePage)?.id ?: NO_ID,
            onItemSelected = { categoryId ->
                val targetPage = displayCategories.indexOfFirst { it.id == categoryId }
                if (targetPage >= 0) {
                    coroutineScope.launch { pagerState.animateScrollToPage(targetPage) }
                }
            },
            pagePosition = {
                (pagerState.currentPage + pagerState.currentPageOffsetFraction)
                    .coerceIn(0f, (displayCategories.size - 1).coerceAtLeast(0).toFloat())
            },
            downFocusRequester = contentTopFocusRequester,
        )
    }

    val effectiveChildTopBarOverrideState = childTopBarOverrideState.takeIf {
        !uiState.isLoading &&
            !uiState.isEmpty &&
            childTopBarOverrideGeneration == activeChildOverrideGeneration &&
            it is ContentSelectionTopBarOverrideState
    }

    val usePureConnectedCategoryBar = uiPolicy.useConnectedButtonGroups &&
        !isTvPresentation &&
        displayCategories.isNotEmpty()

    val favoritesTopBarOverrideState = remember(
        compactTabsState,
        usePureConnectedCategoryBar,
        effectiveChildTopBarOverrideState,
        selectedSortOrder,
        videoSortLabels,
        activeCategoryId,
    ) {
        LayeredTopBarOverrideState(
            tabsState = if (usePureConnectedCategoryBar) null else compactTabsState,
            contextualOverrideState = effectiveChildTopBarOverrideState,
            keepTabsExpandedWhenCollapsed = !usePureConnectedCategoryBar,
            sortOrders = ListSortOrder.favourites(activeCategoryId ?: NO_ID),
            videoSortLabels = videoSortLabels,
            selectedSortOrder = selectedSortOrder,
            onSortOrderSelected = { order ->
                viewModel.setSortOrder(activeCategoryId ?: NO_ID, order)
            },
        )
    }

    // The broken-sources card floats over the bottom of the list. Its height joins the list's bottom
    // padding so the last row can scroll clear of it instead of staying hidden underneath.
    var healthBannerHeightPx by remember { mutableIntStateOf(0) }
    val healthBannerHeight = with(androidx.compose.ui.platform.LocalDensity.current) { healthBannerHeightPx.toDp() }
    val layoutDirection = LocalLayoutDirection.current
    val innerPadding = PaddingValues(
        start = contentPadding.calculateStartPadding(layoutDirection),
        end = contentPadding.calculateEndPadding(layoutDirection),
        top = if (usePureConnectedCategoryBar) 4.dp else contentPadding.calculateTopPadding(),
        bottom = contentPadding.calculateBottomPadding() + healthBannerHeight,
    )

    LaunchedEffect(uiState.isLoading, favoritesTopBarOverrideState) {
        if (!uiState.isLoading) {
            onTopBarOverrideChanged(favoritesTopBarOverrideState)
        }
    }
    DisposableEffect(Unit) {
        onDispose { onTopBarOverrideChanged(null) }
    }

    if (uiState.isLoading) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }

    if (uiState.isEmpty) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(contentPadding),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    painter = painterResource(R.drawable.ic_empty_favourites),
                    contentDescription = null,
                    modifier = Modifier.size(64.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(16.dp))
                Text(
                    text = stringResource(R.string.text_empty_holder_primary),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.you_have_not_favourites_yet),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        return
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            if (usePureConnectedCategoryBar) {
                PureConnectedCategoryBar(
                    categories = displayCategories,
                    selectedCategoryId = activeCategoryId ?: NO_ID,
                    allFavouritesLabel = allFavouritesLabel,
                    onSelectCategory = { categoryId ->
                        val targetPage = displayCategories.indexOfFirst { it.id == categoryId }
                        if (targetPage >= 0) {
                            coroutineScope.launch { pagerState.animateScrollToPage(targetPage) }
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            start = contentPadding.calculateStartPadding(layoutDirection),
                            end = contentPadding.calculateEndPadding(layoutDirection),
                            top = contentPadding.calculateTopPadding() + 4.dp,
                            bottom = 4.dp,
                        ),
                )
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                // Only the current category participates in the shared return.
                // Defer adjacent-page preloading briefly after the return settles so
                // pager cache measurement does not collide with final landing / disposal,
                // while still waking immediately if the user starts swiping categories.
                val restoringList = LocalGlassDetailsMotion.current?.scene != null &&
                    LocalNavAnimatedVisibilityScope.current?.transition?.currentState == EnterExitState.PreEnter
                var deferAdjacentPages by remember { mutableStateOf(restoringList) }
                LaunchedEffect(restoringList, pagerState) {
                    if (restoringList) {
                        deferAdjacentPages = true
                    } else if (deferAdjacentPages) {
                        withTimeoutOrNull(180L) {
                            snapshotFlow { pagerState.isScrollInProgress }.first { it }
                        }
                        withFrameNanos { }
                        deferAdjacentPages = false
                    }
                }
                HorizontalPager(
                    state = pagerState,
                    userScrollEnabled = (effectiveChildTopBarOverrideState as? ContentSelectionTopBarOverrideState)
                        ?.glass == null,
                    modifier = Modifier.fillMaxSize(),
                    beyondViewportPageCount = if (restoringList || deferAdjacentPages) 0 else 1,
                    key = { page ->
                        val categoryId = displayCategories.getOrNull(page)?.id ?: page.toLong()
                        "${categoryId}_$refreshGeneration"
                    },
                ) { page ->
                    val category = displayCategories.getOrNull(page) ?: return@HorizontalPager
                    val enabled = page == activePage
                    val categorySortOrder = if (category.id == NO_ID) {
                        allFavoritesSortOrder
                    } else {
                        category.order ?: allFavoritesSortOrder
                    }
                    KototoroFavoritesListScreen(
                        categoryId = category.id,
                        listHost = viewModel.listHost(category.id),
                        appRouter = appRouter,
                        contentPadding = innerPadding,
                        onNavigateToDetails = onNavigateToDetails,
                        onNavigateToDetailsOrigin = onNavigateToDetailsOrigin,
                        sharedTransitionEnabled = enabled,
                        isActivePage = enabled,
                        categoryTitle = category.title ?: allFavouritesLabel,
                        sortOrders = ListSortOrder.favourites(category.id),
                        selectedSortOrder = categorySortOrder,
                        onSortOrderSelected = { order -> viewModel.setSortOrder(category.id, order) },
                        onTopBarOverrideChanged = { overrideState ->
                            if (enabled && category.id == activeCategoryId) {
                                if (!org.skepsun.kototoro.main.ui.compose.overrideStateEquivalent(
                                        childTopBarOverrideState, overrideState,
                                    )
                                ) childTopBarOverrideState = overrideState
                                childTopBarOverrideGeneration = activeChildOverrideGeneration
                            }
                        },
                        onFilterRailOverrideChanged = {},
                        libraryQuery = libraryQuery,
                        onClearLibraryQuery = viewModel::clearLibraryQuery,
                        quickFilterFocusRequester = contentTopFocusRequester?.takeIf { enabled },
                        isVideoScope = isVideoScope,
                        onBulkTrackingLinkSelection = onBulkTrackingLinkSelection,
                    )
                }
            }
        }
        org.skepsun.kototoro.migration.ui.health.SourceHealthBanner(
            onOpen = appRouter::openMigrationSources,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = contentPadding.calculateBottomPadding())
                .onSizeChanged { healthBannerHeightPx = it.height },
        )
        }
    }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PureConnectedCategoryBar(
    categories: List<FavouriteTabModel>,
    selectedCategoryId: Long,
    allFavouritesLabel: String,
    onSelectCategory: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        categories.forEachIndexed { index, category ->
            val checked = category.id == selectedCategoryId
            val label = if (category.id == NO_ID) allFavouritesLabel else category.title.orEmpty()
            val shapes = when {
                categories.size == 1 -> ToggleButtonDefaults.shapesFor(ToggleButtonDefaults.MinHeight)
                index == 0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                index == categories.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
            }
            FilledTonalToggleButton(
                checked = checked,
                onCheckedChange = { if (it) onSelectCategory(category.id) },
                shapes = shapes,
                colors = ToggleButtonDefaults.colors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    checkedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    checkedContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                modifier = Modifier.semantics { role = Role.RadioButton },
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (checked) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * Bridges the favourites container + the active category's list host to the shared
 * [FavoritesFilterPanelContent] that lives inside the top-bar filter popup. Reads the
 * popup-targeted quick filter (which ignores the inline visibility setting) and forwards
 * toggles to the same quick-filter state that drives the pager.
 */
@Composable
internal fun FavoritesFilterPanelRoute(
    containerViewModel: FavouritesContainerViewModel,
    activeHostRef: State<FavouritesListHost?>,
    close: () -> Unit,
) {
    val activeVm = activeHostRef.value
    val quickFilter by activeVm?.popupQuickFilter?.collectAsStateWithLifecycle()
        ?: remember { mutableStateOf<QuickFilter?>(null) }
    val selectedSourceTags by containerViewModel.selectedSourceTags.collectAsStateWithLifecycle()
    val sourceTagEntries by containerViewModel.availableSourceTags.collectAsStateWithLifecycle()
    val isInlineQuickFilterEnabled by containerViewModel.isQuickFilterEnabled.collectAsStateWithLifecycle()
    val isShelfEnabled by containerViewModel.isShelfEnabled.collectAsStateWithLifecycle()
    val isVideoScope by containerViewModel.isVideoScope.collectAsStateWithLifecycle()

    val isPureEdition = LocalUiEditionPolicy.current.isPureEdition
    val visibleSourceTags = remember(sourceTagEntries, isPureEdition) {
        if (isPureEdition) {
            sourceTagEntries.filterTo(linkedSetOf()) { it in SourceTag.pureQuickFilterEntries }
        } else {
            sourceTagEntries
        }
    }

    FavoritesFilterPanelContent(
        quickFilter = quickFilter,
        onQuickFilterOptionClick = { option -> activeVm?.toggleFilterOption(option) },
        onResetFilters = { activeVm?.clearFilter() ?: containerViewModel.resetFilters() },
        selectedSourceTags = selectedSourceTags,
        sourceTagEntries = visibleSourceTags.toList(),
        enabledSourceTags = visibleSourceTags,
        onSourceTagSelected = { tag ->
            val global = containerViewModel.globalFavoritesState
            when {
                tag == null -> global.clearSourceTags()
                tag in selectedSourceTags -> global.setSelectedSourceTags(selectedSourceTags - tag)
                else -> global.setSelectedSourceTags(selectedSourceTags + tag)
            }
        },
        isInlineQuickFilterEnabled = isInlineQuickFilterEnabled,
        onInlineQuickFilterEnabledChange = containerViewModel::setQuickFilterEnabled,
        isShelfEnabled = isShelfEnabled,
        onShelfEnabledChange = containerViewModel::setShelfEnabled,
        close = close,
        isVideoScope = isVideoScope,
    )
}
