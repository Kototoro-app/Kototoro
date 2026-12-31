package org.skepsun.kototoro.main.ui.compose

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import org.skepsun.kototoro.core.ui.adaptive.LocalUiPresentationConfig
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.res.stringResource
import org.skepsun.kototoro.core.ui.adaptive.TvTextButton
import org.skepsun.kototoro.core.util.ext.makeSnackbar
import org.skepsun.kototoro.home.ui.compose.HomeScreen
import org.skepsun.kototoro.home.ui.compose.HomeScreenActions
import org.skepsun.kototoro.home.ui.HomeRoute
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import org.skepsun.kototoro.home.ui.HomeViewModel
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import org.skepsun.kototoro.list.ui.compose.storedContentIds
import org.skepsun.kototoro.list.ui.compose.behindSelectionReview
import org.skepsun.kototoro.list.ui.compose.nsfwSelectionActions
import org.skepsun.kototoro.list.ui.compose.nsfwSelectionMessage
import org.skepsun.kototoro.list.ui.compose.selectionIsRemote
import org.skepsun.kototoro.core.ui.compose.performSelectionHapticFeedback
import dagger.hilt.android.EntryPointAccessors
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.compose.runtime.State
import org.skepsun.kototoro.explore.ui.model.BrowseGroupTab
import org.skepsun.kototoro.explore.ui.compose.KototoroExploreHostRoute
import org.skepsun.kototoro.explore.ui.compose.PureBrowseHomeRoute
import org.skepsun.kototoro.explore.ui.compose.ExploreSourceSelectionTopBarState
import org.skepsun.kototoro.favourites.ui.compose.FavouriteCategoryDisplayDialog
import org.skepsun.kototoro.favourites.ui.compose.FavoritesFilterPanelRoute
import org.skepsun.kototoro.favourites.ui.compose.KototoroFavoritesHostRoute
import org.skepsun.kototoro.favourites.ui.list.FavouritesListHost
import org.skepsun.kototoro.main.ui.LocalMainChromeController
import org.skepsun.kototoro.main.ui.MainActivity
import org.skepsun.kototoro.main.ui.SearchBarFilterCallback
import org.skepsun.kototoro.core.nav.router
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.geometry.Rect
import androidx.fragment.app.FragmentActivity
import org.skepsun.kototoro.core.util.ShareHelper
import org.skepsun.kototoro.core.model.isLocal
import org.skepsun.kototoro.search.ui.compose.SearchNavigationRequest
import org.skepsun.kototoro.search.ui.compose.SearchResultsRoute
import androidx.activity.compose.BackHandler
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import org.skepsun.kototoro.core.nav.PendingContentListNavigation
import org.skepsun.kototoro.core.nav.PendingDetailsNavigation
import org.skepsun.kototoro.main.ui.navigation3.toDetailsOriginOrNull
import org.skepsun.kototoro.core.ui.compose.LocalSharedTransitionScope
import org.skepsun.kototoro.core.ui.compose.LocalNavAnimatedVisibilityScope
import org.skepsun.kototoro.core.ui.compose.LocalGlassDetailsMotion
import org.skepsun.kototoro.core.ui.compose.LocalLiquidGlassBackdrop
import org.skepsun.kototoro.core.ui.compose.LocalLiquidGlassLayerBackdrop
import org.skepsun.kototoro.core.ui.compose.RouteLiquidGlassBackdrop
import org.skepsun.kototoro.core.ui.compose.LocalArtworkBackdrop
import org.skepsun.kototoro.core.ui.compose.LocalImmersiveEdgeBackdrop
import org.skepsun.kototoro.core.ui.compose.immersiveEdgeBlurRadius
import org.skepsun.kototoro.core.ui.glass.LocalGlassPrefs
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import org.skepsun.kototoro.core.ui.edition.LocalUiEditionPolicy
import org.skepsun.kototoro.core.ui.theme.LocalInterfaceStyle
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.ExplorePage
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import org.skepsun.kototoro.core.prefs.InterfaceStyle
import org.skepsun.kototoro.core.prefs.ListToDetailsTransition
import org.skepsun.kototoro.core.prefs.observeAsState
import org.skepsun.kototoro.core.ui.compose.KototoroLoadingIndicator
import org.skepsun.kototoro.core.ui.compose.contentCoverSharedKey
import org.skepsun.kototoro.core.ui.compose.resolveSourceTitleForUi
import com.kyant.backdrop.backdrops.layerBackdrop
import org.skepsun.kototoro.details.ui.compose.DetailsScreen
import org.skepsun.kototoro.details.ui.DetailsViewModel
import org.skepsun.kototoro.details.ui.compose.DetailsAction
import org.skepsun.kototoro.details.ui.compose.handleDetailsAction
import org.skepsun.kototoro.parsers.model.Content
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import org.skepsun.kototoro.core.BaseApp
import org.skepsun.kototoro.list.ui.model.ListModel
import org.skepsun.kototoro.list.ui.compose.SelectionAction
import org.skepsun.kototoro.list.ui.compose.toggleTitle
import org.skepsun.kototoro.list.ui.compose.ContentSelectionControl
import org.skepsun.kototoro.list.ui.compose.contentListSharedElementKey
import org.skepsun.kototoro.main.ui.compose.CompactFilterRailOverrideState
import org.skepsun.kototoro.main.ui.compose.CompactTabsTopBarOverrideState
import org.skepsun.kototoro.main.ui.compose.CompactTopBarTabItem
import org.skepsun.kototoro.main.ui.compose.ContentSelectionTopBarOverrideState
import org.skepsun.kototoro.main.ui.compose.LayeredTopBarOverrideState
import org.skepsun.kototoro.main.ui.navigation3.MainNavigator
import org.skepsun.kototoro.main.ui.navigation3.MainNavKey
import org.skepsun.kototoro.main.ui.navigation3.DetailsNavKey
import org.skepsun.kototoro.main.ui.navigation3.MainNavState
import org.skepsun.kototoro.main.ui.navigation3.MainTopLevelNavDisplay
import org.skepsun.kototoro.main.ui.navigation3.MainStateNavigator
import org.skepsun.kototoro.main.ui.navigation3.BookmarksNavKey
import org.skepsun.kototoro.main.ui.navigation3.FavoritesNavKey
import org.skepsun.kototoro.main.ui.navigation3.HistoryNavKey
import org.skepsun.kototoro.main.ui.navigation3.LocalNavKey
import org.skepsun.kototoro.main.ui.navigation3.SuggestionsNavKey
import org.skepsun.kototoro.main.ui.navigation3.TopLevelNavKey
import org.skepsun.kototoro.main.ui.navigation3.UpdatedNavKey
import org.skepsun.kototoro.parsers.model.ContentListFilter
import org.skepsun.kototoro.remotelist.ui.RemoteListViewModel
import org.skepsun.kototoro.remotelist.ui.ContentListSourceGateViewModel
import org.skepsun.kototoro.search.ui.compose.AppSearchContentListRoute
import org.skepsun.kototoro.tracker.ui.feed.model.FeedItem
import org.skepsun.kototoro.main.ui.compose.selectedFirst
import org.skepsun.kototoro.space.ui.spaceBoundHiltViewModel

private fun <T> eventCollector(block: suspend (T) -> Unit): FlowCollector<T> = FlowCollector { value ->
    block(value)
}

private data class PendingFavoritesDialog(
    val requestId: Long,
    val isSync: Boolean,
)

private data class FavoritesSelectionDialogState(
    val request: PendingFavoritesDialog,
    val candidates: List<org.skepsun.kototoro.favourites.ui.container.FavouritesContainerViewModel.ImportSource>,
    val selectedIndices: Set<Int>,
)

/** The edge the landscape navigation occupies: TV's rail sits at the start, the tablet bar on a physical side. */
enum class NavigationInsetEdge { START, LEFT, RIGHT }

internal fun Modifier.navigationEdgePadding(edge: NavigationInsetEdge, inset: Dp): Modifier = when (edge) {
    NavigationInsetEdge.START -> padding(start = inset)
    NavigationInsetEdge.LEFT -> absolutePadding(left = inset)
    NavigationInsetEdge.RIGHT -> absolutePadding(right = inset)
}

internal fun shouldApplyLandscapeNavigationInset(
    isLandscapeNavigation: Boolean,
    isTopLevelEntry: Boolean,
): Boolean = isLandscapeNavigation && isTopLevelEntry

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun MainRouteScene(
    navState: MainNavState,
    isLandscapeNavigation: Boolean,
    landscapeNavigationPadding: Dp,
    navigationInsetEdge: NavigationInsetEdge,
    horizontalCutoutPadding: PaddingValues = PaddingValues(0.dp),
    sourceModifier: Modifier = Modifier,
    sharedTransitionScope: SharedTransitionScope? = null,
    detailsTransitionStyle: ListToDetailsTransition = ListToDetailsTransition.HERO_EXPAND,
    content: @Composable (MainNavKey) -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .behindSelectionReview()
            .then(sourceModifier),
    ) {
        MainTopLevelNavDisplay(
            navState = navState,
            modifier = Modifier.fillMaxSize(),
            sharedTransitionScope = sharedTransitionScope,
            detailsTransitionStyle = detailsTransitionStyle,
        ) { key ->
            // Keep each entry's width stable while both scenes are composed. Changing the
            // NavDisplay's inset on push/pop reflows the outgoing grid and saves a different row.
            val inset = if (shouldApplyLandscapeNavigationInset(isLandscapeNavigation, key is TopLevelNavKey)) {
                landscapeNavigationPadding
            } else {
                0.dp
            }
            // Details owns its edge-to-edge background and pads its panes for the cutout.
            // Keep the other entries' safe area throughout push, pop and predictive back.
            val cutoutPadding = if (key is DetailsNavKey) PaddingValues(0.dp) else horizontalCutoutPadding
            Box(Modifier.fillMaxSize().padding(cutoutPadding).navigationEdgePadding(navigationInsetEdge, inset)) {
                content(key)
            }
        }
    }
}

private const val TOP_BAR_OWNER_DISCOVER = "discover"
private const val TOP_BAR_OWNER_HISTORY = "history"
private const val TOP_BAR_OWNER_FAVORITES = "favorites"
private const val TOP_BAR_OWNER_EXPLORE = "explore"
private const val TOP_BAR_OWNER_FEED = "feed"
private const val TOP_BAR_OWNER_LOCAL = "local"
private const val TOP_BAR_OWNER_SUGGESTIONS = "suggestions"
private const val TOP_BAR_OWNER_UPDATED = "updated"
private const val TOP_BAR_OWNER_BOOKMARKS = "bookmarks"

@OptIn(ExperimentalSharedTransitionApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun MainShellScene(
    mainNavState: MainNavState,
    shellBackdropOwnerKey: String,
    contentPadding: androidx.compose.foundation.layout.PaddingValues = androidx.compose.foundation.layout.PaddingValues(0.dp),
    bottomBarHeightPx: Int = 0,
    pageSaveHelper: org.skepsun.kototoro.reader.ui.PageSaveHelper? = null,
    modifier: Modifier = Modifier,
    mainShellChrome: @Composable BoxScope.() -> Unit = {},
    topLevelPageOverlay: @Composable () -> Unit = {},
    onExploreSourceSelectionTopBarChanged: (TopBarOverrideState?) -> Unit = {},
    onContextualMenuActionsChanged: (RouteScopedTopBarMenuActions) -> Unit = {},
    onOpenSearch: (SearchNavigationRequest) -> Unit = {},
    onDetailsTransitionRequested: () -> Unit = {},
    onDetailsReturnTransitionRequested: () -> Unit = {},
    onDetailsBottomPanelStateChanged: (Float, Dp) -> Unit = { _, _ -> },
    isLandscapeNavigation: Boolean = false,
    navigationInsetEdge: NavigationInsetEdge = NavigationInsetEdge.START,
    detailsTransitionStyle: ListToDetailsTransition = ListToDetailsTransition.HERO_EXPAND,
) {
    val activity = LocalContext.current as FragmentActivity
    // `activity.router` builds a fresh AppRouter on every read; composing it directly
    // hands every recomposition a new instance, re-keying DisposableEffects that use it
    // as a key (favourites / local contextual menus). That churn re-dispatched their
    // menu reports every frame: remove-on-forget + put-on-remember alternated the
    // snapshot map, invalidating the shell, which recomposed, which built a new router.
    // An AppRouter is a stateless facade over the activity, so one instance per
    // activity is correct.
    val appRouter = remember(activity) { activity.router }
    val mainActivity = activity as? MainActivity
    val rootView = LocalView.current
    val stack = mainNavState.currentStack()
    val isMainShellRouteVisible = stack.lastOrNull() is TopLevelNavKey
    // The shell still owns the same recorded scene under a direct details push.
    // Clearing and republishing its backdrop invalidates every shell local at handoff.
    val keepShellBackdrop = LocalGlassDetailsMotion.current?.reduced == false &&
        stack.lastOrNull() is DetailsNavKey && stack.getOrNull(stack.lastIndex - 1) is TopLevelNavKey
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val displayCutoutPadding = WindowInsets.displayCutout.asPaddingValues()
    val horizontalCutoutPadding = PaddingValues(
        start = displayCutoutPadding.calculateStartPadding(layoutDirection),
        end = displayCutoutPadding.calculateEndPadding(layoutDirection),
    )
    val landscapeNavigationPadding = with(density) { bottomBarHeightPx.toDp() }
    val mainNavigator: MainNavigator = remember(mainNavState, onDetailsTransitionRequested) {
        MainStateNavigator(
            mainNavState = mainNavState,
            onDetailsTransitionRequested = onDetailsTransitionRequested,
        )
    }
    val navigateToDetailsWithContent = remember(mainNavigator) {
        { content: Content, sharedElementKey: String? ->
            mainNavigator.openDetails(content, sharedElementKey)
        }
    }
    val navigateToDetailsWithOrigin = remember(mainNavigator) {
        { origin: org.skepsun.kototoro.details.ui.model.DetailsOrigin, sharedElementKey: String? ->
            mainNavigator.openDetails(origin, sharedElementKey)
        }
    }

    // The shell's own lifecycle owner, pinned for the chrome below. After a details push/pop the
    // chrome group re-entered composition reading the popped details entry's lifecycle owner
    // (navigation3 provides one per entry) instead of this one. That owner is DESTROYED, so every
    // collectAsStateWithLifecycle in the chrome stopped: the bottom nav kept highlighting the page
    // it was opened from while the pages kept switching.
    val shellLifecycleOwner = LocalLifecycleOwner.current
    Box(modifier = modifier) {
        val useLiquidGlass = LocalInterfaceStyle.current == InterfaceStyle.IOS
        RouteLiquidGlassBackdrop(
            ownerKey = shellBackdropOwnerKey,
            active = isMainShellRouteVisible || keepShellBackdrop,
        ) { layerBackdrop ->
            // iOS already records the page for its glass; Material records it only for the edge blur.
            val glassPrefs = LocalGlassPrefs.current
            val isAnyEdgeBlurred = immersiveEdgeBlurRadius() > 0.dp &&
                (glassPrefs?.isTopImmersiveEdgeEnabled != false || glassPrefs?.isBottomImmersiveEdgeEnabled == true)
            val materialEdgeLayer = if (!useLiquidGlass && isAnyEdgeBlurred) {
                val backgroundColor = MaterialTheme.colorScheme.background
                rememberLayerBackdrop {
                    drawRect(backgroundColor)
                    drawContent()
                }
            } else {
                null
            }
            val artworkBackdrop = LocalArtworkBackdrop.current
            val edgeBackdrop = when {
                useLiquidGlass -> LocalLiquidGlassBackdrop.current
                materialEdgeLayer == null -> null
                artworkBackdrop != null -> rememberCombinedBackdrop(artworkBackdrop, materialEdgeLayer)
                else -> materialEdgeLayer
            }
            val recordedLayer = if (useLiquidGlass) layerBackdrop else materialEdgeLayer
            Box(modifier = Modifier.fillMaxSize()) {
                MainRouteScene(
                    navState = mainNavState,
                    isLandscapeNavigation = isLandscapeNavigation,
                    landscapeNavigationPadding = landscapeNavigationPadding,
                    navigationInsetEdge = navigationInsetEdge,
                    horizontalCutoutPadding = horizontalCutoutPadding,
                    sharedTransitionScope = LocalSharedTransitionScope.current,
                    detailsTransitionStyle = detailsTransitionStyle,
                    sourceModifier = Modifier
                        .then(
                            if (recordedLayer != null) {
                                // Backdrop draws its child once on screen and once into its capture.
                                // Let both use the same recorded scene during shared navigation.
                                val capture = Modifier.layerBackdrop(recordedLayer)
                                if (LocalGlassDetailsMotion.current?.reduced == false) {
                                    capture.graphicsLayer { }
                                } else capture
                            } else {
                                Modifier
                            },
                        ),
                ) { key ->
                    CompositionLocalProvider(
                        LocalLiquidGlassBackdrop provides null,
                        LocalLiquidGlassLayerBackdrop provides null,
                    ) {
                        MainShellTopLevelEntryContent(
                            key = key,
                            mainNavState = mainNavState,
                            appRouter = appRouter,
                            rootView = rootView,
                            contentPadding = contentPadding,
                            bottomBarHeightPx = bottomBarHeightPx,
                            pageSaveHelper = pageSaveHelper,
                            isLandscapeNavigation = isLandscapeNavigation,
                            mainNavigator = mainNavigator,
                            isRouteVisible = isMainShellRouteVisible &&
                                mainNavState.selectedTopLevel == org.skepsun.kototoro.main.ui.navigation3.HomeNavKey,
                            onDetailsBottomPanelStateChanged = onDetailsBottomPanelStateChanged,
                            onExploreSourceSelectionTopBarChanged = onExploreSourceSelectionTopBarChanged,
                            onContextualMenuActionsChanged = onContextualMenuActionsChanged,
                            onOpenSearch = onOpenSearch,
                            onDetailsReturnTransitionRequested = onDetailsReturnTransitionRequested,
                            navigateToDetailsWithContent = navigateToDetailsWithContent,
                            navigateToDetailsWithOrigin = navigateToDetailsWithOrigin,
                        )
                        if (key is TopLevelNavKey) topLevelPageOverlay()
                    }
                }
                CompositionLocalProvider(
                    LocalImmersiveEdgeBackdrop provides edgeBackdrop,
                    LocalLifecycleOwner provides shellLifecycleOwner,
                ) {
                    Box(Modifier.fillMaxSize().padding(horizontalCutoutPadding)) {
                        mainShellChrome()
                    }
                }
                CompositionLocalProvider(
                    LocalLiquidGlassBackdrop provides layerBackdrop,
                    LocalLiquidGlassLayerBackdrop provides layerBackdrop,
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {}
                }
            }
        }
    }
}

@Composable
private fun MainShellTopLevelEntryContent(
    key: MainNavKey,
    mainNavState: MainNavState,
    appRouter: org.skepsun.kototoro.core.nav.AppRouter,
    rootView: android.view.View,
    contentPadding: androidx.compose.foundation.layout.PaddingValues,
    bottomBarHeightPx: Int,
    pageSaveHelper: org.skepsun.kototoro.reader.ui.PageSaveHelper?,
    isLandscapeNavigation: Boolean,
    mainNavigator: MainNavigator,
    isRouteVisible: Boolean,
    onDetailsBottomPanelStateChanged: (Float, Dp) -> Unit,
    onExploreSourceSelectionTopBarChanged: (TopBarOverrideState?) -> Unit,
    onContextualMenuActionsChanged: (RouteScopedTopBarMenuActions) -> Unit,
    onOpenSearch: (SearchNavigationRequest) -> Unit,
    onDetailsReturnTransitionRequested: () -> Unit = {},
    navigateToDetailsWithContent: (Content, String?) -> Unit,
    navigateToDetailsWithOrigin: (org.skepsun.kototoro.details.ui.model.DetailsOrigin, String?) -> Unit,
) {
    val animatedVisibilityScope = checkNotNull(LocalNavAnimatedVisibilityScope.current) {
        "MainShellTopLevelEntryContent requires LocalNavAnimatedVisibilityScope"
    }
    val activity = LocalContext.current as FragmentActivity
    when (key) {
        org.skepsun.kototoro.main.ui.navigation3.HomeNavKey -> HomeRoute(
            animatedVisibilityScope = animatedVisibilityScope,
            appRouter = appRouter,
            rootView = rootView,
            contentPadding = contentPadding,
            mainNavigator = mainNavigator,
            onOpenSearch = onOpenSearch,
            navigateToDetailsWithContent = navigateToDetailsWithContent,
            isRouteVisible = isRouteVisible,
        )
        org.skepsun.kototoro.main.ui.navigation3.DiscoverNavKey -> BrowseTopLevelRouteContent(
            animatedVisibilityScope = animatedVisibilityScope,
            appRouter = appRouter,
            contentPadding = contentPadding,
            mainNavigator = mainNavigator,
            ownerRoute = TOP_BAR_OWNER_DISCOVER,
            onExploreSourceSelectionTopBarChanged = onExploreSourceSelectionTopBarChanged,
            onContextualMenuActionsChanged = onContextualMenuActionsChanged,
            navigateToDetailsWithContent = navigateToDetailsWithContent,
            navigateToDetailsWithOrigin = navigateToDetailsWithOrigin,
        )
        org.skepsun.kototoro.main.ui.navigation3.HistoryNavKey -> HistoryTopLevelRouteContent(
            animatedVisibilityScope = animatedVisibilityScope,
            appRouter = appRouter,
            rootView = rootView,
            contentPadding = contentPadding,
            onExploreSourceSelectionTopBarChanged = onExploreSourceSelectionTopBarChanged,
            onContextualMenuActionsChanged = onContextualMenuActionsChanged,
            navigateToDetailsWithContent = navigateToDetailsWithContent,
            navigateToDetailsWithOrigin = navigateToDetailsWithOrigin,
        )
        org.skepsun.kototoro.main.ui.navigation3.FavoritesNavKey -> FavoritesTopLevelRouteContent(
            animatedVisibilityScope = animatedVisibilityScope,
            appRouter = appRouter,
            contentPadding = contentPadding,
            onExploreSourceSelectionTopBarChanged = onExploreSourceSelectionTopBarChanged,
            onContextualMenuActionsChanged = onContextualMenuActionsChanged,
            navigateToDetailsWithContent = navigateToDetailsWithContent,
            navigateToDetailsWithOrigin = navigateToDetailsWithOrigin,
        )
        org.skepsun.kototoro.main.ui.navigation3.ExploreNavKey -> BrowseTopLevelRouteContent(
            animatedVisibilityScope = animatedVisibilityScope,
            appRouter = appRouter,
            contentPadding = contentPadding,
            mainNavigator = mainNavigator,
            ownerRoute = TOP_BAR_OWNER_EXPLORE,
            onExploreSourceSelectionTopBarChanged = onExploreSourceSelectionTopBarChanged,
            onContextualMenuActionsChanged = onContextualMenuActionsChanged,
            navigateToDetailsWithContent = navigateToDetailsWithContent,
            navigateToDetailsWithOrigin = navigateToDetailsWithOrigin,
        )
        org.skepsun.kototoro.main.ui.navigation3.FeedNavKey -> FeedTopLevelRouteContent(
            animatedVisibilityScope = animatedVisibilityScope,
            appRouter = appRouter,
            contentPadding = contentPadding,
            mainNavigator = mainNavigator,
            onExploreSourceSelectionTopBarChanged = onExploreSourceSelectionTopBarChanged,
            navigateToDetailsWithContent = navigateToDetailsWithContent,
            navigateToDetailsWithOrigin = navigateToDetailsWithOrigin,
        )
        org.skepsun.kototoro.main.ui.navigation3.LocalNavKey -> LocalTopLevelRouteContent(
            animatedVisibilityScope = animatedVisibilityScope,
            appRouter = appRouter,
            contentPadding = contentPadding,
            onExploreSourceSelectionTopBarChanged = onExploreSourceSelectionTopBarChanged,
            onContextualMenuActionsChanged = onContextualMenuActionsChanged,
            navigateToDetailsWithContent = navigateToDetailsWithContent,
        )
        org.skepsun.kototoro.main.ui.navigation3.SuggestionsNavKey -> SuggestionsTopLevelRouteContent(
            animatedVisibilityScope = animatedVisibilityScope,
            appRouter = appRouter,
            contentPadding = contentPadding,
            onExploreSourceSelectionTopBarChanged = onExploreSourceSelectionTopBarChanged,
            navigateToDetailsWithContent = navigateToDetailsWithContent,
        )
        org.skepsun.kototoro.main.ui.navigation3.BookmarksNavKey -> BookmarksTopLevelRouteContent(
            appRouter = appRouter,
            contentPadding = contentPadding,
            pageSaveHelper = requireNotNull(pageSaveHelper) {
                "BookmarksRoute requires a pre-registered PageSaveHelper"
            },
            onExploreSourceSelectionTopBarChanged = onExploreSourceSelectionTopBarChanged,
        )
        org.skepsun.kototoro.main.ui.navigation3.UpdatedNavKey -> UpdatedTopLevelRouteContent(
            animatedVisibilityScope = animatedVisibilityScope,
            appRouter = appRouter,
            contentPadding = contentPadding,
            onExploreSourceSelectionTopBarChanged = onExploreSourceSelectionTopBarChanged,
            navigateToDetailsWithContent = navigateToDetailsWithContent,
            navigateToDetailsWithOrigin = navigateToDetailsWithOrigin,
        )
        org.skepsun.kototoro.main.ui.navigation3.RecordsNavKey -> PureRecordsTopLevelRouteContent(
            animatedVisibilityScope = animatedVisibilityScope,
            appRouter = appRouter,
            rootView = rootView,
            contentPadding = contentPadding,
            pageSaveHelper = requireNotNull(pageSaveHelper) {
                "PureRecordsRoute requires a pre-registered PageSaveHelper"
            },
            onExploreSourceSelectionTopBarChanged = onExploreSourceSelectionTopBarChanged,
            onContextualMenuActionsChanged = onContextualMenuActionsChanged,
            navigateToDetailsWithContent = navigateToDetailsWithContent,
            navigateToDetailsWithOrigin = navigateToDetailsWithOrigin,
        )
        org.skepsun.kototoro.main.ui.navigation3.SettingsNavKey -> {
            val pureSettings = remember(activity.applicationContext) {
                AppSettings(activity.applicationContext)
            }
            PureSettingsTabSlot(
                contentPadding = contentPadding,
                appRouter = appRouter,
                settings = pureSettings,
            )
        }
        is org.skepsun.kototoro.main.ui.navigation3.ContentListNavKey -> {
            val pendingFilter = remember(key.sourceName) { PendingContentListNavigation.consumeFilter() }
            val pendingSortOrder = remember(key.sourceName) { PendingContentListNavigation.consumeSortOrder() }
            if (LocalUiEditionPolicy.current.isPureEdition &&
                key.sourceName == org.skepsun.kototoro.core.model.LocalMangaSource.name
            ) {
                RouteLiquidGlassBackdrop(ownerKey = "content_list:${key.sourceName}", active = true) {
                    val viewModel = hiltViewModel<org.skepsun.kototoro.local.ui.LocalListViewModel>(
                        key = "content_list:${key.sourceName}:local",
                    )
                    LaunchedEffect(viewModel, pendingFilter, pendingSortOrder) {
                        pendingSortOrder?.let(viewModel.filterCoordinator::setSortOrder)
                        pendingFilter?.let(viewModel.filterCoordinator::setAdjusted)
                    }
                    CompositionLocalProvider(LocalNavAnimatedVisibilityScope provides animatedVisibilityScope) {
                        AppSearchContentListRoute(
                            appRouter = appRouter,
                            onBackClick = { mainNavState.pop() },
                            onOpenDetails = { content, sharedElementKey ->
                                navigateToDetailsWithContent(content, sharedElementKey)
                            },
                            viewModel = viewModel,
                        )
                    }
                }
                return
            }
            // Navigation 3 entries do not map route data into SavedStateHandle; hand the source
            // name over explicitly before the list ViewModels are created.
            val pendingSource = remember(key.sourceName) {
                PendingContentListNavigation.setSource(key.sourceName)
                key.sourceName
            }
            val contentListKey = "content_list:${key.sourceName}"
            val sourceGateViewModel =
                hiltViewModel<ContentListSourceGateViewModel>(key = contentListKey)
            val isSourceResolutionReady by sourceGateViewModel.isResolutionReady.collectAsStateWithLifecycle()
            RouteLiquidGlassBackdrop(
                ownerKey = "content_list:${key.sourceName}",
                active = true,
            ) { routeBackdrop ->
                Box(modifier = Modifier.fillMaxSize()) {
                    if (isSourceResolutionReady) {
                        val viewModel = hiltViewModel<RemoteListViewModel>(key = "$contentListKey:list")
                        LaunchedEffect(viewModel, pendingFilter, pendingSortOrder) {
                            pendingSortOrder?.let(viewModel.filterCoordinator::setSortOrder)
                            pendingFilter?.let(viewModel.filterCoordinator::setAdjusted)
                        }
                        CompositionLocalProvider(LocalNavAnimatedVisibilityScope provides animatedVisibilityScope) {
                            AppSearchContentListRoute(
                                appRouter = appRouter,
                                onBackClick = { mainNavState.pop() },
                                activeSpaceId = null,
                                onSpaceSwitcherClick = {},
                                onOpenDetails = { content, sharedElementKey ->
                                    navigateToDetailsWithContent(content, sharedElementKey)
                                },
                                viewModel = viewModel,
                            )
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .then(
                                    if (LocalInterfaceStyle.current == InterfaceStyle.IOS) {
                                        routeBackdrop?.let { Modifier.layerBackdrop(it) } ?: Modifier
                                    } else {
                                        Modifier
                                    },
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            KototoroLoadingIndicator()
                        }
                    }
                }
            }
        }
        is org.skepsun.kototoro.main.ui.navigation3.DetailsNavKey -> {
            // PendingDetailsNavigation (the process-wide origin hand-off) does not survive
            // process death and is never set by space-session restores, but DetailsNavKey
            // itself does survive — it is a serializable route key carrying the work's
            // identity. A fresh DetailsViewModel is created right after this block, so when
            // the static payload is missing re-seed it from the key's own fields; otherwise
            // the restored details page would reopen blank. Guarded by peek(): a normal open
            // keeps its richer payload (full LocalMangaContent / shared-element key).
            remember(key) {
                if (PendingDetailsNavigation.peek() == null) {
                    key.toDetailsOriginOrNull()?.let { PendingDetailsNavigation.set(it) }
                }
            }
            val detailsViewModel = hiltViewModel<DetailsViewModel>()
            val pagesViewModel = hiltViewModel<org.skepsun.kototoro.details.ui.pager.pages.PagesViewModel>()
            val bookmarksViewModel = hiltViewModel<org.skepsun.kototoro.details.ui.pager.bookmarks.BookmarksViewModel>()
            val detailsCoroutineScope = rememberCoroutineScope()

            val entryPoint = remember(activity) {
                dagger.hilt.android.EntryPointAccessors.fromActivity(
                    activity,
                    DetailsRouteEntryPoint::class.java,
                )
            }
            val effectivePageSaveHelper = pageSaveHelper ?: remember(activity) {
                entryPoint.pageSaveHelperFactory().create(activity)
            }
            val overrideEditLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
                contract = androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult(),
            ) { result ->
                if (result.resultCode == android.app.Activity.RESULT_OK) {
                    detailsViewModel.reload()
                }
            }

            // Shell chrome samples MainRouteScene. Details supplies its own glass sources to its controls.
            Box(modifier = Modifier.fillMaxSize()) {
                CompositionLocalProvider(LocalNavAnimatedVisibilityScope provides animatedVisibilityScope) {
                    val pendingContent = remember { PendingDetailsNavigation.lastContent() }
                    val pendingSharedKey = remember { PendingDetailsNavigation.lastSharedElementKey() }
                    val mangaDetails by detailsViewModel.mangaDetails.collectAsStateWithLifecycle()
                    val sharedKey = remember(pendingSharedKey, mangaDetails, pendingContent) {
                        pendingSharedKey ?: run {
                            val content = mangaDetails?.toContent() ?: pendingContent
                            content?.let { c ->
                                contentCoverSharedKey(c.source.name, c.coverUrl.orEmpty())
                            }
                        }
                    }
                    // The shell hands over new callbacks whenever it runs again. Keep the page's own ones, so that
                    // the shell settling after a transition does not rebuild the whole page.
                    val currentOnReturnRequested by rememberUpdatedState(onDetailsReturnTransitionRequested)
                    val currentOnBottomPanelStateChanged by rememberUpdatedState(onDetailsBottomPanelStateChanged)
                    val currentNavigator by rememberUpdatedState(mainNavigator)
                    val onBack = remember(mainNavState) {
                        {
                            currentOnReturnRequested()
                            mainNavState.pop()
                            Unit
                        }
                    }
                    val onBottomPanelStateChanged = remember {
                        { expansion: Float, obstruction: Dp -> currentOnBottomPanelStateChanged(expansion, obstruction) }
                    }
                    val currentOverrideEditLauncher by rememberUpdatedState(overrideEditLauncher)
                    val onAction = remember(detailsViewModel, appRouter, entryPoint, detailsCoroutineScope, rootView, onBack) {
                        { action: DetailsAction ->
                            handleDetailsAction(
                                action = action,
                                appRouter = appRouter,
                                viewModel = detailsViewModel,
                                appShortcutManager = entryPoint.appShortcutManager(),
                                coroutineScope = detailsCoroutineScope,
                                snackbarHost = rootView,
                                overrideEditLauncher = currentOverrideEditLauncher,
                                onOpenSourceList = { source, filter, sortOrder ->
                                    currentNavigator.openContentList(source, filter, sortOrder)
                                },
                                onFinish = onBack,
                            )
                        }
                    }
                    DetailsScreen(
                        viewModel = detailsViewModel,
                        pagesViewModel = pagesViewModel,
                        bookmarksViewModel = bookmarksViewModel,
                        settings = entryPoint.settings(),
                        appRouter = appRouter,
                        pageSaveHelper = effectivePageSaveHelper,
                        onBackClick = onBack,
                        activeSpaceId = null,
                        onSpaceSwitcherClick = {},
                        onBottomPanelStateChanged = onBottomPanelStateChanged,
                        sharedElementKey = sharedKey,
                        onActionClick = onAction,
                    )
                }
            }
        }
        is org.skepsun.kototoro.main.ui.navigation3.SearchNavKey -> {
            val searchViewModel = hiltViewModel<org.skepsun.kototoro.search.ui.multi.SearchViewModel, org.skepsun.kototoro.search.ui.multi.SearchViewModel.Factory>(
                key = "search:${key.query}:${key.kind}:${key.sourceTypes}:${key.contentKinds}:${key.advancedTitle}:${key.advancedTags}:${key.advancedAuthor}",
            ) { factory ->
                factory.create(
                    query = key.query,
                    kind = runCatching { org.skepsun.kototoro.search.domain.SearchKind.valueOf(key.kind) }
                        .getOrDefault(org.skepsun.kototoro.search.domain.SearchKind.SIMPLE),
                    advancedTitle = key.advancedTitle,
                    advancedTags = key.advancedTags,
                    advancedAuthor = key.advancedAuthor,
                    pinnedOnly = key.pinnedOnly,
                    hideEmpty = key.hideEmpty,
                    sourceTypeNames = key.sourceTypes.split(",").filter { it.isNotBlank() },
                    contentKindNames = key.contentKinds.split(",").filter { it.isNotBlank() },
                )
            }
            SearchResultsRoute(
                viewModel = searchViewModel,
                onBackClick = { mainNavState.pop() },
                onOpenContent = { content, sharedElementKey ->
                    navigateToDetailsWithContent(content, sharedElementKey)
                },
                onPickContent = { },
                onOpenSourceResults = { item ->
                    if (item.listFilter == null) {
                        mainNavigator.openContentList(
                            source = item.source,
                            filter = ContentListFilter(query = searchViewModel.query),
                            sortOrder = null,
                        )
                    } else {
                        mainNavigator.openContentList(item.source, item.listFilter, item.sortOrder)
                    }
                },
                onOpenFavouriteCategory = { match, query ->
                    appRouter.openFavorites(match.category, match.mangaIds, query)
                },
                onManageLanguagePresets = appRouter::openSourcePresets,
                onOpenGlobalTagBlacklist = appRouter::openGlobalTagBlacklist,
                onSubmitSearch = { query, kind, sourceTypes, contentKinds, advancedQuery, pinnedOnly, hideEmpty ->
                    onOpenSearch(
                        SearchNavigationRequest(
                            query = query,
                            kind = kind,
                            sourceTypes = sourceTypes,
                            contentKinds = contentKinds,
                            advancedQuery = advancedQuery,
                            pinnedOnly = pinnedOnly,
                            hideEmpty = hideEmpty,
                            requestId = System.nanoTime(),
                        ),
                    )
                },
                onShareSelection = { items ->
                    ShareHelper(activity).shareContentLinks(items)
                },
                onSaveSelection = { items ->
                    appRouter.showDownloadDialog(items, rootView)
                },
                onFavouriteSelection = { items ->
                    appRouter.showFavoriteDialog(items)
                },
                isPickMode = false,
            )
        }
    }
}

@Composable
private fun PureBrowseTopLevelRouteContent(
    animatedVisibilityScope: androidx.compose.animation.AnimatedVisibilityScope,
    appRouter: org.skepsun.kototoro.core.nav.AppRouter,
    contentPadding: androidx.compose.foundation.layout.PaddingValues,
    mainNavigator: MainNavigator,
    ownerRoute: String,
    onExploreSourceSelectionTopBarChanged: (TopBarOverrideState?) -> Unit,
    onContextualMenuActionsChanged: (RouteScopedTopBarMenuActions) -> Unit,
    navigateToDetailsWithContent: (Content, String?) -> Unit,
    navigateToDetailsWithOrigin: (org.skepsun.kototoro.details.ui.model.DetailsOrigin, String?) -> Unit,
) {
    val exploreViewModel = spaceBoundHiltViewModel<org.skepsun.kototoro.explore.ui.ExploreViewModel>("explore")
    val discoverViewModel = spaceBoundHiltViewModel<org.skepsun.kototoro.discover.ui.DiscoverViewModel>("discover")
    val selectedGroupTab by exploreViewModel.currentGroupTab.collectAsStateWithLifecycle()
    val selectedSourceTags by exploreViewModel.currentSourceTags.collectAsStateWithLifecycle()
    val isEmptySourcesHidden by exploreViewModel.isEmptySourcesHidden.collectAsStateWithLifecycle()
    val coroutineScope = rememberCoroutineScope()
    var sourceOrder by remember { mutableStateOf<List<org.skepsun.kototoro.core.ui.compose.ReorderItem>?>(null) }
    var loadingOrder by remember { mutableStateOf(false) }
    var sourceSelectionTopBarState by remember { mutableStateOf<ExploreSourceSelectionTopBarState?>(null) }

    sourceOrder?.let { items ->
        org.skepsun.kototoro.core.ui.compose.ReorderDialog(
            items = items,
            onDismissRequest = { sourceOrder = null },
            onSave = exploreViewModel::saveSourceOrder,
        )
    }

    val currentSourceSelectionTopBarState = sourceSelectionTopBarState
    SideEffect {
        onExploreSourceSelectionTopBarChanged(
            RouteScopedTopBarOverrideState(
                ownerRoute = ownerRoute,
                state = LayeredTopBarOverrideState(
                    segmentedSwitcherState = null,
                    contextualOverrideState = currentSourceSelectionTopBarState,
                    keepTopBarPinned = true,
                ),
            ),
        )
    }
    DisposableEffect(ownerRoute) {
        onDispose {
            onExploreSourceSelectionTopBarChanged(RouteScopedTopBarOverrideState(ownerRoute, null))
        }
    }

    DisposableEffect(ownerRoute, exploreViewModel, isEmptySourcesHidden) {
        val actions = listOf(
            KototoroTopBarMenuAction(
                org.skepsun.kototoro.R.string.reorder,
                org.skepsun.kototoro.R.drawable.ic_reorder_handle,
            ) {
                if (!loadingOrder) {
                    loadingOrder = true
                    coroutineScope.launch {
                        try {
                            sourceOrder = exploreViewModel.loadSourceOrder()
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            // ignore
                        } finally {
                            loadingOrder = false
                        }
                    }
                }
            },
            KototoroTopBarMenuAction(
                if (isEmptySourcesHidden) {
                    org.skepsun.kototoro.R.string.show_empty_sources
                } else {
                    org.skepsun.kototoro.R.string.hide_empty_sources
                },
                if (isEmptySourcesHidden) {
                    org.skepsun.kototoro.R.drawable.ic_eye
                } else {
                    org.skepsun.kototoro.R.drawable.ic_eye_off
                },
            ) {
                exploreViewModel.setEmptySourcesHidden(!isEmptySourcesHidden)
            },
        )
        onContextualMenuActionsChanged(RouteScopedTopBarMenuActions(ownerRoute, actions))
        onDispose {
            onContextualMenuActionsChanged(RouteScopedTopBarMenuActions(ownerRoute, emptyList()))
        }
    }

    val mainChromeController = LocalMainChromeController.current
    DisposableEffect(exploreViewModel, selectedGroupTab, selectedSourceTags) {
        val callback = object : SearchBarFilterCallback {
            override fun isContentTypeFilterVisible(): Boolean = false

            override fun getSelectedContentType(): BrowseGroupTab = BrowseGroupTab.Content

            override fun onContentTypeSelected(tab: BrowseGroupTab) = Unit

            override fun getSelectedSourceTags(): Set<org.skepsun.kototoro.explore.ui.model.SourceTag> =
                selectedSourceTags

            override fun onSourceTagSelected(tag: org.skepsun.kototoro.explore.ui.model.SourceTag?) {
                exploreViewModel.setSelectedSourceTags(
                    org.skepsun.kototoro.explore.ui.model.SourceTag.toggle(selectedSourceTags, tag),
                )
            }
        }
        mainChromeController?.setActiveFilterCallback(callback)
        onDispose {
            mainChromeController?.clearActiveFilterCallback(callback)
        }
    }

    CompositionLocalProvider(LocalNavAnimatedVisibilityScope provides animatedVisibilityScope) {
        PureBrowseHomeRoute(
            appRouter = appRouter,
            mainNavigator = mainNavigator,
            contentPadding = contentPadding,
            exploreViewModel = exploreViewModel,
            discoverViewModel = discoverViewModel,
            onSourceSelectionTopBarChanged = { selectionState ->
                sourceSelectionTopBarState = selectionState
            },
            onNavigateToDetailsWithContent = navigateToDetailsWithContent,
            onNavigateToDetailsWithOrigin = navigateToDetailsWithOrigin,
            onOpenSourceList = { source ->
                mainNavigator.openContentList(source, null, null)
            },
        )
    }
}

@Composable
internal fun BrowseTopLevelRouteContent(
    animatedVisibilityScope: androidx.compose.animation.AnimatedVisibilityScope,
    appRouter: org.skepsun.kototoro.core.nav.AppRouter,
    contentPadding: androidx.compose.foundation.layout.PaddingValues,
    mainNavigator: MainNavigator,
    ownerRoute: String,
    onExploreSourceSelectionTopBarChanged: (TopBarOverrideState?) -> Unit,
    onContextualMenuActionsChanged: (RouteScopedTopBarMenuActions) -> Unit,
    navigateToDetailsWithContent: (Content, String?) -> Unit,
    navigateToDetailsWithOrigin: (org.skepsun.kototoro.details.ui.model.DetailsOrigin, String?) -> Unit,
) {
    if (LocalUiEditionPolicy.current.isPureEdition) {
        PureBrowseTopLevelRouteContent(
            animatedVisibilityScope = animatedVisibilityScope,
            appRouter = appRouter,
            contentPadding = contentPadding,
            mainNavigator = mainNavigator,
            ownerRoute = ownerRoute,
            onExploreSourceSelectionTopBarChanged = onExploreSourceSelectionTopBarChanged,
            onContextualMenuActionsChanged = onContextualMenuActionsChanged,
            navigateToDetailsWithContent = navigateToDetailsWithContent,
            navigateToDetailsWithOrigin = navigateToDetailsWithOrigin,
        )
        return
    }
    val exploreViewModel = spaceBoundHiltViewModel<org.skepsun.kototoro.explore.ui.ExploreViewModel>("explore")
    val discoverViewModel = spaceBoundHiltViewModel<org.skepsun.kototoro.discover.ui.DiscoverViewModel>("discover")
    val discoveryFeedViewModel = hiltViewModel<org.skepsun.kototoro.explore.ui.DiscoveryFeedViewModel>()
    val selectedGroupTab by exploreViewModel.currentGroupTab.collectAsStateWithLifecycle()
    val selectedSourceTags by exploreViewModel.currentSourceTags.collectAsStateWithLifecycle()
    val isEmptySourcesHidden by exploreViewModel.isEmptySourcesHidden.collectAsStateWithLifecycle()
    val discoveryFeedUiState by discoveryFeedViewModel.uiState.collectAsStateWithLifecycle()
    val discoveryFeedSources by discoveryFeedViewModel.availableSources.collectAsStateWithLifecycle()
    val discoveryFeedSourcesByName = remember(discoveryFeedSources) {
        discoveryFeedSources.associateBy { it.name }
    }
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val settings = remember(context.applicationContext) {
        AppSettings(context.applicationContext)
    }
    val savedExplorePage by settings.observeAsState(
        AppSettings.KEY_EXPLORE_PAGE,
    ) { explorePage }
    val explorePagerState = rememberPagerState(initialPage = savedExplorePage.ordinal) { ExplorePage.entries.size }
    // The top bar follows the page under the finger; loading, cancelling and saving wait for it to settle.
    val selectedExplorePage = explorePageAt(explorePagerState.currentPage)
    val settledExplorePage = explorePageAt(explorePagerState.settledPage)
    val browseGridScale by settings.observeAsState(
        AppSettings.KEY_GRID_SIZE,
        AppSettings.gridSizeKeyOf(org.skepsun.kototoro.list.ui.ListDisplaySection.BROWSE),
    ) {
        gridSizeOf(org.skepsun.kototoro.list.ui.ListDisplaySection.BROWSE) / 100f
    }
    val discoveryPosterStyle = remember(browseGridScale) {
        org.skepsun.kototoro.core.ui.compose.compactPosterRailCardStyle(browseGridScale)
    }
    val discoveryCardUiPrefs = org.skepsun.kototoro.list.ui.compose.rememberContentCardUiPrefs(settings)

    val coroutineScope = rememberCoroutineScope()
    var sourceOrder by remember { mutableStateOf<List<org.skepsun.kototoro.core.ui.compose.ReorderItem>?>(null) }
    var loadingOrder by remember { mutableStateOf(false) }
    var sourceSelectionTopBarState by remember { mutableStateOf<ExploreSourceSelectionTopBarState?>(null) }
    var showManageFeedRowsSheet by rememberSaveable { mutableStateOf(false) }
    var showFeedRowEditorSheet by rememberSaveable { mutableStateOf(false) }
    var editingFeedRowId by rememberSaveable { mutableStateOf<String?>(null) }
    val editingFeedRow = remember(editingFeedRowId, discoveryFeedUiState.allRows) {
        editingFeedRowId?.let { id -> discoveryFeedUiState.allRows.firstOrNull { it.id == id } }
    }

    // Cancel in-flight Discovery Feed requests when switching away from Discovery or leaving Explore.
    LaunchedEffect(settledExplorePage, discoveryFeedViewModel) {
        if (settledExplorePage != ExplorePage.DISCOVERY) {
            discoveryFeedViewModel.cancelInFlightLoads()
            discoveryFeedViewModel.clearSelection()
        } else {
            sourceSelectionTopBarState = null
        }
        explorePageToPersist(explorePagerState.settledPage, settings.explorePage)?.let { settings.explorePage = it }
    }
    // The setting can also change elsewhere (backup restore); follow it while the pager is idle.
    LaunchedEffect(savedExplorePage) {
        if (!explorePagerState.isScrollInProgress && explorePagerState.settledPage != savedExplorePage.ordinal) {
            explorePagerState.scrollToPage(savedExplorePage.ordinal)
        }
    }

    DisposableEffect(discoveryFeedViewModel, lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) {
                discoveryFeedViewModel.cancelInFlightLoads()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            discoveryFeedViewModel.cancelInFlightLoads()
        }
    }

    sourceOrder?.let { items ->
        org.skepsun.kototoro.core.ui.compose.ReorderDialog(
            items = items,
            onDismissRequest = { sourceOrder = null },
            onSave = exploreViewModel::saveSourceOrder,
        )
    }

    if (showManageFeedRowsSheet) {
        org.skepsun.kototoro.explore.ui.compose.DiscoveryFeedManageRowsSheet(
            rows = discoveryFeedUiState.allRows,
            sourcesByName = discoveryFeedSourcesByName,
            onDismissRequest = { showManageFeedRowsSheet = false },
            onAddRowClick = {
                showManageFeedRowsSheet = false
                editingFeedRowId = null
                showFeedRowEditorSheet = true
            },
            onEditRowClick = { row ->
                showManageFeedRowsSheet = false
                editingFeedRowId = row.id
                showFeedRowEditorSheet = true
            },
            onMoveRowUp = discoveryFeedViewModel::moveRowUp,
            onMoveRowDown = discoveryFeedViewModel::moveRowDown,
            onToggleRowHidden = discoveryFeedViewModel::toggleRowHidden,
            onDeleteRow = discoveryFeedViewModel::deleteRow,
        )
    }

    if (showFeedRowEditorSheet) {
        org.skepsun.kototoro.explore.ui.compose.DiscoveryFeedRowEditorSheet(
            editingRow = editingFeedRow,
            availableSources = discoveryFeedSources,
            loadSavedFilters = discoveryFeedViewModel::getSavedFilters,
            createFilterCoordinator = discoveryFeedViewModel::createFilterCoordinator,
            onDismissRequest = {
                showFeedRowEditorSheet = false
                editingFeedRowId = null
            },
            onSave = { sourceName, displayName, savedFilterId, query, customFilter, filterSortOrder ->
                val targetRow = editingFeedRow
                if (targetRow == null) {
                    discoveryFeedViewModel.addRow(
                        sourceName = sourceName,
                        displayName = displayName,
                        savedFilterId = savedFilterId,
                        query = query,
                        customFilter = customFilter,
                        filterSortOrder = filterSortOrder,
                    )
                } else {
                    discoveryFeedViewModel.updateRow(
                        rowId = targetRow.id,
                        displayName = displayName,
                        savedFilterId = savedFilterId,
                        query = query,
                        sourceName = sourceName,
                        customFilter = customFilter,
                        filterSortOrder = filterSortOrder,
                    )
                }
                showFeedRowEditorSheet = false
                editingFeedRowId = null
            },
        )
    }

    val feedSelectionTopBarState = org.skepsun.kototoro.explore.ui.compose.discoveryFeedSelectionTopBarState(
        uiState = discoveryFeedUiState,
        onClearSelection = discoveryFeedViewModel::clearSelection,
        onActionClick = { action ->
            when (action) {
                SelectionAction.SELECT_ALL -> discoveryFeedViewModel.selectAllInCurrentRow()
                SelectionAction.FAVOURITE -> coroutineScope.launch {
                    val plan = discoveryFeedViewModel.planBulkAddToLibrary()
                    if (plan.toAdd.isEmpty()) {
                        org.skepsun.kototoro.explore.ui.compose.discoveryFeedBulkAddPlanMessage(plan)?.let { message ->
                            android.widget.Toast.makeText(
                                context,
                                context.getString(message.resId, *message.args.toTypedArray()),
                                android.widget.Toast.LENGTH_SHORT,
                            ).show()
                        }
                        discoveryFeedViewModel.clearSelection()
                        return@launch
                    }
                    appRouter.showFavoriteDialog(plan.toAdd) {
                        coroutineScope.launch {
                            val result = discoveryFeedViewModel.completeBulkAddToLibrary(plan)
                            org.skepsun.kototoro.explore.ui.compose.discoveryFeedBulkAddResultMessage(result)
                                ?.let { message ->
                                    android.widget.Toast.makeText(
                                        context,
                                        context.getString(message.resId, *message.args.toTypedArray()),
                                        android.widget.Toast.LENGTH_SHORT,
                                    ).show()
                                }
                        }
                    }
                }
                else -> Unit
            }
        },
    )

    val sourcesPageLabel = stringResource(org.skepsun.kototoro.R.string.explore_page_sources)
    val discoveryPageLabel = stringResource(org.skepsun.kototoro.R.string.explore_page_discovery)
    val segmentedSwitcherState = remember(
        selectedExplorePage,
        sourcesPageLabel,
        discoveryPageLabel,
    ) {
        TopBarSegmentedSwitcherState(
            items = listOf(
                TopBarSegmentedSwitcherItem(
                    id = org.skepsun.kototoro.core.prefs.ExplorePage.SOURCES.name,
                    title = sourcesPageLabel,
                    iconRes = org.skepsun.kototoro.R.drawable.ic_manga_source,
                ),
                TopBarSegmentedSwitcherItem(
                    id = org.skepsun.kototoro.core.prefs.ExplorePage.DISCOVERY.name,
                    title = discoveryPageLabel,
                    iconRes = org.skepsun.kototoro.R.drawable.ic_explore_normal,
                ),
            ),
            selectedItemId = exploreSwitcherSelectedId(explorePagerState.currentPage),
            selectionPosition = { explorePagerState.currentPage + explorePagerState.currentPageOffsetFraction },
            onItemSelected = { selectedId ->
                explorePagerTargetFor(selectedId, explorePagerState.targetPage)?.let { page ->
                    coroutineScope.launch { explorePagerState.animateScrollToPage(page) }
                }
            },
            hideSourceFilters = selectedExplorePage == org.skepsun.kototoro.core.prefs.ExplorePage.DISCOVERY,
            leadingExtraActions = if (selectedExplorePage == org.skepsun.kototoro.core.prefs.ExplorePage.DISCOVERY) {
                listOf(
                    TopBarSegmentedAction(
                        id = "discovery_add_row",
                        iconRes = org.skepsun.kototoro.R.drawable.ic_add,
                        contentDescriptionRes = org.skepsun.kototoro.R.string.discovery_feed_add_row,
                        onClick = {
                            editingFeedRowId = null
                            showFeedRowEditorSheet = true
                        },
                    ),
                )
            } else {
                emptyList()
            },
        )
    }

    // Read during composition: a read inside SideEffect does not subscribe, and the pager's own read sits in a
    // child scope, so a long-press selection would never re-report the top bar.
    val currentSourceSelectionTopBarState = sourceSelectionTopBarState
    SideEffect {
        onExploreSourceSelectionTopBarChanged(
            RouteScopedTopBarOverrideState(
                ownerRoute = ownerRoute,
                state = LayeredTopBarOverrideState(
                    segmentedSwitcherState = segmentedSwitcherState,
                    contextualOverrideState = if (selectedExplorePage == org.skepsun.kototoro.core.prefs.ExplorePage.SOURCES) {
                        currentSourceSelectionTopBarState
                    } else {
                        feedSelectionTopBarState
                    },
                    keepTopBarPinned = true,
                ),
            ),
        )
    }

    DisposableEffect(ownerRoute) {
        onDispose {
            onExploreSourceSelectionTopBarChanged(RouteScopedTopBarOverrideState(ownerRoute, null))
        }
    }

    DisposableEffect(
        ownerRoute,
        exploreViewModel,
        isEmptySourcesHidden,
        selectedExplorePage,
        discoveryFeedUiState.hideInLibrary,
    ) {
        val actions = if (selectedExplorePage == org.skepsun.kototoro.core.prefs.ExplorePage.DISCOVERY) {
            listOf(
                KototoroTopBarMenuAction(
                    org.skepsun.kototoro.R.string.discovery_feed_add_row,
                    org.skepsun.kototoro.R.drawable.ic_add,
                ) {
                    editingFeedRowId = null
                    showFeedRowEditorSheet = true
                },
                KototoroTopBarMenuAction(
                    org.skepsun.kototoro.R.string.discovery_feed_manage_rows,
                    org.skepsun.kototoro.R.drawable.ic_reorder_handle,
                ) {
                    showManageFeedRowsSheet = true
                },
                if (discoveryFeedUiState.hideInLibrary) {
                    KototoroTopBarMenuAction(
                        org.skepsun.kototoro.R.string.discovery_feed_show_in_library,
                        org.skepsun.kototoro.R.drawable.ic_eye,
                    ) {
                        discoveryFeedViewModel.setHideInLibrary(false)
                    }
                } else {
                    KototoroTopBarMenuAction(
                        org.skepsun.kototoro.R.string.discovery_feed_hide_in_library,
                        org.skepsun.kototoro.R.drawable.ic_eye_off,
                    ) {
                        discoveryFeedViewModel.setHideInLibrary(true)
                    }
                },
            )
        } else {
            listOf(
                KototoroTopBarMenuAction(
                    org.skepsun.kototoro.R.string.reorder,
                    org.skepsun.kototoro.R.drawable.ic_reorder_handle,
                ) {
                    if (!loadingOrder) {
                        loadingOrder = true
                        coroutineScope.launch {
                            try {
                                sourceOrder = exploreViewModel.loadSourceOrder()
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                // ignore
                            } finally {
                                loadingOrder = false
                            }
                        }
                    }
                },
                // No "manage sources" action here: the menu's own "Extension management" entry
                // already opens that page, and a second row with another name for it only made
                // the menu longer.
                KototoroTopBarMenuAction(
                    if (isEmptySourcesHidden) {
                        org.skepsun.kototoro.R.string.show_empty_sources
                    } else {
                        org.skepsun.kototoro.R.string.hide_empty_sources
                    },
                    if (isEmptySourcesHidden) {
                        org.skepsun.kototoro.R.drawable.ic_eye
                    } else {
                        org.skepsun.kototoro.R.drawable.ic_eye_off
                    },
                ) {
                    exploreViewModel.setEmptySourcesHidden(!isEmptySourcesHidden)
                },
            )
        }
        onContextualMenuActionsChanged(
            RouteScopedTopBarMenuActions(ownerRoute, actions),
        )
        onDispose {
            onContextualMenuActionsChanged(RouteScopedTopBarMenuActions(ownerRoute, emptyList()))
        }
    }

    val mainChromeController = LocalMainChromeController.current
    val isPureMangaOnly = LocalUiEditionPolicy.current.mangaOnly
    DisposableEffect(exploreViewModel, selectedGroupTab, selectedSourceTags, isPureMangaOnly) {
        val callback = object : SearchBarFilterCallback {
            override fun isContentTypeFilterVisible(): Boolean = !isPureMangaOnly

            override fun getSelectedContentType(): BrowseGroupTab = selectedGroupTab

            override fun onContentTypeSelected(tab: BrowseGroupTab) {
                exploreViewModel.setSelectedGroupTab(if (selectedGroupTab == tab) BrowseGroupTab.All else tab)
            }

            override fun getSelectedSourceTags(): Set<org.skepsun.kototoro.explore.ui.model.SourceTag> =
                selectedSourceTags

            override fun onSourceTagSelected(tag: org.skepsun.kototoro.explore.ui.model.SourceTag?) {
                exploreViewModel.setSelectedSourceTags(
                    org.skepsun.kototoro.explore.ui.model.SourceTag.toggle(selectedSourceTags, tag),
                )
            }
        }
        mainChromeController?.setActiveFilterCallback(callback)
        onDispose {
            mainChromeController?.clearActiveFilterCallback(callback)
        }
    }

    CompositionLocalProvider(LocalNavAnimatedVisibilityScope provides animatedVisibilityScope) {
        // Swiping between Sources and Discover. Each feed row keeps its own horizontal drags (see
        // keepHorizontalScrollInside), so only drags outside the rows turn the page. Off-screen pages
        // are disposed and come back from saved state (scroll positions) and the view models (rows).
        HorizontalPager(
            state = explorePagerState,
            key = { page -> explorePageAt(page).name },
            // Multi-select on either page owns the top bar; keep it on its page.
            userScrollEnabled = explorePagerUserScrollEnabled(
                sourceSelectionActive = sourceSelectionTopBarState != null,
                feedSelectionActive = discoveryFeedUiState.isSelectionMode,
            ),
            modifier = Modifier.fillMaxSize(),
        ) { page ->
            // The pager can compose both pages. Only the settled page owns DOWN from the switcher.
            val pageModifier = if (LocalUiPresentationConfig.current.isTv) {
                val entry = rememberMainContentFocusAnchorRequester(
                    enabled = explorePageAt(page) == settledExplorePage,
                )
                Modifier.focusRequester(entry).focusRestorer().focusGroup()
            } else {
                Modifier
            }
            when (explorePageAt(page)) {
                org.skepsun.kototoro.core.prefs.ExplorePage.SOURCES -> {
                    KototoroExploreHostRoute(
                        modifier = pageModifier,
                        appRouter = appRouter,
                        contentPadding = contentPadding,
                        exploreViewModel = exploreViewModel,
                        discoverViewModel = discoverViewModel,
                        onSourceSelectionTopBarChanged = { selectionState ->
                            sourceSelectionTopBarState = selectionState
                        },
                        onNavigateToDetails = navigateToDetailsWithOrigin,
                        onOpenSourceList = { source ->
                            mainNavigator.openContentList(source, null, null)
                        },
                    )
                }

                org.skepsun.kototoro.core.prefs.ExplorePage.DISCOVERY -> {
                    org.skepsun.kototoro.explore.ui.compose.DiscoveryFeedPage(
                        modifier = pageModifier,
                        uiState = discoveryFeedUiState,
                        sourcesByName = discoveryFeedSourcesByName,
                        contentPadding = contentPadding,
                        posterStyle = discoveryPosterStyle,
                        gridScale = browseGridScale,
                        cardUiPrefs = discoveryCardUiPrefs,
                        isActive = settledExplorePage == ExplorePage.DISCOVERY,
                        onRowVisible = discoveryFeedViewModel::onRowVisible,
                        onRetryRow = discoveryFeedViewModel::retryRow,
                        onRefreshAll = discoveryFeedViewModel::refreshAll,
                        onContentClick = navigateToDetailsWithContent,
                        onRowHeaderClick = { row ->
                            val source = discoveryFeedSourcesByName[row.sourceName] ?: return@DiscoveryFeedPage
                            coroutineScope.launch {
                                val savedFilter = row.savedFilterId?.let { id ->
                                    discoveryFeedViewModel.findSavedFilter(source, id)
                                }
                                val query = row.normalizedQuery
                                val filter = when {
                                    savedFilter != null -> savedFilter.filter
                                    query != null -> ContentListFilter(query = query)
                                    else -> null
                                }
                                mainNavigator.openContentList(source, filter, null)
                            }
                        },
                        onEditRowClick = { row ->
                            editingFeedRowId = row.id
                            showFeedRowEditorSheet = true
                        },
                        onAddRowClick = {
                            editingFeedRowId = null
                            showFeedRowEditorSheet = true
                        },
                        onToggleSelection = { rowId, content ->
                            discoveryFeedViewModel.toggleSelection(rowId, content.id)
                        },
                        onClearSelection = discoveryFeedViewModel::clearSelection,
                        onManageRowsClick = {
                            showManageFeedRowsSheet = true
                        },
                    )
                }
            }
        }
    }
}

@Composable
internal fun FeedTopLevelRouteContent(
    animatedVisibilityScope: androidx.compose.animation.AnimatedVisibilityScope,
    appRouter: org.skepsun.kototoro.core.nav.AppRouter,
    contentPadding: androidx.compose.foundation.layout.PaddingValues,
    mainNavigator: MainNavigator,
    onExploreSourceSelectionTopBarChanged: (TopBarOverrideState?) -> Unit,
    navigateToDetailsWithContent: (Content, String?) -> Unit,
    navigateToDetailsWithOrigin: (org.skepsun.kototoro.details.ui.model.DetailsOrigin, String?) -> Unit,
) {
    val viewModel = spaceBoundHiltViewModel<org.skepsun.kototoro.tracker.ui.feed.FeedViewModel>("feed")
    val feedLibraryQuery by viewModel.libraryQuery.collectAsStateWithLifecycle()
    val leadingItems by viewModel.leadingContent.collectAsStateWithLifecycle()
    // The feed renders statically from the snapshot-derived content (Phase F4).
    val fallbackItems by viewModel.content.collectAsStateWithLifecycle()
    val feedPagingItems = viewModel.pagingContent?.collectAsLazyPagingItems()
    val loadedFeedItems = remember(fallbackItems) { fallbackItems.filterIsInstance<FeedItem>() }
    val loadedFeedIds = remember(loadedFeedItems) { loadedFeedItems.mapTo(linkedSetOf()) { it.id } }
    val isRefreshing by viewModel.isRefreshing.collectAsStateWithLifecycle()
    val categories by viewModel.categories.collectAsStateWithLifecycle()

    val messageContext = LocalContext.current
    LaunchedEffect(viewModel.onMessage) {
        viewModel.onMessage.collect { event ->
            event?.consume(eventCollector { message ->
                android.widget.Toast.makeText(messageContext, message, android.widget.Toast.LENGTH_SHORT).show()
            })
        }
    }
    val selectedCategoryId by viewModel.currentCategoryId.collectAsStateWithLifecycle()
    val selectedGroupTab by viewModel.currentGroupTab.collectAsStateWithLifecycle()
    val selectedSourceTags by viewModel.currentSourceTags.collectAsStateWithLifecycle()
    val activity = LocalContext.current as? androidx.activity.ComponentActivity
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current

    val mainChromeController = LocalMainChromeController.current
    DisposableEffect(viewModel, selectedGroupTab, selectedSourceTags) {
        val callback = object : SearchBarFilterCallback {
            override fun getSelectedContentType(): BrowseGroupTab = selectedGroupTab

            override fun onContentTypeSelected(tab: BrowseGroupTab) {
                viewModel.setSelectedGroupTab(if (selectedGroupTab == tab) BrowseGroupTab.All else tab)
            }

            override fun getSelectedSourceTags(): Set<org.skepsun.kototoro.explore.ui.model.SourceTag> =
                selectedSourceTags

            override fun onSourceTagSelected(tag: org.skepsun.kototoro.explore.ui.model.SourceTag?) {
                viewModel.setSelectedSourceTags(
                    org.skepsun.kototoro.explore.ui.model.SourceTag.toggle(selectedSourceTags, tag),
                )
            }
        }
        mainChromeController?.setActiveFilterCallback(callback)
        onDispose {
            mainChromeController?.clearActiveFilterCallback(callback)
        }
    }

    DisposableEffect(viewModel, activity, lifecycleOwner) {
        val menuProvider = org.skepsun.kototoro.tracker.ui.feed.FeedMenuProvider(
            snackbarHost = activity?.window?.decorView?.rootView ?: android.view.View(activity),
            viewModel = viewModel,
        )
        activity?.addMenuProvider(menuProvider, lifecycleOwner, androidx.lifecycle.Lifecycle.State.RESUMED)
        onDispose {
            activity?.removeMenuProvider(menuProvider)
        }
    }

    LaunchedEffect(viewModel.onError, activity) {
        val host = activity?.window?.decorView?.rootView ?: return@LaunchedEffect
        val resolver = (activity as? org.skepsun.kototoro.core.ui.BaseComposeActivity)?.exceptionResolver
        val observer = org.skepsun.kototoro.core.exceptions.resolve.SnackbarErrorObserver(host, resolver) {
            resolved -> if (resolved) viewModel.update()
        }
        viewModel.onError.collect { event: org.skepsun.kototoro.core.util.Event<Throwable>? ->
            event?.consume(observer)
        }
    }

    var selectedFeedItemIds by rememberSaveable { mutableStateOf(emptySet<Long>()) }
    LaunchedEffect(fallbackItems, loadedFeedIds) {
        if (fallbackItems.none { it is org.skepsun.kototoro.list.ui.model.LoadingState }) {
            selectedFeedItemIds = selectedFeedItemIds intersect loadedFeedIds
        }
    }
    val selectedFeedItems = remember(loadedFeedItems, selectedFeedItemIds) {
        loadedFeedItems.filter { it.id in selectedFeedItemIds }
    }

    BackHandler(enabled = selectedFeedItemIds.isNotEmpty()) {
        selectedFeedItemIds = emptySet()
    }

    SideEffect {
        if (selectedFeedItems.isNotEmpty()) {
            onExploreSourceSelectionTopBarChanged(
                RouteScopedTopBarOverrideState(
                    TOP_BAR_OWNER_FEED,
                    ContentSelectionTopBarOverrideState(
                        selectedCount = selectedFeedItems.size,
                        isAllNonLocal = selectedFeedItems.none { it.manga.isLocal },
                        isSingleSelection = selectedFeedItems.size == 1,
                        showRemoveOption = true,
                        supportedActions = setOf(
                            SelectionAction.SELECT_ALL,
                            SelectionAction.REMOVE,
                            SelectionAction.SHARE,
                            SelectionAction.FAVOURITE,
                        ),
                        includeContextualActions = false,
                        loadedSelectionCount = loadedFeedIds.size,
                        onClearSelection = { selectedFeedItemIds = emptySet() },
                        onActionClick = { action ->
                            when (action) {
                                SelectionAction.SELECT_ALL -> {
                                    selectedFeedItemIds = loadedFeedIds
                                }
                                SelectionAction.REMOVE -> {
                                    viewModel.markSelectedAsRead(selectedFeedItems)
                                    selectedFeedItemIds = emptySet()
                                }
                                SelectionAction.SHARE -> {
                                    if (activity != null) {
                                        ShareHelper(activity).shareContentLinks(
                                            selectedFeedItems.map { it.manga },
                                        )
                                    }
                                    selectedFeedItemIds = emptySet()
                                }
                                SelectionAction.FAVOURITE -> {
                                    appRouter.showFavoriteDialog(selectedFeedItems.map { it.manga })
                                    selectedFeedItemIds = emptySet()
                                }
                                else -> Unit
                            }
                        },
                    ),
                ),
            )
        } else {
            onExploreSourceSelectionTopBarChanged(
                RouteScopedTopBarOverrideState(
                    TOP_BAR_OWNER_FEED,
                    LayeredTopBarOverrideState(onClearFeed = {
                        org.skepsun.kototoro.tracker.ui.feed.showClearFeedDialog(messageContext, viewModel)
                    }),
                ),
            )
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            onExploreSourceSelectionTopBarChanged(RouteScopedTopBarOverrideState(TOP_BAR_OWNER_FEED, null))
        }
    }

    CompositionLocalProvider(LocalNavAnimatedVisibilityScope provides animatedVisibilityScope) {
        org.skepsun.kototoro.tracker.ui.feed.compose.FeedScreen(
            contentPadding = contentPadding,
            leadingItems = leadingItems,
            fallbackItems = fallbackItems,
            pagingItems = feedPagingItems,
            isRefreshing = isRefreshing,
            onRefresh = { viewModel.update() },
            onFeedItemClick = { item, _ ->
                if (selectedFeedItemIds.isNotEmpty()) {
                    selectedFeedItemIds = if (item.id in selectedFeedItemIds) {
                        selectedFeedItemIds - item.id
                    } else {
                        selectedFeedItemIds + item.id
                    }
                } else {
                    viewModel.onItemClick(item)
                    val content = item.toContentWithOverride()
                    val sharedElementKey = contentCoverSharedKey(
                        item.manga.source.name,
                        item.imageUrl.orEmpty(),
                        instanceKey = "feed_${item.id}",
                    )
                    navigateToDetailsWithContent(content, sharedElementKey)
                }
            },
            onFeedItemLongClick = { item ->
                selectedFeedItemIds = if (item.id in selectedFeedItemIds) {
                    selectedFeedItemIds - item.id
                } else {
                    selectedFeedItemIds + item.id
                }
            },
            onFeedDetailsViewed = viewModel::onItemClick,
            onFeedItemContinueReading = { item ->
                viewModel.onItemClick(item)
                appRouter.openReader(item.toContentWithOverride())
            },
            onFeedItemReadChapter = { item, chapterId ->
                viewModel.onItemClick(item)
                appRouter.openReader(
                    item.toContentWithOverride(),
                    state = org.skepsun.kototoro.reader.ui.ReaderState(chapterId = chapterId, page = 0, scroll = 0),
                )
            },
            onUpdatedContentItemClick = { contentItem, _ ->
                val content = contentItem.model.toContentWithOverride()
                val sharedElementKey = contentCoverSharedKey(
                    contentItem.model.manga.source.name,
                    contentItem.model.coverUrl.orEmpty(),
                    instanceKey = "feed_updated_${contentItem.groupKey}",
                )
                navigateToDetailsWithContent(content, sharedElementKey)
            },
            onUpdatedContentMoreClick = {
                mainNavigator.openTopLevel(UpdatedNavKey)
            },
            categories = categories,
            selectedCategoryId = selectedCategoryId,
            onCategorySelected = viewModel::selectCategory,
            onQuickFilterOptionClick = viewModel::toggleFilterOption,
            selectedItemIds = selectedFeedItemIds,
            showCategoryFilterInline = true,
            host = viewModel,
            header = if (feedLibraryQuery.isNotEmpty()) {
                {
                    org.skepsun.kototoro.search.ui.compose.LibrarySearchBanner(
                        query = feedLibraryQuery,
                        onClear = viewModel::clearLibraryQuery,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                }
            } else {
                null
            },
        )
    }
}

@Composable
internal fun LocalTopLevelRouteContent(
    animatedVisibilityScope: androidx.compose.animation.AnimatedVisibilityScope,
    appRouter: org.skepsun.kototoro.core.nav.AppRouter,
    contentPadding: androidx.compose.foundation.layout.PaddingValues,
    onExploreSourceSelectionTopBarChanged: (TopBarOverrideState?) -> Unit,
    onContextualMenuActionsChanged: (RouteScopedTopBarMenuActions) -> Unit,
    navigateToDetailsWithContent: (Content, String?) -> Unit,
) {
    val viewModel = spaceBoundHiltViewModel<org.skepsun.kototoro.local.ui.LocalListViewModel>("local")
    val localLibraryQuery by viewModel.libraryQuery.collectAsStateWithLifecycle()
    val activity = LocalContext.current as? androidx.activity.ComponentActivity
    val localFeedback = org.skepsun.kototoro.list.ui.compose.LocalSelectionFeedback.current.takeIf {
        org.skepsun.kototoro.list.ui.compose.useGlassSelection()
    }
    var pendingRemoveSelection by remember { mutableStateOf<Set<Long>?>(null) }

    DisposableEffect(appRouter) {
        onContextualMenuActionsChanged(
            RouteScopedTopBarMenuActions(
                ownerRoute = TOP_BAR_OWNER_LOCAL,
                actions = buildList {
                    add(
                        KototoroTopBarMenuAction(
                            org.skepsun.kototoro.R.string.local_download_manager,
                            org.skepsun.kototoro.R.drawable.ic_download,
                        ) {
                            appRouter.openDownloads()
                        },
                    )
                    add(
                        KototoroTopBarMenuAction(
                            org.skepsun.kototoro.R.string._import,
                            org.skepsun.kototoro.R.drawable.ic_import,
                        ) {
                            appRouter.showImportDialog()
                        },
                    )
                    if (appRouter.isFilterSupported()) {
                        add(
                            KototoroTopBarMenuAction(
                                org.skepsun.kototoro.R.string.filter,
                                org.skepsun.kototoro.R.drawable.ic_filter_menu,
                            ) {
                                appRouter.showFilterSheet()
                            },
                        )
                    }
                    add(
                        KototoroTopBarMenuAction(
                            org.skepsun.kototoro.R.string.directories,
                            org.skepsun.kototoro.R.drawable.ic_folder_file,
                        ) {
                            appRouter.openDirectoriesSettings()
                        },
                    )
                },
            ),
        )
        onDispose {
            onContextualMenuActionsChanged(
                RouteScopedTopBarMenuActions(
                    ownerRoute = TOP_BAR_OWNER_LOCAL,
                    actions = emptyList(),
                ),
            )
        }
    }

    CompositionLocalProvider(LocalNavAnimatedVisibilityScope provides animatedVisibilityScope) {
        org.skepsun.kototoro.list.ui.compose.AppContentListRoute(
            allowGlassSelection = true,
            viewModel = viewModel,
            contentPadding = contentPadding,
            appRouter = appRouter,
            pullRefreshEnabled = false,
            showScrollbar = true,
            onTopBarOverrideChanged = {
                onExploreSourceSelectionTopBarChanged(
                    RouteScopedTopBarOverrideState(
                        TOP_BAR_OWNER_LOCAL,
                        LayeredTopBarOverrideState(contextualOverrideState = it),
                    ),
                )
            },
            showRemoveOption = true,
            removeSelectionActionTitleRes = if (localFeedback != null) org.skepsun.kototoro.R.string.delete else null,
            sharedElementInstanceKey = "main_local",
            isContentTypeFilterVisible = true,
            onNavigateToDetails = { _, content, sharedKey ->
                navigateToDetailsWithContent(content, sharedKey)
            },
            isSourceTagFilterVisible = false,
            onRemoveSelection = { ids ->
                pendingRemoveSelection = ids.toSet()
            },
            onShareSelection = { ids ->
                if (activity != null) {
                    val files = viewModel.content.value
                        .filter {
                            it is org.skepsun.kototoro.list.ui.model.ContentListModel && it.id in ids
                        }
                        .mapNotNull {
                            (it as? org.skepsun.kototoro.list.ui.model.ContentListModel)
                                ?.manga
                                ?.url
                                ?.let { url -> java.io.File(android.net.Uri.parse(url).path ?: "") }
                        }
                    org.skepsun.kototoro.core.util.ShareHelper(activity).shareCbz(files)
                }
            },
            // The filtered empty state offers "reset filter"; only the empty library offers import.
            onEmptyActionClick = {
                if (viewModel.filterCoordinator.isFilterApplied) {
                    viewModel.filterCoordinator.reset()
                } else {
                    appRouter.showImportDialog()
                }
            },
            listHeader = {
                Column {
                    if (localLibraryQuery.isNotEmpty()) {
                        org.skepsun.kototoro.search.ui.compose.LibrarySearchBanner(
                            query = localLibraryQuery,
                            onClear = viewModel::clearLibraryQuery,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                        )
                    }
                    org.skepsun.kototoro.local.ui.compose.LocalDownloadsCardRoute(
                        onOpenDownloads = appRouter::openDownloads,
                    )
                }
            },
        )

        pendingRemoveSelection?.let { ids ->
            AlertDialog(
                onDismissRequest = { pendingRemoveSelection = null },
                title = {
                    Text(text = stringResource(org.skepsun.kototoro.R.string.delete_manga))
                },
                text = {
                    Text(text = stringResource(org.skepsun.kototoro.R.string.text_delete_local_manga_batch))
                },
                confirmButton = {
                    TvTextButton(
                        onClick = {
                            pendingRemoveSelection = null
                            viewModel.delete(ids, localFeedback?.let { host ->
                                { count -> host.report(org.skepsun.kototoro.R.plurals.selection_deleted, count) }
                            })
                        },
                    ) {
                        Text(text = stringResource(org.skepsun.kototoro.R.string.delete))
                    }
                },
                dismissButton = {
                    TvTextButton(onClick = { pendingRemoveSelection = null }) {
                        Text(text = stringResource(android.R.string.cancel))
                    }
                },
            )
        }
    }
}

@Composable
internal fun SuggestionsTopLevelRouteContent(
    animatedVisibilityScope: androidx.compose.animation.AnimatedVisibilityScope,
    appRouter: org.skepsun.kototoro.core.nav.AppRouter,
    contentPadding: androidx.compose.foundation.layout.PaddingValues,
    onExploreSourceSelectionTopBarChanged: (TopBarOverrideState?) -> Unit,
    navigateToDetailsWithContent: (Content, String?) -> Unit,
) {
    val viewModel = spaceBoundHiltViewModel<org.skepsun.kototoro.suggestions.ui.SuggestionsViewModel>("suggestions")
    val suggestionsLibraryQuery by viewModel.libraryQuery.collectAsStateWithLifecycle()
    val suggestionDirection by viewModel.direction.collectAsStateWithLifecycle()
    val hasCommunity by viewModel.hasCommunity.collectAsStateWithLifecycle()
    val suggestionCount by viewModel.visibleCount.collectAsStateWithLifecycle()
    val suggestionLanguage by viewModel.language.collectAsStateWithLifecycle()
    val suggestionLanguageOnly by viewModel.languageOnly.collectAsStateWithLifecycle()
    val suggestionItems by viewModel.content.collectAsStateWithLifecycle()
    val suggestionQuickFilter = remember(suggestionItems) {
        suggestionItems.firstOrNull { it is org.skepsun.kototoro.list.ui.model.QuickFilter }
            as? org.skepsun.kototoro.list.ui.model.QuickFilter
    }
    val context = LocalContext.current
    var suggestionsContextualTopBarOverride by remember { mutableStateOf<TopBarOverrideState?>(null) }
    var suggestionsFilterRailOverride by remember { mutableStateOf<CompactFilterRailOverrideState?>(null) }

    // Read the states here, not inside SideEffect: reads in the effect are not observed, so the
    // selection bar emitted by the list on long-press would never be forwarded to the top chrome.
    val filterRailState = suggestionsFilterRailOverride
    val contextualState = suggestionsContextualTopBarOverride
    SideEffect {
        onExploreSourceSelectionTopBarChanged(
            RouteScopedTopBarOverrideState(
                TOP_BAR_OWNER_SUGGESTIONS,
                LayeredTopBarOverrideState(
                    filterRailState = filterRailState,
                    contextualOverrideState = contextualState,
                ),
            ),
        )
    }

    DisposableEffect(Unit) {
        onDispose {
            onExploreSourceSelectionTopBarChanged(RouteScopedTopBarOverrideState(TOP_BAR_OWNER_SUGGESTIONS, null))
        }
    }

    CompositionLocalProvider(
        LocalNavAnimatedVisibilityScope provides animatedVisibilityScope,
    ) {
        org.skepsun.kototoro.list.ui.compose.AppContentListRoute(
            allowGlassSelection = true,
            viewModel = viewModel,
            contentPadding = contentPadding,
            appRouter = appRouter,
            onLoadMore = viewModel::requestMoreItems,
            listHeader = {
                Column {
                    if (suggestionsLibraryQuery.isNotEmpty()) {
                        org.skepsun.kototoro.search.ui.compose.LibrarySearchBanner(
                            query = suggestionsLibraryQuery,
                            onClear = viewModel::clearLibraryQuery,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                        )
                    }
                    org.skepsun.kototoro.core.ui.suggestions.SuggestionsHeader(
                        selected = suggestionDirection,
                        hasCommunity = hasCommunity,
                        showSettings = !org.skepsun.kototoro.core.edition.EditionProfile.isPure,
                        language = suggestionLanguage,
                        languageOnly = suggestionLanguageOnly,
                        count = suggestionCount,
                        onSelect = viewModel::selectDirection,
                        onRefresh = viewModel::updateSuggestions,
                        onSettings = appRouter::openSuggestionsSettings,
                        // Some Android palettes only override primary/secondary, leaving tertiary unchanged.
                        actionAccent = MaterialTheme.colorScheme.primary,
                        onActionAccent = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.padding(start = 12.dp, top = 8.dp, end = 12.dp),
                    )
                    // The quick-filter rail joins the header so summary, directions and filters share one
                    // 8dp rhythm instead of stacking the header padding, grid row spacing and rail padding.
                    // 4dp plus the two pills' 2dp touch slack reads as 8dp between the pill rows.
                    suggestionQuickFilter?.let { filter ->
                        org.skepsun.kototoro.list.ui.compose.QuickFilterSection(
                            quickFilter = filter,
                            onQuickFilterOptionClick = viewModel::toggleFilterOption,
                            verticalPadding = 0.dp,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                    // The community's ratings belong with everything and with its own tab, not the source directions.
                    if (hasCommunity && (
                        suggestionDirection == null ||
                            suggestionDirection == org.skepsun.kototoro.suggestions.domain.SuggestionDirection.COMMUNITY
                        )
                    ) {
                        org.skepsun.kototoro.community.ui.CommunitySuggestionsSection(
                            onSearchTitle = { title -> appRouter.openSearch(title) },
                            onOpenContent = { content -> appRouter.openDetails(content) },
                            horizontalPadding = 12.dp,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                }
            },
            showQuickFilterInline = false,
            onTopBarOverrideChanged = {
                if (!overrideStateEquivalent(suggestionsContextualTopBarOverride, it)) {
                    suggestionsContextualTopBarOverride = it
                }
            },
            showRemoveOption = false,
            showScrollbar = true,
            sharedElementInstanceKey = "main_suggestions",
            isContentTypeFilterVisible = false,
            isSourceTagFilterVisible = true,
            onNavigateToDetails = { _, content, sharedKey ->
                navigateToDetailsWithContent(content, sharedKey)
            },
            emitFilterRailOverride = false,
            onAddMenuProvider = { act, _, _ ->
                object : androidx.core.view.MenuProvider {
                    override fun onCreateMenu(menu: android.view.Menu, menuInflater: android.view.MenuInflater) {
                        menuInflater.inflate(org.skepsun.kototoro.R.menu.opt_suggestions, menu)
                        menuInflater.inflate(org.skepsun.kototoro.R.menu.opt_list, menu)
                    }

                    override fun onPrepareMenu(menu: android.view.Menu) {
                        menu.findItem(org.skepsun.kototoro.R.id.action_settings_suggestions)?.isVisible =
                            !org.skepsun.kototoro.core.edition.EditionProfile.isPure
                    }

                    override fun onMenuItemSelected(menuItem: android.view.MenuItem): Boolean = when (menuItem.itemId) {
                        org.skepsun.kototoro.R.id.action_update -> {
                            viewModel.updateSuggestions()
                            act.window.decorView.rootView.makeSnackbar(
                                org.skepsun.kototoro.R.string.suggestions_updating,
                                com.google.android.material.snackbar.Snackbar.LENGTH_LONG,
                            ).show()
                            true
                        }
                        org.skepsun.kototoro.R.id.action_list_mode -> {
                            appRouter.showListConfigSheet(org.skepsun.kototoro.list.ui.config.ListConfigSection.Suggestions)
                            true
                        }
                        org.skepsun.kototoro.R.id.action_settings_suggestions -> {
                            appRouter.openSuggestionsSettings()
                            true
                        }
                        else -> false
                    }
                }
            },
        )
    }
}

@Composable
internal fun BookmarksTopLevelRouteContent(
    appRouter: org.skepsun.kototoro.core.nav.AppRouter,
    contentPadding: androidx.compose.foundation.layout.PaddingValues,
    pageSaveHelper: org.skepsun.kototoro.reader.ui.PageSaveHelper,
    onExploreSourceSelectionTopBarChanged: (TopBarOverrideState?) -> Unit,
) {
    val viewModel = spaceBoundHiltViewModel<org.skepsun.kototoro.bookmarks.ui.AllBookmarksViewModel>("bookmarks")
    val selectedGroupTab by viewModel.currentGroupTab.collectAsStateWithLifecycle()
    val selectedSourceTags by viewModel.currentSourceTags.collectAsStateWithLifecycle()
    var bookmarksContextualTopBarOverride by remember { mutableStateOf<TopBarOverrideState?>(null) }

    SideEffect {
        onExploreSourceSelectionTopBarChanged(
            RouteScopedTopBarOverrideState(
                TOP_BAR_OWNER_BOOKMARKS,
                LayeredTopBarOverrideState(contextualOverrideState = bookmarksContextualTopBarOverride),
            ),
        )
    }

    DisposableEffect(Unit) {
        onDispose {
            onExploreSourceSelectionTopBarChanged(
                RouteScopedTopBarOverrideState(TOP_BAR_OWNER_BOOKMARKS, null),
            )
        }
    }

    val mainChromeController = LocalMainChromeController.current
    DisposableEffect(viewModel, selectedGroupTab, selectedSourceTags) {
        val callback = object : SearchBarFilterCallback {
            override fun getSelectedContentType(): BrowseGroupTab = selectedGroupTab

            override fun onContentTypeSelected(tab: BrowseGroupTab) {
                viewModel.setSelectedGroupTab(if (selectedGroupTab == tab) BrowseGroupTab.All else tab)
            }

            override fun getSelectedSourceTags(): Set<org.skepsun.kototoro.explore.ui.model.SourceTag> =
                selectedSourceTags

            override fun onSourceTagSelected(tag: org.skepsun.kototoro.explore.ui.model.SourceTag?) {
                viewModel.setSelectedSourceTags(
                    org.skepsun.kototoro.explore.ui.model.SourceTag.toggle(selectedSourceTags, tag),
                )
            }
        }
        mainChromeController?.setActiveFilterCallback(callback)
        onDispose {
            mainChromeController?.clearActiveFilterCallback(callback)
        }
    }

    val notesViewModel = spaceBoundHiltViewModel<org.skepsun.kototoro.notes.ui.NotesViewModel>("notes")
    org.skepsun.kototoro.notes.ui.AppNotesRoute(
        contentPadding = contentPadding,
        appRouter = appRouter,
        viewModel = notesViewModel,
    )
}

@Composable
internal fun UpdatedTopLevelRouteContent(
    animatedVisibilityScope: androidx.compose.animation.AnimatedVisibilityScope,
    appRouter: org.skepsun.kototoro.core.nav.AppRouter,
    contentPadding: androidx.compose.foundation.layout.PaddingValues,
    onExploreSourceSelectionTopBarChanged: (TopBarOverrideState?) -> Unit,
    navigateToDetailsWithContent: (Content, String?) -> Unit,
    navigateToDetailsWithOrigin: (org.skepsun.kototoro.details.ui.model.DetailsOrigin, String?) -> Unit,
) {
    val viewModel = spaceBoundHiltViewModel<org.skepsun.kototoro.tracker.ui.updates.UpdatesViewModel>("updated")
    val updatesLibraryQuery by viewModel.libraryQuery.collectAsStateWithLifecycle()
    val headerQuickFilter by viewModel.headerQuickFilter.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // The updates page renders statically from the snapshot-derived content
    // (Phase U4); selection bookkeeping follows that list.
    val updatedContent by viewModel.content.collectAsStateWithLifecycle()
    val derivedGroups by viewModel.derivedGroups.collectAsStateWithLifecycle()
    val totalWorks = derivedGroups.size
    val totalNewChapters = remember(derivedGroups) {
        derivedGroups.sumOf { it.totalNewChapters }
    }
    val glassUpdates = org.skepsun.kototoro.list.ui.compose.useGlassSelection()
    val updatesFeedback = org.skepsun.kototoro.list.ui.compose.LocalSelectionFeedback.current.takeIf { glassUpdates }
    val updatedSnapshotItems = updatedContent
    val updatedSelectedItemIdsState = remember { mutableStateOf(emptySet<Long>()) }
    var updatedSelectedItemIds by updatedSelectedItemIdsState
    val updatedSelectedModels = remember(updatedSnapshotItems, updatedSelectedItemIds) {
        updatedSnapshotItems
            .filterIsInstance<org.skepsun.kototoro.list.ui.model.ContentListModel>()
            .filter { it.id in updatedSelectedItemIds }
    }

    BackHandler(enabled = updatedSelectedItemIds.isNotEmpty()) {
        updatedSelectedItemIds = emptySet()
    }

    DisposableEffect(Unit) {
        onDispose {
            onExploreSourceSelectionTopBarChanged(RouteScopedTopBarOverrideState(TOP_BAR_OWNER_UPDATED, null))
        }
    }

    // Updated mirrors History/Feed: selection state lives at the route and is reported
    // directly to the main chrome (a single pill bar in the top-bar slot). The action
    // list matches the Feed page exactly (已读移除 / 分享 / 收藏 / 全选).
    if (!glassUpdates) SideEffect {
        if (updatedSelectedItemIds.isNotEmpty()) {
            onExploreSourceSelectionTopBarChanged(
                RouteScopedTopBarOverrideState(
                    TOP_BAR_OWNER_UPDATED,
                    ContentSelectionTopBarOverrideState(
                        selectedCount = updatedSelectedItemIds.size,
                        isAllNonLocal = updatedSelectedModels.none { it.manga.isLocal },
                        isSingleSelection = updatedSelectedItemIds.size == 1,
                        showRemoveOption = true,
                        supportedActions = setOf(
                            SelectionAction.SELECT_ALL,
                            SelectionAction.REMOVE,
                            SelectionAction.SHARE,
                            SelectionAction.FAVOURITE,
                        ),
                        preferredInlineActions = listOf(
                            SelectionAction.SELECT_ALL,
                            SelectionAction.REMOVE,
                            SelectionAction.SHARE,
                            SelectionAction.FAVOURITE,
                        ),
                        includeContextualActions = false,
                        onClearSelection = { updatedSelectedItemIds = emptySet() },
                        onActionClick = { action ->
                            when (action) {
                                SelectionAction.SELECT_ALL -> {
                                    updatedSelectedItemIds = updatedSnapshotItems
                                        .filterIsInstance<org.skepsun.kototoro.list.ui.model.ContentListModel>()
                                        .mapTo(linkedSetOf()) { it.id }
                                }
                                SelectionAction.REMOVE -> {
                                    viewModel.remove(updatedSelectedItemIds)
                                    updatedSelectedItemIds = emptySet()
                                }
                                SelectionAction.SHARE -> {
                                    ShareHelper(context).shareContentLinks(updatedSelectedModels.map { it.manga })
                                    updatedSelectedItemIds = emptySet()
                                }
                                SelectionAction.FAVOURITE -> {
                                    appRouter.showFavoriteDialog(updatedSelectedModels.map { it.manga })
                                    updatedSelectedItemIds = emptySet()
                                }
                                else -> Unit
                            }
                        },
                    ),
                ),
            )
        } else {
            onExploreSourceSelectionTopBarChanged(RouteScopedTopBarOverrideState(TOP_BAR_OWNER_UPDATED, null))
        }
    }

    CompositionLocalProvider(LocalNavAnimatedVisibilityScope provides animatedVisibilityScope) {
        org.skepsun.kototoro.list.ui.compose.AppContentListRoute(
            allowGlassSelection = true,
            viewModel = viewModel,
            contentPadding = contentPadding,
            appRouter = appRouter,
            listHeader = {
                Column {
                    if (updatesLibraryQuery.isNotEmpty()) {
                        org.skepsun.kototoro.search.ui.compose.LibrarySearchBanner(
                            query = updatesLibraryQuery,
                            onClear = viewModel::clearLibraryQuery,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                        )
                    }
                    org.skepsun.kototoro.tracker.ui.updates.compose.UpdatesHeaderCard(
                        totalWorks = totalWorks,
                        totalNewChapters = totalNewChapters,
                        onMarkAllRead = {
                            viewModel.remove(derivedGroups.mapTo(linkedSetOf()) { it.uiId })
                        },
                        onRefresh = {
                            viewModel.onRefresh()
                        },
                    )
                }
            },
            showRemoveOption = true,
            showScrollbar = true,
            // Selection is owned by the route and reported to the main chrome, so the
            // route must not draw its own inline bar: a same-slot duplicate would be
            // captured by the chrome glass backdrop and render as artifacts.
            showInlineSelectionTopBar = false,
            onTopBarOverrideChanged = {
                if (glassUpdates) onExploreSourceSelectionTopBarChanged(
                    RouteScopedTopBarOverrideState(TOP_BAR_OWNER_UPDATED, it),
                )
            },
            inlineSelectionSupportedActions = setOf(
                SelectionAction.SELECT_ALL, SelectionAction.REMOVE, SelectionAction.SHARE, SelectionAction.FAVOURITE,
                SelectionAction.SAVE,
            ),
            inlineSelectionIncludeContextualActions = false,
            selectionControl = if (glassUpdates) null else remember(updatedSelectedItemIdsState) {
                ContentSelectionControl(updatedSelectedItemIdsState) { updatedSelectedItemIds = it }
            },
            sharedElementInstanceKey = "main_updated",
            isContentTypeFilterVisible = true,
            isSourceTagFilterVisible = true,
            onRemoveSelection = { ids ->
                viewModel.remove(ids, updatesFeedback?.let { host ->
                    { count -> host.report(org.skepsun.kototoro.R.plurals.selection_updates, count) }
                })
            },
            onNavigateToDetails = { _, content, sharedKey ->
                navigateToDetailsWithContent(content, sharedKey)
            },
            onFilterRailOverrideChanged = {},
            onAddMenuProvider = { _, _, _ ->
                object : androidx.core.view.MenuProvider {
                    override fun onCreateMenu(menu: android.view.Menu, menuInflater: android.view.MenuInflater) {
                        menuInflater.inflate(org.skepsun.kototoro.R.menu.opt_list, menu)
                    }

                    override fun onMenuItemSelected(menuItem: android.view.MenuItem): Boolean = when (menuItem.itemId) {
                        org.skepsun.kototoro.R.id.action_refresh -> {
                            viewModel.onRefresh()
                            true
                        }
                        org.skepsun.kototoro.R.id.action_list_mode -> {
                            appRouter.showListConfigSheet(org.skepsun.kototoro.list.ui.config.ListConfigSection.Updated)
                            true
                        }
                        else -> false
                    }
                }
            },
            showQuickFilterInline = true,
            quickFilterOverride = headerQuickFilter,
            retainPagingSnapshotOnDetailsNavigation = true,
        )
    }
}

@Composable
internal fun HistoryTopLevelRouteContent(
    animatedVisibilityScope: androidx.compose.animation.AnimatedVisibilityScope,
    appRouter: org.skepsun.kototoro.core.nav.AppRouter,
    rootView: android.view.View,
    contentPadding: androidx.compose.foundation.layout.PaddingValues,
    onExploreSourceSelectionTopBarChanged: (TopBarOverrideState?) -> Unit,
    onContextualMenuActionsChanged: (RouteScopedTopBarMenuActions) -> Unit,
    navigateToDetailsWithContent: (Content, String?) -> Unit,
    navigateToDetailsWithOrigin: (org.skepsun.kototoro.details.ui.model.DetailsOrigin, String?) -> Unit,
) {
    val activity = LocalContext.current as FragmentActivity
    val viewModel = spaceBoundHiltViewModel<org.skepsun.kototoro.history.ui.HistoryListViewModel>("history")
    val context = LocalContext.current
    val entryPoint = remember(context.applicationContext) {
        runCatching {
            EntryPointAccessors.fromApplication(
                context.applicationContext,
                BaseApp.BaseAppEntryPoint::class.java,
            )
        }.getOrNull()
    }
    // The history page renders statically from the snapshot-derived content
    // (Phase H4); selection bookkeeping follows that list.
    val historyContent by viewModel.content.collectAsStateWithLifecycle()
    val historySnapshotItems = historyContent
    val headerQuickFilter by viewModel.headerQuickFilter.collectAsStateWithLifecycle()
    val listMode by viewModel.listMode.collectAsStateWithLifecycle()
    val isStatsEnabled by viewModel.isStatsEnabled.collectAsStateWithLifecycle()
    val statsSummary by viewModel.statsSummary.collectAsStateWithLifecycle()
    val libraryQuery by viewModel.libraryQuery.collectAsStateWithLifecycle()
    val gridScale by viewModel.gridScale.collectAsStateWithLifecycle()
    val selectedGroupTab by viewModel.currentGroupTab.collectAsStateWithLifecycle()
    val selectedSourceTags by viewModel.currentSourceTags.collectAsStateWithLifecycle()
    // Includes cards of folded groups: a selection outlives folding.
    val loadedHistory by viewModel.allCards.collectAsStateWithLifecycle()
    val historyCards = loadedHistory.orEmpty()
    val historySourcePresetNotice by viewModel.sourcePresetNotice.collectAsStateWithLifecycle()
    LifecycleResumeEffect(viewModel) {
        viewModel.refreshDateEnvironment()
        onPauseOrDispose { }
    }
    var selectedItemsIds by rememberSaveable(
        stateSaver = androidx.compose.runtime.saveable.Saver<Set<Long>, LongArray>(
            save = { it.toLongArray() }, restore = { it.toSet() },
        ),
    ) { mutableStateOf(emptySet<Long>()) }
    var showClearDialog by remember { mutableStateOf(false) }
    var pendingMarkAsReadItems by remember { mutableStateOf<List<Content>?>(null) }
    val glassHistory = org.skepsun.kototoro.list.ui.compose.useGlassSelection()
    val historyFeedback = org.skepsun.kototoro.list.ui.compose.LocalSelectionFeedback.current.takeIf { glassHistory }
    var historyMode by rememberSaveable { mutableStateOf(false) }
    val historyHaptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    val selectingHistory = selectedItemsIds.isNotEmpty() || glassHistory && historyMode
    val allHistory = remember(historyCards) { historyCards.associateBy { it.id } }
    val historyOrder = remember(historySnapshotItems, allHistory) {
        org.skepsun.kototoro.list.ui.compose.ContentSelectionOrder(
            historySnapshotItems.filterIsInstance<org.skepsun.kototoro.list.ui.model.ContentListModel>().map { it.id },
            validKeys = allHistory.keys,
        )
    }
    LaunchedEffect(allHistory, glassHistory, loadedHistory != null) {
        if (glassHistory && loadedHistory != null) selectedItemsIds = historyOrder.reconcile(selectedItemsIds)
    }
    val selectedModels by lazy(LazyThreadSafetyMode.NONE) {
        historyCards.filter { it.id in selectedItemsIds }
    }
    val remoteHistory = selectionIsRemote(allHistory, selectedItemsIds)
    fun closeHistorySelection() {
        selectedItemsIds = emptySet()
        historyMode = false
    }

    DisposableEffect(onContextualMenuActionsChanged) {
        onContextualMenuActionsChanged(
            RouteScopedTopBarMenuActions(
                ownerRoute = TOP_BAR_OWNER_HISTORY,
                actions = listOf(
                    KototoroTopBarMenuAction(
                        org.skepsun.kototoro.R.string.clear_history,
                        org.skepsun.kototoro.R.drawable.ic_clear_all,
                    ) {
                        showClearDialog = true
                    },
                ),
            ),
        )
        onDispose {
            onContextualMenuActionsChanged(
                RouteScopedTopBarMenuActions(
                    ownerRoute = TOP_BAR_OWNER_HISTORY,
                    actions = emptyList(),
                ),
            )
        }
    }

    BackHandler(enabled = selectingHistory) {
        closeHistorySelection()
    }

    SideEffect {
        if (selectingHistory) {
            onExploreSourceSelectionTopBarChanged(
                RouteScopedTopBarOverrideState(
                    TOP_BAR_OWNER_HISTORY,
                    LayeredTopBarOverrideState(
                        contextualOverrideState = ContentSelectionTopBarOverrideState(
                            glass = if (glassHistory) GlassSelectionChrome(
                                selectedItemsIds, historyOrder, allHistory,
                                totalCount = allHistory.size,
                            ) else null,
                            selectedCount = selectedItemsIds.size,
                            isAllNonLocal = remoteHistory,
                            isSingleSelection = selectedItemsIds.size == 1,
                            showRemoveOption = true,
                            supportedActions = setOf(
                                org.skepsun.kototoro.list.ui.compose.SelectionAction.SELECT_ALL,
                                org.skepsun.kototoro.list.ui.compose.SelectionAction.REMOVE,
                                org.skepsun.kototoro.list.ui.compose.SelectionAction.SAVE,
                                org.skepsun.kototoro.list.ui.compose.SelectionAction.FAVOURITE,
                                org.skepsun.kototoro.list.ui.compose.SelectionAction.MARK_AS_COMPLETED,
                            ) + nsfwSelectionActions(selectedItemsIds, allHistory),
                            onDeselect = { id ->
                                historyMode = true
                                selectedItemsIds = selectedItemsIds - id
                            },
                            onDeselectAll = {
                                selectedItemsIds = emptySet()
                                historyMode = true
                            },
                            onClearSelection = { closeHistorySelection() },
                            onActionClick = { action ->
                                when (action) {
                                    org.skepsun.kototoro.list.ui.compose.SelectionAction.SELECT_ALL -> {
                                        if (glassHistory) {
                                            historyMode = true
                                            historyHaptics.performSelectionHapticFeedback()
                                        }
                                        selectedItemsIds = allHistory.keys
                                    }
                                    org.skepsun.kototoro.list.ui.compose.SelectionAction.REMOVE -> {
                                        viewModel.removeFromHistory(selectedItemsIds, historyFeedback?.let { host ->
                                            { count, undo ->
                                                host.report(org.skepsun.kototoro.R.plurals.selection_history, count, undo)
                                            }
                                        })
                                        if (!glassHistory) closeHistorySelection()
                                    }
                                    org.skepsun.kototoro.list.ui.compose.SelectionAction.SAVE -> {
                                        appRouter.showDownloadDialog(selectedModels.map { it.manga }, rootView)
                                        if (!glassHistory) closeHistorySelection()
                                    }
                                    org.skepsun.kototoro.list.ui.compose.SelectionAction.FAVOURITE -> {
                                        appRouter.showSelectionCategories(selectedModels.map { it.manga }, historyFeedback)
                                        if (!glassHistory) closeHistorySelection()
                                    }
                                    org.skepsun.kototoro.list.ui.compose.SelectionAction.EDIT_OVERRIDE -> {
                                        selectedModels.singleOrNull()?.manga?.let(appRouter::openContentOverrideConfig)
                                        if (!glassHistory) closeHistorySelection()
                                    }
                                    org.skepsun.kototoro.list.ui.compose.SelectionAction.MARK_AS_COMPLETED -> {
                                        pendingMarkAsReadItems = selectedModels.map { it.manga }
                                        if (!glassHistory) closeHistorySelection()
                                    }
                                    SelectionAction.MARK_AS_NSFW, SelectionAction.MARK_AS_SAFE -> {
                                        val isNsfw = action == SelectionAction.MARK_AS_NSFW
                                        viewModel.setNsfw(
                                            selectedModels.mapTo(linkedSetOf()) { it.manga.id },
                                            isNsfw,
                                            historyFeedback?.let { host ->
                                                { count, undo -> host.report(nsfwSelectionMessage(isNsfw), count, undo) }
                                            },
                                        )
                                        if (!glassHistory) closeHistorySelection()
                                    }
                                    SelectionAction.MIGRATE -> {
                                        val targets = selectedModels.storedContentIds()
                                        if (targets.isNotEmpty()) appRouter.openMigration(targets)
                                        if (!glassHistory) closeHistorySelection()
                                    }
                                    else -> Unit
                                }
                            },
                        ),
                    ),
                ),
            )
        } else {
            onExploreSourceSelectionTopBarChanged(
                RouteScopedTopBarOverrideState(
                    TOP_BAR_OWNER_HISTORY,
                    LayeredTopBarOverrideState(),
                ),
            )
        }
    }

    LaunchedEffect(viewModel.onActionDone) {
        val observer = org.skepsun.kototoro.core.ui.util.ReversibleActionObserver(rootView)
        viewModel.onActionDone.collect { event ->
            event?.consume(observer)
        }
    }

    LaunchedEffect(viewModel.onError, activity) {
        val host = activity.window.decorView.rootView
        val resolver = (activity as? org.skepsun.kototoro.core.ui.BaseComposeActivity)?.exceptionResolver
        val observer = org.skepsun.kototoro.core.exceptions.resolve.SnackbarErrorObserver(host, resolver, null)
        viewModel.onError.collect { event ->
            event?.consume(observer)
        }
    }

    val mainChromeController = LocalMainChromeController.current
    DisposableEffect(viewModel, selectedGroupTab, selectedSourceTags) {
        val callback = object : SearchBarFilterCallback {
            override fun getSelectedContentType(): BrowseGroupTab = selectedGroupTab

            override fun onContentTypeSelected(tab: BrowseGroupTab) {
                viewModel.setSelectedGroupTab(if (selectedGroupTab == tab) BrowseGroupTab.All else tab)
            }

            override fun getSelectedSourceTags(): Set<org.skepsun.kototoro.explore.ui.model.SourceTag> = selectedSourceTags

            override fun onSourceTagSelected(tag: org.skepsun.kototoro.explore.ui.model.SourceTag?) {
                viewModel.setSelectedSourceTags(
                    org.skepsun.kototoro.explore.ui.model.SourceTag.toggle(selectedSourceTags, tag),
                )
            }
        }
        mainChromeController?.setActiveFilterCallback(callback)
        onDispose {
            mainChromeController?.clearActiveFilterCallback(callback)
        }
    }

    CompositionLocalProvider(LocalNavAnimatedVisibilityScope provides animatedVisibilityScope) {
        org.skepsun.kototoro.history.ui.compose.HistoryScreen(
            sourcePresetNotice = historySourcePresetNotice,
            onToggleSourcePreset = viewModel::toggleSourcePresetForHistory,
            contentPadding = contentPadding,
            onEmptyActionClick = { viewModel.resetFilters() },
            onHeaderToggle = viewModel::toggleGroup,
            items = historySnapshotItems,
            pagingItems = null,
            headerQuickFilter = headerQuickFilter,
            listMode = listMode,
            isRefreshing = false,
            pullRefreshEnabled = false,
            isStatsEnabled = isStatsEnabled,
            gridScale = gridScale,
            rangeSelection = if (glassHistory) {
                org.skepsun.kototoro.list.ui.compose.GlassListSelection(
                    historyOrder, selectedItemsIds, selectingHistory,
                ) { ids, active ->
                    selectedItemsIds = ids
                    historyMode = active
                }
            } else null,
            selectedItemsIds = selectedItemsIds,
            viewModel = viewModel,
            onRefresh = { viewModel.onRefresh() },
            onLoadMore = { viewModel.requestMoreItems() },
            onPrepareItemTransition = { _, _ -> },
            onItemClick = { item ->
                if (selectingHistory) {
                    selectedItemsIds = selectedItemsIds.toggleTitle(item.id, glassHistory)
                } else {
                    val content = item.toContentWithOverride()
                    // Must mirror the grid card registration (contentListSharedElementKey with
                    // the screen's instance key, null here) or the hero transition never fires.
                    val sharedKey = contentListSharedElementKey(item, null)
                    navigateToDetailsWithContent(content, sharedKey)
                }
            },
            onItemLongClick = { item ->
                if (glassHistory) historyMode = true
                selectedItemsIds = selectedItemsIds.toggleTitle(item.id, glassHistory)
            },
            onClearSelection = { closeHistorySelection() },
            onSelectionAction = { action ->
                when (action) {
                    org.skepsun.kototoro.list.ui.compose.SelectionAction.REMOVE -> {
                        viewModel.removeFromHistory(selectedItemsIds)
                        closeHistorySelection()
                    }
                    org.skepsun.kototoro.list.ui.compose.SelectionAction.SAVE -> {
                        appRouter.showDownloadDialog(selectedModels.map { it.manga }, rootView)
                        closeHistorySelection()
                    }
                    org.skepsun.kototoro.list.ui.compose.SelectionAction.FAVOURITE -> {
                        appRouter.showFavoriteDialog(selectedModels.map { it.manga })
                        closeHistorySelection()
                    }
                    org.skepsun.kototoro.list.ui.compose.SelectionAction.EDIT_OVERRIDE -> {
                        selectedModels.singleOrNull()?.manga?.let(appRouter::openContentOverrideConfig)
                        closeHistorySelection()
                    }
                    org.skepsun.kototoro.list.ui.compose.SelectionAction.MARK_AS_COMPLETED -> {
                        pendingMarkAsReadItems = selectedModels.map { it.manga }
                        closeHistorySelection()
                    }
                    else -> Unit
                }
            },
            onStatsClick = { appRouter.openStatistic() },
            onQuickFilterOptionClick = viewModel::toggleFilterOption,
            showQuickFilterInline = true,
            showInlineSelectionTopBar = false,
            statsSummary = statsSummary,
            libraryQuery = libraryQuery,
            onClearLibraryQuery = viewModel::clearLibraryQuery,
        )

        if (showClearDialog) {
            org.skepsun.kototoro.history.ui.compose.ClearHistoryDialog(
                onDismissRequest = { showClearDialog = false },
                onConfirm = { option ->
                    when (option) {
                        org.skepsun.kototoro.history.ui.compose.ClearHistoryOption.LAST_2_HOURS -> {
                            viewModel.clearHistory(java.time.Instant.now().minus(2, java.time.temporal.ChronoUnit.HOURS))
                        }
                        org.skepsun.kototoro.history.ui.compose.ClearHistoryOption.TODAY -> {
                            viewModel.clearHistory(
                                java.time.LocalDate.now()
                                    .atStartOfDay(java.time.ZoneId.systemDefault())
                                    .toInstant(),
                            )
                        }
                        org.skepsun.kototoro.history.ui.compose.ClearHistoryOption.NOT_IN_FAVORITES -> {
                            viewModel.removeNotFavorite()
                        }
                        org.skepsun.kototoro.history.ui.compose.ClearHistoryOption.CLEAR_ALL -> {
                            viewModel.clearHistory(null)
                        }
                    }
                },
            )
        }

        pendingMarkAsReadItems?.let { itemsToMark ->
            org.skepsun.kototoro.list.ui.compose.ContentActionConfirmationDialog(
                title = stringResource(org.skepsun.kototoro.R.string.mark_as_completed),
                message = stringResource(org.skepsun.kototoro.R.string.mark_as_completed_prompt),
                confirmLabel = stringResource(android.R.string.ok),
                cancelLabel = stringResource(android.R.string.cancel),
                onConfirm = {
                    viewModel.markAsRead(itemsToMark.toSet(), historyFeedback?.let { host ->
                        { count -> host.report(org.skepsun.kototoro.R.plurals.selection_completed, count) }
                    })
                    pendingMarkAsReadItems = null
                },
                onDismiss = { pendingMarkAsReadItems = null },
            )
        }
    }
}

@Composable
internal fun FavoritesTopLevelRouteContent(
    animatedVisibilityScope: androidx.compose.animation.AnimatedVisibilityScope,
    appRouter: org.skepsun.kototoro.core.nav.AppRouter,
    contentPadding: androidx.compose.foundation.layout.PaddingValues,
    onExploreSourceSelectionTopBarChanged: (TopBarOverrideState?) -> Unit,
    onContextualMenuActionsChanged: (RouteScopedTopBarMenuActions) -> Unit,
    navigateToDetailsWithContent: (Content, String?) -> Unit,
    navigateToDetailsWithOrigin: (org.skepsun.kototoro.details.ui.model.DetailsOrigin, String?) -> Unit,
) {
    val viewModel = spaceBoundHiltViewModel<org.skepsun.kototoro.favourites.ui.container.FavouritesContainerViewModel>(
        "favorites",
    )
    val selectedGroupTab by viewModel.currentGroupTab.collectAsStateWithLifecycle()
    val selectedSourceTags by viewModel.globalFavoritesState.selectedSourceTags.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // The active category's list host is created by the pager page inside
    // KototoroFavoritesHostRoute; this shell-owned ref lets this scene's filter callback
    // build the popup filter panel against the same instance.
    val activeFavouritesHostRef = remember { mutableStateOf<FavouritesListHost?>(null) }
    var nextFavoritesDialogId by remember { mutableLongStateOf(0L) }
    var pendingFavoritesDialog by remember { mutableStateOf<PendingFavoritesDialog?>(null) }
    var favoritesSelectionDialog by remember { mutableStateOf<FavoritesSelectionDialogState?>(null) }
    var showSiteFavouritesChooser by remember { mutableStateOf(false) }
    var bulkTrackerFavouriteIds by remember { mutableStateOf<Set<Long>?>(null) }
    // Per-Space category visibility is display state: null outside a Space, where every
    // category is listed anyway.
    val categoryVisibility by viewModel.categoryVisibility.collectAsStateWithLifecycle()
    var showCategoryDisplayDialog by remember { mutableStateOf(false) }

    fun showToast(messageRes: Int) {
        android.widget.Toast.makeText(context, messageRes, android.widget.Toast.LENGTH_SHORT).show()
    }

    fun showToast(message: String) {
        android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_SHORT).show()
    }

    fun showImportDialog() {
        nextFavoritesDialogId += 1
        pendingFavoritesDialog = PendingFavoritesDialog(nextFavoritesDialogId, isSync = false)
        favoritesSelectionDialog = null
    }

    LaunchedEffect(pendingFavoritesDialog) {
        val request = pendingFavoritesDialog ?: return@LaunchedEffect
        val candidates = if (request.isSync) {
            viewModel.loadSyncCandidates()
        } else {
            viewModel.loadImportCandidates()
        }
        currentCoroutineContext().ensureActive()
        if (candidates.isEmpty()) {
            if (pendingFavoritesDialog == request) {
                pendingFavoritesDialog = null
                showToast(org.skepsun.kototoro.R.string.import_favourites_no_available)
            }
            return@LaunchedEffect
        }
        if (pendingFavoritesDialog != request) {
            return@LaunchedEffect
        }
        favoritesSelectionDialog = FavoritesSelectionDialogState(
            request = request,
            candidates = candidates,
            selectedIndices = candidates.indices.toSet(),
        )
    }

    fun showSyncDialog() {
        nextFavoritesDialogId += 1
        pendingFavoritesDialog = PendingFavoritesDialog(nextFavoritesDialogId, isSync = true)
        favoritesSelectionDialog = null
    }

    favoritesSelectionDialog?.let { dialog ->
        AlertDialog(
            onDismissRequest = {
                favoritesSelectionDialog = null
                pendingFavoritesDialog = null
            },
            title = {
                Text(
                    text = stringResource(
                        if (dialog.request.isSync) {
                            org.skepsun.kototoro.R.string.sync_favourites_title
                        } else {
                            org.skepsun.kototoro.R.string.import_favourites_title
                        },
                    ),
                )
            },
            text = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    if (dialog.request.isSync) {
                        Text(
                            text = stringResource(org.skepsun.kototoro.R.string.sync_favourites_warning),
                            modifier = Modifier.padding(bottom = 8.dp),
                        )
                    }
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp),
                    ) {
                        itemsIndexed(dialog.candidates) { index, candidate ->
                            androidx.compose.foundation.layout.Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        val selected = dialog.selectedIndices.toMutableSet()
                                        if (!selected.add(index)) {
                                            selected.remove(index)
                                        }
                                        favoritesSelectionDialog = dialog.copy(selectedIndices = selected)
                                    }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(
                                    checked = index in dialog.selectedIndices,
                                    onCheckedChange = { checked ->
                                        val selected = dialog.selectedIndices.toMutableSet()
                                        if (checked) {
                                            selected.add(index)
                                        } else {
                                            selected.remove(index)
                                        }
                                        favoritesSelectionDialog = dialog.copy(selectedIndices = selected)
                                    },
                                )
                                Text(
                                    text = candidate.title,
                                    modifier = Modifier.padding(start = 8.dp),
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TvTextButton(
                    onClick = {
                        val selectedCandidates = dialog.candidates.filterIndexed { index, _ ->
                            index in dialog.selectedIndices
                        }
                        favoritesSelectionDialog = null
                        pendingFavoritesDialog = null
                        if (dialog.request.isSync) {
                            viewModel.syncFavorites(selectedCandidates)
                        } else {
                            viewModel.importFavorites(selectedCandidates)
                        }
                    },
                ) {
                    Text(text = stringResource(android.R.string.ok))
                }
            },
            dismissButton = {
                TvTextButton(
                    onClick = {
                        favoritesSelectionDialog = null
                        pendingFavoritesDialog = null
                    },
                ) {
                    Text(text = stringResource(android.R.string.cancel))
                }
            },
        )
    }

    bulkTrackerFavouriteIds?.let { ids ->
        org.skepsun.kototoro.scrobbling.common.ui.config.BulkTrackerLinkDialog(
            favouriteIds = ids,
            onDismiss = { bulkTrackerFavouriteIds = null },
        )
    }

    if (showSiteFavouritesChooser) {
        AlertDialog(
            onDismissRequest = { showSiteFavouritesChooser = false },
            title = { Text(text = stringResource(org.skepsun.kototoro.R.string.site_favourites)) },
            text = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    listOf(
                        org.skepsun.kototoro.R.string.import_favourites to ::showImportDialog,
                        org.skepsun.kototoro.R.string.sync_favourites to ::showSyncDialog,
                    ).forEach { (titleRes, action) ->
                        Text(
                            text = stringResource(titleRes),
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    showSiteFavouritesChooser = false
                                    action()
                                }
                                .padding(vertical = 12.dp),
                        )
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TvTextButton(onClick = { showSiteFavouritesChooser = false }) {
                    Text(text = stringResource(android.R.string.cancel))
                }
            },
        )
    }

    val visibility = categoryVisibility
    if (showCategoryDisplayDialog && visibility != null) {
        FavouriteCategoryDisplayDialog(
            state = visibility,
            onShownChanged = viewModel::setCategoryShownInSpace,
            onShowAll = viewModel::showAllCategoriesInSpace,
            onDismissRequest = { showCategoryDisplayDialog = false },
        )
    }

    DisposableEffect(appRouter, viewModel, categoryVisibility?.spaceId) {
        onContextualMenuActionsChanged(
            RouteScopedTopBarMenuActions(
                ownerRoute = TOP_BAR_OWNER_FAVORITES,
                actions = buildList {
                    if (categoryVisibility != null) {
                        add(
                            KototoroTopBarMenuAction(
                                org.skepsun.kototoro.R.string.choose_categories_to_show,
                                org.skepsun.kototoro.R.drawable.ic_eye,
                            ) {
                                showCategoryDisplayDialog = true
                            },
                        )
                    }
                    addAll(
                        listOf(
                            KototoroTopBarMenuAction(
                                org.skepsun.kototoro.R.string.bulk_tracker_link_title,
                                org.skepsun.kototoro.R.drawable.ic_sync,
                            ) {
                                // A public lookup must never widen the scope to other categories.
                                val visibleIds = activeFavouritesHostRef.value?.let { host ->
                                    viewModel.libraryState.value.visibleIdsByCategory[host.categoryId]
                                }.orEmpty().toSet()
                                val mangaIds = viewModel.resolveSelectionToMangaIds(visibleIds)
                                if (mangaIds.isEmpty()) {
                                    showToast(org.skepsun.kototoro.R.string.you_have_not_favourites_yet)
                                } else {
                                    bulkTrackerFavouriteIds = mangaIds
                                }
                            },
                            KototoroTopBarMenuAction(
                                org.skepsun.kototoro.R.string.favourites_categories,
                                org.skepsun.kototoro.R.drawable.ic_tag,
                            ) {
                                appRouter.openFavoriteCategories()
                            },
                            KototoroTopBarMenuAction(
                                org.skepsun.kototoro.R.string.site_favourites,
                                org.skepsun.kototoro.R.drawable.ic_sync,
                            ) {
                                showSiteFavouritesChooser = true
                            },
                            KototoroTopBarMenuAction(
                                org.skepsun.kototoro.R.string.migration_sources_title,
                                org.skepsun.kototoro.R.drawable.ic_swap_vert,
                            ) {
                                appRouter.openMigrationSources()
                            },
                            KototoroTopBarMenuAction(
                                org.skepsun.kototoro.R.string.library_duplicates_title,
                                org.skepsun.kototoro.R.drawable.ic_search,
                            ) {
                                appRouter.openLibraryDuplicates()
                            },
                        ),
                    )
                },
            ),
        )
        onDispose {
            onContextualMenuActionsChanged(
                RouteScopedTopBarMenuActions(
                    ownerRoute = TOP_BAR_OWNER_FAVORITES,
                    actions = emptyList(),
                ),
            )
        }
    }

    LaunchedEffect(viewModel.importMessages) {
        viewModel.importMessages.collect { event ->
            event?.consume(eventCollector { message ->
                showToast(message)
            })
        }
    }

    LaunchedEffect(viewModel.syncMessages) {
        viewModel.syncMessages.collect { event ->
            event?.consume(eventCollector { message ->
                showToast(message)
            })
        }
    }

    val mainChromeController = LocalMainChromeController.current
    val isPureMangaOnly = LocalUiEditionPolicy.current.mangaOnly
    DisposableEffect(viewModel, selectedGroupTab, selectedSourceTags, isPureMangaOnly) {
        val callback = object : SearchBarFilterCallback {
            override fun isContentTypeFilterVisible(): Boolean = !isPureMangaOnly

            override fun isSourceTagFilterVisible(): Boolean = true

            override fun getSourceTagEntries(): List<org.skepsun.kototoro.explore.ui.model.SourceTag> =
                org.skepsun.kototoro.explore.ui.model.SourceTag.quickFilterEntries

            override fun getSelectedContentType(): BrowseGroupTab = selectedGroupTab

            override fun onContentTypeSelected(tab: BrowseGroupTab) {
                viewModel.setSelectedGroupTab(tab)
            }

            override fun getSelectedSourceTags(): Set<org.skepsun.kototoro.explore.ui.model.SourceTag> =
                selectedSourceTags

            override fun onSourceTagSelected(tag: org.skepsun.kototoro.explore.ui.model.SourceTag?) {
                when {
                    tag == null -> viewModel.globalFavoritesState.clearSourceTags()
                    tag in selectedSourceTags -> {
                        viewModel.globalFavoritesState.setSelectedSourceTags(selectedSourceTags - tag)
                    }
                    else -> {
                        viewModel.globalFavoritesState.setSelectedSourceTags(selectedSourceTags + tag)
                    }
                }
            }

            override fun getFilterPanelContent(): (@Composable (close: () -> Unit) -> Unit)? =
                { close ->
                    FavoritesFilterPanelRoute(
                        containerViewModel = viewModel,
                        activeHostRef = activeFavouritesHostRef,
                        close = close,
                    )
                }
        }
        mainChromeController?.setActiveFilterCallback(callback)
        onDispose {
            mainChromeController?.clearActiveFilterCallback(callback)
        }
    }

    CompositionLocalProvider(LocalNavAnimatedVisibilityScope provides animatedVisibilityScope) {
        KototoroFavoritesHostRoute(
            appRouter = appRouter,
            contentPadding = contentPadding,
            refreshGeneration = 0,
            onNavigateToDetails = { content, sharedKey ->
                navigateToDetailsWithContent(content, sharedKey)
            },
            onNavigateToDetailsOrigin = { origin, sharedKey ->
                navigateToDetailsWithOrigin(origin, sharedKey)
            },
            registerFilterCallback = false,
            activeFavouritesHostRef = activeFavouritesHostRef,
            onBulkTrackingLinkSelection = { ids ->
                if (ids.isNotEmpty()) bulkTrackerFavouriteIds = ids
            },
            onTopBarOverrideChanged = {
                onExploreSourceSelectionTopBarChanged(
                    RouteScopedTopBarOverrideState(TOP_BAR_OWNER_FAVORITES, it),
                )
            },
            viewModel = viewModel,
        )
    }
}
