package org.skepsun.kototoro.main.ui.compose


import android.app.Activity
import android.content.res.Configuration
import android.util.Log
import android.widget.Toast
import kotlin.math.roundToInt
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.width
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.zIndex
import androidx.compose.ui.geometry.Offset
import androidx.compose.material3.MaterialTheme
import org.skepsun.kototoro.core.ui.compose.ImmersiveEdgeGradient
import org.skepsun.kototoro.core.ui.compose.ImmersiveEdge
import org.skepsun.kototoro.core.ui.compose.ImmersiveEdgeBlur
import org.skepsun.kototoro.core.ui.compose.ImmersiveEdgeBlurTintScale
import org.skepsun.kototoro.core.ui.compose.LocalImmersiveEdgeBackdrop
import org.skepsun.kototoro.core.ui.compose.immersiveEdgeBlurRadius
import org.skepsun.kototoro.core.ui.compose.ImmersiveEdgeFeatherExtension
import org.skepsun.kototoro.core.prefs.SpaceSwitcherPosition
import org.skepsun.kototoro.core.prefs.limitMainNavigationItems
import org.skepsun.kototoro.core.ui.compose.CompactTopBarHorizontalPadding
import org.skepsun.kototoro.core.ui.compose.LocalScrollbarActive
import org.skepsun.kototoro.core.ui.compose.resolvePureTopImmersiveScrimAlpha
import org.skepsun.kototoro.core.ui.compose.resolveTopImmersiveAlpha
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import org.skepsun.kototoro.search.domain.LibrarySearchScope
import org.skepsun.kototoro.search.domain.SearchOverlayScope
import org.skepsun.kototoro.search.domain.resolveInitialSearchOverlayScope
import kotlinx.coroutines.flow.StateFlow
import org.skepsun.kototoro.R
import org.skepsun.kototoro.BuildConfig
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.ListMode
import org.skepsun.kototoro.core.ui.edition.LocalUiEditionPolicy
import com.dokar.sonner.rememberToasterState
import org.skepsun.kototoro.core.ui.theme.KototoroTheme
import org.skepsun.kototoro.core.ui.widgets.BottomNavState
import org.skepsun.kototoro.core.ui.glass.LocalGlassPrefs
import org.skepsun.kototoro.core.ui.glass.rememberGlassPrefs
import org.skepsun.kototoro.core.ui.compose.LocalLiquidGlassBackdrop
import org.skepsun.kototoro.core.ui.compose.LocalLiquidGlassLayerBackdrop
import org.skepsun.kototoro.core.ui.compose.LocalPullToRefreshTopOverscrollObserver
import org.skepsun.kototoro.core.ui.compose.LocalScrollToTopEvents
import org.skepsun.kototoro.core.ui.compose.LiquidGlassBackdropHost
import org.skepsun.kototoro.core.ui.compose.LocalLiquidGlassBackdropHost
import org.skepsun.kototoro.core.ui.compose.DynamicArtworkBackdrop
import org.skepsun.kototoro.core.ui.compose.contentCoverCacheKey
import org.skepsun.kototoro.explore.data.SourcePreset
import org.skepsun.kototoro.explore.ui.compose.ExploreSourceSelectionTopBarState
import org.skepsun.kototoro.explore.ui.model.SourceTag
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.model.ContentTag
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.space.ui.SpaceAction
import org.skepsun.kototoro.space.ui.SpaceSidekick
import org.skepsun.kototoro.space.ui.SpaceSwitcherRailButton
import org.skepsun.kototoro.space.ui.SpaceSwitcherFab
import org.skepsun.kototoro.core.ui.adaptive.tabletVerticalBarFitsActions
import org.skepsun.kototoro.core.ui.adaptive.LocalTabletVerticalBarControlSize
import org.skepsun.kototoro.core.ui.widgets.TabletVerticalBarEdgeGap
import androidx.compose.ui.platform.LocalWindowInfo
import org.skepsun.kototoro.space.ui.SpaceUiState
import org.skepsun.kototoro.search.domain.LocalEntitySuggestion
import org.skepsun.kototoro.core.prefs.FavoritesTabsPosition
import org.skepsun.kototoro.core.prefs.TopBarStyle
import org.skepsun.kototoro.core.prefs.observeAsState
import org.skepsun.kototoro.core.util.FoldableUtils
import org.skepsun.kototoro.core.jsonsource.SourceType
import org.skepsun.kototoro.search.domain.SearchContentKind
import org.skepsun.kototoro.search.domain.SearchKind
import org.skepsun.kototoro.search.domain.AdvancedSearchParams
import org.skepsun.kototoro.search.ui.suggestion.model.TrackingEntity
import org.skepsun.kototoro.search.ui.compose.LocalTopBarShowsActiveLibraryQuery
import org.skepsun.kototoro.search.ui.compose.SearchNavigationRequest
import androidx.activity.compose.BackHandler
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.NavigationRailDefaults
import androidx.compose.material3.TopAppBarState
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.mutableLongStateOf
import org.skepsun.kototoro.core.ui.compose.LocalRailAnimationFactor
import org.skepsun.kototoro.core.ui.compose.LocalHeroTransitionPhase
import org.skepsun.kototoro.core.ui.compose.GlassDetailsMotion
import org.skepsun.kototoro.core.ui.compose.currentAnimatorScale
import org.skepsun.kototoro.core.ui.compose.rememberGlassDetailsMotion
import org.skepsun.kototoro.core.ui.compose.LocalGlassDetailsMotion
import org.skepsun.kototoro.core.ui.compose.OriginChromeVisibilityHost
import org.skepsun.kototoro.core.ui.compose.HeroTransitionPhase
import org.skepsun.kototoro.core.ui.compose.LocalHeroReturnTransitionInProgress
import org.skepsun.kototoro.core.model.getContentType
import org.skepsun.kototoro.core.model.looksLikeLocalVideoContent
import org.skepsun.kototoro.core.util.ext.mangaExtra
import org.skepsun.kototoro.core.util.ext.takeIfUsableImageUri
import org.skepsun.kototoro.core.prefs.InterfaceStyle
import org.skepsun.kototoro.core.ui.continuebar.FloatingContinueBarMetrics
import org.skepsun.kototoro.core.ui.continuebar.resolveContinueBarOverlayClearancePx
import org.skepsun.kototoro.core.ui.continuebar.resolveExpandedContinueBarHeightDp
import org.skepsun.kototoro.core.ui.continuebar.shouldUseIosFloatingContinueBar
import org.skepsun.kototoro.core.ui.theme.LocalInterfaceStyle
import org.skepsun.kototoro.core.ui.theme.LocalInterfaceStyleTokens
import org.skepsun.kototoro.core.ui.theme.LocalMotionStyle
import org.skepsun.kototoro.core.ui.theme.LocalSurfaceStyle
import org.skepsun.kototoro.core.ui.theme.LocalChromeScrollOverlap
import org.skepsun.kototoro.core.ui.adaptive.LocalUiPresentationConfig
import org.skepsun.kototoro.core.ui.theme.MotionStyle
import org.skepsun.kototoro.core.ui.theme.SurfaceStyle
import androidx.compose.material3.Surface
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.size.Size
import org.skepsun.kototoro.core.ui.compose.LocalHeroTransitionInProgress
import org.skepsun.kototoro.core.ui.compose.LocalSharedTransitionScope
import org.skepsun.kototoro.core.ui.compose.heroTransitionTimestampMs
import org.skepsun.kototoro.core.ui.compose.rememberRailAnimationFactor
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.debounce
import org.skepsun.kototoro.list.ui.compose.SelectionFeedbackHost
import org.skepsun.kototoro.list.ui.compose.LocalSelectionFeedback
import org.skepsun.kototoro.list.ui.compose.LocalSelectionRail
import org.skepsun.kototoro.list.ui.compose.LocalSelectionOverlay
import org.skepsun.kototoro.list.ui.compose.SelectionOverlayState
import org.skepsun.kototoro.list.ui.compose.SelectionRail
import org.skepsun.kototoro.list.ui.compose.fittingWindow
import org.skepsun.kototoro.list.ui.compose.rememberSelectionFeedback
import org.skepsun.kototoro.list.ui.compose.rememberGlassSelectionMotion
import org.skepsun.kototoro.main.ui.compose.CompactTabsTopBarOverrideState
import org.skepsun.kototoro.main.ui.compose.LayeredTopBarOverrideState
import org.skepsun.kototoro.main.ui.compose.RouteScopedTopBarOverrideState
import org.skepsun.kototoro.main.ui.navigation3.ContentListNavKey
import org.skepsun.kototoro.main.ui.navigation3.DetailsNavKey
import org.skepsun.kototoro.main.ui.navigation3.DiscoverNavKey
import org.skepsun.kototoro.main.ui.navigation3.ExploreNavKey
import org.skepsun.kototoro.main.ui.navigation3.FavoritesNavKey
import org.skepsun.kototoro.main.ui.navigation3.FeedNavKey
import org.skepsun.kototoro.main.ui.navigation3.HistoryNavKey
import org.skepsun.kototoro.main.ui.navigation3.HomeNavKey
import org.skepsun.kototoro.main.ui.navigation3.LocalNavKey
import org.skepsun.kototoro.main.ui.navigation3.RecordsNavKey
import org.skepsun.kototoro.main.ui.navigation3.SearchNavKey
import org.skepsun.kototoro.main.ui.navigation3.SettingsNavKey
import org.skepsun.kototoro.main.ui.navigation3.BookmarksNavKey
import org.skepsun.kototoro.main.ui.navigation3.MainNavigator
import org.skepsun.kototoro.main.ui.navigation3.MainStateNavigator
import org.skepsun.kototoro.main.ui.navigation3.SuggestionsNavKey
import org.skepsun.kototoro.main.ui.navigation3.TopLevelNavKey
import org.skepsun.kototoro.main.ui.navigation3.rememberDirectDetailsPushPending
import org.skepsun.kototoro.main.ui.navigation3.UpdatedNavKey
import org.skepsun.kototoro.main.ui.navigation3.rememberSpaceNavigationStates
import org.skepsun.kototoro.main.ui.navigation3.resolveNavigationSpaceId
import org.skepsun.kototoro.main.ui.navigation3.restoreFromSpaceSession
import org.skepsun.kototoro.main.ui.navigation3.toSpaceSessionSnapshot
import org.skepsun.kototoro.space.domain.SpaceId
import org.skepsun.kototoro.space.domain.SpaceKind
import org.skepsun.kototoro.space.domain.SpaceSessionSnapshot
import org.skepsun.kototoro.space.ui.SpaceNavigationSessionUiState
import org.skepsun.kototoro.space.ui.SpaceResumeUiState
import org.skepsun.kototoro.list.domain.ListSortOrder
import org.skepsun.kototoro.core.util.ext.sortedByOrdinal
import org.skepsun.kototoro.space.ui.SpaceMotion
import org.skepsun.kototoro.space.ui.SpaceMotionMode
import org.skepsun.kototoro.space.ui.SpaceTransitionCurtain
import org.skepsun.kototoro.space.ui.SpaceTransitionPhase
import org.skepsun.kototoro.space.ui.SpaceTransitionState
import org.skepsun.kototoro.space.ui.isSpaceCurtainRevealHost
import org.skepsun.kototoro.space.ui.ImmersiveSpaceSwitcherTransition
import org.skepsun.kototoro.space.ui.LocalBrowseSpaceId

private const val SpaceFabTraceTag = "SpaceFabTrace"
private const val SpaceChromeTraceTag = "SpaceChromeTrace"
private val MainResumeCoverRequestSize = Size(width = 128, height = 128)

@OptIn(ExperimentalMaterial3Api::class)
private class SpaceChromeScrollState {
    val topAppBarState = TopAppBarState(
        initialHeightOffsetLimit = -Float.MAX_VALUE,
        initialHeightOffset = 0f,
        initialContentOffset = 0f,
    )
    val topBarHeightPx = mutableIntStateOf(0)
    val bottomNavOffset = mutableFloatStateOf(0f)
    val totalContentScrollOffset = mutableFloatStateOf(0f)
    val offsetDestinationRoute = mutableStateOf<String?>(null)
    val offsetDestinationOwnerKey = mutableStateOf<String?>(null)
}

private inline fun traceSpaceFab(message: () -> String) {
    if (BuildConfig.DEBUG) {
        Log.d(SpaceFabTraceTag, message())
    }
}

private inline fun traceSpaceChrome(message: () -> String) {
    if (BuildConfig.DEBUG) {
        Log.d(SpaceChromeTraceTag, message())
    }
}

@Composable
private fun rememberMainResumeCoverRequest(content: Content?): ImageRequest? {
    val context = LocalContext.current
    val coverUrl = content?.coverUrl?.takeIfUsableImageUri()
        ?: content?.largeCoverUrl?.takeIfUsableImageUri()
    return remember(context, content?.id, content?.source?.name, content?.url, coverUrl) {
        if (content == null || coverUrl == null) {
            null
        } else {
            val cacheKey = contentCoverCacheKey(content, coverUrl)
            ImageRequest.Builder(context)
                .data(coverUrl)
                .size(MainResumeCoverRequestSize)
                .memoryCacheKey(cacheKey)
                .diskCacheKey(cacheKey)
                .crossfade(!EditionProfile.isPure)
                .mangaExtra(content)
                .build()
        }
    }
}

@Immutable
internal data class KototoroNavigationPrefs(
    val isFloating: Boolean,
    val isLayeredSurface: Boolean,
    val adjacentFabSize: Dp,
)

@Immutable
internal data class KototoroDisplayPrefs(
    val activeSourcePresetId: Long,
    val listMode: ListMode,
    val browseListMode: ListMode,
    val gridSize: Int,
    val sectionGridSizes: Map<org.skepsun.kototoro.list.ui.ListDisplaySection, Int>,
    val sectionListModes: Map<org.skepsun.kototoro.list.ui.ListDisplaySection, ListMode>,
    val cornerRadius: Int,
    val isBrowseTrackingRecommendationsEnabled: Boolean,
    val isBrowseMoreTrackingRecommendationsEnabled: Boolean,
)

@Immutable
internal data class KototoroFilterVisibilityPrefs(
    val isLanguagePresetFilterVisible: Boolean,
    val isContentTypeFilterVisible: Boolean,
    val isSourceTagFilterVisible: Boolean,
)

private fun routeOwnerKeyForTopLevelKey(
    key: TopLevelNavKey?,
): String? = when (key) {
    HomeNavKey -> "home"
    DiscoverNavKey -> "discover"
    HistoryNavKey -> "history"
    FavoritesNavKey -> "favorites"
    ExploreNavKey -> "explore"
    FeedNavKey -> "feed"
    LocalNavKey -> "local"
    SuggestionsNavKey -> "suggestions"
    BookmarksNavKey -> "bookmarks"
    UpdatedNavKey -> "updated"
    RecordsNavKey -> "records"
    SettingsNavKey -> "settings"
    else -> null
}

private fun topLevelKeyForRouteOwnerKey(
    ownerKey: String?,
): TopLevelNavKey? = when (ownerKey) {
    "home" -> HomeNavKey
    "discover" -> DiscoverNavKey
    "history" -> HistoryNavKey
    "favorites" -> FavoritesNavKey
    "explore" -> ExploreNavKey
    "feed" -> FeedNavKey
    "local" -> LocalNavKey
    "suggestions" -> SuggestionsNavKey
    "bookmarks" -> BookmarksNavKey
    "updated" -> UpdatedNavKey
    "records" -> RecordsNavKey
    "settings" -> SettingsNavKey
    else -> null
}

/** The page whose own display options this route edits; the home rails and routes without any use the general ones. */
private fun TopLevelNavKey?.displaySection(): org.skepsun.kototoro.list.ui.ListDisplaySection? = when (this) {
    ExploreNavKey, DiscoverNavKey -> org.skepsun.kototoro.list.ui.ListDisplaySection.BROWSE
    HistoryNavKey -> org.skepsun.kototoro.list.ui.ListDisplaySection.HISTORY
    FavoritesNavKey -> org.skepsun.kototoro.list.ui.ListDisplaySection.FAVORITES
    SuggestionsNavKey -> org.skepsun.kototoro.list.ui.ListDisplaySection.SUGGESTIONS
    UpdatedNavKey -> org.skepsun.kototoro.list.ui.ListDisplaySection.UPDATED
    LocalNavKey -> org.skepsun.kototoro.list.ui.ListDisplaySection.LOCAL
    FeedNavKey -> org.skepsun.kototoro.list.ui.ListDisplaySection.FEED
    else -> null
}

private fun TopLevelNavKey?.supportsDisplayModeMenu(): Boolean = when (this) {
    ExploreNavKey,
    DiscoverNavKey,
    HomeNavKey,
    HistoryNavKey,
    FavoritesNavKey,
    LocalNavKey,
    SuggestionsNavKey,
    UpdatedNavKey,
    -> true
    else -> false
}

private fun TopLevelNavKey?.supportsGridSizeSlider(): Boolean = when (this) {
    HomeNavKey,
    DiscoverNavKey,
    ExploreNavKey,
    FeedNavKey,
    HistoryNavKey,
    FavoritesNavKey,
    LocalNavKey,
    SuggestionsNavKey,
    UpdatedNavKey,
    -> true
    else -> false
}

internal fun shouldHidePureTopBarActions(
    key: TopLevelNavKey?,
    isPureEdition: Boolean,
): Boolean = isPureEdition && (key == RecordsNavKey || key == SettingsNavKey)

internal data class TopBarDisplayOptionsCapabilities(
    val supportsDisplayModeMenu: Boolean,
    val supportsGridSizeSlider: Boolean,
    val supportsExtraInfoToggle: Boolean,
    val supportsBrowseTrackingToggles: Boolean,
)

internal fun resolveTopBarDisplayOptionsCapabilities(
    key: TopLevelNavKey?,
    isPureEdition: Boolean,
): TopBarDisplayOptionsCapabilities {
    val isBrowseRoute = key == ExploreNavKey || key == DiscoverNavKey
    val isPureBrowseRoute = isPureEdition && isBrowseRoute
    return TopBarDisplayOptionsCapabilities(
        // Pure's browse home is made of horizontal rails, so a list layout would change nothing there.
        supportsDisplayModeMenu = key.supportsDisplayModeMenu() && !isPureBrowseRoute,
        supportsGridSizeSlider = key.supportsGridSizeSlider() && !isPureBrowseRoute,
        supportsExtraInfoToggle = !isPureBrowseRoute,
        supportsBrowseTrackingToggles = isBrowseRoute && !isPureEdition,
    )
}

internal fun shouldReserveFavoritesBottomTabsRail(
    isFavoritesRoute: Boolean,
    useConnectedButtonGroups: Boolean,
    favoritesTabsPosition: FavoritesTabsPosition,
): Boolean = isFavoritesRoute &&
    !useConnectedButtonGroups &&
    favoritesTabsPosition == FavoritesTabsPosition.BOTTOM_RAIL

private fun TopLevelNavKey?.titleRes(): Int? = when (this) {
    HomeNavKey -> R.string.home
    HistoryNavKey -> R.string.history
    FavoritesNavKey -> R.string.favourites
    ExploreNavKey -> R.string.explore
    DiscoverNavKey -> R.string.discover
    FeedNavKey -> R.string.feed
    LocalNavKey -> R.string.local_storage
    SuggestionsNavKey -> R.string.suggestions
    BookmarksNavKey -> R.string.bookmarks
    UpdatedNavKey -> R.string.updated
    RecordsNavKey -> R.string.pure_nav_records
    SettingsNavKey -> R.string.settings
    else -> null
}

private fun lerpFloat(
    start: Float,
    endInclusive: Float,
    fraction: Float,
): Float = start + (endInclusive - start) * fraction.coerceIn(0f, 1f)

private suspend fun restoreChromeAfterDetailsDelay(
    setChromeVisible: (Boolean) -> Unit,
    clearChromeTransitionFlags: () -> Unit,
) {
    setChromeVisible(false)
    delay(MainNavigationMotion.ChromeEnterExitDelayMillis)
    setChromeVisible(true)
    clearChromeTransitionFlags()
}

@OptIn(ExperimentalSharedTransitionApi::class)
private fun TopLevelNavKey.librarySearchScope(): LibrarySearchScope? = when (this) {
    HistoryNavKey -> LibrarySearchScope.HISTORY
    FavoritesNavKey -> LibrarySearchScope.FAVOURITES
    LocalNavKey -> LibrarySearchScope.LOCAL
    SuggestionsNavKey -> LibrarySearchScope.SUGGESTIONS
    UpdatedNavKey -> LibrarySearchScope.UPDATES
    FeedNavKey -> LibrarySearchScope.FEED
    BookmarksNavKey -> LibrarySearchScope.BOOKMARKS
    else -> null
}

internal fun Modifier.renderChromeInSharedTransitionOverlay(
    sharedTransitionScope: SharedTransitionScope?,
    zIndexInOverlay: Float,
    renderInOverlay: () -> Boolean,
): Modifier {
    val scope = sharedTransitionScope ?: return this
    return with(scope) {
        this@renderChromeInSharedTransitionOverlay.renderInSharedTransitionScopeOverlay(
            zIndexInOverlay = zIndexInOverlay,
            renderInOverlay = renderInOverlay,
        )
    }
}


@OptIn(ExperimentalSharedTransitionApi::class, ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun KototoroApp(
    mainAppState: MainAppState,
) {
    val appSettings = mainAppState.appSettings
    val navStateFlow = mainAppState.navStateFlow
    val pageSaveHelper = mainAppState.pageSaveHelper
    val lastReadContent = mainAppState.lastReadContent
    val backgroundArtwork = mainAppState.backgroundArtwork
    val query = mainAppState.query
    val searchSuggestionState = mainAppState.searchSuggestionState
    val onQueryChanged = mainAppState.onQueryChanged
    val initialSearchKind = mainAppState.initialSearchKind
    val initialAdvancedQuery = mainAppState.initialAdvancedQuery
    val initialSearchSourceTypes = mainAppState.initialSearchSourceTypes
    val initialSearchContentKinds = mainAppState.initialSearchContentKinds
    val onSearchWithOptions = mainAppState.onSearchWithOptions
    val onSearchOverlaySourceTypesChange = mainAppState.onSearchOverlaySourceTypesChange
    val onSearchOverlayContentKindsChange = mainAppState.onSearchOverlayContentKindsChange
    val onSearchOverlayDismiss = mainAppState.onSearchOverlayDismiss
    val onContentSuggestionClick = mainAppState.onContentSuggestionClick
    val onLocalEntitySuggestionClick = mainAppState.onLocalEntitySuggestionClick
    val onTrackingEntitySuggestionClick = mainAppState.onTrackingEntitySuggestionClick
    val onSourceSuggestionClick = mainAppState.onSourceSuggestionClick
    val onDeleteQuery = mainAppState.onDeleteQuery
    val onOpenListOptions = mainAppState.onOpenListOptions
    val onHomeDisplayOptionsClick = mainAppState.onHomeDisplayOptionsClick
    val onSettingsClick = mainAppState.onSettingsClick
    val onHelpClick = mainAppState.onHelpClick
    val onSourceSettingsClick = mainAppState.onSourceSettingsClick
    val onManageSourcesClick = mainAppState.onManageSourcesClick
    val onGlobalTagBlacklistClick = mainAppState.onGlobalTagBlacklistClick
    val onTrackingAccountsClick = mainAppState.onTrackingAccountsClick
    val isAppUpdateAvailable = mainAppState.isAppUpdateAvailable
    val onAppUpdateClick = mainAppState.onAppUpdateClick
    val isIncognitoModeEnabled = mainAppState.isIncognitoModeEnabled
    val onIncognitoToggle = mainAppState.onIncognitoToggle
    val isLanguagePresetFilterVisible = mainAppState.isLanguagePresetFilterVisible
    val languagePresetEntries = mainAppState.languagePresetEntries
    val onLanguagePresetSelected = mainAppState.onLanguagePresetSelected
    val onManageLanguagePresets = mainAppState.onManageLanguagePresets
    val selectedContentType = mainAppState.selectedContentType
    val enabledContentTypes = mainAppState.enabledContentTypes
    val isContentTypeFilterVisible = mainAppState.isContentTypeFilterVisible
    val onContentTypeSelected = mainAppState.onContentTypeSelected
    val selectedSourceTags = mainAppState.selectedSourceTags
    val sourceTagEntries = mainAppState.sourceTagEntries
    val enabledSourceTags = mainAppState.enabledSourceTags
    val isSourceTagFilterVisible = mainAppState.isSourceTagFilterVisible
    val onSourceTagFilterClick = mainAppState.onSourceTagFilterClick
    val onSourceTagSelected = mainAppState.onSourceTagSelected
    val sourceTagCustomMenuContent = mainAppState.sourceTagCustomMenuContent
    val onTopBarHeightChanged = mainAppState.onTopBarHeightChanged
    val onBottomNavHeightChanged = mainAppState.onBottomNavHeightChanged
    val onContentInsetsChanged = mainAppState.onContentInsetsChanged
    val onNavDestinationChanged = mainAppState.onNavDestinationChanged
    val pendingSearchNavigation = mainAppState.pendingSearchNavigation
    val onSearchNavigationHandled = mainAppState.onSearchNavigationHandled
    val isResumeEnabled = mainAppState.isResumeEnabled
    val onResumeClick = mainAppState.onResumeClick
    val spaceUiState = mainAppState.spaceUiState
    val spaceTransitionState = mainAppState.spaceTransitionState
    val onSpaceTransitionCovered = mainAppState.onSpaceTransitionCovered
    val onSpaceCurtainCoverFinished = mainAppState.onSpaceCurtainCoverFinished
    val onSpaceCurtainRevealFinished = mainAppState.onSpaceCurtainRevealFinished
    val onSpaceAction = mainAppState.onSpaceAction
    val spaceNavigationSessionUiState = mainAppState.spaceNavigationSessionUiState
    val onSpaceSessionChanged = mainAppState.onSpaceSessionChanged
    val spaceTransitionSuppressionTarget = mainAppState.spaceTransitionSuppressionTarget
    val onSpaceTransitionSuppressionConsumed = mainAppState.onSpaceTransitionSuppressionConsumed
    val spaceResumeUiState = mainAppState.spaceResumeUiState
    val onSpaceResume = mainAppState.onSpaceResume

    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val presentationConfig = LocalUiPresentationConfig.current
    val prefs = rememberKototoroAppPrefs(appSettings)
    val navigationPrefs by prefs.navigationPrefs
    val displayPrefs by prefs.displayPrefs
    val filterVisibilityPrefs by prefs.filterVisibilityPrefs
    val detailsTransitionStyle by prefs.detailsTransitionStyle
    val isReducedVisualEffectsEnabled by prefs.isReducedVisualEffectsEnabled
    val motionStyle by appSettings.observeAsState(AppSettings.KEY_INTERFACE_STYLE) { interfaceStyle }
    val animatorScale = currentAnimatorScale()
    val reducedMotion = isReducedVisualEffectsEnabled || animatorScale == 0f
    val glassMotion = rememberGlassDetailsMotion(
        appSettings, motionStyle, detailsTransitionStyle, reducedMotion, animatorScale,
    )
    val globalTagBlacklist by prefs.globalTagBlacklist
    val isNavBarPinned by prefs.isNavBarPinned
    val tabletUiMode by prefs.tabletUiMode
    val isTabletNavBarOnLeft by prefs.isTabletNavBarOnLeft
    val isTabletNavLabelsVisible by prefs.isTabletNavLabelsVisible
    val mainNavItems by prefs.mainNavItems
    val isMainFabEnabled by prefs.isMainFabEnabled
    val sidekickPosition by prefs.sidekickPosition
    val globalFavoritesSortOrder by prefs.globalFavoritesSortOrder
    val feedLimit by prefs.feedLimit
    val exitConfirmationEnabled by prefs.exitConfirmationEnabled
    val topBarStyle by prefs.topBarStyle
    val favoritesTabsPosition by prefs.favoritesTabsPosition
    val suppressSpaceContentMotion = spaceTransitionState.phase == SpaceTransitionPhase.COVERED ||
        spaceTransitionState.phase == SpaceTransitionPhase.REVEALING
    // Keep the shared transition scope STABLE across a space switch: the
    // space curtain handshake (COVERED/REVEALING) used to null the scope,
    // which tore the shared-element registration out of every cover at the
    // moment the curtain faded, so all card covers blinked out and re-set up.
    // No transition runs during the curtain (the v2 shell suppresses its own
    // enter/exit via suppressNavigationTransitions), so there is nothing to
    // double-animate -- only reduced-visual-effects should disable heroes.
    val effectiveSharedElementTransitionsEnabled =
        !reducedMotion && glassMotion?.reduced != true
    val spaceMotionMode = if (suppressSpaceContentMotion) {
        SpaceMotionMode.DISABLED
    } else {
        SpaceMotion.resolveMode(
            reducedVisualEffects = isReducedVisualEffectsEnabled,
            animatorDurationScale = animatorScale,
        )
    }
    val isFloating = navigationPrefs.isFloating
    val isLayeredSurface = navigationPrefs.isLayeredSurface
    val activeSourcePresetId = displayPrefs.activeSourcePresetId
    val listMode = displayPrefs.listMode
    val browseListMode = displayPrefs.browseListMode
    val cornerRadius = displayPrefs.cornerRadius
    val isBrowseTrackingRecommendationsEnabled = displayPrefs.isBrowseTrackingRecommendationsEnabled
    val isBrowseMoreTrackingRecommendationsEnabled = displayPrefs.isBrowseMoreTrackingRecommendationsEnabled
    val isLandscapeNavigation = remember(
        context,
        configuration.orientation,
        configuration.screenWidthDp,
        tabletUiMode,
        presentationConfig.effectiveMode,
    ) {
        presentationConfig.isTv || FoldableUtils.shouldUseTabletLayout(context, appSettings, configuration)
    }
    val isTabletVerticalBar = isLandscapeNavigation && !presentationConfig.isTv
    val navigationInsetEdge = when {
        presentationConfig.isTv -> NavigationInsetEdge.START
        isTabletNavBarOnLeft -> NavigationInsetEdge.LEFT
        else -> NavigationInsetEdge.RIGHT
    }
    val isLanguagePresetFilterVisibleSetting = filterVisibilityPrefs.isLanguagePresetFilterVisible
    val isContentTypeFilterVisibleSetting = filterVisibilityPrefs.isContentTypeFilterVisible
    val isSourceTagFilterVisibleSetting = filterVisibilityPrefs.isSourceTagFilterVisible

    val effectiveLanguagePresetFilterVisible = isLanguagePresetFilterVisible && isLanguagePresetFilterVisibleSetting
    val effectiveContentTypeFilterVisible = !EditionProfile.uiPolicy.mangaOnly &&
        isContentTypeFilterVisible &&
        isContentTypeFilterVisibleSetting &&
        !spaceUiState.switcherEnabled
    val effectiveSourceTagFilterVisible = isSourceTagFilterVisible && isSourceTagFilterVisibleSetting

    val startupPage by prefs.startupPage
    // A fixed startup page wins over the saved navigation session; it only applies while that page
    // is still one of the configured main destinations.
    val fixedStartupItem = remember(startupPage, mainNavItems) {
        if (EditionProfile.isPure) {
            null
        } else {
            mainNavItems.firstOrNull { it.name == startupPage }
        }
    }
    val initialTopLevel = remember(mainNavItems, fixedStartupItem) {
        if (EditionProfile.isPure) {
            ExploreNavKey
        } else {
            topLevelKeyForBottomNavItem(
                (fixedStartupItem ?: mainNavItems.firstOrNull())?.id ?: org.skepsun.kototoro.R.id.nav_home,
            )
        }
    }
    val spaceNavigationStates = rememberSpaceNavigationStates(
        initialTopLevel = initialTopLevel,
        activeSpaceId = spaceUiState.activeSpaceId,
    )
    val navigationSpaceId = resolveNavigationSpaceId(
        activeSpaceId = spaceUiState.activeSpaceId,
        persistentNavigationEnabled = spaceUiState.persistentNavigationEnabled,
    )
    val activeNavigationState = spaceNavigationStates[navigationSpaceId]
    val mainNavState = activeNavigationState.mainNavState
    val librarySearchQueries = mainAppState.librarySearchQueries
    val selectedLibrarySearchScope = mainNavState.selectedTopLevel.librarySearchScope()
    val activeLibraryQuery by remember(selectedLibrarySearchScope, librarySearchQueries) {
        selectedLibrarySearchScope?.let(librarySearchQueries::query) ?: MutableStateFlow("")
    }.collectAsState()
    // A page filter belongs to the page it was typed on: leaving that page drops it, so it never
    // reappears unexpectedly when the page is opened again later.
    LaunchedEffect(selectedLibrarySearchScope, librarySearchQueries) {
        LibrarySearchScope.entries
            .filter { it != selectedLibrarySearchScope }
            .forEach(librarySearchQueries::clear)
    }
    val chromeScrollStates = remember { mutableMapOf<SpaceId, SpaceChromeScrollState>() }
    val scrollToTopEventsBySpace = remember { mutableMapOf<SpaceId, MutableSharedFlow<Unit>>() }
    val chromeScrollState = chromeScrollStates.getOrPut(navigationSpaceId, ::SpaceChromeScrollState)
    val scrollToTopEvents = scrollToTopEventsBySpace.getOrPut(navigationSpaceId) {
        MutableSharedFlow(extraBufferCapacity = 1)
    }
    LaunchedEffect(spaceUiState.spaces) {
        val activeSpaceIds = spaceUiState.spaces.mapTo(mutableSetOf()) { it.id }
        chromeScrollStates.keys.retainAll(activeSpaceIds)
        scrollToTopEventsBySpace.keys.retainAll(activeSpaceIds)
    }

    var topBarHeightPx by chromeScrollState.topBarHeightPx
    var bottomNavHeightPx by remember { mutableIntStateOf(0) }
    // Held as a State instead of a delegated local: the nested-scroll writer lives outside
    // composition, and only the few read sites below may subscribe to it.
    val bottomNavOffsetState = chromeScrollState.bottomNavOffset
    var isLandscapeRailInteracting by remember { mutableStateOf(false) }
    val chromeState = rememberKototoroAppChromeState()
    val isSearchOverlayVisible by chromeState.isSearchOverlayVisible
    val isSearchOverlayMounted by chromeState.isSearchOverlayMounted
    val searchOverlayInitialQuery by chromeState.searchOverlayInitialQuery
    val isSearchOverlayQueryCommitted by chromeState.isSearchOverlayQueryCommitted
    val searchOverlayProgressState = chromeState.searchOverlayProgress
    val searchAnchorBoundsInRoot by chromeState.searchAnchorBoundsInRoot
    val searchOverlayInitialExtensionRequest by chromeState.searchOverlayInitialExtensionRequest
    val isDetailsChromeTransitionPending by chromeState.isDetailsChromeTransitionPending
    val detailsBottomPanelExpansion by chromeState.detailsBottomPanelExpansion
    val detailsBottomObstruction by chromeState.detailsBottomObstruction
    val detailsBottomPanelRoute by chromeState.detailsBottomPanelRoute
    val materialTopBarScrollEnabled by chromeState.materialTopBarScrollEnabled
    val lastChromeTopBarOwnerKey by chromeState.lastChromeTopBarOwnerKey
    val lastHeroTransitionStartedAtMs by chromeState.lastHeroTransitionStartedAtMs
    val requestedHeroPhase by chromeState.heroTransitionPhase
    val glassScene = glassMotion?.scene
    val heroTransitionPhase = if (glassScene != null) glassMotion.phase else requestedHeroPhase
    val chromeSharedTransitionScope by chromeState.chromeSharedTransitionScope
    var rootContentBounds by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    val routeTopBarOverrideStates = remember { mutableStateMapOf<String, TopBarOverrideState>() }
    val routeContextualMenuActions = remember { mutableStateMapOf<String, List<KototoroTopBarMenuAction>>() }
    var globalTopBarOverrideState by remember { mutableStateOf<TopBarOverrideState?>(null) }
    var offsetDestinationRoute by chromeScrollState.offsetDestinationRoute
    var offsetDestinationOwnerKey by chromeScrollState.offsetDestinationOwnerKey

    val density = androidx.compose.ui.platform.LocalDensity.current
    val interfaceStyleTokens = LocalInterfaceStyleTokens.current
    val spaceSwitcherFabMargin = dimensionResource(R.dimen.space_switcher_fab_margin)
    val spaceSwitcherFabControlGap = dimensionResource(R.dimen.space_switcher_fab_control_gap)
    val statusBarHeightPx = with(density) {
        WindowInsets.statusBarsIgnoringVisibility.asPaddingValues().calculateTopPadding().roundToPx()
    }
    val navigationBarHeightPx = with(density) {
        WindowInsets.navigationBarsIgnoringVisibility.asPaddingValues().calculateBottomPadding().roundToPx()
    }
    val topAppBarState = chromeScrollState.topAppBarState
    val topAppBarScrollBehavior = TopAppBarDefaults.enterAlwaysScrollBehavior(
        state = topAppBarState,
        canScroll = {
            materialTopBarScrollEnabled &&
            !isSearchOverlayMounted &&
                !isLandscapeRailInteracting &&
                !isNavBarPinned
        },
    )
    val materialTopBarConnection = topAppBarScrollBehavior.nestedScrollConnection
    val topBarConnection = remember(materialTopBarConnection, isLandscapeNavigation, presentationConfig.isTv) {
        if (isLandscapeNavigation || presentationConfig.isTv) {
            materialTopBarConnection
        } else {
            scrollContentWhileRevealingTopBar(materialTopBarConnection)
        }
    }
    val usePurePortraitBottomChrome = EditionProfile.uiPolicy.useFourTabWithDetachedSearch &&
        !isLandscapeNavigation &&
        !presentationConfig.isTv
    val nestedScrollConnection = remember(
        isNavBarPinned,
        isLandscapeNavigation,
        usePurePortraitBottomChrome,
        isLandscapeRailInteracting,
        bottomNavHeightPx,
        isSearchOverlayMounted,
        navigationSpaceId,
    ) {
        object : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
            override fun onPreScroll(available: androidx.compose.ui.geometry.Offset, source: androidx.compose.ui.input.nestedscroll.NestedScrollSource): androidx.compose.ui.geometry.Offset {
                if (isSearchOverlayMounted) {
                    return androidx.compose.ui.geometry.Offset.Zero
                }
                chromeScrollState.totalContentScrollOffset.floatValue =
                    (chromeScrollState.totalContentScrollOffset.floatValue + available.y).coerceAtMost(0f)
                if (isLandscapeRailInteracting) {
                    return androidx.compose.ui.geometry.Offset.Zero
                }
                val dy = available.y
                if (usePurePortraitBottomChrome) {
                    // Pure portrait morphs the bottom dock in place (iOS 26 minimized tab bar)
                    // instead of translating it off-screen.
                    bottomNavOffsetState.floatValue = 0f
                } else if (!isNavBarPinned && dy != 0f) {
                    bottomNavOffsetState.floatValue = if (isLandscapeNavigation) {
                        0f
                    } else {
                        hideNavBarOffset(bottomNavOffsetState.floatValue, dy, bottomNavHeightPx.toFloat())
                    }
                } else if (isNavBarPinned) {
                    bottomNavOffsetState.floatValue = 0f
                }
                return androidx.compose.ui.geometry.Offset.Zero
            }
        }
    }

    // Sits outside the top bar's connection so that it sees the delta first, see revealNavBarOffset.
    val navBarRevealConnection = remember(
        isNavBarPinned,
        isLandscapeNavigation,
        usePurePortraitBottomChrome,
        isLandscapeRailInteracting,
        bottomNavHeightPx,
        isSearchOverlayMounted,
        navigationSpaceId,
    ) {
        object : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
            override fun onPreScroll(available: androidx.compose.ui.geometry.Offset, source: androidx.compose.ui.input.nestedscroll.NestedScrollSource): androidx.compose.ui.geometry.Offset {
                if (
                    !usePurePortraitBottomChrome &&
                    !isNavBarPinned &&
                    !isLandscapeNavigation &&
                    !isSearchOverlayMounted &&
                    !isLandscapeRailInteracting
                ) {
                    bottomNavOffsetState.floatValue = revealNavBarOffset(bottomNavOffsetState.floatValue, available.y, bottomNavHeightPx.toFloat())
                }
                return androidx.compose.ui.geometry.Offset.Zero
            }
        }
    }

    val spaceSaveableStateHolder = rememberSaveableStateHolder()
    val restoredSpaceIds = remember { mutableStateMapOf<SpaceId, Boolean>() }
    val databaseRestoredSpaceIds = remember { mutableStateMapOf<SpaceId, Boolean>() }
    val rootRestoredSpaceIds = remember { mutableStateMapOf<SpaceId, Boolean>() }
    val isActiveSpaceRestored = restoredSpaceIds[navigationSpaceId] == true
    val isActiveDatabaseSessionApplied = databaseRestoredSpaceIds[navigationSpaceId] == true
    val isSpaceSessionEnabled by remember(spaceNavigationSessionUiState) {
        derivedStateOf { spaceNavigationSessionUiState.value.enabled }
    }
    val isActiveNavigationReady = !isSpaceSessionEnabled || isActiveSpaceRestored
    KototoroAppSpaceSessionEffects(
        onSpaceSessionChanged = onSpaceSessionChanged,
        spaceNavigationSessionState = spaceNavigationSessionUiState,
        spaceUiState = spaceUiState,
        spaceNavigationStates = spaceNavigationStates,
        navigationSpaceId = navigationSpaceId,
        initialTopLevel = initialTopLevel,
        restoreSavedSession = fixedStartupItem == null,
        restoredSpaceIds = restoredSpaceIds,
        databaseRestoredSpaceIds = databaseRestoredSpaceIds,
        rootRestoredSpaceIds = rootRestoredSpaceIds,
        spaceTransitionState = spaceTransitionState,
        isActiveNavigationReady = isActiveNavigationReady,
        isActiveSpaceRestored = isActiveSpaceRestored,
        isActiveDatabaseSessionApplied = isActiveDatabaseSessionApplied,
        mainNavState = mainNavState,
        spaceTransitionSuppressionTarget = spaceTransitionSuppressionTarget,
        onSpaceTransitionCovered = onSpaceTransitionCovered,
        onSpaceTransitionSuppressionConsumed = onSpaceTransitionSuppressionConsumed,
    )
    // For every way into Details: keeps the page below in place and the cover still until the new page is there.
    val onDetailsTransitionRequested = remember(chromeState) {
        {
            chromeState.setDetailsChromeTransitionPending(true)
            chromeState.setHeroTransitionPhase(HeroTransitionPhase.EnteringDetails)
            chromeState.setLastHeroTransitionStartedAtMs(heroTransitionTimestampMs())
        }
    }
    val topLevelNavigator: MainNavigator = remember(mainNavState, onDetailsTransitionRequested) {
        MainStateNavigator(
            mainNavState = mainNavState,
            onDetailsTransitionRequested = onDetailsTransitionRequested,
        )
    }
    fun navigateToBottomNavItem(itemId: Int) {
        val topLevelKey = topLevelKeyForBottomNavItem(itemId)
        if (mainNavState.selectedTopLevel != topLevelKey) {
            topLevelNavigator.openTopLevel(topLevelKey)
        }
    }
    val currentBottomNavNavigationState = rememberUpdatedState(activeNavigationState)
    val currentScrollToTopEvents = rememberUpdatedState(scrollToTopEvents)
    val bottomNavDispatcher = remember {
        { itemId: Int ->
            val navigationState = currentBottomNavNavigationState.value
            val topLevelKey = topLevelKeyForBottomNavItem(itemId)
            if (navigationState.mainNavState.selectedTopLevel != topLevelKey) {
                MainStateNavigator(
                    mainNavState = navigationState.mainNavState,
                ).openTopLevel(topLevelKey)
            }
        }
    }
    val bottomNavReselectionDispatcher = remember {
        { _: Int ->
            currentScrollToTopEvents.value.tryEmit(Unit)
            Unit
        }
    }
    val currentNavStack = mainNavState.currentStack()
    val currentNavTopEntry: org.skepsun.kototoro.main.ui.navigation3.MainNavKey? =
        currentNavStack.lastOrNull()
    val currentDestinationRoute = when (currentNavTopEntry) {
        is ContentListNavKey -> "content_list"
        is DetailsNavKey -> "details"
        is SearchNavKey -> "search"
        else -> AppRouteNames.MAIN_SHELL
    }
    val isSearchRoute = currentNavTopEntry is SearchNavKey
    val isDetailsRoute = currentNavTopEntry is DetailsNavKey
    val isContentListRoute = currentNavTopEntry is ContentListNavKey
    val isImmersiveRoute = isDetailsRoute || isContentListRoute
    val shouldShowChrome = !isSearchRoute && !isImmersiveRoute
    val isUnderTopLevel = shouldShowChrome ||
        (isDetailsRoute && currentNavStack.getOrNull(currentNavStack.lastIndex - 1) is TopLevelNavKey)
    val glassDetailsActive = glassMotion != null && (isDetailsRoute || glassScene != null)
    val directPushPending = rememberDirectDetailsPushPending(mainNavState, glassScene != null)
    val glassOriginChromeActive = glassMotion != null && !glassMotion.reduced && isUnderTopLevel &&
        (glassScene != null || directPushPending)
    val originChromePlacedState = remember(glassMotion, glassOriginChromeActive, directPushPending) {
        derivedStateOf {
            !glassOriginChromeActive || GlassDetailsMotion.shouldMountOriginChrome(
                revealMillis = glassMotion?.revealMillis?.value,
                directPushPending = directPushPending,
            )
        }
    }

    val mainShellBackdropOwnerKey = remember(navigationSpaceId) {
        "$MAIN_SHELL_BACKDROP_OWNER_PREFIX:${navigationSpaceId.value}"
    }

    val activeSpaceResumeItem = spaceResumeUiState.items[spaceUiState.activeSpaceId]
    val effectiveResumeContent = if (spaceUiState.switcherEnabled) {
        activeSpaceResumeItem?.content
    } else {
        lastReadContent
    }
    val effectiveResumeContentType = if (spaceUiState.switcherEnabled) {
        when (spaceUiState.spaces.firstOrNull { it.id == spaceUiState.activeSpaceId }?.kind) {
            SpaceKind.MANGA -> ContentType.MANGA
            SpaceKind.NOVEL -> ContentType.NOVEL
            SpaceKind.ANIME -> ContentType.VIDEO
            SpaceKind.ALL, null -> effectiveResumeContent?.source?.getContentType()
        }
    } else {
        effectiveResumeContent?.source?.getContentType()
    }
    val effectiveResumeAction = resolveMainResumeAction(
        contentType = effectiveResumeContentType,
        looksLikeVideoContent = effectiveResumeContent?.looksLikeLocalVideoContent() == true,
    )
    val effectiveResumeCoverModel = rememberMainResumeCoverRequest(effectiveResumeContent)
    val effectiveResumeEnabled = isMainFabEnabled && if (spaceUiState.switcherEnabled) {
        activeSpaceResumeItem?.canResume == true
    } else {
        isResumeEnabled
    }
    // The top bar's filter and ⋮ group joins the vertical bar only when the window is tall enough for it
    // next to the full-size controls; the inputs are settings and window size, so moving it cannot change them.
    val windowHeightPx = LocalWindowInfo.current.containerSize.height
    val tabletBarHeight = with(density) {
        (windowHeightPx - statusBarHeightPx - navigationBarHeightPx).toDp() - TabletVerticalBarEdgeGap * 2
    }
    val tabletBarItemCount = mainNavItems.limitMainNavigationItems().size
    val tabletBarFitsActions = isTabletVerticalBar && tabletVerticalBarFitsActions(
        availableHeight = tabletBarHeight,
        // Pure keeps its Search button where the full app has the space switcher.
        hasHeader = spaceUiState.switcherEnabled || EditionProfile.uiPolicy.useFourTabWithDetachedSearch,
        actionsHeight = interfaceStyleTokens.topBarButtonSize * 3 + 12.dp,
        hasAccessory = isMainFabEnabled,
        itemCount = tabletBarItemCount,
        showLabels = isTabletNavLabelsVisible,
    )
    val verticalBarActions = remember(tabletBarFitsActions, isTabletNavBarOnLeft) {
        if (tabletBarFitsActions) VerticalBarActionsHost(isBarOnLeft = isTabletNavBarOnLeft) else null
    }
    val effectiveResumeClick = if (spaceUiState.switcherEnabled) {
        { onSpaceResume(spaceUiState.activeSpaceId) }
    } else {
        onResumeClick
    }
    val currentTopLevelKey = if (shouldShowChrome) mainNavState.selectedTopLevel else null
    val currentTopBarOwnerKey = routeOwnerKeyForTopLevelKey(currentTopLevelKey)
    val chromeTopBarOwnerKey = currentTopBarOwnerKey ?: if (
        (isImmersiveRoute && isDetailsChromeTransitionPending) || glassOriginChromeActive
    ) {
        lastChromeTopBarOwnerKey
    } else {
        null
    }
    val chromeTopLevelKey = currentTopLevelKey ?: topLevelKeyForRouteOwnerKey(chromeTopBarOwnerKey)
    // A snapshot map notifies readers of every key. Pages register and leave on their own schedule, so derive the
    // current page's entry: another page's change must not re-run the shell.
    val contextualMenuActions by remember(chromeTopBarOwnerKey, navigationSpaceId) {
        derivedStateOf(referentialEqualityPolicy()) {
            chromeTopBarOwnerKey
                ?.let { routeContextualMenuActions[spaceScopedRouteKey(it, navigationSpaceId)] }
                .orEmpty()
        }
    }
    val shouldReserveChromeInsets = shouldShowChrome || (isImmersiveRoute && isDetailsChromeTransitionPending) ||
        (glassDetailsActive && heroTransitionPhase != HeroTransitionPhase.Idle)
    var isChromeVisible by rememberSaveable { mutableStateOf(shouldShowChrome && !isImmersiveRoute) }
    // TV: scrolling the page collapses the bar by translating it up and fading it out. Its focus targets stay
    // alive, so UP from the content can land on a pill that is off-screen: no ring, and CENTER still fires.
    // Track focus inside the chrome and keep the bar at its rest place while it holds focus.
    var isChromeFocused by remember { mutableStateOf(false) }
    var pendingChromeRestoreFromDetails by rememberSaveable {
        mutableStateOf(isImmersiveRoute && (!EditionProfile.isPure || isDetailsRoute))
    }
    val shouldHideChromeForEnteringDetails =
        isDetailsChromeTransitionPending && heroTransitionPhase == HeroTransitionPhase.EnteringDetails
    val shouldDelayChromeRestoreFromDetails =
        pendingChromeRestoreFromDetails && shouldShowChrome && !isImmersiveRoute
    LaunchedEffect(
        shouldShowChrome, isImmersiveRoute, isDetailsRoute, isDetailsChromeTransitionPending,
        glassDetailsActive, glassOriginChromeActive, glassScene, glassMotion?.phase,
    ) {
        fun clearChromeTransitionFlags(clearPendingRestore: Boolean = true) {
            if (clearPendingRestore) {
                pendingChromeRestoreFromDetails = false
            }
            chromeState.setDetailsChromeTransitionPending(false)
        }
        when {
            glassDetailsActive -> {
                // On pop the stack changes before the outgoing entry leaves composition.
                // Under staged reveal, keep top-bar alpha ready so originChromeAlpha drives
                // both bars continuously across open, seek, and Back without a disposal flash.
                isChromeVisible = glassOriginChromeActive
                pendingChromeRestoreFromDetails = false
                if (glassScene != null && heroTransitionPhase == HeroTransitionPhase.Idle) {
                    clearChromeTransitionFlags()
                    chromeState.setHeroTransitionPhase(HeroTransitionPhase.Idle)
                }
            }
            shouldHideChromeForEnteringDetails -> {
                isChromeVisible = false
                // Pure now has a real details return transition as well. Keep its
                // chrome restore pending even if the user backs out during entry.
                pendingChromeRestoreFromDetails = EditionProfile.isPure && isDetailsRoute
            }
            isImmersiveRoute -> {
                pendingChromeRestoreFromDetails = !EditionProfile.isPure || isDetailsRoute
                isChromeVisible = false
                if (!isDetailsChromeTransitionPending) {
                    return@LaunchedEffect
                }
                if (!EditionProfile.isPure || isDetailsRoute) {
                    delay(MainNavigationMotion.ChromeEnterExitDelayMillis)
                }
                chromeState.setDetailsChromeTransitionPending(false)
            }
            !shouldShowChrome -> {
                isChromeVisible = false
                clearChromeTransitionFlags()
            }
            shouldDelayChromeRestoreFromDetails -> {
                // Wait until the details pop animation settles before restoring the main chrome.
                restoreChromeAfterDetailsDelay(
                    setChromeVisible = { isChromeVisible = it },
                    clearChromeTransitionFlags = ::clearChromeTransitionFlags,
                )
            }
            else -> {
                isChromeVisible = true
                clearChromeTransitionFlags()
            }
        }
    }
    // The entering phase normally ends while details is open. When it has not (the hero protection never
    // reported its end) the route is back on a main page with "hide the chrome for entering details" still
    // true, and no later state change would ever show the top bar again.
    LaunchedEffect(isImmersiveRoute) {
        if (!isImmersiveRoute && requestedHeroPhase == HeroTransitionPhase.EnteringDetails) {
            chromeState.setHeroTransitionPhase(HeroTransitionPhase.Idle)
            chromeState.setDetailsChromeTransitionPending(false)
        }
    }
    val timedHeroInProgress by produceState(
        initialValue = false,
        isDetailsChromeTransitionPending,
        isImmersiveRoute,
        lastHeroTransitionStartedAtMs,
        glassDetailsActive,
        isDetailsRoute,
    ) {
        if (glassDetailsActive || (EditionProfile.isPure && !isDetailsRoute && !isDetailsChromeTransitionPending)) {
            value = false
            return@produceState
        }
        if (!isImmersiveRoute && !isDetailsChromeTransitionPending) {
            value = false
            return@produceState
        }
        if (lastHeroTransitionStartedAtMs == 0L) {
            value = isDetailsChromeTransitionPending
            return@produceState
        }
        value = isDetailsChromeTransitionPending || isImmersiveRoute
        val elapsed = heroTransitionTimestampMs() - lastHeroTransitionStartedAtMs
        if (elapsed < MainNavigationMotion.HeroProtectionMillis) {
            value = true
            delay(MainNavigationMotion.HeroProtectionMillis - elapsed)
        }
        value = false
    }
    val heroTransitionInProgress = if (glassDetailsActive) {
        heroTransitionPhase != HeroTransitionPhase.Idle
    } else timedHeroInProgress
    LaunchedEffect(heroTransitionInProgress) {
        if (!heroTransitionInProgress && heroTransitionPhase != HeroTransitionPhase.Idle) {
            chromeState.setHeroTransitionPhase(HeroTransitionPhase.Idle)
        }
    }
    val showBrowseSourceSettingsEntry = chromeTopLevelKey == ExploreNavKey || chromeTopLevelKey == DiscoverNavKey
    val displaySection = chromeTopLevelKey.displaySection()
    val gridSize = displaySection?.let { displayPrefs.sectionGridSizes.getValue(it) } ?: displayPrefs.gridSize
    val resolvedTopBarOverride = remember(chromeTopBarOwnerKey, navigationSpaceId) {
        derivedStateOf(referentialEqualityPolicy()) {
            chromeTopBarOwnerKey
                ?.let { routeTopBarOverrideStates[spaceScopedRouteKey(it, navigationSpaceId)] }
                ?: globalTopBarOverrideState
        }
    }
    val resolvedTopBarOverrideState = resolvedTopBarOverride.value
    val layeredTopBarOverrideState = resolvedTopBarOverrideState as? LayeredTopBarOverrideState
    val topTabsOverrideState = layeredTopBarOverrideState?.tabsState ?: (resolvedTopBarOverrideState as? CompactTabsTopBarOverrideState)
    val topSegmentedSwitcherState = layeredTopBarOverrideState?.segmentedSwitcherState
        ?: (resolvedTopBarOverrideState as? TopBarSegmentedSwitcherState)
    val topFilterRailOverrideState = layeredTopBarOverrideState?.filterRailState
    val effectiveTopBarOverrideState = if (layeredTopBarOverrideState != null) {
        layeredTopBarOverrideState.contextualOverrideState
    } else {
        resolvedTopBarOverrideState
    }
    val glassSelection = (effectiveTopBarOverrideState as? ContentSelectionTopBarOverrideState)
        ?.takeIf { it.glass != null }
    val selectionMotion = rememberGlassSelectionMotion(glassSelection, reducedMotion)
    val hasSelectionTopChrome =
        selectionMotion.toolbar != null || effectiveTopBarOverrideState is ExploreSourceSelectionTopBarState ||
            effectiveTopBarOverrideState is ContentSelectionTopBarOverrideState
    val shouldKeepTopBarPinned = layeredTopBarOverrideState?.keepTopBarPinned == true ||
        topSegmentedSwitcherState != null
    val shouldUseMaterialTopBarScroll = shouldShowChrome && !hasSelectionTopChrome && !shouldKeepTopBarPinned
    // The offset's owner catches up just after a page change. Read it only inside the derived values it gates, so
    // that catch-up re-runs the shell only when one of them really changes.
    val isChromeOffsetFromCurrentDestination = {
        offsetDestinationRoute == currentDestinationRoute && offsetDestinationOwnerKey == currentTopBarOwnerKey
    }
    val shouldRevealChromeForFocus = presentationConfig.isTv && isChromeFocused
    // Read the same space- and owner-scoped scroll state through push, seek, cancel and pop.
    val useOriginOffset = {
        glassOriginChromeActive && offsetDestinationOwnerKey == chromeTopBarOwnerKey &&
            offsetDestinationRoute == AppRouteNames.MAIN_SHELL
    }
    val canTopBarFollowList =
        !hasSelectionTopChrome && !shouldKeepTopBarPinned && !shouldRevealChromeForFocus
    val effectiveTopBarOffsetState = remember(
        chromeScrollState,
        currentDestinationRoute,
        currentTopBarOwnerKey,
        chromeTopBarOwnerKey,
        glassOriginChromeActive,
        shouldUseMaterialTopBarScroll,
        canTopBarFollowList,
    ) {
        derivedStateOf {
            val followsList = canTopBarFollowList &&
                (useOriginOffset() || (shouldUseMaterialTopBarScroll && isChromeOffsetFromCurrentDestination()))
            if (followsList) topAppBarState.heightOffset else 0f
        }
    }
    val effectiveTopBarOffset by effectiveTopBarOffsetState
    // Derived so composition subscribes to the destination-gated value, not to the raw offset:
    // while another destination owns the offset (transition in/out) the raw float is not read at
    // all, and consumers read this State lazily (deferred layout / effects) instead of at the root.
    val effectiveBottomNavOffsetState = remember(
        bottomNavOffsetState,
        usePurePortraitBottomChrome,
        currentDestinationRoute,
        currentTopBarOwnerKey,
        chromeTopBarOwnerKey,
        glassOriginChromeActive,
    ) {
        derivedStateOf {
            if (usePurePortraitBottomChrome) {
                0f
            } else if (isChromeOffsetFromCurrentDestination() || useOriginOffset()) {
                bottomNavOffsetState.floatValue
            } else {
                0f
            }
        }
    }
    val scrollAlpha by remember(chromeScrollState, effectiveTopBarOffsetState) {
        derivedStateOf {
            val maxCollapse = chromeScrollState.topBarHeightPx.intValue.toFloat()
            when {
                !isChromeVisible -> 0f
                maxCollapse <= 0f -> 1f
                else -> (1f + effectiveTopBarOffsetState.value / maxCollapse).coerceIn(0f, 1f)
            }
        }
    }
    val shouldKeepTabsExpandedWhenCollapsed = layeredTopBarOverrideState?.keepTabsExpandedWhenCollapsed == true
    val shouldKeepTabsVisible = shouldKeepTabsExpandedWhenCollapsed &&
        (!isDetailsChromeTransitionPending || glassOriginChromeActive) &&
        topTabsOverrideState != null &&
        isChromeVisible
    val effectiveChromeAlphaTarget = if (shouldKeepTabsVisible || shouldRevealChromeForFocus) {
        1f
    } else {
        scrollAlpha
    }
    val animatedChromeAlpha by animateFloatAsState(
        targetValue = effectiveChromeAlphaTarget,
        animationSpec = if (EditionProfile.isPure || suppressSpaceContentMotion || glassOriginChromeActive) {
            snap()
        } else {
            tween(durationMillis = MainNavigationMotion.ChromeAlphaMillis)
        },
        label = "chrome_alpha",
    )
    val chromeAlpha = if (EditionProfile.isPure || suppressSpaceContentMotion || glassOriginChromeActive) effectiveChromeAlphaTarget else animatedChromeAlpha
    val isHomeRoute = chromeTopLevelKey == HomeNavKey
    val isFavoritesRoute = chromeTopLevelKey == FavoritesNavKey
    val fallbackFavoritesSortOrders = if (isFavoritesRoute) ListSortOrder.FAVORITES.sortedByOrdinal() else emptyList()
    val sortOrders = layeredTopBarOverrideState?.sortOrders?.takeIf { it.isNotEmpty() } ?: fallbackFavoritesSortOrders
    val selectedSortOrder = layeredTopBarOverrideState?.selectedSortOrder ?: if (isFavoritesRoute) {
        globalFavoritesSortOrder
    } else {
        null
    }
    val onDisplaySortOrderSelected = layeredTopBarOverrideState?.onSortOrderSelected ?: { order: ListSortOrder ->
        if (isFavoritesRoute) {
            appSettings.allFavoritesSortOrder = order
        }
    }
    val displayOptionsExtraContent: (@Composable (() -> Unit) -> Unit)? = if (chromeTopLevelKey == FeedNavKey) {
        { dismiss ->
            FeedDisplayOptionsContent(
                feedLimit = feedLimit,
                onFeedLimitChanged = { appSettings.feedLimit = it },
                onClearFeed = layeredTopBarOverrideState?.onClearFeed?.let { clear ->
                    { dismiss(); clear() }
                },
            )
        }
    } else if (chromeTopLevelKey == ExploreNavKey) {
        { _ -> org.skepsun.kototoro.explore.ui.compose.ExploreSourceRowsOption() }
    } else {
        null
    }


    val minTopBarHeightPx = statusBarHeightPx + with(density) { interfaceStyleTokens.mainTopBarHeight.roundToPx() }
    val reservedTopBarHeightPx by remember(chromeScrollState, minTopBarHeightPx) {
        derivedStateOf { maxOf(chromeScrollState.topBarHeightPx.intValue, minTopBarHeightPx) }
    }
    val keepExistingTopInsetFloor = isNavBarPinned || isLandscapeNavigation ||
        presentationConfig.isTv || shouldKeepTabsVisible
    val listTopInsetPx = resolveMainTopInsetPx(
        reservedHeightPx = reservedTopBarHeightPx,
        statusBarHeightPx = statusBarHeightPx,
        offsetPx = if (selectionMotion.toolbar != null) topAppBarState.heightOffset else effectiveTopBarOffset,
        keepExistingFloor = keepExistingTopInsetFloor,
    )
    val contentTopInsetPx = if (shouldReserveChromeInsets) listTopInsetPx else 0
    val layoutDirection = LocalLayoutDirection.current
    val displayCutoutPadding = WindowInsets.displayCutout.asPaddingValues()
    val displayCutoutStartDp = displayCutoutPadding.calculateStartPadding(layoutDirection)
    val displayCutoutEndDp = displayCutoutPadding.calculateEndPadding(layoutDirection)
    val extraPinnedBottomInsetPx = with(density) {
        if (isNavBarPinned && !isFloating) 12.dp.roundToPx() else 0
    }
    // Gated on whole pixels: the bar offset moves by sub-pixel fractions every frame while the
    // content inset below only ever uses the integer value, so the root must not read the float.
    val visibleBottomNavInsetPx by remember(
        effectiveBottomNavOffsetState,
        bottomNavHeightPx,
        extraPinnedBottomInsetPx,
    ) {
        derivedStateOf {
            (bottomNavHeightPx - effectiveBottomNavOffsetState.value).coerceAtLeast(0f).toInt() +
                extraPinnedBottomInsetPx
        }
    }
    val listBottomInsetPx = if (isLandscapeNavigation) {
        navigationBarHeightPx
    } else {
        maxOf(visibleBottomNavInsetPx, navigationBarHeightPx)
    }
    val contentBottomInsetPx = if (shouldReserveChromeInsets) listBottomInsetPx else 0
    val visibleStartInsetDp = with(density) {
        if (isLandscapeNavigation) {
            bottomNavHeightPx.toFloat().toDp()
        } else {
            0.dp
        }
    }

    val mainSpaceSwitcherFabBoundsState = remember {
        mutableStateOf<androidx.compose.ui.geometry.Rect?>(null)
    }
    val mainSpaceSwitcherFabBounds by mainSpaceSwitcherFabBoundsState
    KototoroAppChromeEffects(
        mainSpaceSwitcherFabBoundsState = mainSpaceSwitcherFabBoundsState,
        chromeState = chromeState,
        chromeScrollState = chromeScrollState,
        shouldShowChrome = shouldShowChrome,
        isImmersiveRoute = isImmersiveRoute,
        isDetailsRoute = isDetailsRoute,
        isContentListRoute = isContentListRoute,
        isSearchRoute = isSearchRoute,
        currentDestinationRoute = currentDestinationRoute,
        currentTopBarOwnerKey = currentTopBarOwnerKey,
        currentTopLevelKey = currentTopLevelKey,
        shouldUseMaterialTopBarScroll = shouldUseMaterialTopBarScroll,
        preserveListOffset = selectionMotion.toolbar != null ||
            glassMotion != null && !glassMotion.reduced && currentNavStack.getOrNull(1) is DetailsNavKey,
        isChromeOffsetFromCurrentDestination = isChromeOffsetFromCurrentDestination,
        navigationSpaceId = navigationSpaceId,
        isLandscapeNavigation = isLandscapeNavigation,
        mainNavState = mainNavState,
        isActiveSpaceRestored = isActiveSpaceRestored,
        contentTopInsetPx = contentTopInsetPx,
        contentBottomInsetPx = contentBottomInsetPx,
        effectiveTopBarOffset = effectiveTopBarOffset,
        effectiveBottomNavOffset = { effectiveBottomNavOffsetState.value },
        onNavDestinationChanged = onNavDestinationChanged,
        onContentInsetsChanged = onContentInsetsChanged,
    )

    KototoroTheme(cornerRadius = cornerRadius) {
        val uiPolicy = LocalUiEditionPolicy.current
        val isPureCoverAdaptiveTintEnabled by appSettings.observeAsState(
            AppSettings.KEY_PURE_COVER_ADAPTIVE_TINT,
        ) { isPureCoverAdaptiveTintEnabled }
        var browseHeroCoverColor by remember(navigationSpaceId) {
            mutableStateOf<androidx.compose.ui.graphics.Color?>(null)
        }
        val onBrowseHeroCoverColorChanged = remember(navigationSpaceId) {
            { color: androidx.compose.ui.graphics.Color? ->
                if (browseHeroCoverColor != color) {
                    browseHeroCoverColor = color
                }
            }
        }
        val isPureBrowseHeroThemeActive = shouldApplyPureBrowseHeroTheme(
            isPureEdition = uiPolicy.isPureEdition,
            isCoverAdaptiveTintEnabled = isPureCoverAdaptiveTintEnabled,
            isExploreRoute = currentTopLevelKey == ExploreNavKey,
            hasCoverColor = browseHeroCoverColor != null,
        )
        PureBrowseAdaptiveChromeTheme(
            enabled = uiPolicy.isPureEdition,
            active = isPureBrowseHeroThemeActive,
            coverColor = browseHeroCoverColor,
            onHeroCoverColorChanged = onBrowseHeroCoverColorChanged,
        ) {
        val pureToasterState = rememberToasterState()
        val isIosStyle = LocalInterfaceStyle.current == InterfaceStyle.IOS
        val isReducedMotion = reducedMotion
        val isLandscapeOrientation = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val useIosFloatingContinueBar = !uiPolicy.useSplitButtonContinueBar && shouldUseIosFloatingContinueBar(
            isIosStyle = isIosStyle,
            isNavFloating = isFloating,
            isLayeredSurface = isLayeredSurface,
            isLandscapeNavigation = isLandscapeNavigation,
            isTvPresentation = presentationConfig.isTv,
            isResumeEnabled = effectiveResumeEnabled,
            hasResumeContent = effectiveResumeContent != null,
            isLandscapeOrientation = isLandscapeOrientation,
        )
        val usePureBottomChromeCollapse = uiPolicy.useFourTabWithDetachedSearch &&
            !isLandscapeNavigation &&
            !presentationConfig.isTv
        val usePureSplitContinueBar = uiPolicy.useSplitButtonContinueBar &&
            !isLandscapeNavigation &&
            !presentationConfig.isTv &&
            effectiveResumeEnabled &&
            effectiveResumeContent != null &&
            currentTopLevelKey != SettingsNavKey
        val useScrollCollapsingContinueBar = useIosFloatingContinueBar || usePureBottomChromeCollapse
        val expandedContinueBarHeightDp = resolveExpandedContinueBarHeightDp(
            titleLineHeightDp = with(density) { MaterialTheme.typography.titleSmall.lineHeight.toDp() },
            subtitleLineHeightDp = with(density) { MaterialTheme.typography.labelMedium.lineHeight.toDp() },
        )
        val expandedContinueBarHeightPx = with(density) { expandedContinueBarHeightDp.toPx() }
        val expandedContinueBarGapPx = with(density) { FloatingContinueBarMetrics.BarNavGap.toPx() }
        val continueBarCollapseController = rememberContinueBarCollapseController(
            reducedMotion = isReducedMotion,
            key = navigationSpaceId,
        )
        val pureBottomChromeCollapseController = rememberPureBottomChromeCollapseController(
            reducedMotion = isReducedMotion,
            key = navigationSpaceId,
        )
        val continuePreview = remember { ContinuePreviewState() }
        // One instance each, so a shell recomposition cannot redraw the button.
        val continuePreviewButtonAnchor = remember(continuePreview) {
            Modifier.continuePreviewAnchor(continuePreview, ContinuePreviewOrigin.ROUND_BUTTON)
        }
        val continuePreviewBarAnchor = remember(continuePreview, continueBarCollapseController) {
            Modifier.continuePreviewAnchor(continuePreview, ContinuePreviewOrigin.FLOATING_BAR) {
                continueBarCollapseController.progress
            }
        }
        val continuePreviewHandoffCover: @Composable () -> Unit = remember(continuePreview) {
            { ContinuePreviewHandoffCover(continuePreview) }
        }
        var hasObservedTopLevelTab by remember(navigationSpaceId) { mutableStateOf(false) }
        LaunchedEffect(navigationSpaceId, mainNavState.selectedTopLevel) {
            val confirmAtTop = !hasObservedTopLevelTab
            hasObservedTopLevelTab = true
            continueBarCollapseController.animateToExpanded(
                immediate = suppressSpaceContentMotion,
                confirmAtTop = confirmAtTop,
            )
            pureBottomChromeCollapseController.expand(immediate = suppressSpaceContentMotion)
        }
        LaunchedEffect(scrollToTopEvents, continueBarCollapseController, pureBottomChromeCollapseController) {
            scrollToTopEvents.collect {
                continueBarCollapseController.animateToExpanded(confirmAtTop = true)
                pureBottomChromeCollapseController.expand()
            }
        }
        LaunchedEffect(
            isSearchOverlayMounted,
            selectionMotion.active,
            continueBarCollapseController,
            pureBottomChromeCollapseController,
        ) {
            if (isSearchOverlayMounted || selectionMotion.active) {
                continueBarCollapseController.snapToExpanded(confirmAtTop = false)
                pureBottomChromeCollapseController.expand()
            }
        }
        LaunchedEffect(useScrollCollapsingContinueBar, continueBarCollapseController, pureBottomChromeCollapseController) {
            if (!useScrollCollapsingContinueBar) {
                continueBarCollapseController.snapToExpanded(confirmAtTop = true)
            }
            pureBottomChromeCollapseController.expand(immediate = true)
        }
        val continueBarNestedScrollConnection = remember(
            useIosFloatingContinueBar,
            usePureBottomChromeCollapse,
            shouldShowChrome,
            isNavBarPinned,
            isSearchOverlayMounted,
            isLandscapeRailInteracting,
            continueBarCollapseController,
            pureBottomChromeCollapseController,
            topAppBarState,
            bottomNavOffsetState,
            mainNavState.selectedTopLevel,
        ) {
            var lastObservedTopBarOffset = topAppBarState.heightOffset
            object : NestedScrollConnection {
                override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                    val currentTopBarOffset = topAppBarState.heightOffset
                    val topBarDeltaY = currentTopBarOffset - lastObservedTopBarOffset
                    lastObservedTopBarOffset = currentTopBarOffset
                    if (
                        !shouldShowChrome ||
                        isSearchOverlayMounted ||
                        isLandscapeRailInteracting ||
                        topBarDeltaY == 0f
                    ) {
                        return Offset.Zero
                    }
                    if (useIosFloatingContinueBar) {
                        val bottomNavHidden = !isNavBarPinned && bottomNavOffsetState.floatValue > 1f
                        if (topBarDeltaY < 0f || !bottomNavHidden) {
                            continueBarCollapseController.onScrollDelta(topBarDeltaY)
                        }
                    }
                    // For Pure, `scrollContentWhileRevealingTopBar` leaves upward scroll intact
                    // for the list (`onPostScroll`), while downward scroll consumed by the top bar
                    // is removed from the list — so capture downward top-bar deltas here at the
                    // chrome level (even when no resume item exists).
                    if (usePureBottomChromeCollapse && topBarDeltaY < 0f) {
                        pureBottomChromeCollapseController.onScrollDelta(topBarDeltaY)
                    }
                    return Offset.Zero
                }

                override fun onPostScroll(
                    consumed: Offset,
                    available: Offset,
                    source: NestedScrollSource,
                ): Offset {
                    if (
                        !shouldShowChrome ||
                        isSearchOverlayMounted ||
                        isLandscapeRailInteracting
                    ) {
                        return Offset.Zero
                    }
                    val dy = consumed.y
                    if (useIosFloatingContinueBar) {
                        val bottomNavHidden = !isNavBarPinned && bottomNavOffsetState.floatValue > 1f
                        if (dy != 0f) {
                            if (dy < 0f || !bottomNavHidden) {
                                continueBarCollapseController.onScrollDelta(dy)
                            }
                        } else if (
                            source == NestedScrollSource.UserInput &&
                            available.y > 0f &&
                            !bottomNavHidden
                        ) {
                            // Pulling deliberately past the top of the list re-expands a collapsed bar.
                            continueBarCollapseController.onTopOverscroll(available.y)
                        }
                    }
                    if (usePureBottomChromeCollapse) {
                        val reachedTop = available.y > 0f
                        if (dy != 0f || reachedTop) {
                            pureBottomChromeCollapseController.onScrollDelta(
                                deltaY = dy,
                                reachedTop = reachedTop,
                            )
                        }
                    }
                    return Offset.Zero
                }

                override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                    if (
                        shouldShowChrome &&
                        !isSearchOverlayMounted &&
                        !isLandscapeRailInteracting
                    ) {
                        val totalVelocityY = consumed.y + available.y
                        if (useIosFloatingContinueBar) {
                            continueBarCollapseController.onScrollEnded(totalVelocityY)
                        }
                        if (usePureBottomChromeCollapse) {
                            pureBottomChromeCollapseController.onScrollFling(
                                velocityY = totalVelocityY,
                                reachedTop = available.y > 0f,
                            )
                        }
                    }
                    return Velocity.Zero
                }
            }
        }
        // Predictive Back measures the previous entry before the details transition
        // reports its new target. A zero-inset first measure shifts the flying cover by
        // the full toolbar or continue-bar height on the next frame. Only the list uses this padding.
        val reserveListInsets = shouldReserveChromeInsets || glassDetailsActive
        // A short list may reach its end before the scroll threshold can collapse the bar.
        // Reserve its expanded footprint for the whole morph; only hiding the nav releases it.
        val accessoryInsetPx = when {
            useIosFloatingContinueBar && reserveListInsets -> resolveContinueBarOverlayClearancePx(
                collapseProgress = 0f,
                expandedBarHeightPx = expandedContinueBarHeightPx,
                barNavGapPx = expandedContinueBarGapPx,
                bottomNavOffsetPx = (bottomNavHeightPx - visibleBottomNavInsetPx).toFloat(),
                bottomNavHeightPx = bottomNavHeightPx.toFloat(),
            ).roundToInt()
            usePureSplitContinueBar && reserveListInsets -> with(density) { 80.dp.roundToPx() }
            else -> 0
        }
        val pureBottomChromeExtraInsetPx = if (uiPolicy.useFourTabWithDetachedSearch && !isLandscapeNavigation && reserveListInsets) {
            with(density) { (24.dp).roundToPx() } + navigationBarHeightPx
        } else {
            0
        }
        val contentPadding = remember(
            reserveListInsets,
            listTopInsetPx,
            listBottomInsetPx,
            accessoryInsetPx,
            pureBottomChromeExtraInsetPx,
            density,
        ) {
            with(density) {
                androidx.compose.foundation.layout.PaddingValues(
                    top = if (reserveListInsets) listTopInsetPx.toDp() else 0.dp,
                    bottom = if (reserveListInsets) {
                        (listBottomInsetPx + accessoryInsetPx + pureBottomChromeExtraInsetPx).toDp()
                    } else {
                        0.dp
                    },
                )
            }
        }
        val liquidGlassBackdropHost = remember { LiquidGlassBackdropHost() }
        val rootGlassMenuHost = remember { RootGlassMenuHost() }
        val expectedLiquidGlassOwnerKey = mainShellBackdropOwnerKey
        val activeLiquidGlassBackdrop = liquidGlassBackdropHost.backdropFor(expectedLiquidGlassOwnerKey)
        val glassPrefs = rememberGlassPrefs(appSettings)
        val railAnimationFactor = rememberRailAnimationFactor(appSettings)
        val motionStyle = LocalMotionStyle.current
        val surfaceStyle = LocalSurfaceStyle.current
        // Content-overlap under the floating top chrome (0f at the top, 1f once the list has
        // scrolled at least one top-bar-height). Deliberately position-derived (never velocity),
        // smoothed with a short tween (Material: snappy, iOS: slightly longer).
        // Derived from the raw offset: the offset itself changes on every scroll pixel while this
        // value saturates at 0/1, so reading it directly re-ran the whole chrome scope each frame.
        val rawChromeScrollOverlap by remember(chromeScrollState) {
            derivedStateOf {
                if (topBarHeightPx > 0) {
                    (-chromeScrollState.totalContentScrollOffset.floatValue / topBarHeightPx.toFloat())
                        .coerceIn(0f, 1f)
                } else {
                    0f
                }
            }
        }
        val overlapTweenMillis = if (motionStyle == MotionStyle.IOS) 240 else 120
        val chromeScrollOverlap by animateFloatAsState(
            targetValue = rawChromeScrollOverlap,
            animationSpec = tween(durationMillis = overlapTweenMillis),
            label = "chrome_scroll_overlap",
        )
        val isScrollbarActive = remember { mutableStateOf(false) }
        // The top bar is an overlay sibling of the page content, so DOWN on a chrome stop cannot reach
        // the page on its own. The visible page publishes its first stop here and the bar links to it.
        val contentFocusAnchor = remember { MainContentFocusAnchor() }
        val topBarShowsActiveLibraryQuery = topBarStyle == TopBarStyle.EXPANDED_SEARCH &&
            !(isFavoritesRoute && favoritesTabsPosition == FavoritesTabsPosition.INLINE_RAIL) &&
            (topSegmentedSwitcherState == null ||
                segmentedSwitcherPlacement(topSegmentedSwitcherState, topBarStyle) != SegmentedSwitcherPlacement.IN_BAR)
        val selectionFeedback = rememberSelectionFeedback()
        val selectionRail = if (isTabletVerticalBar) {
            SelectionRail(isTabletNavBarOnLeft, visibleStartInsetDp.takeIf { it >= 60.dp } ?: 76.dp).fittingWindow()
        } else null
        CompositionLocalProvider(
            LocalPureToaster provides if (uiPolicy.isPureEdition) pureToasterState else null,
            LocalSelectionRail provides selectionRail,
            LocalSelectionOverlay provides remember { SelectionOverlayState() },
            LocalSelectionFeedback provides selectionFeedback,
            LocalLiquidGlassBackdrop provides activeLiquidGlassBackdrop,
            LocalLiquidGlassLayerBackdrop provides activeLiquidGlassBackdrop,
            LocalLiquidGlassBackdropHost provides liquidGlassBackdropHost,
            LocalRootGlassMenuHost provides rootGlassMenuHost,
            LocalGlassPrefs provides glassPrefs,
            LocalRailAnimationFactor provides railAnimationFactor,
            LocalChromeScrollOverlap provides chromeScrollOverlap,
            LocalScrollbarActive provides isScrollbarActive,
            LocalMainContentFocusAnchor provides contentFocusAnchor,
            LocalTopBarShowsActiveLibraryQuery provides topBarShowsActiveLibraryQuery,
        ) {
            val immersiveStrength = ((LocalGlassPrefs.current?.immersiveStrengthPercent ?: 65).coerceIn(0, 100)) / 100f
            val immersiveBaseColor = MaterialTheme.colorScheme.surface.copy(alpha = 1f)
            // End at the page's content inset so in-content filter chips stay clear at rest.
            val topImmersiveHeight = with(density) {
                contentTopInsetPx.coerceAtLeast(statusBarHeightPx).toDp()
            }
            val bottomImmersiveHeight = with(density) {
                (
                    (navigationBarHeightPx / 2) +
                        if (!isLandscapeNavigation && shouldShowChrome) bottomNavHeightPx else 0
                    )
                    .coerceAtLeast(if (!isLandscapeNavigation && shouldShowChrome) bottomNavHeightPx else navigationBarHeightPx / 2)
                    .toDp()
            }
            val spaceSwitcherFabSize = 56.dp
            val spaceSwitcherFabBaseBottom = WindowInsets.safeDrawing
                .asPaddingValues()
                .calculateBottomPadding() + spaceSwitcherFabMargin
            val rootBounds = rootContentBounds
            val mainAnchorBounds = mainSpaceSwitcherFabBounds
            val shouldAnchorSpaceSwitcherFabToMainChrome = shouldShowChrome && !isLandscapeNavigation
            val spaceSwitcherFabTargetOffset = rootBounds?.let { bounds ->
                if (shouldAnchorSpaceSwitcherFabToMainChrome && mainAnchorBounds != null) {
                    val anchorBounds = mainAnchorBounds
                    androidx.compose.ui.unit.IntOffset(
                        x = (anchorBounds.left - bounds.left).roundToInt(),
                        y = (anchorBounds.top - bounds.top).roundToInt(),
                    )
                } else {
                    val detailsLift = if (isDetailsRoute && !isLandscapeNavigation) {
                        (detailsBottomObstruction + spaceSwitcherFabControlGap - spaceSwitcherFabBaseBottom)
                            .coerceAtLeast(0.dp)
                    } else {
                        0.dp
                    }
                    androidx.compose.ui.unit.IntOffset(
                        x = (bounds.width - with(density) {
                            displayCutoutEndDp.roundToPx() +
                                (if (isDetailsRoute) {
                                    CompactTopBarHorizontalPadding
                                } else {
                                    spaceSwitcherFabMargin
                                }).roundToPx() +
                                spaceSwitcherFabSize.roundToPx()
                        }).roundToInt(),
                        y = (bounds.height - with(density) {
                            spaceSwitcherFabBaseBottom.roundToPx() +
                                detailsLift.roundToPx() +
                                spaceSwitcherFabSize.roundToPx()
                        }).roundToInt(),
                    )
                }
            }
            var lastValidSpaceSwitcherFabTarget by remember { mutableStateOf<androidx.compose.ui.unit.IntOffset?>(null) }
            LaunchedEffect(spaceSwitcherFabTargetOffset) {
                if (spaceSwitcherFabTargetOffset != null) {
                    lastValidSpaceSwitcherFabTarget = spaceSwitcherFabTargetOffset
                }
            }
            val mainShellChrome: @Composable BoxScope.() -> Unit = {
                val shouldMountMainShellChrome = when {
                    glassMotion != null && !glassMotion.reduced && glassDetailsActive -> glassOriginChromeActive
                    // Pure's bottom bar snaps instead of using chromeAlpha. Keep it off the
                    // outgoing Details dock until the details return has settled.
                    uiPolicy.isPureEdition && shouldDelayChromeRestoreFromDetails -> false
                    else -> shouldShowChrome || isChromeVisible || chromeAlpha > 0f
                }
                if (shouldMountMainShellChrome) {
                    OriginChromeVisibilityHost(
                        isVisible = { originChromePlacedState.value },
                        modifier = Modifier.fillMaxSize(),
                    ) {
                    if (!isImmersiveRoute) {
                        val glassPrefs = LocalGlassPrefs.current
                        val isTopImmersiveEdge = glassPrefs?.isTopImmersiveEdgeEnabled ?: true
                        val isBottomImmersiveEdge = glassPrefs?.isBottomImmersiveEdgeEnabled ?: false
                        val edgeBackdrop = LocalImmersiveEdgeBackdrop.current
                        val edgeBlurRadius = if (edgeBackdrop != null) immersiveEdgeBlurRadius() else 0.dp
                        val isEdgeBlurred = edgeBlurRadius > 0.dp
                        val edgeTintScale = if (isEdgeBlurred) ImmersiveEdgeBlurTintScale else 1f
                        val topEdgeHeight = topImmersiveHeight
                        // The progressive blur already softens the band's content side; only the plain tint needs the
                        // extra feather to fade out above the bar.
                        val bottomEdgeHeight = if (isEdgeBlurred) {
                            bottomImmersiveHeight
                        } else {
                            bottomImmersiveHeight + ImmersiveEdgeFeatherExtension
                        }
                        // iOS keeps the top edge at alpha 0 until content slides under the chrome; skip the blur
                        // pass entirely there rather than rendering it transparent.
                        val isTopEdgeShown = surfaceStyle != SurfaceStyle.BACKDROP || chromeScrollOverlap > 0f
                        // Animate the radius, not the copy's opacity, so sharp text never bleeds through the blur.
                        val topEdgeBlurRadius = edgeBlurRadius * if (surfaceStyle == SurfaceStyle.BACKDROP) {
                            chromeScrollOverlap * chromeAlpha
                        } else {
                            chromeAlpha
                        }
                        if (!glassOriginChromeActive && edgeBackdrop != null && topEdgeBlurRadius > 0.dp && isTopImmersiveEdge && isTopEdgeShown) {
                            ImmersiveEdgeBlur(
                                backdrop = edgeBackdrop,
                                edge = ImmersiveEdge.TOP,
                                height = topEdgeHeight,
                                radius = topEdgeBlurRadius,
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .fillMaxWidth(),
                            )
                        }
                        if (!glassOriginChromeActive && edgeBackdrop != null && isEdgeBlurred && isBottomImmersiveEdge) {
                            ImmersiveEdgeBlur(
                                backdrop = edgeBackdrop,
                                edge = ImmersiveEdge.BOTTOM,
                                height = bottomEdgeHeight,
                                radius = edgeBlurRadius,
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .fillMaxWidth(),
                            )
                        }
                        if (isTopImmersiveEdge) {
                            ImmersiveEdgeGradient(
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .fillMaxWidth()
                                    .graphicsLayer {
                                        compositingStrategy = CompositingStrategy.ModulateAlpha
                                        val originAlpha = if (glassOriginChromeActive) {
                                            GlassDetailsMotion.originChromeAlpha(glassMotion?.revealMillis?.value ?: 0f)
                                        } else {
                                            1f
                                        }
                                        val contentScrollAlpha = if (topBarHeightPx > 0) {
                                            (-chromeScrollState.totalContentScrollOffset.floatValue / topBarHeightPx.toFloat())
                                                .coerceIn(0f, 1f)
                                        } else {
                                            0f
                                        }
                                        alpha = originAlpha * if (surfaceStyle == SurfaceStyle.BACKDROP) {
                                            // iOS: the edge fade is overlap-driven (0 at the top, 1 once
                                            // content passes under the floating chrome), gated by chrome
                                            // visibility. Never velocity-driven.
                                            chromeScrollOverlap * chromeAlpha
                                        } else {
                                            resolveTopImmersiveAlpha(
                                                contentScrollAlpha = contentScrollAlpha,
                                                chromeAlpha = chromeAlpha,
                                            )
                                        }
                                    },
                                height = if (uiPolicy.isPureEdition) {
                                    topEdgeHeight + ImmersiveEdgeFeatherExtension
                                } else {
                                    topEdgeHeight
                                },
                                color = if (uiPolicy.isPureEdition) {
                                    // Pure: zero-blur transparent top bar with a smooth GPU-cheap
                                    // vertical surface gradient that intensifies gently as cards
                                    // scroll underneath.
                                    immersiveBaseColor.copy(
                                        alpha = resolvePureTopImmersiveScrimAlpha(chromeScrollOverlap),
                                    )
                                } else if (surfaceStyle == SurfaceStyle.BACKDROP) {
                                    // iOS: backdrop strength ramps 0.65 → 1.0 and the scrim lifts
                                    // 0.02 → 0.08 as overlap grows under the floating chrome.
                                    val overlap = chromeScrollOverlap
                                    val backdropStrength = immersiveStrength * lerpFloat(0.65f, 1f, overlap)
                                    val scrimLift = lerpFloat(0.02f, 0.08f, overlap)
                                    immersiveBaseColor.copy(
                                        alpha = (lerpFloat(0.72f, 0.98f, backdropStrength) + scrimLift)
                                            .coerceIn(0f, 1f) * edgeTintScale,
                                    )
                                } else {
                                    // Material: stable tonal surface — strength and scrim stay put,
                                    // only whole-gradient alpha responds with the short chrome tween.
                                    immersiveBaseColor.copy(
                                        alpha = lerpFloat(0.72f, 0.98f, immersiveStrength) * edgeTintScale,
                                    )
                                },
                                edge = ImmersiveEdge.TOP,
                            )
                        }

                        if (isBottomImmersiveEdge) {
                            ImmersiveEdgeGradient(
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .fillMaxWidth()
                                    .then(
                                        if (glassOriginChromeActive) {
                                            Modifier.graphicsLayer {
                                                compositingStrategy = CompositingStrategy.ModulateAlpha
                                                alpha = GlassDetailsMotion.originChromeAlpha(glassMotion?.revealMillis?.value ?: 0f)
                                            }
                                        } else {
                                            Modifier
                                        },
                                    ),
                                height = bottomEdgeHeight,
                                color = immersiveBaseColor.copy(
                                    alpha = lerpFloat(0.60f, 0.90f, immersiveStrength) * edgeTintScale,
                                ),
                                edge = ImmersiveEdge.BOTTOM,
                            )
                        }
                    }

                    val searchOverlayFadeProvider: () -> Float = remember(searchOverlayProgressState) {
                        { computeTopChromeSearchFade(searchOverlayProgressState.value) }
                    }
                    if (shouldShowChrome && !isImmersiveRoute) {
                        TopChromeGlow(
                            route = chromeTopLevelKey,
                            height = topImmersiveHeight + 136.dp,
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .fillMaxWidth()
                                .graphicsLayer {
                                    compositingStrategy = CompositingStrategy.ModulateAlpha
                                    val originAlpha = if (glassOriginChromeActive) {
                                        GlassDetailsMotion.originChromeAlpha(glassMotion?.revealMillis?.value ?: 0f)
                                    } else {
                                        1f
                                    }
                                    alpha = chromeAlpha * originAlpha * searchOverlayFadeProvider()
                                },
                        )
                    }

                        val displayedTopBarQuery = if (selectedLibrarySearchScope != null && activeLibraryQuery.isNotEmpty()) {
                            activeLibraryQuery
                        } else {
                            query
                        }
                        val hidePureTopBarActions = shouldHidePureTopBarActions(
                            key = chromeTopLevelKey,
                            isPureEdition = uiPolicy.isPureEdition,
                        )
                        val displayOptionsCapabilities = resolveTopBarDisplayOptionsCapabilities(
                            key = chromeTopLevelKey,
                            isPureEdition = uiPolicy.isPureEdition,
                        )
                        val visibleSourceTagEntries = if (uiPolicy.isPureEdition) {
                            sourceTagEntries.filter { it in SourceTag.pureQuickFilterEntries }
                        } else {
                            sourceTagEntries
                        }
                        val visibleEnabledSourceTags = if (uiPolicy.isPureEdition) {
                            enabledSourceTags.filterTo(linkedSetOf()) { it in SourceTag.pureQuickFilterEntries }
                        } else {
                            enabledSourceTags
                        }
                        val leadingPickerState = layeredTopBarOverrideState?.leadingPickerState
                        MainTopChrome(
                        effectiveTopBarOverrideState = effectiveTopBarOverrideState,
                        selectionMotion = selectionMotion,
                        isLandscapeNavigation = isLandscapeNavigation,
                        isLayeredSurface = isLayeredSurface,
                        chromeSharedTransitionScope = chromeSharedTransitionScope,
                        heroTransitionInProgress = heroTransitionInProgress,
                        isDetailsChromeTransitionPending = isDetailsChromeTransitionPending,
                        visibleStartInsetDp = visibleStartInsetDp,
                        navigationInsetEdge = navigationInsetEdge,
                        verticalBarActions = verticalBarActions,
                        effectiveTopBarOffset = effectiveTopBarOffset,
                        autoHidden = !isNavBarPinned && !isLandscapeNavigation && !presentationConfig.isTv &&
                            !shouldKeepTabsVisible &&
                            isMainTopChromeOffscreen(effectiveTopBarOffset, topBarHeightPx),
                        chromeAlpha = chromeAlpha,
                        glassOriginChromeActive = glassOriginChromeActive,
                        searchOverlayFadeProvider = searchOverlayFadeProvider,
                        onChromeFocusChanged = { focused -> isChromeFocused = focused },
                        onTopBarHeightMeasured = { newHeight ->
                            if (selectionMotion.toolbar == null && topBarHeightPx != newHeight) {
                                topBarHeightPx = newHeight
                                onTopBarHeightChanged(newHeight)
                            }
                        },
                        query = displayedTopBarQuery,
                        titleRes = chromeTopLevelKey.titleRes(),
                        subtitleText = when {
                            isHomeRoute && spaceUiState.switcherEnabled -> spaceUiState.spaces.firstOrNull { it.id == navigationSpaceId }?.title?.takeIf { it.isNotBlank() }
                            else -> null
                        },
                        onSearchClick = {
                            chromeState.setSearchOverlayInitialExtensionRequest(null)
                            // Always record the previous global query for dismiss rollback so
                            // cancelling a Favourites/History search never leaks the page filter
                            // into Home's global search bar.
                            chromeState.setSearchOverlayInitialQuery(query)
                            if (selectedLibrarySearchScope != null && activeLibraryQuery.isNotEmpty()) {
                                onQueryChanged(activeLibraryQuery)
                            }
                            chromeState.setSearchOverlayQueryCommitted(false)
                            chromeState.setSearchOverlayMounted(true)
                            chromeState.setSearchOverlayVisible(true)
                        },
                        onClearSearchQuery = if (selectedLibrarySearchScope != null && activeLibraryQuery.isNotEmpty()) {
                            {
                                librarySearchQueries.clear(selectedLibrarySearchScope)
                                onQueryChanged("")
                            }
                        } else {
                            null
                        },
                        hideSearchTrigger = isSearchOverlayMounted || uiPolicy.useFourTabWithDetachedSearch,
                        onSearchAnchorBoundsChanged = { bounds ->
                            if (!isSearchOverlayMounted) {
                                chromeState.setSearchAnchorBoundsInRoot(bounds)
                            }
                        },
                        onOpenListOptions = onOpenListOptions,
                        onDisplayOptionsClick = if (isHomeRoute) onHomeDisplayOptionsClick else null,
                        onSettingsClick = onSettingsClick,
                        onHelpClick = onHelpClick,
                        onSourceSettingsClick = onSourceSettingsClick,
                        onManageSourcesClick = onManageSourcesClick,
                        onTrackingAccountsClick = onTrackingAccountsClick,
                        isAppUpdateAvailable = isAppUpdateAvailable,
                        onAppUpdateClick = onAppUpdateClick,
                        isIncognitoModeEnabled = isIncognitoModeEnabled,
                        onIncognitoToggle = onIncognitoToggle,
                        isLanguagePresetFilterVisible = !hidePureTopBarActions && effectiveLanguagePresetFilterVisible,
                        languagePresetEntries = languagePresetEntries,
                        activeLanguagePresetId = activeSourcePresetId,
                        onLanguagePresetSelected = onLanguagePresetSelected,
                        onManageLanguagePresets = onManageLanguagePresets,
                        reserveCompactTabsRail = shouldReserveFavoritesBottomTabsRail(
                            isFavoritesRoute = isFavoritesRoute,
                            useConnectedButtonGroups = uiPolicy.useConnectedButtonGroups,
                            favoritesTabsPosition = favoritesTabsPosition,
                        ),
                        topTabsOverrideState = topTabsOverrideState,
                        topSegmentedSwitcherState = topSegmentedSwitcherState,
                        topFilterRailOverrideState = topFilterRailOverrideState,
                        topBarStyle = topBarStyle,
                        favoritesTabsPosition = favoritesTabsPosition,
                        selectedContentType = selectedContentType,
                        enabledContentTypes = enabledContentTypes,
                        isContentTypeFilterVisible = !hidePureTopBarActions && effectiveContentTypeFilterVisible,
                        onContentTypeSelected = onContentTypeSelected,
                        selectedSourceTags = selectedSourceTags,
                        sourceTagEntries = visibleSourceTagEntries,
                        enabledSourceTags = visibleEnabledSourceTags,
                        isSourceTagFilterVisible = !hidePureTopBarActions && effectiveSourceTagFilterVisible,
                        onSourceTagFilterClick = onSourceTagFilterClick,
                        onSourceTagSelected = onSourceTagSelected,
                        sourceTagCustomMenuContent = sourceTagCustomMenuContent,
                        supportsDisplayModeMenu = displayOptionsCapabilities.supportsDisplayModeMenu,
                        currentListMode = when {
                            isHomeRoute -> appSettings.homeListMode
                            displaySection != null -> displayPrefs.sectionListModes.getValue(displaySection)
                            else -> listMode
                        },
                        onListModeSelected = {
                            if (isHomeRoute) {
                                appSettings.homeListMode = it
                            } else {
                                appSettings.setListModeOf(displaySection, it)
                            }
                        },
                        supportsGridSizeSlider = displayOptionsCapabilities.supportsGridSizeSlider,
                        gridSize = gridSize,
                        displaySection = displaySection,
                        onGridSizeChange = { appSettings.setGridSizeOf(displaySection, it) },
                        isBrowseTrackingRecommendationsEnabled = if (displayOptionsCapabilities.supportsBrowseTrackingToggles) {
                            isBrowseTrackingRecommendationsEnabled
                        } else {
                            null
                        },
                        onBrowseTrackingRecommendationsChange = if (displayOptionsCapabilities.supportsBrowseTrackingToggles) {
                            { appSettings.isBrowseTrackingRecommendationsEnabled = it }
                        } else {
                            null
                        },
                        isBrowseMoreTrackingRecommendationsEnabled = if (displayOptionsCapabilities.supportsBrowseTrackingToggles) {
                            isBrowseMoreTrackingRecommendationsEnabled
                        } else {
                            null
                        },
                        onBrowseMoreTrackingRecommendationsChange = if (displayOptionsCapabilities.supportsBrowseTrackingToggles) {
                            { appSettings.isBrowseMoreTrackingRecommendationsEnabled = it }
                        } else {
                            null
                        },
                        showSourceSettingsEntry = showBrowseSourceSettingsEntry,
                        showMoreActions = !hidePureTopBarActions,
                        contextualMenuActions = contextualMenuActions,
                        sortOrders = sortOrders,
                        videoSortLabels = isFavoritesRoute && layeredTopBarOverrideState?.videoSortLabels == true,
                        selectedSortOrder = selectedSortOrder,
                        onSortOrderSelected = onDisplaySortOrderSelected,
                        displayOptionsExtraContent = displayOptionsExtraContent,
                        supportsSourceHealthToggle = isFavoritesRoute,
                        supportsExtraInfoToggle = displayOptionsCapabilities.supportsExtraInfoToggle,
                        topBarLeadingContent = when {
                            uiPolicy.isPureEdition && showBrowseSourceSettingsEntry -> {
                                {
                                    PureBrowseTopBarSiteSwitcher(appSettings = appSettings)
                                }
                            }
                            uiPolicy.isPureEdition && isFavoritesRoute && leadingPickerState != null -> {
                                {
                                    PureFavoritesTopBarCategorySwitcher(state = leadingPickerState)
                                }
                            }
                            else -> null
                        },
                    )
                    MainBottomChrome(
                        selectionMotion = selectionMotion,
                        reducedMotion = isReducedMotion,
                        isLandscapeNavigation = isLandscapeNavigation,
                        isNavBarOnLeft = isTabletNavBarOnLeft,
                        isTabletNavLabelsVisible = isTabletNavLabelsVisible,
                        railActionsContent = verticalBarActions?.content,
                        isLayeredSurface = isLayeredSurface,
                        chromeSharedTransitionScope = chromeSharedTransitionScope,
                        heroTransitionInProgress = heroTransitionInProgress,
                        isDetailsChromeTransitionPending = isDetailsChromeTransitionPending,
                        glassOriginChromeActive = glassOriginChromeActive,
                        effectiveBottomNavOffset = { effectiveBottomNavOffsetState.value },
                        shouldPlacePortraitNav = {
                            isNavBarPinned || bottomNavHeightPx <= 0 ||
                                effectiveBottomNavOffsetState.value < bottomNavHeightPx
                        },
                        onLandscapeRailInteractingChange = { isLandscapeRailInteracting = it },
                        onBottomNavHeightMeasured = { newHeight ->
                            if (bottomNavHeightPx != newHeight) {
                                bottomNavHeightPx = newHeight
                                onBottomNavHeightChanged(newHeight)
                            }
                        },
                        navStateFlow = navStateFlow,
                        onItemSelected = bottomNavDispatcher,
                        onItemReselected = bottomNavReselectionDispatcher,
                        isResumeEnabled = effectiveResumeEnabled,
                        onResumeClick = { effectiveResumeClick() },
                        resumeAction = effectiveResumeAction,
                        railHeaderContent = if (isTabletVerticalBar && spaceUiState.switcherEnabled) {
                            {
                                SpaceSwitcherFab(
                                    activeSpaceId = spaceUiState.activeSpaceId,
                                    activeSpace = spaceUiState.spaces.firstOrNull {
                                        it.id == spaceUiState.activeSpaceId
                                    },
                                    onClick = { onSpaceAction(SpaceAction.OpenSwitcher) },
                                    modifier = Modifier.size(LocalTabletVerticalBarControlSize.current),
                                )
                            }
                        } else if (presentationConfig.isTv && spaceUiState.switcherEnabled) {
                            {
                                SpaceSwitcherRailButton(
                                    activeSpaceId = spaceUiState.activeSpaceId,
                                    activeSpace = spaceUiState.spaces.firstOrNull {
                                        it.id == spaceUiState.activeSpaceId
                                    },
                                    onClick = { onSpaceAction(SpaceAction.OpenSwitcher) },
                                )
                            }
                        } else {
                            null
                        },
                        adjacentAction = if (
                            !useIosFloatingContinueBar &&
                            (!isLandscapeNavigation || isTabletVerticalBar) &&
                            effectiveResumeEnabled
                        ) {
                            {
                                ContinueReadingFab(
                                    onClick = {
                                        if (effectiveResumeContent != null) {
                                            continuePreview.open(
                                                content = effectiveResumeContent,
                                                action = effectiveResumeAction,
                                                coverModel = effectiveResumeCoverModel,
                                            )
                                        } else {
                                            effectiveResumeClick()
                                        }
                                    },
                                    modifier = continuePreviewButtonAnchor,
                                    onClickLabel = stringResource(R.string.show_more)
                                        .takeIf { effectiveResumeContent != null },
                                    action = effectiveResumeAction,
                                    coverModel = effectiveResumeCoverModel,
                                    // A short vertical bar shrinks its circular controls together.
                                    size = if (isTabletVerticalBar) {
                                        LocalTabletVerticalBarControlSize.current
                                    } else {
                                        prefs.navigationPrefs.value.adjacentFabSize
                                    },
                                )
                            }
                        } else null,
                        floatingContinueBar = if (useIosFloatingContinueBar && effectiveResumeContent != null) {
                            IosFloatingContinueBarData(
                                content = effectiveResumeContent,
                                action = effectiveResumeAction,
                                coverModel = effectiveResumeCoverModel,
                                reducedMotion = isReducedMotion,
                                reducedVisualEffects = isReducedVisualEffectsEnabled,
                                onClick = { metadata ->
                                    continuePreview.open(
                                        content = effectiveResumeContent,
                                        action = effectiveResumeAction,
                                        coverModel = effectiveResumeCoverModel,
                                        metadata = metadata,
                                    )
                                },
                            )
                        } else {
                            null
                        },
                        floatingContinueBarCollapseProgress = if (useIosFloatingContinueBar) {
                            { continueBarCollapseController.progress }
                        } else {
                            null
                        },
                        floatingContinueBarModifier = continuePreviewBarAnchor,
                        bottomNavHeightPx = bottomNavHeightPx,
                        expandedContinueBarHeightPx = expandedContinueBarHeightPx,
                        expandedContinueBarGapPx = expandedContinueBarGapPx,
                        pureSearchClick = if (uiPolicy.useFourTabWithDetachedSearch) {
                            {
                                chromeState.setSearchOverlayInitialExtensionRequest(null)
                                chromeState.setSearchOverlayInitialQuery(query)
                                if (selectedLibrarySearchScope != null && activeLibraryQuery.isNotEmpty()) {
                                    onQueryChanged(activeLibraryQuery)
                                }
                                chromeState.setSearchOverlayQueryCommitted(false)
                                chromeState.setSearchOverlayMounted(true)
                                chromeState.setSearchOverlayVisible(true)
                            }
                        } else {
                            null
                        },
                        pureSearchAnchorBoundsChanged = if (uiPolicy.useFourTabWithDetachedSearch) {
                            { bounds ->
                                if (!isSearchOverlayMounted) {
                                    chromeState.setSearchAnchorBoundsInRoot(bounds)
                                }
                            }
                        } else {
                            null
                        },
                        pureSplitContinueBar = if (usePureSplitContinueBar && effectiveResumeContent != null) {
                            PureSplitContinueBarData(
                                content = effectiveResumeContent,
                                coverModel = effectiveResumeCoverModel,
                                onContinueClick = { effectiveResumeClick() },
                                onOpenDetailsClick = {
                                    topLevelNavigator.openDetails(effectiveResumeContent, sharedElementKey = null)
                                },
                            )
                        } else {
                            null
                        },
                        pureBottomChromeCollapseProgress = if (usePureBottomChromeCollapse) {
                            { pureBottomChromeCollapseController.progress }
                        } else {
                            null
                        },
                        pureBottomChromeMinimized = usePureBottomChromeCollapse &&
                            pureBottomChromeCollapseController.isMinimized,
                        onPureBottomChromeExpand = if (usePureBottomChromeCollapse) {
                            { pureBottomChromeCollapseController.onTapCollapsedActiveTab() }
                        } else {
                            null
                        },
                        appSettings = appSettings,
                    )
                    if (uiPolicy.isPureEdition) {
                        val targetToasterClearance = with(density) {
                            val navPx = if (isLandscapeNavigation) navigationBarHeightPx else (listBottomInsetPx + pureBottomChromeExtraInsetPx)
                            val continuePx = if (usePureSplitContinueBar && !pureBottomChromeCollapseController.isMinimized) {
                                accessoryInsetPx
                            } else {
                                0
                            }
                            (navPx + continuePx).toDp() + 12.dp
                        }
                        val toasterBottomClearance by animateDpAsState(
                            targetValue = targetToasterClearance,
                            label = "pure_toaster_clearance",
                        )
                        PureToasterHost(
                            toasterState = pureToasterState,
                            bottomClearance = toasterBottomClearance,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .zIndex(15f),
                        )
                    }
                    SelectionFeedbackHost(selectionFeedback, contentPadding, selectionMotion.toolbar != null)
                    }
                }
            }
            DynamicArtworkBackdrop(
                content = backgroundArtwork.content,
                imageUri = backgroundArtwork.imageUri,
                imageOpacity = backgroundArtwork.imageOpacity,
                overlayStrength = backgroundArtwork.overlayStrength,
                blurRadius = backgroundArtwork.blurRadius,
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
                    .nestedScroll(navBarRevealConnection)
                    .nestedScroll(topBarConnection)
                    .nestedScroll(nestedScrollConnection)
                    .nestedScroll(continueBarNestedScrollConnection)
                    .onGloballyPositioned { coordinates ->
                        rootContentBounds = coordinates.boundsInRoot()
                    },
            ) {
                if (shouldShowChrome && isLandscapeNavigation && presentationConfig.isTv && displayCutoutStartDp > 0.dp) {
                    Surface(
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .fillMaxHeight()
                            .width(displayCutoutStartDp),
                        color = NavigationRailDefaults.ContainerColor,
                        tonalElevation = 3.dp,
                    ) {}
                }
                Box(
                    modifier = Modifier.fillMaxSize(),
                ) {
                    SharedTransitionLayout {
                    SideEffect {
                        chromeState.setChromeSharedTransitionScope(
                            if (effectiveSharedElementTransitionsEnabled) {
                                this@SharedTransitionLayout
                            } else {
                                null
                            },
                        )
                    }
                    val latestShouldShowChrome by rememberUpdatedState(shouldShowChrome)
                    val latestIsSearchOverlayMounted by rememberUpdatedState(isSearchOverlayMounted)
                    val latestIsLandscapeRailInteracting by rememberUpdatedState(isLandscapeRailInteracting)
                    val purePullToRefreshTopOverscrollObserver = remember(
                        usePureBottomChromeCollapse,
                        pureBottomChromeCollapseController,
                    ) {
                        if (usePureBottomChromeCollapse) {
                            { overscrollY: Float ->
                                if (
                                    overscrollY > 0f &&
                                    latestShouldShowChrome &&
                                    !latestIsSearchOverlayMounted &&
                                    !latestIsLandscapeRailInteracting
                                ) {
                                    pureBottomChromeCollapseController.onScrollDelta(
                                        deltaY = 0f,
                                        reachedTop = true,
                                    )
                                }
                            }
                        } else {
                            null
                        }
                    }
                    CompositionLocalProvider(
                        LocalGlassDetailsMotion provides glassMotion,
                        // `…InProgress` stays false on purpose: it gates the details-cover
                        // freeze in DetailsCoverFrame, parked back since 1f70d606a. The
                        // phase itself is delivered so the home hero carousel can hold the
                        // flying card's decorative transform still for the hero window.
                        LocalHeroTransitionInProgress provides false,
                        LocalHeroReturnTransitionInProgress provides false,
                        LocalHeroTransitionPhase provides heroTransitionPhase,
                        LocalPullToRefreshTopOverscrollObserver provides purePullToRefreshTopOverscrollObserver,
                        LocalSharedTransitionScope provides if (effectiveSharedElementTransitionsEnabled) {
                            this@SharedTransitionLayout
                        } else {
                            null
                        },
                    ) {
                        val renderSpaceNavigation: @Composable (SpaceId) -> Unit = { renderedSpaceId ->
                            val renderedNavigationState = spaceNavigationStates[renderedSpaceId]
                            spaceSaveableStateHolder.SaveableStateProvider(renderedSpaceId.value) {
                                CompositionLocalProvider(
                                    LocalBrowseSpaceId provides renderedSpaceId.takeIf {
                                        spaceUiState.switcherEnabled
                                    },
                                    LocalScrollToTopEvents provides scrollToTopEventsBySpace.getOrPut(renderedSpaceId) {
                                        MutableSharedFlow(extraBufferCapacity = 1)
                                    },
                                ) {
                                    MainShellScene(
                                        mainNavState = renderedNavigationState.mainNavState,
                                        shellBackdropOwnerKey = "$MAIN_SHELL_BACKDROP_OWNER_PREFIX:${renderedSpaceId.value}",
                                        detailsTransitionStyle = detailsTransitionStyle,
                                        isLandscapeNavigation = isLandscapeNavigation,
                                        navigationInsetEdge = navigationInsetEdge,
                                        contentPadding = contentPadding,
                                        bottomBarHeightPx = bottomNavHeightPx,
                                        pageSaveHelper = pageSaveHelper,
                                        onDetailsTransitionRequested = onDetailsTransitionRequested,
                                        // Mirrors onDetailsTransitionRequested for the pop direction: flags the
                                        // return hero so the details cover freezes on the cached painter and the
                                        // chrome restore waits for HeroProtectionMillis instead of racing the
                                        // shared-element settle. Dropped in the nav3 flattening (e637a98fd), which
                                        // left the return cover un-frozen and visibly two-stepped.
                                        onDetailsReturnTransitionRequested = {
                                            if (effectiveSharedElementTransitionsEnabled && glassMotion == null) {
                                                chromeState.setDetailsChromeTransitionPending(true)
                                                chromeState.setHeroTransitionPhase(HeroTransitionPhase.ReturningFromDetails)
                                                chromeState.setLastHeroTransitionStartedAtMs(heroTransitionTimestampMs())
                                            }
                                        },
                                        onDetailsBottomPanelStateChanged = { expansion, obstruction ->
                                            if (renderedSpaceId == navigationSpaceId) {
                                                chromeState.setDetailsBottomPanelRoute(currentDestinationRoute)
                                                chromeState.setDetailsBottomPanelExpansion(expansion)
                                                chromeState.setDetailsBottomObstruction(obstruction)
                                            }
                                        },
                                        onExploreSourceSelectionTopBarChanged = { overrideState ->
                                            when (overrideState) {
                                                is RouteScopedTopBarOverrideState -> {
                                                    val ownerKey = spaceScopedRouteKey(overrideState.ownerRoute, renderedSpaceId)
                                                    val state = overrideState.state
                                                    if (state == null) {
                                                        if (ownerKey in routeTopBarOverrideStates) {
                                                            routeTopBarOverrideStates.remove(ownerKey)
                                                        }
                                                    } else if (!overrideStateEquivalent(routeTopBarOverrideStates[ownerKey], state)) {
                                                        // Semantic, not data-class ==: the routes re-report from an
                                                        // unkeyed SideEffect (history) or a re-remembered DisposableEffect
                                                        // (favourites) and hand us a freshly built state every
                                                        // recomposition, callback lambdas included. == on those states
                                                        // therefore never dedupes, and unlike MutableState.setValue a
                                                        // snapshot map notifies its readers on every put even when the
                                                        // value is equal, so an identity/== check here turned "report
                                                        // again" into a permanent invalidate -> recompose -> report loop
                                                        // (~620 frames per idle 5s on an untouched history screen;
                                                        // see overrideStateEquivalent).
                                                        routeTopBarOverrideStates[ownerKey] = state
                                                    }
                                                }
                                                else -> {
                                                    if (!overrideStateEquivalent(globalTopBarOverrideState, overrideState)) {
                                                        globalTopBarOverrideState = overrideState
                                                    }
                                                }
                                            }
                                        },
                                        onContextualMenuActionsChanged = { state ->
                                            val ownerKey = spaceScopedRouteKey(state.ownerRoute, renderedSpaceId)
                                            // Same snapshot-collection rule as the top-bar override above: only touch
                                            // the map when it would actually change.
                                            if (state.actions.isEmpty()) {
                                                if (ownerKey in routeContextualMenuActions) {
                                                    routeContextualMenuActions.remove(ownerKey)
                                                }
                                            } else if (!menuActionsEquivalent(routeContextualMenuActions[ownerKey].orEmpty(), state.actions)) {
                                                // See overrideStateEquivalent: the action lists carry freshly built
                                                // onClick callbacks on every re-report, so == never dedupes and every
                                                // put re-invalidates the shell that reads this map.
                                                routeContextualMenuActions[ownerKey] = state.actions
                                            }
                                        },
                                        onOpenSearch = { request ->
                                            if (shouldShowChrome) {
                                                chromeState.setSearchOverlayInitialQuery(query)
                                                chromeState.setSearchOverlayInitialExtensionRequest(request)
                                                chromeState.setSearchOverlayQueryCommitted(false)
                                                chromeState.setSearchOverlayMounted(true)
                                                chromeState.setSearchOverlayVisible(true)
                                            } else {
                                                onSearchWithOptions(
                                                    request.query,
                                                    request.kind,
                                                    request.sourceTypes,
                                                    request.contentKinds,
                                                    request.advancedQuery,
                                                    request.pinnedOnly,
                                                    request.hideEmpty,
                                                )
                                            }
                                        },
                                        topLevelPageOverlay = continuePreviewHandoffCover,
                                        mainShellChrome = {
                                            if (renderedSpaceId == navigationSpaceId) {
                                                mainShellChrome()
                                            }
                                        },
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                }
                            }
                        }
                        if (isActiveNavigationReady) {
                            key(navigationSpaceId.value) {
                                renderSpaceNavigation(navigationSpaceId)
                            }
                        }
                    }
                }
                val isSidekickOnRight = (isTabletVerticalBar && !isTabletNavBarOnLeft) ||
                    sidekickPosition == SpaceSwitcherPosition.TOP_RIGHT ||
                    sidekickPosition == SpaceSwitcherPosition.CENTER_RIGHT
                if (!uiPolicy.hideSpaces && LocalSelectionOverlay.current?.nestedSelections == 0) SpaceSidekick(
                    state = spaceUiState,
                    onAction = onSpaceAction,
                    resumeItems = spaceResumeUiState.items,
                    onResume = { onSpaceResume(it) },
                    // The tablet bar carries the switcher button, so its panel opens from the bar's edge.
                    position = when {
                        !isTabletVerticalBar -> sidekickPosition
                        isTabletNavBarOnLeft -> SpaceSwitcherPosition.TOP_LEFT
                        else -> SpaceSwitcherPosition.TOP_RIGHT
                    },
                    // The search overlay is modal and its input row sits where the handle docks (the
                    // handle outranks it with zIndex 20), so it would cover and steal taps from the
                    // search button; there is nothing to switch spaces for while typing anyway.
                    visible = spaceUiState.switcherEnabled &&
                        selectionMotion.navigationRestored &&
                        !(isTabletVerticalBar && shouldShowChrome) &&
                        !isSearchOverlayMounted &&
                        (!isSidekickOnRight || !isScrollbarActive.value) &&
                        (shouldShowChrome || isImmersiveRoute || isSearchRoute) &&
                        (!isDetailsRoute ||
                            detailsBottomPanelRoute != currentDestinationRoute ||
                            detailsBottomPanelExpansion <= 0.01f),
                    modifier = Modifier.matchParentSize(),
                )
                LaunchedEffect(isSearchOverlayVisible) {
                    if (isSearchOverlayVisible && rootGlassMenuHost.request != null) {
                        rootGlassMenuHost.request = null
                    }
                }
                RootGlassMenuOverlay(
                    host = rootGlassMenuHost,
                    modifier = Modifier.matchParentSize(),
                )
                LaunchedEffect(
                    spaceUiState.switcherEnabled,
                    isDetailsRoute,
                    spaceSwitcherFabTargetOffset,
                    density,
                ) {
                    if (
                        spaceUiState.switcherEnabled &&
                        isDetailsRoute &&
                        spaceSwitcherFabTargetOffset != null
                    ) {
                        val halfFabSize = with(density) { spaceSwitcherFabSize.toPx() / 2f }
                        ImmersiveSpaceSwitcherTransition.updateDetailsOrigin(
                            centerX = spaceSwitcherFabTargetOffset.x + halfFabSize,
                            centerY = spaceSwitcherFabTargetOffset.y + halfFabSize,
                        )
                    } else {
                        ImmersiveSpaceSwitcherTransition.clearDetailsOrigin()
                    }
                }
                LaunchedEffect(
                    navigationSpaceId,
                    currentDestinationRoute,
                    spaceSwitcherFabTargetOffset,
                ) {
                    traceSpaceFab {
                        "target changed space=${navigationSpaceId.value} route=$currentDestinationRoute " +
                            "target=$spaceSwitcherFabTargetOffset anchor=$mainAnchorBounds root=$rootBounds"
                    }
                }
                if (isSearchOverlayMounted && !isImmersiveRoute) {
                    val overlayLibraryScope = selectedLibrarySearchScope.takeIf { !isSearchRoute && !isImmersiveRoute }
                    val isExploreOverlayHost = !isSearchRoute && !isImmersiveRoute &&
                        (mainNavState.selectedTopLevel == ExploreNavKey || mainNavState.selectedTopLevel == DiscoverNavKey)
                    val initialOverlayScope = remember(
                        overlayLibraryScope,
                        isExploreOverlayHost,
                        isBrowseTrackingRecommendationsEnabled,
                        mainAppState.activeMetadataService,
                    ) {
                        resolveInitialSearchOverlayScope(
                            libraryScope = overlayLibraryScope,
                            prefersLibraryScope = overlayLibraryScope?.let(librarySearchQueries::prefersPageScope) == true,
                            isExploreRoute = isExploreOverlayHost,
                            trackingRecommendationsEnabled = isBrowseTrackingRecommendationsEnabled,
                            activeMetadataService = mainAppState.activeMetadataService,
                        )
                    }
                    val anchorCapturedContainerSize = remember(isSearchOverlayMounted) {
                        rootContentBounds?.size
                    }
                    val overlayAnchorRect = remember(searchAnchorBoundsInRoot, rootContentBounds, anchorCapturedContainerSize) {
                        val currentSize = rootContentBounds?.size
                        val containerResized = anchorCapturedContainerSize != null && currentSize != null && (
                            kotlin.math.abs(currentSize.width - anchorCapturedContainerSize.width) > 8f ||
                                kotlin.math.abs(currentSize.height - anchorCapturedContainerSize.height) > 8f
                            )
                        if (containerResized) {
                            null
                        } else {
                            SearchBarMorphRect.fromRootBounds(
                                anchorInRoot = searchAnchorBoundsInRoot,
                                rootBounds = rootContentBounds,
                            )
                        }
                    }
                    KototoroSearchOverlay(
                        visible = isSearchOverlayVisible,
                        query = query,
                        restingQuery = if (selectedLibrarySearchScope != null && activeLibraryQuery.isNotEmpty()) {
                            activeLibraryQuery
                        } else {
                            searchOverlayInitialQuery
                        },
                        isQueryCommitted = isSearchOverlayQueryCommitted,
                        suggestionState = searchSuggestionState.value,
                        onRetrySuggestions = mainAppState.onRetrySearchSuggestions,
                        initialSearchKind = initialSearchKind,
                        initialAdvancedQuery = initialAdvancedQuery,
                        initialSourceTypes = initialSearchSourceTypes,
                        initialContentKinds = initialSearchContentKinds,
                        languagePresets = languagePresetEntries,
                        activeLanguagePresetId = activeSourcePresetId,
                        blacklistedTagCount = globalTagBlacklist.size,
                        onQueryChanged = onQueryChanged,
                        onSaveSearchQuery = mainAppState.onSaveSearchQuery,
                        onOpenDirectLink = mainAppState.onOpenDirectSearchLink,
                        onDismissRequest = { chromeState.setSearchOverlayVisible(false) },
                        onProgressChanged = chromeState::setSearchOverlayProgress,
                        anchorRect = overlayAnchorRect,
                        navigationInsetEdge = navigationInsetEdge,
                        visibleStartInsetDp = visibleStartInsetDp,
                        initialExtensionRequest = searchOverlayInitialExtensionRequest,
                        onManageLanguagePresets = onManageLanguagePresets,
                        onOpenGlobalTagBlacklist = {
                            onGlobalTagBlacklistClick()
                        },
                        onExitFinished = {
                            if (!isSearchOverlayVisible) {
                                if (!isSearchOverlayQueryCommitted) {
                                    onQueryChanged(searchOverlayInitialQuery)
                                }
                                chromeState.setSearchOverlayInitialExtensionRequest(null)
                                chromeState.setSearchOverlayProgress(0f)
                                chromeState.setSearchOverlayMounted(false)
                                onSearchOverlayDismiss()
                            }
                        },
                        onSourceTypesChange = onSearchOverlaySourceTypesChange,
                        onContentKindsChange = onSearchOverlayContentKindsChange,
                        onContentSuggestionClick = {
                            onContentSuggestionClick(it)
                        },
                        onLocalEntitySuggestionClick = {
                            onLocalEntitySuggestionClick(it)
                        },
                        onTrackingEntitySuggestionClick = {
                            onTrackingEntitySuggestionClick(it)
                        },
                        onOpenTrackingWork = mainAppState.onOpenTrackingWork,
                        onOpenTrackingEntity = mainAppState.onOpenTrackingEntity,
                        onOpenSourceResults = mainAppState.onOpenSearchSourceResults,
                        onOpenFavouriteCategory = mainAppState.onOpenFavouriteSearchCategory,
                        onShareSelection = mainAppState.onShareSearchSelection,
                        onSaveSelection = mainAppState.onSaveSearchSelection,
                        onFavouriteSelection = mainAppState.onFavouriteSearchSelection,
                        onSourceSuggestionClick = {
                            onSourceSuggestionClick(it)
                        },
                        onSourceToggle = mainAppState.onSearchSourceToggle,
                        libraryScope = overlayLibraryScope,
                        libraryQuery = activeLibraryQuery,
                        activeMetadataService = mainAppState.activeMetadataService,
                        activeSpaceContentType = mainAppState.activeSpaceContentType,
                        initialOverlayScope = initialOverlayScope,
                        isExploreHost = isExploreOverlayHost,
                        onLibraryScopeSelected = { selected ->
                            selectedLibrarySearchScope?.let { librarySearchQueries.setPrefersPageScope(it, selected) }
                        },
                        onActiveOverlayScopeChange = mainAppState.onSearchOverlayScopeChange,
                        onApplyLibrarySearch = { libraryQuery ->
                            chromeState.setSearchOverlayQueryCommitted(true)
                            selectedLibrarySearchScope?.let { mainAppState.onApplyLibrarySearch(it, libraryQuery) }
                            // Keep the active filter owned by librarySearchQueries so switching tabs
                            // never leaks a page filter into Home or Explore's top search pill.
                            onQueryChanged("")
                            chromeState.setSearchOverlayVisible(false)
                        },
                        onDeleteQuery = onDeleteQuery,
                        onClearSearchHistory = mainAppState.onClearSearchHistory,
                    )
                }
                SpaceTransitionCurtain(
                    state = spaceTransitionState,
                    spaces = spaceUiState.spaces,
                    // Above the SpaceSidekick panel (zIndex 20) so the switch
                    // curtain actually covers the drawer covers while the panel
                    // slides away -- otherwise the panel stays visible on top of
                    // the opaque curtain and every cover hiccup reads as a flicker.
                    modifier = Modifier
                        .fillMaxSize()
                        .zIndex(30f),
                    isTargetHost = spaceTransitionState.targetSpaceId == navigationSpaceId,
                    allowReveal = isSpaceCurtainRevealHost(
                        targetSpaceId = spaceTransitionState.targetSpaceId,
                        hostSpaceId = navigationSpaceId,
                        activeSpaceId = spaceUiState.activeSpaceId,
                    ),
                    onCoverFinished = onSpaceCurtainCoverFinished,
                    onRevealFinished = onSpaceCurtainRevealFinished,
                )
                }
            }
            ContinuePreviewOverlay(
                state = continuePreview,
                contentId = effectiveResumeContent?.id,
                isAvailable = shouldShowChrome && effectiveResumeEnabled,
                reducedMotion = isReducedMotion,
                reducedVisualEffects = isReducedVisualEffectsEnabled,
                onContinue = effectiveResumeClick,
                detailsMotion = glassMotion,
                onOpenDetails = topLevelNavigator::openDetails,
            )
        }
        }
    }

    LaunchedEffect(pendingSearchNavigation?.requestId) {
        val request = pendingSearchNavigation ?: return@LaunchedEffect
        topLevelNavigator.openSearch(request)
        onSearchNavigationHandled()
    }


    var lastBackTime by remember { mutableLongStateOf(0L) }
    val primaryNavItemId = mainNavItems.firstOrNull()?.id ?: if (EditionProfile.isPure) {
        org.skepsun.kototoro.R.id.nav_explore
    } else {
        org.skepsun.kototoro.R.id.nav_home
    }

    BackHandler(
        enabled = !isSearchRoute && !isImmersiveRoute && !isSearchOverlayMounted && !spaceUiState.switcherVisible,
    ) {
        if (currentTopLevelKey != topLevelKeyForBottomNavItem(primaryNavItemId)) {
            navigateToBottomNavItem(primaryNavItemId)
            lastBackTime = 0L
        } else {
            if (!exitConfirmationEnabled) {
                (context as? Activity)?.moveTaskToBack(true)
            } else {
                val now = System.currentTimeMillis()
                if (now - lastBackTime < 2000L) {
                    (context as? Activity)?.moveTaskToBack(true)
                } else {
                    lastBackTime = now
                    Toast.makeText(
                        context,
                        org.skepsun.kototoro.R.string.confirm_exit,
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        }
    }
}


@Composable
private fun KototoroAppSpaceSessionEffects(
    onSpaceSessionChanged: (SpaceSessionSnapshot) -> Unit,
    spaceNavigationSessionState: State<SpaceNavigationSessionUiState>,
    spaceUiState: SpaceUiState,
    spaceNavigationStates: org.skepsun.kototoro.main.ui.navigation3.SpaceNavigationStates,
    navigationSpaceId: SpaceId,
    initialTopLevel: TopLevelNavKey,
    restoreSavedSession: Boolean,
    restoredSpaceIds: MutableMap<SpaceId, Boolean>,
    databaseRestoredSpaceIds: MutableMap<SpaceId, Boolean>,
    rootRestoredSpaceIds: MutableMap<SpaceId, Boolean>,
    spaceTransitionState: SpaceTransitionState,
    isActiveNavigationReady: Boolean,
    isActiveSpaceRestored: Boolean,
    isActiveDatabaseSessionApplied: Boolean,
    mainNavState: org.skepsun.kototoro.main.ui.navigation3.MainNavState,
    spaceTransitionSuppressionTarget: SpaceId?,
    onSpaceTransitionCovered: suspend (SpaceId) -> Unit,
    onSpaceTransitionSuppressionConsumed: (SpaceId) -> Unit,
) {
    val spaceNavigationSessionUiState = spaceNavigationSessionState.value
    val currentOnSpaceSessionChanged by rememberUpdatedState(onSpaceSessionChanged)
    LaunchedEffect(
        spaceNavigationSessionUiState.enabled,
        spaceNavigationSessionUiState.restorationReady,
        spaceNavigationSessionUiState.sessions,
        // A custom navigation state is created lazily when that Space becomes active. Re-run
        // restoration after switching to it; otherwise the initial built-in Space pass skips it
        // and the covered Space transition can never become ready to reveal.
        navigationSpaceId,
    ) {
        if (!spaceNavigationSessionUiState.enabled) {
            restoredSpaceIds.clear()
            databaseRestoredSpaceIds.clear()
            rootRestoredSpaceIds.clear()
            return@LaunchedEffect
        }
        if (!spaceNavigationSessionUiState.restorationReady) return@LaunchedEffect
        spaceUiState.spaces.forEach { context ->
            if (context.id !in spaceNavigationStates) return@forEach
            if (restoredSpaceIds[context.id] == true) return@forEach
            val state = spaceNavigationStates[context.id].mainNavState
            val session = spaceNavigationSessionUiState.sessions[context.id]
            if (restoreSavedSession && session != null && state.isInitialState(initialTopLevel)) {
                state.restoreFromSpaceSession(session)
                databaseRestoredSpaceIds[context.id] = true
            }
            restoredSpaceIds[context.id] = true
        }
    }
    LaunchedEffect(
        spaceTransitionState.phase,
        spaceTransitionState.targetSpaceId,
        navigationSpaceId,
        isActiveNavigationReady,
    ) {
        if (
            spaceTransitionState.phase == SpaceTransitionPhase.COVERED &&
            spaceTransitionState.targetSpaceId == navigationSpaceId &&
            isActiveNavigationReady
        ) {
            androidx.compose.runtime.withFrameNanos { }
            onSpaceTransitionCovered(navigationSpaceId)
        }
    }
    LaunchedEffect(
        navigationSpaceId,
        isActiveNavigationReady,
        spaceTransitionSuppressionTarget,
    ) {
        if (isActiveNavigationReady && spaceTransitionSuppressionTarget == navigationSpaceId) {
            androidx.compose.runtime.withFrameNanos { }
            onSpaceTransitionSuppressionConsumed(navigationSpaceId)
        }
    }
    LaunchedEffect(
        navigationSpaceId,
        mainNavState,
        spaceNavigationSessionUiState.enabled,
        isActiveSpaceRestored,
    ) {
        if (!spaceNavigationSessionUiState.enabled || !isActiveSpaceRestored) return@LaunchedEffect
        snapshotFlow {
            mainNavState.toSpaceSessionSnapshot(
                spaceId = navigationSpaceId,
                timestamp = System.currentTimeMillis(),
            )
        }.debounce(500L).collect(currentOnSpaceSessionChanged)
    }
    DisposableEffect(
        navigationSpaceId,
        mainNavState,
        spaceNavigationSessionUiState.enabled,
        isActiveSpaceRestored,
    ) {
        onDispose {
            if (spaceNavigationSessionUiState.enabled && isActiveSpaceRestored) {
                currentOnSpaceSessionChanged(
                    mainNavState.toSpaceSessionSnapshot(
                        spaceId = navigationSpaceId,
                        timestamp = System.currentTimeMillis(),
                    ),
                )
            }
        }
    }
    LaunchedEffect(
        navigationSpaceId,
        isActiveSpaceRestored,
        isActiveDatabaseSessionApplied,
        spaceNavigationSessionUiState.sessions[navigationSpaceId],
    ) {
        if (!isActiveSpaceRestored || rootRestoredSpaceIds[navigationSpaceId] == true) return@LaunchedEffect
        if (!isActiveDatabaseSessionApplied) {
            rootRestoredSpaceIds[navigationSpaceId] = true
            return@LaunchedEffect
        }
        val session = spaceNavigationSessionUiState.sessions[navigationSpaceId]
        if (session == null) {
            rootRestoredSpaceIds[navigationSpaceId] = true
            return@LaunchedEffect
        }
        // The v3 back stacks were already populated by restoreFromSpaceSession; the inner
        // NavDisplay renders their immersive entries directly. No pending details origin is
        // seeded here: every restored DetailsNavKey re-seeds its own origin from the key's
        // identity (MainShellScene's DetailsNavKey branch) synchronously before its fresh
        // ViewModels are created. Seeding in this LaunchedEffect would run after that first
        // composition and leave a stale payload behind that a different details entry could
        // later consume.
        rootRestoredSpaceIds[navigationSpaceId] = true
    }
}

@Composable
private fun KototoroAppChromeEffects(
    mainSpaceSwitcherFabBoundsState: MutableState<androidx.compose.ui.geometry.Rect?>,
    chromeState: KototoroAppChromeState,
    chromeScrollState: SpaceChromeScrollState,
    shouldShowChrome: Boolean,
    isImmersiveRoute: Boolean,
    isDetailsRoute: Boolean,
    isContentListRoute: Boolean,
    isSearchRoute: Boolean,
    currentDestinationRoute: String?,
    currentTopBarOwnerKey: String?,
    currentTopLevelKey: TopLevelNavKey?,
    shouldUseMaterialTopBarScroll: Boolean,
    preserveListOffset: Boolean,
    isChromeOffsetFromCurrentDestination: () -> Boolean,
    navigationSpaceId: SpaceId,
    isLandscapeNavigation: Boolean,
    mainNavState: org.skepsun.kototoro.main.ui.navigation3.MainNavState,
    isActiveSpaceRestored: Boolean,
    contentTopInsetPx: Int,
    contentBottomInsetPx: Int,
    effectiveTopBarOffset: Float,
    effectiveBottomNavOffset: () -> Float,
    onNavDestinationChanged: (Int) -> Unit,
    onContentInsetsChanged: (Int, Int) -> Unit,
) {
    var mainSpaceSwitcherFabBounds by mainSpaceSwitcherFabBoundsState
    var canMeasureMainSpaceSwitcherFab by remember { mutableStateOf(true) }
    var mainSpaceSwitcherFabMeasurementSpaceId by remember { mutableStateOf(navigationSpaceId) }
    var mainSpaceSwitcherFabCandidate by remember {
        mutableStateOf<Pair<SpaceId, androidx.compose.ui.geometry.Rect>?>(null)
    }
    val isSearchOverlayMounted by chromeState.isSearchOverlayMounted
    val isSearchOverlayVisible by chromeState.isSearchOverlayVisible
    val isDetailsChromeTransitionPending by chromeState.isDetailsChromeTransitionPending
    val materialTopBarScrollEnabled by chromeState.materialTopBarScrollEnabled
    val lastChromeTopBarOwnerKey by chromeState.lastChromeTopBarOwnerKey
    var topAppBarState = chromeScrollState.topAppBarState
    var topBarHeightPx by chromeScrollState.topBarHeightPx
    var bottomNavOffset by chromeScrollState.bottomNavOffset
    var offsetDestinationRoute by chromeScrollState.offsetDestinationRoute
    var offsetDestinationOwnerKey by chromeScrollState.offsetDestinationOwnerKey
    val detailsBottomPanelExpansion by chromeState.detailsBottomPanelExpansion
    val detailsBottomObstruction by chromeState.detailsBottomObstruction
    val detailsBottomPanelRoute by chromeState.detailsBottomPanelRoute
    LaunchedEffect(isSearchOverlayMounted) {
        if (isSearchOverlayMounted) {
            topAppBarState.heightOffset = 0f
            bottomNavOffset = 0f
            chromeScrollState.totalContentScrollOffset.floatValue = 0f
        }
    }
    LaunchedEffect(isLandscapeNavigation) {
        if (isLandscapeNavigation) {
            bottomNavOffset = 0f
        }
    }
    LaunchedEffect(topBarHeightPx, topAppBarState) {
        topAppBarState.heightOffsetLimit = -topBarHeightPx.toFloat()
    }
    LaunchedEffect(currentDestinationRoute) {
        if (isDetailsRoute) {
            chromeState.setDetailsBottomPanelExpansion(0f)
            chromeState.setDetailsBottomObstruction(0.dp)
            chromeState.setDetailsBottomPanelRoute(null)
        } else if (!isContentListRoute) {
            chromeState.setDetailsBottomPanelExpansion(0f)
            chromeState.setDetailsBottomObstruction(0.dp)
            chromeState.setDetailsBottomPanelRoute(null)
        }
    }
    LaunchedEffect(shouldShowChrome, navigationSpaceId, isLandscapeNavigation) {
        traceSpaceFab {
            "space changed space=${navigationSpaceId.value} chrome=$shouldShowChrome landscape=$isLandscapeNavigation " +
                "bottomOffset=$bottomNavOffset anchor=$mainSpaceSwitcherFabBounds"
        }
        when {
            isLandscapeNavigation -> {
                canMeasureMainSpaceSwitcherFab = false
                mainSpaceSwitcherFabBounds = null
                mainSpaceSwitcherFabMeasurementSpaceId = navigationSpaceId
            }
            !shouldShowChrome -> canMeasureMainSpaceSwitcherFab = false
            mainSpaceSwitcherFabBounds == null -> {
                mainSpaceSwitcherFabMeasurementSpaceId = navigationSpaceId
                canMeasureMainSpaceSwitcherFab = true
            }
            else -> {
                canMeasureMainSpaceSwitcherFab = false
                if (!EditionProfile.isPure) {
                    delay(MainNavigationMotion.DetailsRouteSlideMillis.toLong())
                }
                mainSpaceSwitcherFabMeasurementSpaceId = navigationSpaceId
                canMeasureMainSpaceSwitcherFab = true
            }
        }
    }
    LaunchedEffect(mainSpaceSwitcherFabCandidate, navigationSpaceId) {
        val candidate = mainSpaceSwitcherFabCandidate ?: return@LaunchedEffect
        if (candidate.first != navigationSpaceId) return@LaunchedEffect
        delay(64L)
        if (mainSpaceSwitcherFabCandidate == candidate && candidate.first == navigationSpaceId) {
            traceSpaceFab {
                "anchor committed space=${navigationSpaceId.value} bounds=${candidate.second}"
            }
            mainSpaceSwitcherFabBounds = candidate.second
        }
    }
    LaunchedEffect(currentTopBarOwnerKey) {
        if (currentTopBarOwnerKey != null) {
            chromeState.setLastChromeTopBarOwnerKey(currentTopBarOwnerKey)
        }
    }
    LaunchedEffect(shouldUseMaterialTopBarScroll, preserveListOffset, topAppBarState) {
        chromeState.setMaterialTopBarScrollEnabled(shouldUseMaterialTopBarScroll)
        if (!shouldUseMaterialTopBarScroll && !preserveListOffset) {
            topAppBarState.heightOffset = 0f
        }
    }
    LaunchedEffect(navigationSpaceId, currentDestinationRoute, currentTopBarOwnerKey) {
        if (currentDestinationRoute != null && !isImmersiveRoute && !isSearchRoute) {
            if (!isChromeOffsetFromCurrentDestination()) {
                topAppBarState.heightOffset = 0f
                bottomNavOffset = 0f
                chromeScrollState.totalContentScrollOffset.floatValue = 0f
            }
            offsetDestinationRoute = currentDestinationRoute
            offsetDestinationOwnerKey = currentTopBarOwnerKey
        }
    }
    LaunchedEffect(currentTopLevelKey) {
        val mappedId = currentTopLevelKey?.let(::bottomNavItemIdForTopLevelKey) ?: -1
        if (mappedId != -1) {
            onNavDestinationChanged(mappedId)
        }
    }
    LaunchedEffect(
        navigationSpaceId,
        currentDestinationRoute,
        currentTopBarOwnerKey,
        offsetDestinationRoute,
        offsetDestinationOwnerKey,
        isActiveSpaceRestored,
        topBarHeightPx,
        contentTopInsetPx,
        contentBottomInsetPx,
    ) {
        traceSpaceChrome {
            "state space=${navigationSpaceId.value} nav=${System.identityHashCode(mainNavState)} " +
                "route=$currentDestinationRoute owner=$currentTopBarOwnerKey restored=$isActiveSpaceRestored " +
                "offsetRoute=$offsetDestinationRoute offsetOwner=$offsetDestinationOwnerKey " +
                "topOffset=${topAppBarState.heightOffset} effectiveTop=$effectiveTopBarOffset " +
                "bottomOffset=$bottomNavOffset effectiveBottom=${effectiveBottomNavOffset()} " +
                "topInset=$contentTopInsetPx bottomInset=$contentBottomInsetPx chrome=$shouldShowChrome"
        }
    }
    LaunchedEffect(contentTopInsetPx, contentBottomInsetPx) {
        onContentInsetsChanged(contentTopInsetPx, contentBottomInsetPx)
    }
}
