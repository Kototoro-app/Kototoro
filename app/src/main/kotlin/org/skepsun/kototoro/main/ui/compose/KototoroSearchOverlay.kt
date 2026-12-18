package org.skepsun.kototoro.main.ui.compose

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.isRenderEffectSupported
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.jsonsource.SourceType
import org.skepsun.kototoro.core.model.isLocal
import org.skepsun.kototoro.core.model.titleResId
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.InterfaceStyle
import org.skepsun.kototoro.core.prefs.observeAsState
import org.skepsun.kototoro.core.ui.adaptive.LocalUiPresentationConfig
import org.skepsun.kototoro.core.ui.adaptive.tvFocusable
import org.skepsun.kototoro.core.ui.buttons.IconButton
import org.skepsun.kototoro.core.ui.buttons.TextButton
import org.skepsun.kototoro.core.ui.compose.CompactPosterCardStyle
import org.skepsun.kototoro.core.ui.compose.CompactTopBarHorizontalPadding
import org.skepsun.kototoro.core.ui.compose.ContentSourceIcon
import org.skepsun.kototoro.core.ui.compose.ImmersiveEdge
import org.skepsun.kototoro.core.ui.compose.ImmersiveEdgeBlur
import org.skepsun.kototoro.core.ui.compose.ImmersiveEdgeBlurTintScale
import org.skepsun.kototoro.core.ui.compose.ImmersiveEdgeGradient
import org.skepsun.kototoro.core.ui.compose.LocalLiquidGlassBackdrop
import org.skepsun.kototoro.core.ui.compose.LocalLiquidGlassLayerBackdrop
import org.skepsun.kototoro.core.ui.compose.TvDropdownMenuItem
import org.skepsun.kototoro.core.ui.compose.immersiveEdgeBlurRadius
import org.skepsun.kototoro.core.ui.compose.performSelectionHapticFeedback
import org.skepsun.kototoro.core.ui.compose.rememberResolvedSourceTitle
import org.skepsun.kototoro.core.ui.compose.rememberSafePainter
import org.skepsun.kototoro.core.ui.glass.LocalGlassTuning
import org.skepsun.kototoro.core.ui.glass.emptyGlassTuningState
import org.skepsun.kototoro.core.ui.glass.rememberGlassPrefsOrFallback
import org.skepsun.kototoro.core.ui.theme.LocalInterfaceStyle
import org.skepsun.kototoro.core.ui.theme.LocalInterfaceStyleTokens
import org.skepsun.kototoro.core.ui.theme.isDarkTheme
import org.skepsun.kototoro.core.util.ext.getDisplayMessage
import org.skepsun.kototoro.core.util.ext.mangaExtra
import org.skepsun.kototoro.explore.data.SourcePreset
import org.skepsun.kototoro.favourites.domain.FavouriteSearchMatch
import org.skepsun.kototoro.list.ui.compose.ContentCardUiPrefs
import org.skepsun.kototoro.list.ui.compose.KototoroSelectionTopBar
import org.skepsun.kototoro.list.ui.compose.SelectionAction
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.model.ContentTag
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import org.skepsun.kototoro.scrobbling.common.ui.scrobblerIconTint
import org.skepsun.kototoro.search.domain.ALL_SEARCH_CONTENT_KINDS
import org.skepsun.kototoro.search.domain.ALL_SOURCE_TYPES
import org.skepsun.kototoro.search.domain.AdvancedSearchParams
import org.skepsun.kototoro.search.domain.LibrarySearchScope
import org.skepsun.kototoro.search.domain.LocalEntitySuggestion
import org.skepsun.kototoro.search.domain.SearchContentKind
import org.skepsun.kototoro.search.domain.SearchFilters
import org.skepsun.kototoro.search.domain.SearchKind
import org.skepsun.kototoro.search.domain.SearchOverlayScope
import org.skepsun.kototoro.search.domain.searchContentKindsFromNames
import org.skepsun.kototoro.search.domain.sourceTypesFromNames
import org.skepsun.kototoro.search.ui.compose.EditorialSectionHeader
import org.skepsun.kototoro.search.ui.compose.FrostedMessageCard
import org.skepsun.kototoro.search.ui.compose.SearchAdvancedField
import org.skepsun.kototoro.search.ui.compose.SearchAdvancedValues
import org.skepsun.kototoro.search.ui.compose.SearchNavigationRequest
import org.skepsun.kototoro.search.ui.compose.UnifiedExtensionResultsContent
import org.skepsun.kototoro.search.ui.compose.UnifiedMetadataBrowseContent
import org.skepsun.kototoro.search.ui.compose.UnifiedMetadataResultsContent
import org.skepsun.kototoro.search.ui.compose.UnifiedSearchSurfaceStyle
import org.skepsun.kototoro.search.ui.compose.metadataEntityFilterLabel
import org.skepsun.kototoro.search.ui.compose.rememberUnifiedSearchSurfaceStyle
import org.skepsun.kototoro.search.ui.compose.resolveSearchRequest
import org.skepsun.kototoro.search.ui.compose.searchFilterSummaryLabels
import org.skepsun.kototoro.search.ui.multi.MetadataEntityFilter
import org.skepsun.kototoro.search.ui.multi.MetadataSearchUiState
import org.skepsun.kototoro.search.ui.multi.MetadataSearchViewModel
import org.skepsun.kototoro.search.ui.multi.SearchResultsListModel
import org.skepsun.kototoro.search.ui.multi.SearchViewModel
import org.skepsun.kototoro.search.ui.suggestion.SearchSuggestionSection
import org.skepsun.kototoro.search.ui.suggestion.SearchSuggestionState
import org.skepsun.kototoro.search.ui.suggestion.model.SearchSuggestionItem
import org.skepsun.kototoro.search.ui.suggestion.model.TrackingEntity
import org.skepsun.kototoro.search.ui.suggestion.toSuggestionSections
import org.skepsun.kototoro.tracking.discovery.domain.EntityType
import org.skepsun.kototoro.tracking.discovery.domain.TrackingEntitySearchResult
import org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteItem

private const val SearchOverlayReducedAnimationMillis = 120
private const val SearchOverlayEnterSpringDamping = 0.72f
private const val SearchOverlayEnterSpringStiffness = 360f
private const val SearchOverlayExitSpringDamping = 0.84f
private const val SearchOverlayExitSpringStiffness = 480f
private val SearchOverlayMaxContentWidth = 780.dp
private val SearchSuggestionCardWidth = 108.dp
private val TvSearchSuggestionCardWidth = 174.dp

@Composable
private fun searchSuggestionCardWidth(): Dp = if (LocalUiPresentationConfig.current.isTv) {
    TvSearchSuggestionCardWidth
} else {
    SearchSuggestionCardWidth
}

private fun overlayPosterCardStyle(isTv: Boolean): CompactPosterCardStyle {
    val width = if (isTv) TvSearchSuggestionCardWidth else SearchSuggestionCardWidth
    return CompactPosterCardStyle(
        itemWidth = width,
        posterHeight = width / 0.7f,
        cornerRadius = if (isTv) 16.dp else 14.dp,
    )
}

private data class SpotlightOverlayPalette(
    val useGlassCards: Boolean,
    val sectionCardColor: Color,
    val sectionBorderColor: Color,
    val coverRimColor: Color,
    val dividerColor: Color,
    val segmentedTrackColor: Color,
    val segmentedTrackBorder: Color,
    val segmentedActiveColor: Color,
    val segmentedActiveBorder: Color,
    val segmentedActiveContentColor: Color,
    val chipUnselectedColor: Color,
    val chipSecondarySelectedColor: Color,
    val chipSecondarySelectedContentColor: Color,
    val chipBorderColor: Color,
    val sectionCornerRadius: Dp,
    val cardCornerRadius: Dp,
    val cardInnerCornerRadius: Dp,
    val chipCornerRadius: Dp,
)

private val SearchOverlayScopeSaver = listSaver<SearchOverlayScope, String>(
    save = { scope ->
        when (scope) {
            is SearchOverlayScope.Library -> listOf("L", scope.scope.name)
            is SearchOverlayScope.Metadata -> listOf("M", scope.service.name)
            SearchOverlayScope.Extensions -> listOf("E")
        }
    },
    restore = { saved ->
        when (saved.firstOrNull()) {
            "L" -> saved.getOrNull(1)
                ?.let { runCatching { LibrarySearchScope.valueOf(it) }.getOrNull() }
                ?.let(SearchOverlayScope::Library)
                ?: SearchOverlayScope.Extensions
            "M" -> saved.getOrNull(1)
                ?.let { runCatching { ScrobblerService.valueOf(it) }.getOrNull() }
                ?.let(SearchOverlayScope::Metadata)
                ?: SearchOverlayScope.Extensions
            else -> SearchOverlayScope.Extensions
        }
    },
)

private val SourceTypesSetSaver = listSaver<Set<SourceType>, String>(
    save = { types -> types.map(SourceType::name) },
    restore = { names -> sourceTypesFromNames(names) ?: ALL_SOURCE_TYPES },
)

private val ContentKindsSetSaver = listSaver<Set<SearchContentKind>, String>(
    save = { kinds -> kinds.map(SearchContentKind::name) },
    restore = { names -> searchContentKindsFromNames(names) ?: ALL_SEARCH_CONTENT_KINDS },
)

@Composable
private fun rememberSpotlightOverlayPalette(): SpotlightOverlayPalette {
    val colorScheme = MaterialTheme.colorScheme
    val isDark = colorScheme.isDarkTheme()
    val backdrop = LocalLiquidGlassBackdrop.current
    val prefs = rememberGlassPrefsOrFallback()
    val tuning = LocalGlassTuning.current ?: remember { emptyGlassTuningState() }
    val useGlass = shouldUseSearchOverlayBackdropBlur(
        interfaceStyle = LocalInterfaceStyle.current,
        prefs = prefs,
        hasBackdrop = backdrop != null,
        isRenderEffectSupported = isRenderEffectSupported(),
        tuning = tuning,
    )
    return if (useGlass) {
        SpotlightOverlayPalette(
            useGlassCards = true,
            sectionCardColor = if (isDark) {
                colorScheme.surfaceContainerHighest.copy(alpha = 0.44f)
            } else {
                colorScheme.surface.copy(alpha = 0.78f)
            },
            sectionBorderColor = if (isDark) {
                Color.White.copy(alpha = 0.11f)
            } else {
                colorScheme.outlineVariant.copy(alpha = 0.30f)
            },
            coverRimColor = if (isDark) {
                Color.White.copy(alpha = 0.14f)
            } else {
                colorScheme.outlineVariant.copy(alpha = 0.28f)
            },
            dividerColor = if (isDark) {
                Color.White.copy(alpha = 0.08f)
            } else {
                colorScheme.outlineVariant.copy(alpha = 0.24f)
            },
            segmentedTrackColor = if (isDark) {
                colorScheme.surfaceContainerHigh.copy(alpha = 0.48f)
            } else {
                colorScheme.surfaceContainerHighest.copy(alpha = 0.68f)
            },
            segmentedTrackBorder = if (isDark) {
                Color.White.copy(alpha = 0.12f)
            } else {
                colorScheme.outlineVariant.copy(alpha = 0.32f)
            },
            segmentedActiveColor = if (isDark) {
                Color.White.copy(alpha = 0.16f)
            } else {
                Color.White.copy(alpha = 0.94f)
            },
            segmentedActiveBorder = if (isDark) {
                Color.White.copy(alpha = 0.22f)
            } else {
                colorScheme.outlineVariant.copy(alpha = 0.24f)
            },
            segmentedActiveContentColor = if (isDark) Color.White else colorScheme.onSurface,
            chipUnselectedColor = if (isDark) {
                colorScheme.surfaceContainerHighest.copy(alpha = 0.44f)
            } else {
                colorScheme.surface.copy(alpha = 0.78f)
            },
            chipSecondarySelectedColor = if (isDark) {
                colorScheme.primary.copy(alpha = 0.24f)
            } else {
                colorScheme.primaryContainer.copy(alpha = 0.90f)
            },
            chipSecondarySelectedContentColor = if (isDark) {
                colorScheme.primary
            } else {
                colorScheme.onPrimaryContainer
            },
            chipBorderColor = if (isDark) {
                Color.White.copy(alpha = 0.12f)
            } else {
                colorScheme.outlineVariant.copy(alpha = 0.34f)
            },
            sectionCornerRadius = 18.dp,
            cardCornerRadius = 14.dp,
            cardInnerCornerRadius = 10.dp,
            chipCornerRadius = 16.dp,
        )
    } else {
        SpotlightOverlayPalette(
            useGlassCards = false,
            sectionCardColor = colorScheme.surfaceContainerLow,
            sectionBorderColor = colorScheme.outlineVariant.copy(alpha = 0.26f),
            coverRimColor = colorScheme.outlineVariant.copy(alpha = 0.24f),
            dividerColor = colorScheme.outlineVariant.copy(alpha = 0.24f),
            segmentedTrackColor = colorScheme.surfaceContainerHigh,
            segmentedTrackBorder = colorScheme.outlineVariant.copy(alpha = 0.26f),
            segmentedActiveColor = colorScheme.secondaryContainer,
            segmentedActiveBorder = colorScheme.outlineVariant.copy(alpha = 0.20f),
            segmentedActiveContentColor = colorScheme.onSecondaryContainer,
            chipUnselectedColor = colorScheme.surfaceContainerHigh,
            chipSecondarySelectedColor = colorScheme.secondaryContainer,
            chipSecondarySelectedContentColor = colorScheme.onSecondaryContainer,
            chipBorderColor = colorScheme.outlineVariant.copy(alpha = 0.34f),
            sectionCornerRadius = 18.dp,
            cardCornerRadius = 14.dp,
            cardInnerCornerRadius = 10.dp,
            chipCornerRadius = 16.dp,
        )
    }
}

@Composable
fun KototoroSearchOverlay(
    visible: Boolean,
    query: String,
    restingQuery: String = "",
    isQueryCommitted: Boolean = false,
    suggestionState: SearchSuggestionState,
    onRetrySuggestions: () -> Unit,
    initialSearchKind: SearchKind,
    initialSourceTypes: Set<SourceType>,
    initialContentKinds: Set<SearchContentKind>,
    languagePresets: List<SourcePreset>,
    activeLanguagePresetId: Long,
    blacklistedTagCount: Int,
    onQueryChanged: (String) -> Unit,
    onSaveSearchQuery: (String) -> Unit,
    onOpenDirectLink: (String) -> Boolean,
    onDismissRequest: () -> Unit,
    onProgressChanged: (Float) -> Unit,
    anchorRect: SearchBarMorphRect?,
    navigationInsetEdge: NavigationInsetEdge,
    visibleStartInsetDp: Dp,
    initialExtensionRequest: SearchNavigationRequest? = null,
    onSourceTypesChange: (Set<SourceType>) -> Unit,
    onContentKindsChange: (Set<SearchContentKind>) -> Unit,
    onContentSuggestionClick: (Content) -> Unit,
    onLocalEntitySuggestionClick: (LocalEntitySuggestion) -> Unit,
    onTrackingEntitySuggestionClick: (TrackingEntity) -> Unit,
    onOpenTrackingWork: (TrackingSiteItem) -> Unit,
    onOpenTrackingEntity: (TrackingEntitySearchResult) -> Unit,
    onOpenSourceResults: (SearchResultsListModel, String) -> Unit,
    onOpenFavouriteCategory: (FavouriteSearchMatch, String) -> Unit,
    onShareSelection: (Set<Content>) -> Unit,
    onSaveSelection: (Set<Content>) -> Unit,
    onFavouriteSelection: (Set<Content>) -> Unit,
    onSourceSuggestionClick: (ContentSource) -> Unit,
    onSourceToggle: (ContentSource, Boolean) -> Unit,
    onDeleteQuery: (String) -> Unit,
    onClearSearchHistory: () -> Unit = {},
    onManageLanguagePresets: () -> Unit,
    onOpenGlobalTagBlacklist: () -> Unit,
    onExitFinished: () -> Unit = {},
    libraryScope: LibrarySearchScope? = null,
    libraryQuery: String = "",
    activeMetadataService: ScrobblerService? = null,
    activeSpaceContentType: ContentType? = null,
    initialOverlayScope: SearchOverlayScope = SearchOverlayScope.Extensions,
    isExploreHost: Boolean = false,
    onLibraryScopeSelected: (Boolean) -> Unit = {},
    onActiveOverlayScopeChange: (SearchOverlayScope) -> Unit = {},
    onApplyLibrarySearch: (String) -> Unit = {},
    initialAdvancedQuery: AdvancedSearchParams? = null,
) {
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val hapticFeedback = LocalHapticFeedback.current
    val context = LocalContext.current
    val density = LocalDensity.current
    val tokens = LocalInterfaceStyleTokens.current
    val isTvPresentation = LocalUiPresentationConfig.current.isTv
    val appSettings = remember(context.applicationContext) {
        AppSettings(context.applicationContext)
    }
    val cardUiPrefs by appSettings.observeAsState(
        AppSettings.KEY_CARD_BADGES,
        AppSettings.KEY_CARD_PROGRESS_STYLE,
    ) {
        ContentCardUiPrefs(
            badges = cardBadges,
            cardProgressStyle = cardProgressStyle,
        )
    }
    val posterStyle = remember(isTvPresentation) { overlayPosterCardStyle(isTvPresentation) }
    val prefs = rememberGlassPrefsOrFallback()
    val navigationBarPadding = WindowInsets.navigationBars.asPaddingValues()
    val focusRequester = remember { FocusRequester() }
    val progressAnimatable = remember { Animatable(0f) }

    var showExtensionFilterSheet by rememberSaveable { mutableStateOf(false) }
    var showMetadataFilterSheet by rememberSaveable { mutableStateOf(false) }
    val storedSearchScope = remember { appSettings.searchScopePrefs.loadOrNull() }
    var selectedSourceTypes by rememberSaveable(stateSaver = SourceTypesSetSaver) {
        mutableStateOf(
            storedSearchScope?.sourceTypes?.ifEmpty { null }
                ?: initialSourceTypes.ifEmpty { ALL_SOURCE_TYPES },
        )
    }
    var selectedContentKinds by rememberSaveable(stateSaver = ContentKindsSetSaver) {
        mutableStateOf(
            storedSearchScope?.contentKinds?.ifEmpty { null }
                ?: initialContentKinds.ifEmpty { ALL_SEARCH_CONTENT_KINDS },
        )
    }
    var allTvBoxRepositories by rememberSaveable { mutableStateOf(storedSearchScope?.allTvBoxRepositories == true) }
    var pinnedOnly by rememberSaveable { mutableStateOf(storedSearchScope?.pinnedOnly == true) }
    var hideEmpty by rememberSaveable { mutableStateOf(storedSearchScope?.hideEmpty == true) }
    var languagePresetId by rememberSaveable {
        mutableStateOf(storedSearchScope?.languagePresetId ?: SearchFilters.PRESET_FOLLOW_GLOBAL)
    }
    var advancedValues by rememberSaveable(stateSaver = SearchAdvancedValues.Saver) {
        mutableStateOf(SearchAdvancedValues.from(initialAdvancedQuery))
    }

    var activeOverlayScope by rememberSaveable(stateSaver = SearchOverlayScopeSaver) {
        mutableStateOf(
            if (initialExtensionRequest != null) SearchOverlayScope.Extensions else initialOverlayScope,
        )
    }
    var isFieldFocused by remember { mutableStateOf(false) }
    var hasSubmittedSession by rememberSaveable { mutableStateOf(initialExtensionRequest != null) }
    var extensionResultsActive by rememberSaveable { mutableStateOf(initialExtensionRequest != null) }
    var drilledFromAll by rememberSaveable { mutableStateOf(false) }
    var selectedExtensionItemIds by remember { mutableStateOf(emptySet<Long>()) }
    var userOverrodeMetadataContext by rememberSaveable { mutableStateOf(false) }
    var pendingDismissFlush by remember { mutableStateOf(false) }

    val metadataViewModel = if (activeMetadataService != null) {
        hiltViewModel<MetadataSearchViewModel, MetadataSearchViewModel.Factory>(
            key = "unified_overlay_metadata",
        ) { factory ->
            factory.create(
                initialQuery = "",
                initialService = activeMetadataService,
                initialContentType = activeSpaceContentType,
            )
        }
    } else {
        null
    }
    val extensionsViewModel = hiltViewModel<SearchViewModel, SearchViewModel.Factory>(
        key = "unified_overlay_extensions",
    ) { factory ->
        factory.create(
            query = "",
            kind = SearchKind.SIMPLE,
            advancedTitle = "",
            advancedTags = "",
            advancedAuthor = "",
            pinnedOnly = false,
            hideEmpty = false,
            sourceTypeNames = null,
            contentKindNames = null,
        )
    }

    val metadataState = metadataViewModel?.uiState?.collectAsStateWithLifecycle()?.value
    val extensionListModels by extensionsViewModel.list.collectAsStateWithLifecycle()
    val extensionSearchState by extensionsViewModel.searchState.collectAsStateWithLifecycle()
    val extensionFavouriteMatches by extensionsViewModel.favouriteMatches.collectAsStateWithLifecycle()

    val effectiveMetadataService = metadataState?.service
        ?: (activeOverlayScope as? SearchOverlayScope.Metadata)?.service
        ?: activeMetadataService
    val libraryTitle = libraryScope?.let { stringResource(it.titleResId) }.orEmpty()
    val metadataServiceTitle = effectiveMetadataService?.let { stringResource(it.titleResId) }.orEmpty()
    val palette = rememberSpotlightOverlayPalette()
    val surfaceStyle = rememberUnifiedSearchSurfaceStyle(frosted = palette.useGlassCards)

    // Keep MetadataSearchViewModel synced to the current Explore site & Space until user overrides.
    LaunchedEffect(metadataViewModel, activeMetadataService, activeSpaceContentType, userOverrodeMetadataContext) {
        if (metadataViewModel != null && activeMetadataService != null && !userOverrodeMetadataContext) {
            metadataViewModel.syncContext(activeMetadataService, activeSpaceContentType)
        }
    }

    // Drive live debounced Metadata search (when non-blank or filtered) or cached-first Discovery browse.
    val trimmedQuery = query.trim()
    LaunchedEffect(
        metadataViewModel,
        activeOverlayScope,
        trimmedQuery,
        metadataState?.service,
        metadataState?.contentType,
        metadataState?.filter,
    ) {
        if (metadataViewModel != null && activeOverlayScope is SearchOverlayScope.Metadata) {
            if (trimmedQuery.isNotEmpty()) {
                metadataViewModel.onLiveQueryChanged(trimmedQuery)
            } else {
                metadataViewModel.onLiveQueryChanged("")
                if (metadataState?.filter?.isEmpty != false) {
                    metadataViewModel.loadBrowseIfNeeded()
                }
            }
        }
    }

    // Handle programmatic launch from Home recent search chips directly into Extensions results.
    LaunchedEffect(initialExtensionRequest?.requestId) {
        val req = initialExtensionRequest ?: return@LaunchedEffect
        activeOverlayScope = SearchOverlayScope.Extensions
        val filters = if (req.useSavedDefaults) {
            SearchFilters(
                sourceTypes = selectedSourceTypes,
                contentKinds = selectedContentKinds,
                pinnedOnly = pinnedOnly,
                hideEmpty = hideEmpty,
                allTvBoxRepositories = allTvBoxRepositories,
                languagePresetId = languagePresetId,
            )
        } else {
            SearchFilters(
                sourceTypes = req.sourceTypes.ifEmpty { selectedSourceTypes },
                contentKinds = req.contentKinds.ifEmpty { selectedContentKinds },
                pinnedOnly = req.pinnedOnly,
                hideEmpty = req.hideEmpty,
                allTvBoxRepositories = allTvBoxRepositories,
                languagePresetId = languagePresetId,
            )
        }
        selectedSourceTypes = filters.sourceTypes
        selectedContentKinds = filters.contentKinds
        allTvBoxRepositories = filters.allTvBoxRepositories
        pinnedOnly = filters.pinnedOnly
        hideEmpty = filters.hideEmpty
        advancedValues = SearchAdvancedValues.from(req.advancedQuery)
        onQueryChanged(req.query)
        hasSubmittedSession = true
        extensionResultsActive = true
        if (req.kind != SearchKind.TAG && req.query.isNotBlank()) {
            onSaveSearchQuery(req.query)
        }
        extensionsViewModel.submitSearch(
            query = req.query,
            kind = req.kind,
            advancedQuery = req.advancedQuery,
            filters = filters,
            persistScope = !req.useSavedDefaults,
        )
    }

    // Publish scope to SearchSuggestionViewModel and cancel overlay search sessions on real unmount
    // (preserving ViewModel sessions across Activity config-change recreations).
    DisposableEffect(activeOverlayScope) {
        onActiveOverlayScopeChange(activeOverlayScope)
        onDispose { onActiveOverlayScopeChange(SearchOverlayScope.Extensions) }
    }
    DisposableEffect(metadataViewModel, extensionsViewModel) {
        onDispose {
            if ((context as? Activity)?.isChangingConfigurations != true) {
                metadataViewModel?.clearSession()
                extensionsViewModel.cancelAndReset()
            }
            onProgressChanged(0f)
        }
    }

    // Sync animation progress to KototoroApp in lockstep so top-bar chrome fades on the exact frame.
    LaunchedEffect(progressAnimatable) {
        snapshotFlow { progressAnimatable.value }.collect { value ->
            onProgressChanged(value)
        }
    }

    // Spring-driven in-place expansion on enter, crisp spring retraction on exit.
    LaunchedEffect(visible, isTvPresentation, prefs.isReducedVisualEffectsEnabled) {
        if (visible) {
            if (pendingDismissFlush) {
                // Re-opened before a prior dismiss animation finished: flush stale session state first.
                pendingDismissFlush = false
                metadataViewModel?.clearSession()
                extensionsViewModel.cancelAndReset()
                advancedValues = SearchAdvancedValues()
                hasSubmittedSession = initialExtensionRequest != null
                extensionResultsActive = initialExtensionRequest != null
                drilledFromAll = false
                selectedExtensionItemIds = emptySet()
                showExtensionFilterSheet = false
                showMetadataFilterSheet = false
            }
            val animJob = launch {
                if (prefs.isReducedVisualEffectsEnabled) {
                    progressAnimatable.animateTo(1f, tween(SearchOverlayReducedAnimationMillis))
                } else {
                    progressAnimatable.animateTo(
                        targetValue = 1f,
                        animationSpec = spring(
                            dampingRatio = SearchOverlayEnterSpringDamping,
                            stiffness = SearchOverlayEnterSpringStiffness,
                            visibilityThreshold = 0.001f,
                        ),
                    )
                }
            }
            if (initialExtensionRequest == null && !hasSubmittedSession) {
                // Defer keyboard show until peak expansion so IME insets never hitch the morph.
                snapshotFlow { progressAnimatable.value >= 0.88f }.first { it }
                focusRequester.requestFocus()
                if (!isTvPresentation) {
                    keyboardController?.show()
                }
            }
            animJob.join()
        } else {
            pendingDismissFlush = true
            showExtensionFilterSheet = false
            showMetadataFilterSheet = false
            selectedExtensionItemIds = emptySet()
            focusManager.clearFocus(force = true)
            keyboardController?.hide()
            if (prefs.isReducedVisualEffectsEnabled) {
                progressAnimatable.animateTo(0f, tween(SearchOverlayReducedAnimationMillis))
            } else {
                progressAnimatable.animateTo(
                    targetValue = 0f,
                    animationSpec = spring(
                        dampingRatio = SearchOverlayExitSpringDamping,
                        stiffness = SearchOverlayExitSpringStiffness,
                        visibilityThreshold = 0.002f,
                    ),
                )
            }
            pendingDismissFlush = false
            metadataViewModel?.clearSession()
            extensionsViewModel.cancelAndReset()
            advancedValues = SearchAdvancedValues()
            onExitFinished()
        }
    }

    LaunchedEffect(selectedSourceTypes) { onSourceTypesChange(selectedSourceTypes) }
    LaunchedEffect(selectedContentKinds) { onContentKindsChange(selectedContentKinds) }

    // Favourites category picker when tapping "See all" on Favourites section in Extension results.
    LaunchedEffect(extensionFavouriteMatches) {
        extensionFavouriteMatches?.singleOrNull()?.let { match ->
            extensionsViewModel.dismissFavouriteCategories()
            onOpenFavouriteCategory(match, extensionsViewModel.query)
        }
    }
    extensionFavouriteMatches?.takeUnless { it.size == 1 }?.let { matches ->
        AlertDialog(
            onDismissRequest = extensionsViewModel::dismissFavouriteCategories,
            title = { Text(stringResource(R.string.favourites)) },
            text = {
                LazyColumn {
                    if (matches.isEmpty()) item { Text(stringResource(R.string.nothing_found)) }
                    items(matches.size) { index ->
                        val match = matches[index]
                        TextButton(onClick = {
                            extensionsViewModel.dismissFavouriteCategories()
                            onOpenFavouriteCategory(match, extensionsViewModel.query)
                        }) {
                            Text(stringResource(R.string.favourite_search_category, match.category.title, match.mangaIds.size))
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = extensionsViewModel::dismissFavouriteCategories) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
        )
    }

    fun currentExtensionFilters(): SearchFilters = SearchFilters(
        sourceTypes = selectedSourceTypes,
        contentKinds = selectedContentKinds,
        pinnedOnly = pinnedOnly,
        hideEmpty = hideEmpty,
        allTvBoxRepositories = allTvBoxRepositories,
        languagePresetId = languagePresetId,
    )

    fun openIfDirectLink(searchQuery: String): Boolean {
        if (!onOpenDirectLink(searchQuery)) return false
        onQueryChanged("")
        onDismissRequest()
        return true
    }

    fun runExtensionsSearchInPlace(
        searchQuery: String,
        searchKind: SearchKind? = null,
        advancedOverride: SearchAdvancedValues = advancedValues,
    ) {
        val request = resolveSearchRequest(searchQuery, advancedOverride, initialSearchKind, searchKind)
        if (request.isEmpty) return
        if (request.kind == SearchKind.SIMPLE && openIfDirectLink(request.query)) return
        focusManager.clearFocus()
        keyboardController?.hide()
        val filters = currentExtensionFilters()
        appSettings.searchScopePrefs.save(filters)
        if (request.kind != SearchKind.TAG && request.query.isNotBlank()) {
            onSaveSearchQuery(request.query)
        }
        selectedExtensionItemIds = emptySet()
        hasSubmittedSession = true
        extensionResultsActive = true
        extensionsViewModel.submitSearch(
            query = request.query,
            kind = request.kind,
            advancedQuery = request.advanced,
            filters = filters,
        )
    }

    // After process death the saved UI still shows results but the new ViewModel is idle: search again.
    var restorableExtensionQuery by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(Unit) {
        if (initialExtensionRequest != null || !extensionResultsActive || extensionSearchState.hasSearched) {
            return@LaunchedEffect
        }
        val restored = query.ifBlank { restorableExtensionQuery }
        val request = resolveSearchRequest(restored, advancedValues, initialSearchKind, null)
        if (request.isEmpty) {
            extensionResultsActive = false
            hasSubmittedSession = false
        } else {
            if (query.isBlank() && restored.isNotBlank()) onQueryChanged(restored)
            extensionsViewModel.submitSearch(
                query = request.query,
                kind = request.kind,
                advancedQuery = request.advanced,
                filters = currentExtensionFilters(),
                persistScope = false,
            )
        }
    }
    LaunchedEffect(extensionResultsActive, extensionSearchState.hasSearched, query) {
        if (extensionResultsActive && extensionSearchState.hasSearched) {
            restorableExtensionQuery = query.trim()
        }
    }

    fun selectOverlayScope(target: SearchOverlayScope) {
        if (target == activeOverlayScope) return
        hapticFeedback.performSelectionHapticFeedback()
        selectedExtensionItemIds = emptySet()
        drilledFromAll = false
        activeOverlayScope = target
        if (libraryScope != null) {
            onLibraryScopeSelected(target is SearchOverlayScope.Library)
        }
        when (target) {
            is SearchOverlayScope.Library -> {
                if (query.isBlank() && libraryQuery.isNotEmpty()) {
                    onQueryChanged(libraryQuery)
                }
            }

            is SearchOverlayScope.Metadata -> {
                if (trimmedQuery.isNotEmpty()) {
                    if (hasSubmittedSession) {
                        metadataViewModel?.submitQuery(trimmedQuery)
                    } else {
                        metadataViewModel?.onLiveQueryChanged(trimmedQuery)
                    }
                } else if (metadataState?.filter?.isEmpty != false) {
                    metadataViewModel?.loadBrowseIfNeeded()
                }
            }

            SearchOverlayScope.Extensions -> {
                if (hasSubmittedSession && trimmedQuery.isNotEmpty()) {
                    if (extensionsViewModel.query != trimmedQuery || !extensionSearchState.hasSearched) {
                        runExtensionsSearchInPlace(trimmedQuery)
                    } else {
                        extensionResultsActive = true
                    }
                }
            }
        }
    }

    fun submitCurrentSearch(
        searchQuery: String,
        searchKind: SearchKind? = null,
        forcedScope: SearchOverlayScope? = null,
    ) {
        val targetScope = forcedScope ?: activeOverlayScope
        when (targetScope) {
            is SearchOverlayScope.Library -> {
                focusManager.clearFocus()
                keyboardController?.hide()
                onApplyLibrarySearch(searchQuery.trim())
            }

            is SearchOverlayScope.Metadata -> {
                val trimmed = searchQuery.trim()
                if (trimmed.isEmpty() || openIfDirectLink(trimmed)) return
                focusManager.clearFocus()
                keyboardController?.hide()
                onSaveSearchQuery(trimmed)
                hasSubmittedSession = true
                metadataViewModel?.submitQuery(trimmed)
            }

            SearchOverlayScope.Extensions -> {
                if (activeOverlayScope != SearchOverlayScope.Extensions) {
                    activeOverlayScope = SearchOverlayScope.Extensions
                }
                runExtensionsSearchInPlace(searchQuery, searchKind)
            }
        }
    }

    // Local suggestion stabilization (for Library, blank Metadata Recent Queries, and typing Extensions).
    val matchesCurrentSuggestion = suggestionState.query == trimmedQuery &&
        suggestionState.overlayScope == activeOverlayScope
    var settledSuggestionState by remember(activeOverlayScope) {
        mutableStateOf<SearchSuggestionState?>(null)
    }
    LaunchedEffect(suggestionState, matchesCurrentSuggestion) {
        if (matchesCurrentSuggestion && !suggestionState.isLoading) {
            settledSuggestionState = suggestionState
        }
    }
    val displayedSuggestionState = when {
        matchesCurrentSuggestion && !suggestionState.isLoading -> suggestionState
        settledSuggestionState != null && trimmedQuery.isNotEmpty() -> settledSuggestionState!!
        matchesCurrentSuggestion -> suggestionState
        else -> SearchSuggestionState(
            query = trimmedQuery,
            isLoading = true,
            overlayScope = activeOverlayScope,
        )
    }
    val recentQueries = remember(displayedSuggestionState.items) {
        displayedSuggestionState.items
            .filterIsInstance<SearchSuggestionItem.RecentQuery>()
            .map { it.query }
            .distinct()
    }
    val isMetadataActive = activeOverlayScope is SearchOverlayScope.Metadata &&
        metadataState != null &&
        (trimmedQuery.isNotEmpty() || !metadataState.filter.isEmpty)
    val isMetadataBlankBrowse = activeOverlayScope is SearchOverlayScope.Metadata &&
        metadataState != null &&
        trimmedQuery.isEmpty() &&
        metadataState.filter.isEmpty
    val isExtensionResultsShown = activeOverlayScope == SearchOverlayScope.Extensions && extensionResultsActive
    val showInlineSpinner = when {
        isMetadataActive -> metadataState.isLoading
        isMetadataBlankBrowse -> false
        isExtensionResultsShown -> extensionSearchState.isSearching
        else -> !matchesCurrentSuggestion || suggestionState.isLoading || suggestionState.isRemoteLoading
    }

    // Back navigation hierarchy: sheet -> selection -> "See all" drill-down -> dismiss overlay.
    BackHandler {
        when {
            showMetadataFilterSheet -> showMetadataFilterSheet = false
            showExtensionFilterSheet -> showExtensionFilterSheet = false
            selectedExtensionItemIds.isNotEmpty() -> selectedExtensionItemIds = emptySet()
            activeOverlayScope is SearchOverlayScope.Metadata &&
                drilledFromAll &&
                trimmedQuery.isNotEmpty() &&
                metadataState != null &&
                metadataState.entityFilter != MetadataEntityFilter.ALL &&
                MetadataEntityFilter.ALL in metadataState.supportedEntityFilters -> {
                drilledFromAll = false
                metadataViewModel.selectEntityFilter(MetadataEntityFilter.ALL)
            }

            else -> onDismissRequest()
        }
    }

    val progressProvider: () -> Float = remember(progressAnimatable) {
        { progressAnimatable.value }
    }
    val overlayScrollOverlap = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(activeOverlayScope, isMetadataActive, isMetadataBlankBrowse, isExtensionResultsShown) {
        overlayScrollOverlap.floatValue = 0f
    }
    val selectedExtensionItems = remember(selectedExtensionItemIds, extensionListModels) {
        extensionsViewModel.getItems(selectedExtensionItemIds)
    }
    val isSelectionAllNonLocal = selectedExtensionItems.none { it.isLocal }
    val filterSummary = searchFilterSummaryLabels(
        allTvBoxRepositories = allTvBoxRepositories,
        sourceTypes = selectedSourceTypes,
        contentKinds = selectedContentKinds,
        pinnedOnly = pinnedOnly,
        hideEmpty = hideEmpty,
        languagePresetTitle = languagePresets.firstOrNull {
            it.id == SearchFilters(languagePresetId = languagePresetId)
                .resolveLanguagePresetId(activeLanguagePresetId)
        }?.title,
    )
    val edgeBlurRadius = immersiveEdgeBlurRadius()
    val isTopImmersiveEdge = prefs.isTopImmersiveEdgeEnabled
    val shouldRecordOverlayBackdrop = palette.useGlassCards || (edgeBlurRadius > 0.dp && isTopImmersiveEdge)
    val overlaySceneBackdrop = if (shouldRecordOverlayBackdrop) rememberLayerBackdrop() else null
    // Only refract the overlay scene when glass cards are enabled; when glass/MENU tuning is off,
    // pass null so the search bar never samples the hidden underlying page through an opaque curtain.
    val chromeBackdrop = if (palette.useGlassCards) overlaySceneBackdrop else null
    val chromeLayerBackdrop = if (palette.useGlassCards) overlaySceneBackdrop else null

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val statusBarTopPx = with(density) {
            WindowInsets.statusBarsIgnoringVisibility.asPaddingValues().calculateTopPadding().toPx()
        }
        val mainTopBarHeightPx = with(density) { tokens.mainTopBarHeight.toPx() }
        val pillHeightPx = with(density) { tokens.topBarButtonSize.toPx() }
        val targetRowTopPx = statusBarTopPx + (mainTopBarHeightPx - pillHeightPx) / 2f

        val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
        val containerWidthPx = with(density) { maxWidth.toPx() }
        val visibleStartInsetPx = with(density) { visibleStartInsetDp.toPx() }
        val insetOnPhysicalLeft = navigationInsetEdge == NavigationInsetEdge.LEFT ||
            (navigationInsetEdge == NavigationInsetEdge.START && !isRtl)
        val insetOnPhysicalRight = navigationInsetEdge == NavigationInsetEdge.RIGHT ||
            (navigationInsetEdge == NavigationInsetEdge.START && isRtl)
        val laneLeftPx = if (insetOnPhysicalLeft) visibleStartInsetPx else 0f
        val laneRightPx = if (insetOnPhysicalRight) {
            (containerWidthPx - visibleStartInsetPx).coerceAtLeast(laneLeftPx)
        } else {
            containerWidthPx
        }
        val laneWidthPx = (laneRightPx - laneLeftPx).coerceAtLeast(pillHeightPx * 2f)
        val edgePadPx = with(density) { CompactTopBarHorizontalPadding.toPx() }
        val maxContentWidthPx = with(density) { SearchOverlayMaxContentWidth.toPx() }
        val targetRowWidthPx = (laneWidthPx - edgePadPx * 2f).coerceIn(pillHeightPx * 2f, maxContentWidthPx)
        val targetRowLeftPx = laneLeftPx + (laneWidthPx - targetRowWidthPx) / 2f
        val contentColumnStartPx = if (isRtl) {
            (containerWidthPx - targetRowLeftPx - targetRowWidthPx).coerceAtLeast(0f)
        } else {
            targetRowLeftPx
        }
        val contentColumnStartDp = with(density) { contentColumnStartPx.toDp() }
        val contentColumnWidthDp = with(density) { targetRowWidthPx.toDp() }
        val contentTopOffsetDp = with(density) { (statusBarTopPx + mainTopBarHeightPx).toDp() }
        val estimatedHeaderExtraPx = with(density) { 86.dp.roundToPx() }
        var floatingHeaderExtraHeightPx by remember { mutableIntStateOf(estimatedHeaderExtraPx) }
        val floatingHeaderHeightDp = contentTopOffsetDp + with(density) { floatingHeaderExtraHeightPx.toDp() } + 6.dp
        val navBarBottomPadding = navigationBarPadding.calculateBottomPadding()

        // 1. Recorded overlay scene: full-screen edge-clamped blur curtain + full-bleed scrollable
        // content (so items scroll smoothly all the way behind the floating header instead of
        // hard-clipping below the filter row).
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (overlaySceneBackdrop != null) {
                        Modifier.layerBackdrop(overlaySceneBackdrop)
                    } else {
                        Modifier
                    },
                ),
        ) {
            SearchOverlayBlurCurtain(
                progressProvider = progressProvider,
                modifier = Modifier.fillMaxSize(),
            )

            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .imePadding()
                    .padding(start = contentColumnStartDp)
                    .width(contentColumnWidthDp)
                    .graphicsLayer {
                        val contentAlpha = ((progressProvider() - 0.16f) / 0.62f).coerceIn(0f, 1f)
                        alpha = contentAlpha
                        translationY = (1f - contentAlpha) * 12.dp.toPx()
                    }
                    .then(if (isTvPresentation) Modifier.focusGroup() else Modifier),
            ) {
                when {
                    isMetadataActive -> {
                        val isTypingPhase = isFieldFocused && !hasSubmittedSession && !metadataState.isFilteredBrowse
                        UnifiedMetadataResultsContent(
                            state = metadataState,
                            isTypingPhase = isTypingPhase,
                            surfaceStyle = surfaceStyle,
                            topPadding = floatingHeaderHeightDp,
                            bottomPadding = navBarBottomPadding,
                            horizontalPadding = 0.dp,
                            onWorkClick = { item ->
                                focusManager.clearFocus()
                                keyboardController?.hide()
                                if (trimmedQuery.isNotEmpty()) onSaveSearchQuery(trimmedQuery)
                                onOpenTrackingWork(item)
                            },
                            onEntityClick = { entity ->
                                focusManager.clearFocus()
                                keyboardController?.hide()
                                if (trimmedQuery.isNotEmpty()) onSaveSearchQuery(trimmedQuery)
                                onOpenTrackingEntity(entity)
                            },
                            onSeeAllFilter = { filter ->
                                focusManager.clearFocus()
                                keyboardController?.hide()
                                hasSubmittedSession = true
                                drilledFromAll = true
                                metadataViewModel.selectEntityFilter(filter)
                            },
                            onLoadMore = { metadataViewModel.loadNextPage() },
                            onRetry = { metadataViewModel.retry() },
                            onRetryLoadMore = { metadataViewModel.retryNextPage() },
                            onRetryEntity = { metadataViewModel.retryEntity(it) },
                            onSwitchToExtensions = {
                                hasSubmittedSession = true
                                selectOverlayScope(SearchOverlayScope.Extensions)
                            },
                            onScrollOverlapChanged = { overlayScrollOverlap.floatValue = it },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }

                    isMetadataBlankBrowse -> {
                        UnifiedMetadataBrowseContent(
                            state = metadataState,
                            serviceTitle = metadataServiceTitle,
                            surfaceStyle = surfaceStyle,
                            topPadding = floatingHeaderHeightDp,
                            bottomPadding = navBarBottomPadding,
                            onSelectCategory = { categoryId ->
                                hapticFeedback.performSelectionHapticFeedback()
                                metadataViewModel.selectBrowseCategory(categoryId)
                            },
                            onWorkClick = onOpenTrackingWork,
                            onRetry = { metadataViewModel.retryBrowse() },
                            recentQueriesSlot = if (recentQueries.isNotEmpty()) {
                                {
                                    CompactRecentQueriesPillSection(
                                        queries = recentQueries,
                                        palette = palette,
                                        onQueryClick = { recentQuery ->
                                            onQueryChanged(recentQuery)
                                            submitCurrentSearch(recentQuery)
                                        },
                                        onDeleteQuery = { recentQuery ->
                                            hapticFeedback.performSelectionHapticFeedback()
                                            onDeleteQuery(recentQuery)
                                        },
                                        onClearAll = onClearSearchHistory,
                                    )
                                }
                            } else {
                                null
                            },
                            onScrollOverlapChanged = { overlayScrollOverlap.floatValue = it },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }

                    isExtensionResultsShown -> {
                        UnifiedExtensionResultsContent(
                            listModels = extensionListModels,
                            searchState = extensionSearchState,
                            posterStyle = posterStyle,
                            cardUiPrefs = cardUiPrefs,
                            surfaceStyle = surfaceStyle,
                            selectedItemsIds = selectedExtensionItemIds,
                            selectionEnabled = selectedExtensionItemIds.isNotEmpty(),
                            topPadding = floatingHeaderHeightDp,
                            bottomPadding = navBarBottomPadding,
                            horizontalPadding = 0.dp,
                            metadataServiceTitle = metadataServiceTitle.takeIf { effectiveMetadataService != null },
                            onSwitchToMetadata = effectiveMetadataService?.let { service ->
                                {
                                    hasSubmittedSession = true
                                    selectOverlayScope(SearchOverlayScope.Metadata(service))
                                }
                            },
                            header = null,
                            onRetryFailed = { extensionsViewModel.retryFailedSources() },
                            onRetrySource = { section -> extensionsViewModel.retrySource(section) },
                            onSectionClick = { section ->
                                if (section.titleResId == R.string.favourites) {
                                    extensionsViewModel.showFavouriteCategories(section.list.map { it.id })
                                } else {
                                    onOpenSourceResults(section, extensionsViewModel.query.ifBlank { trimmedQuery })
                                }
                            },
                            onItemClick = { item ->
                                if (selectedExtensionItemIds.isNotEmpty()) {
                                    hapticFeedback.performSelectionHapticFeedback()
                                    selectedExtensionItemIds = selectedExtensionItemIds.toggleId(item.id)
                                } else {
                                    onContentSuggestionClick(item.toContentWithOverride())
                                }
                            },
                            onItemLongClick = { item ->
                                hapticFeedback.performSelectionHapticFeedback()
                                selectedExtensionItemIds = selectedExtensionItemIds.toggleId(item.id)
                            },
                            onContinueSearch = { extensionsViewModel.continueSearch() },
                            onAdjustFilters = {
                                focusManager.clearFocus()
                                keyboardController?.hide()
                                showExtensionFilterSheet = true
                            },
                            onScrollOverlapChanged = { overlayScrollOverlap.floatValue = it },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }

                    else -> {
                        SpotlightSuggestionList(
                            state = displayedSuggestionState,
                            activeScope = activeOverlayScope,
                            libraryTitle = libraryTitle,
                            activeLibraryQuery = libraryQuery,
                            metadataService = effectiveMetadataService,
                            metadataServiceTitle = metadataServiceTitle,
                            rawQuery = trimmedQuery,
                            isInlineLoading = showInlineSpinner,
                            onClearLibraryFilter = {
                                onQueryChanged("")
                                submitCurrentSearch("", forcedScope = activeOverlayScope)
                            },
                            onSwitchToExtensions = {
                                selectOverlayScope(SearchOverlayScope.Extensions)
                            },
                            onSwitchToMetadata = { service ->
                                selectOverlayScope(SearchOverlayScope.Metadata(service))
                            },
                            onSubmitExtensionsPrompt = {
                                runExtensionsSearchInPlace(trimmedQuery)
                            },
                            onSubmitLibraryQuery = {
                                submitCurrentSearch(query, forcedScope = activeOverlayScope)
                            },
                            onRetrySuggestions = onRetrySuggestions,
                            topPadding = floatingHeaderHeightDp,
                            bottomPadding = navBarBottomPadding,
                            onRecentQueryClick = { recentQuery ->
                                onQueryChanged(recentQuery)
                                submitCurrentSearch(recentQuery)
                            },
                            onRecentQueryCompleteClick = { recentQuery ->
                                onQueryChanged(recentQuery)
                            },
                            onClearSearchHistory = onClearSearchHistory,
                            onHintClick = { hint ->
                                onQueryChanged(hint)
                                submitCurrentSearch(hint)
                            },
                            onAuthorSuggestionClick = { author ->
                                onQueryChanged(author)
                                submitCurrentSearch(
                                    author,
                                    searchKind = SearchKind.AUTHOR,
                                    forcedScope = SearchOverlayScope.Extensions,
                                )
                            },
                            onContentSuggestionClick = onContentSuggestionClick,
                            onLocalEntitySuggestionClick = onLocalEntitySuggestionClick,
                            onTrackingEntitySuggestionClick = onTrackingEntitySuggestionClick,
                            onTagSuggestionClick = { tag ->
                                onQueryChanged(tag.title)
                                submitCurrentSearch(
                                    tag.title,
                                    searchKind = SearchKind.TAG,
                                    forcedScope = SearchOverlayScope.Extensions,
                                )
                            },
                            onSourceSuggestionClick = { source ->
                                onSourceSuggestionClick(source)
                                onDismissRequest()
                            },
                            onSourceToggle = onSourceToggle,
                            onDeleteQuery = onDeleteQuery,
                            palette = palette,
                            surfaceStyle = surfaceStyle,
                            onScrollOverlapChanged = { overlayScrollOverlap.floatValue = it },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }

        // 2. Top immersive blur + tint gradient layer (matching Favourites/Explore) so scrolling
        // cards glide smoothly behind the floating search bar, segmented scope bar, and filter row.
        SearchOverlayTopImmersiveEdge(
            backdrop = overlaySceneBackdrop,
            visible = visible,
            isTopImmersiveEdge = isTopImmersiveEdge,
            edgeBlurRadius = edgeBlurRadius,
            immersiveStrengthPercent = prefs.immersiveStrengthPercent,
            height = floatingHeaderHeightDp + 18.dp,
            scrollOverlapState = overlayScrollOverlap,
            progressProvider = progressProvider,
        )

        // 3. Floating search chrome (Segmented Scope Bar, Contextual Tools Row, and Morphing
        // Liquid Glass Search Bar) sampling the blurred overlay scene directly (no gray tint).
        CompositionLocalProvider(
            LocalLiquidGlassBackdrop provides chromeBackdrop,
            LocalLiquidGlassLayerBackdrop provides chromeLayerBackdrop,
        ) {
            Column(
                modifier = Modifier
                    .padding(start = contentColumnStartDp, top = contentTopOffsetDp)
                    .width(contentColumnWidthDp)
                    .onGloballyPositioned { coords ->
                        val measured = coords.size.height
                        if (floatingHeaderExtraHeightPx != measured) {
                            floatingHeaderExtraHeightPx = measured
                        }
                    }
                    .graphicsLayer {
                        val contentAlpha = ((progressProvider() - 0.16f) / 0.62f).coerceIn(0f, 1f)
                        alpha = contentAlpha
                        translationY = (1f - contentAlpha) * -6.dp.toPx()
                    }
                    .then(if (isTvPresentation) Modifier.focusGroup() else Modifier),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                UnifiedScopeSegmentedControl(
                    activeScope = activeOverlayScope,
                    libraryScope = libraryScope,
                    libraryTitle = libraryTitle,
                    metadataService = effectiveMetadataService,
                    metadataState = metadataState,
                    isExploreHost = isExploreHost,
                    onSelectScope = ::selectOverlayScope,
                    onSelectMetadataService = { candidate ->
                        userOverrodeMetadataContext = true
                        metadataViewModel?.selectService(candidate)
                        activeOverlayScope = SearchOverlayScope.Metadata(candidate)
                    },
                    palette = palette,
                    modifier = Modifier.fillMaxWidth(),
                )

                UnifiedContextualToolsRow(
                    activeScope = activeOverlayScope,
                    metadataState = metadataState,
                    isQueryNonBlank = trimmedQuery.isNotEmpty(),
                    hasActiveLibraryFilter = libraryQuery.isNotEmpty(),
                    libraryTitle = libraryTitle,
                    onClearLibraryFilter = {
                        onQueryChanged("")
                        submitCurrentSearch("", forcedScope = activeOverlayScope)
                    },
                    onSelectMetadataContentType = { contentType ->
                        userOverrodeMetadataContext = true
                        metadataViewModel?.selectContentType(contentType)
                    },
                    onSelectMetadataEntityFilter = { filter ->
                        drilledFromAll = false
                        metadataViewModel?.selectEntityFilter(filter)
                    },
                    onOpenMetadataFilters = {
                        focusManager.clearFocus()
                        keyboardController?.hide()
                        metadataViewModel?.ensureFilterCatalogLoaded()
                        showMetadataFilterSheet = true
                    },
                    onResetMetadataFilters = {
                        metadataViewModel?.resetFilter()
                    },
                    advancedValues = advancedValues,
                    onRemoveCriterion = { field ->
                        val updated = advancedValues.with(field, "")
                        advancedValues = updated
                        if (extensionResultsActive) {
                            if (trimmedQuery.isNotEmpty() || !updated.isBlank) {
                                runExtensionsSearchInPlace(query, advancedOverride = updated)
                            } else {
                                extensionResultsActive = false
                                extensionsViewModel.cancelAndReset()
                            }
                        }
                    },
                    onOpenExtensionFilters = {
                        focusManager.clearFocus()
                        keyboardController?.hide()
                        showExtensionFilterSheet = true
                    },
                    filterSummary = filterSummary,
                    palette = palette,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            if (isExtensionResultsShown && selectedExtensionItemIds.isNotEmpty()) {
                KototoroSelectionTopBar(
                    selectedCount = selectedExtensionItemIds.size,
                    isAllNonLocal = isSelectionAllNonLocal,
                    isSingleSelection = selectedExtensionItemIds.size == 1,
                    supportedActions = buildSet {
                        add(SelectionAction.SHARE)
                        add(SelectionAction.FAVOURITE)
                        if (isSelectionAllNonLocal) add(SelectionAction.SAVE)
                    },
                    includeContextualActions = false,
                    onClearSelection = { selectedExtensionItemIds = emptySet() },
                    onActionClick = { action ->
                        when (action) {
                            SelectionAction.SHARE -> {
                                onShareSelection(selectedExtensionItems)
                                selectedExtensionItemIds = emptySet()
                            }

                            SelectionAction.FAVOURITE -> {
                                onFavouriteSelection(selectedExtensionItems)
                                selectedExtensionItemIds = emptySet()
                            }

                            SelectionAction.SAVE -> {
                                if (isSelectionAllNonLocal) {
                                    onSaveSelection(selectedExtensionItems)
                                    selectedExtensionItemIds = emptySet()
                                }
                            }

                            else -> Unit
                        }
                    },
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(start = contentColumnStartDp)
                        .width(contentColumnWidthDp),
                )
            } else {
                val restingPlaceholder = stringResource(R.string.search_bar_placeholder)
                val placeholder = when (activeOverlayScope) {
                    is SearchOverlayScope.Library -> stringResource(R.string.library_search_placeholder, libraryTitle)
                    is SearchOverlayScope.Metadata -> stringResource(R.string.search_metadata_placeholder, metadataServiceTitle)
                    SearchOverlayScope.Extensions -> stringResource(R.string.search_content)
                }
                val submitEnabled = when (activeOverlayScope) {
                    is SearchOverlayScope.Library -> query.isNotBlank() || libraryQuery.isNotEmpty()
                    is SearchOverlayScope.Metadata -> query.isNotBlank()
                    SearchOverlayScope.Extensions -> query.isNotBlank() || !advancedValues.isBlank
                }
                UnifiedMorphingSearchBar(
                    query = query,
                    onQueryChange = { updated ->
                        onQueryChanged(updated)
                        val updatedTrimmed = updated.trim()
                        if (updatedTrimmed.isEmpty()) {
                            drilledFromAll = false
                        }
                        if (updatedTrimmed != trimmedQuery) {
                            hasSubmittedSession = false
                            if (extensionResultsActive) {
                                extensionResultsActive = false
                                selectedExtensionItemIds = emptySet()
                            }
                        }
                    },
                    onClearQuery = {
                        hasSubmittedSession = false
                        extensionResultsActive = false
                        selectedExtensionItemIds = emptySet()
                        drilledFromAll = false
                        extensionsViewModel.cancelAndReset()
                        metadataViewModel?.onLiveQueryChanged("")
                        focusRequester.requestFocus()
                        if (!isTvPresentation) keyboardController?.show()
                    },
                    onSubmit = { submitCurrentSearch(query) },
                    onCloseClick = onDismissRequest,
                    placeholder = placeholder,
                    restingPlaceholder = restingPlaceholder,
                    restingQuery = restingQuery,
                    isDismissing = !visible,
                    isQueryCommitted = isQueryCommitted,
                    submitEnabled = submitEnabled,
                    isLoading = showInlineSpinner,
                    progressProvider = progressProvider,
                    anchorRect = anchorRect,
                    targetRowLeftPx = targetRowLeftPx,
                    targetRowTopPx = targetRowTopPx,
                    targetRowWidthPx = targetRowWidthPx,
                    focusRequester = focusRequester,
                    onFieldFocusChanged = { focused -> isFieldFocused = focused },
                )
            }
        }
    }

    CompositionLocalProvider(
        LocalLiquidGlassBackdrop provides chromeBackdrop,
        LocalLiquidGlassLayerBackdrop provides chromeLayerBackdrop,
    ) {
        if (showMetadataFilterSheet && metadataState != null) {
            MetadataFilterSheet(
                serviceTitle = metadataServiceTitle,
                filter = metadataState.filter,
                capabilities = metadataState.filterCapabilities,
                catalog = metadataState.filterCatalog,
                isCatalogLoading = metadataState.isFilterCatalogLoading,
                isCatalogError = metadataState.filterCatalogError,
                onRequestCatalog = metadataViewModel::ensureFilterCatalogLoaded,
                onApply = { applied ->
                    metadataViewModel.applyFilter(applied)
                    if (!applied.isEmpty) {
                        hasSubmittedSession = true
                    }
                },
                onDismissRequest = { showMetadataFilterSheet = false },
            )
        }

        if (showExtensionFilterSheet) {
            SearchFilterSheet(
                sourceTypes = selectedSourceTypes,
                contentKinds = selectedContentKinds,
                pinnedOnly = pinnedOnly,
                hideEmpty = hideEmpty,
                allTvBoxRepositories = allTvBoxRepositories,
                languagePresets = languagePresets,
                activeLanguagePresetId = languagePresetId,
                resolvedLanguagePresetId = activeLanguagePresetId,
                blacklistedTagCount = blacklistedTagCount,
                advancedValues = advancedValues,
                onApply = { filters ->
                    selectedSourceTypes = filters.sourceTypes
                    selectedContentKinds = filters.contentKinds
                    allTvBoxRepositories = filters.allTvBoxRepositories
                    pinnedOnly = filters.pinnedOnly
                    hideEmpty = filters.hideEmpty
                    languagePresetId = filters.languagePresetId
                    appSettings.searchScopePrefs.save(filters)
                    if (extensionResultsActive) {
                        extensionsViewModel.applyFilters(filters)
                    }
                },
                onApplyWithAdvanced = { filters, updatedAdvanced ->
                    val advancedChanged = updatedAdvanced != advancedValues
                    selectedSourceTypes = filters.sourceTypes
                    selectedContentKinds = filters.contentKinds
                    allTvBoxRepositories = filters.allTvBoxRepositories
                    pinnedOnly = filters.pinnedOnly
                    hideEmpty = filters.hideEmpty
                    languagePresetId = filters.languagePresetId
                    advancedValues = updatedAdvanced
                    if (extensionResultsActive || (advancedChanged && !updatedAdvanced.isBlank)) {
                        val hasCriteria = trimmedQuery.isNotEmpty() || !updatedAdvanced.isBlank
                        extensionResultsActive = hasCriteria
                        if (hasCriteria) {
                            hasSubmittedSession = true
                            focusManager.clearFocus()
                            keyboardController?.hide()
                            if (trimmedQuery.isNotEmpty()) {
                                onSaveSearchQuery(trimmedQuery)
                            }
                        } else {
                            hasSubmittedSession = false
                        }
                        val resolved = resolveSearchRequest(query, updatedAdvanced, initialSearchKind, null)
                        extensionsViewModel.applyFiltersAndAdvanced(
                            filters = filters,
                            query = resolved.query,
                            advancedQuery = resolved.advanced,
                        )
                    } else {
                        appSettings.searchScopePrefs.save(filters)
                    }
                },
                onManageLanguagePresets = onManageLanguagePresets,
                onOpenGlobalTagBlacklist = onOpenGlobalTagBlacklist,
                onDismissRequest = { showExtensionFilterSheet = false },
            )
        }
    }
}

/**
 * Top progressive blur + tint edge above the search overlay's scrollable content, matching the
 * main shell's Favourites/Explore immersive top bar treatment. Isolated into its own composable so
 * reading [scrollOverlapState] during the initial 48dp scroll ramp never recomposes the overlay.
 */
@Composable
private fun BoxScope.SearchOverlayTopImmersiveEdge(
    backdrop: Backdrop?,
    visible: Boolean,
    isTopImmersiveEdge: Boolean,
    edgeBlurRadius: Dp,
    immersiveStrengthPercent: Int,
    height: Dp,
    scrollOverlapState: FloatState,
    progressProvider: () -> Float,
) {
    val overlap = scrollOverlapState.floatValue
    if (overlap <= 0.001f) return
    val baseColor = MaterialTheme.colorScheme.surface.copy(alpha = 1f)
    if (!isTopImmersiveEdge) {
        // Fallback when Top Immersive Edge is disabled: draw a clean tonal scrim (no blur)
        // behind the floating header once scrolled so cards never bleed raw through translucent tabs.
        ImmersiveEdgeGradient(
            height = height,
            color = baseColor.copy(alpha = 0.94f),
            edge = ImmersiveEdge.TOP,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .graphicsLayer {
                    val overlayAlpha = ((progressProvider() - 0.16f) / 0.62f).coerceIn(0f, 1f)
                    alpha = overlap * overlayAlpha
                },
        )
        return
    }
    val isEdgeBlurred = backdrop != null && edgeBlurRadius > 0.dp
    val topEdgeBlurRadius = edgeBlurRadius * overlap
    if (backdrop != null && topEdgeBlurRadius > 0.dp) {
        ImmersiveEdgeBlur(
            backdrop = backdrop,
            edge = ImmersiveEdge.TOP,
            height = height,
            radius = topEdgeBlurRadius,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .graphicsLayer {
                    val overlayAlpha = ((progressProvider() - 0.16f) / 0.62f).coerceIn(0f, 1f)
                    alpha = if (visible) overlayAlpha else overlayAlpha * overlap
                },
        )
    }
    val strength = (immersiveStrengthPercent.coerceIn(0, 100)) / 100f
    val edgeTintScale = if (isEdgeBlurred) ImmersiveEdgeBlurTintScale else 1f
    val tintAlpha = ((0.72f + (0.98f - 0.72f) * strength) * edgeTintScale).coerceIn(0f, 1f)
    ImmersiveEdgeGradient(
        height = height,
        color = baseColor.copy(alpha = tintAlpha),
        edge = ImmersiveEdge.TOP,
        modifier = Modifier
            .align(Alignment.TopCenter)
            .fillMaxWidth()
            .graphicsLayer {
                val overlayAlpha = ((progressProvider() - 0.16f) / 0.62f).coerceIn(0f, 1f)
                alpha = overlap * overlayAlpha
            },
    )
}

/**
 * Full-width iOS 26-style frosted segmented control dedicating Row 2 exclusively to scope
 * selection so filter and advanced controls on Row 3 never fight for horizontal space.
 */
@Composable
private fun UnifiedScopeSegmentedControl(
    activeScope: SearchOverlayScope,
    libraryScope: LibrarySearchScope?,
    libraryTitle: String,
    metadataService: ScrobblerService?,
    metadataState: MetadataSearchUiState?,
    isExploreHost: Boolean,
    onSelectScope: (SearchOverlayScope) -> Unit,
    onSelectMetadataService: (ScrobblerService) -> Unit,
    palette: SpotlightOverlayPalette,
    modifier: Modifier = Modifier,
) {
    val orderedScopes = remember(libraryScope, metadataService, isExploreHost) {
        buildList {
            if (libraryScope != null) {
                add(SearchOverlayScope.Library(libraryScope))
                add(SearchOverlayScope.Extensions)
                if (metadataService != null) add(SearchOverlayScope.Metadata(metadataService))
            } else if (isExploreHost && metadataService != null) {
                add(SearchOverlayScope.Metadata(metadataService))
                add(SearchOverlayScope.Extensions)
            } else {
                add(SearchOverlayScope.Extensions)
                if (metadataService != null) add(SearchOverlayScope.Metadata(metadataService))
            }
        }
    }
    if (orderedScopes.size <= 1) return

    val trackShape = RoundedCornerShape(19.dp)
    val segmentShape = RoundedCornerShape(16.dp)
    Surface(
        modifier = modifier.height(38.dp),
        shape = trackShape,
        color = palette.segmentedTrackColor,
        border = BorderStroke(0.5.dp, palette.segmentedTrackBorder),
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            orderedScopes.forEach { scope ->
                val selected = when {
                    scope is SearchOverlayScope.Metadata && activeScope is SearchOverlayScope.Metadata -> true
                    else -> scope == activeScope
                }
                when (scope) {
                    is SearchOverlayScope.Library -> {
                        SegmentedScopeItem(
                            label = libraryTitle,
                            selected = selected,
                            shape = segmentShape,
                            palette = palette,
                            onClick = { onSelectScope(scope) },
                            modifier = Modifier.weight(1f),
                        )
                    }

                    SearchOverlayScope.Extensions -> {
                        SegmentedScopeItem(
                            label = stringResource(R.string.search_scope_extensions),
                            selected = selected,
                            shape = segmentShape,
                            palette = palette,
                            onClick = { onSelectScope(scope) },
                            modifier = Modifier.weight(1f),
                        )
                    }

                    is SearchOverlayScope.Metadata -> {
                        val displayedService = metadataState?.service ?: scope.service
                        val canSwitchSite = selected &&
                            metadataState != null &&
                            metadataState.availableServices.size > 1
                        var siteMenuExpanded by remember { mutableStateOf(false) }
                        val iconTint = scrobblerIconTint(displayedService.iconResId)
                        Box(modifier = Modifier.weight(1f)) {
                            SegmentedScopeItem(
                                label = stringResource(displayedService.titleResId),
                                selected = selected,
                                shape = segmentShape,
                                palette = palette,
                                onClick = {
                                    if (canSwitchSite) {
                                        siteMenuExpanded = true
                                    } else {
                                        onSelectScope(SearchOverlayScope.Metadata(displayedService))
                                    }
                                },
                                leadingIcon = {
                                    Icon(
                                        painter = rememberSafePainter(displayedService.iconResId),
                                        contentDescription = null,
                                        tint = if (selected && iconTint != Color.Unspecified) {
                                            palette.segmentedActiveContentColor
                                        } else {
                                            iconTint
                                        },
                                        modifier = Modifier.size(15.dp),
                                    )
                                },
                                trailingIcon = if (canSwitchSite) {
                                    {
                                        Icon(
                                            imageVector = Icons.Filled.KeyboardArrowDown,
                                            contentDescription = null,
                                            modifier = Modifier.size(15.dp),
                                        )
                                    }
                                } else {
                                    null
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            if (canSwitchSite) {
                                GlassDropdownMenu(
                                    expanded = siteMenuExpanded,
                                    onDismissRequest = { siteMenuExpanded = false },
                                    offset = DpOffset(0.dp, 6.dp),
                                ) {
                                    metadataState.availableServices.forEach { candidate ->
                                        TvDropdownMenuItem(
                                            text = { Text(stringResource(candidate.titleResId)) },
                                            leadingIcon = {
                                                Icon(
                                                    painter = rememberSafePainter(candidate.iconResId),
                                                    contentDescription = null,
                                                    tint = scrobblerIconTint(candidate.iconResId),
                                                    modifier = Modifier.size(18.dp),
                                                )
                                            },
                                            trailingIcon = if (candidate == metadataState.service) {
                                                {
                                                    Icon(
                                                        imageVector = Icons.Filled.Check,
                                                        contentDescription = null,
                                                        modifier = Modifier.size(16.dp),
                                                    )
                                                }
                                            } else {
                                                null
                                            },
                                            onClick = {
                                                siteMenuExpanded = false
                                                onSelectMetadataService(candidate)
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
    }
}

@Composable
private fun SegmentedScopeItem(
    label: String,
    selected: Boolean,
    shape: RoundedCornerShape,
    palette: SpotlightOverlayPalette,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
) {
    val contentColor = if (selected) {
        palette.segmentedActiveContentColor
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    Box(
        modifier = modifier
            .fillMaxHeight()
            .clip(shape)
            .then(
                if (selected) {
                    Modifier
                        .background(palette.segmentedActiveColor, shape)
                        .border(0.5.dp, palette.segmentedActiveBorder, shape)
                } else {
                    Modifier
                },
            )
            .tvFocusable(shape = shape, addFocusTarget = false)
            .semantics { this.selected = selected }
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides contentColor) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                leadingIcon?.invoke()
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                trailingIcon?.invoke()
            }
        }
    }
}

/**
 * Dedicated full-width Row 3 for strictly scope-appropriate filters and entity controls:
 * - **Metadata:** Media type dropdown + capability-driven Metadata Filters (+ entity tabs when searching
 *   + active filter summary pills). Never shows Extension options or forces a scope switch.
 * - **Extensions:** Merged Extensions + Advanced Filters button + removable criteria & filter summary chips.
 * - **Library:** Only shows active library filter clear chip when present.
 */
@Composable
private fun UnifiedContextualToolsRow(
    activeScope: SearchOverlayScope,
    metadataState: MetadataSearchUiState?,
    isQueryNonBlank: Boolean,
    hasActiveLibraryFilter: Boolean,
    libraryTitle: String,
    onClearLibraryFilter: () -> Unit,
    onSelectMetadataContentType: (ContentType?) -> Unit,
    onSelectMetadataEntityFilter: (MetadataEntityFilter) -> Unit,
    onOpenMetadataFilters: () -> Unit,
    onResetMetadataFilters: () -> Unit,
    advancedValues: SearchAdvancedValues,
    onRemoveCriterion: (SearchAdvancedField) -> Unit,
    onOpenExtensionFilters: () -> Unit,
    filterSummary: List<String>,
    palette: SpotlightOverlayPalette,
    modifier: Modifier = Modifier,
) {
    val scrollState = rememberScrollState()
    val hasAnyRowContent = when (activeScope) {
        is SearchOverlayScope.Library -> hasActiveLibraryFilter
        is SearchOverlayScope.Metadata -> metadataState != null && (
            metadataState.supportedContentTypes.size > 1 ||
                metadataState.filterCapabilities.hasAnyFilters ||
                !metadataState.filter.isEmpty ||
                (isQueryNonBlank && metadataState.supportedEntityFilters.size > 1)
            )
        SearchOverlayScope.Extensions -> true
    }
    if (!hasAnyRowContent) return

    Row(
        modifier = modifier
            .heightIn(min = 38.dp)
            .fadingEndEdge(visible = scrollState.canScrollForward)
            .horizontalScroll(scrollState)
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when (activeScope) {
            is SearchOverlayScope.Metadata -> {
                if (metadataState != null) {
                    val hasMediaFilter = metadataState.supportedContentTypes.size > 1 &&
                        (!isQueryNonBlank ||
                            metadataState.entityFilter == MetadataEntityFilter.ALL ||
                            metadataState.entityFilter == MetadataEntityFilter.WORK ||
                            metadataState.isFilteredBrowse)
                    if (hasMediaFilter) {
                        var contentTypeMenuExpanded by remember { mutableStateOf(false) }
                        Box {
                            SpotlightToolPill(
                                text = overlayContentTypeLabel(metadataState.contentType),
                                selected = metadataState.contentType != null,
                                onClick = { contentTypeMenuExpanded = true },
                                palette = palette,
                                trailingIcon = {
                                    Icon(
                                        imageVector = Icons.Filled.KeyboardArrowDown,
                                        contentDescription = null,
                                        modifier = Modifier.size(15.dp),
                                    )
                                },
                            )
                            GlassDropdownMenu(
                                expanded = contentTypeMenuExpanded,
                                onDismissRequest = { contentTypeMenuExpanded = false },
                                offset = DpOffset(0.dp, 4.dp),
                            ) {
                                metadataState.supportedContentTypes.forEach { option ->
                                    TvDropdownMenuItem(
                                        text = { Text(overlayContentTypeLabel(option)) },
                                        trailingIcon = if (option == metadataState.contentType) {
                                            {
                                                Icon(
                                                    imageVector = Icons.Filled.Check,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(16.dp),
                                                )
                                            }
                                        } else {
                                            null
                                        },
                                        onClick = {
                                            contentTypeMenuExpanded = false
                                            onSelectMetadataContentType(option)
                                        },
                                    )
                                }
                            }
                        }
                    }

                    if (metadataState.filterCapabilities.hasAnyFilters) {
                        FiltersActionPill(
                            filterCount = metadataState.filter.activeCount,
                            onClick = onOpenMetadataFilters,
                            palette = palette,
                        )
                    }

                    val activeMetaLabels = metadataFilterSummaryLabels(metadataState.filter)
                    if (activeMetaLabels.isNotEmpty()) {
                        // Keep Reset immediately accessible beside Filters so it is never clipped off-screen.
                        SpotlightToolPill(
                            text = stringResource(R.string.reset),
                            selected = false,
                            onClick = onResetMetadataFilters,
                            palette = palette,
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Filled.Clear,
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp),
                                )
                            },
                        )
                    }

                    if (isQueryNonBlank && metadataState.supportedEntityFilters.size > 1) {
                        if (hasMediaFilter || metadataState.filterCapabilities.hasAnyFilters) {
                            ToolRowDivider(palette)
                        }
                        metadataState.supportedEntityFilters.forEach { filter ->
                            SpotlightToolPill(
                                text = metadataEntityFilterLabel(filter),
                                selected = metadataState.entityFilter == filter,
                                onClick = { onSelectMetadataEntityFilter(filter) },
                                palette = palette,
                            )
                        }
                    }

                    if (activeMetaLabels.isNotEmpty()) {
                        activeMetaLabels.take(4).forEach { label ->
                            SpotlightToolPill(
                                text = label,
                                selected = false,
                                onClick = onOpenMetadataFilters,
                                palette = palette,
                            )
                        }
                    }
                }
            }

            SearchOverlayScope.Extensions -> {
                val totalFilterBadge = filterSummary.size + advancedValues.activeFields.size
                FiltersActionPill(
                    filterCount = totalFilterBadge,
                    onClick = onOpenExtensionFilters,
                    palette = palette,
                )
                advancedValues.activeFields.forEach { field ->
                    val label = stringResource(
                        R.string.search_advanced_chip,
                        stringResource(
                            when (field) {
                                SearchAdvancedField.TITLE -> R.string.title
                                SearchAdvancedField.AUTHOR -> R.string.author
                                SearchAdvancedField.TAGS -> R.string.tags
                            },
                        ),
                        advancedValues[field].trim(),
                    )
                    SpotlightToolPill(
                        text = label,
                        selected = false,
                        onClick = { onRemoveCriterion(field) },
                        palette = palette,
                        trailingIcon = {
                            Icon(
                                imageVector = Icons.Filled.Clear,
                                contentDescription = stringResource(R.string.search_advanced_chip_remove, label),
                                modifier = Modifier.size(14.dp),
                            )
                        },
                    )
                }
                filterSummary.forEach { summaryLabel ->
                    SpotlightToolPill(
                        text = summaryLabel,
                        selected = false,
                        onClick = onOpenExtensionFilters,
                        palette = palette,
                    )
                }
            }

            is SearchOverlayScope.Library -> {
                if (hasActiveLibraryFilter) {
                    SpotlightToolPill(
                        text = stringResource(R.string.search_clear_library_filter, libraryTitle),
                        selected = true,
                        onClick = onClearLibraryFilter,
                        palette = palette,
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Filled.Clear,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                            )
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun ToolRowDivider(palette: SpotlightOverlayPalette) {
    Box(
        modifier = Modifier
            .width(1.dp)
            .height(16.dp)
            .background(palette.dividerColor),
    )
}

@Composable
private fun FiltersActionPill(
    filterCount: Int,
    onClick: () -> Unit,
    palette: SpotlightOverlayPalette,
) {
    SpotlightToolPill(
        text = stringResource(R.string.search_chip_filters),
        selected = filterCount > 0,
        onClick = onClick,
        palette = palette,
        badgeCount = filterCount,
        leadingIcon = {
            Icon(
                painter = painterResource(R.drawable.ic_filter_menu),
                contentDescription = null,
                modifier = Modifier.size(15.dp),
            )
        },
    )
}

@Composable
private fun SpotlightToolPill(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    palette: SpotlightOverlayPalette,
    badgeCount: Int = 0,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
) {
    val shape = RoundedCornerShape(palette.chipCornerRadius)
    val containerColor = if (selected) palette.chipSecondarySelectedColor else palette.chipUnselectedColor
    val contentColor = if (selected) palette.chipSecondarySelectedContentColor else MaterialTheme.colorScheme.onSurface
    val borderColor = if (selected) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.34f)
    } else {
        palette.chipBorderColor
    }
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 38.dp) {
        Surface(
            onClick = onClick,
            modifier = Modifier
                .tvFocusable(shape = shape, addFocusTarget = false)
                .semantics { this.selected = selected },
            shape = shape,
            color = containerColor,
            contentColor = contentColor,
            border = BorderStroke(0.5.dp, borderColor),
        ) {
            Row(
                modifier = Modifier
                    .height(32.dp)
                    .padding(
                        start = if (leadingIcon != null) 10.dp else 12.dp,
                        end = if (trailingIcon != null) 8.dp else 12.dp,
                    ),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                leadingIcon?.invoke()
                Text(
                    text = text,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (badgeCount > 0) {
                    Box(
                        modifier = Modifier
                            .defaultMinSize(minWidth = 18.dp, minHeight = 18.dp)
                            .background(MaterialTheme.colorScheme.primary, CircleShape)
                            .padding(horizontal = 4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = badgeCount.toString(),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimary,
                            maxLines = 1,
                        )
                    }
                }
                trailingIcon?.invoke()
            }
        }
    }
}

/**
 * Compact horizontal frosted pills for Recent Searches when the query is blank, keeping recent
 * history 1-tap accessible while leaving full vertical canvas for rich discovery artwork.
 */
@Composable
private fun CompactRecentQueriesPillSection(
    queries: List<String>,
    palette: SpotlightOverlayPalette,
    onQueryClick: (String) -> Unit,
    onDeleteQuery: (String) -> Unit,
    onClearAll: () -> Unit,
) {
    if (queries.isEmpty()) return
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.recent_queries),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = stringResource(R.string.search_clear_recent),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onClearAll)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items(
                items = queries.take(12),
                key = { "recent_pill_$it" },
            ) { recentQuery ->
                val pillShape = RoundedCornerShape(16.dp)
                Surface(
                    shape = pillShape,
                    color = palette.chipUnselectedColor,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    border = BorderStroke(0.5.dp, palette.chipBorderColor),
                ) {
                    Row(
                        modifier = Modifier.height(34.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxHeight()
                                .tvFocusable(shape = pillShape, addFocusTarget = false)
                                .clickable { onQueryClick(recentQuery) }
                                .padding(start = 10.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_history),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = recentQuery,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .clickable(
                                    role = Role.Button,
                                    onClickLabel = stringResource(R.string.clear),
                                    onClick = { onDeleteQuery(recentQuery) },
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = stringResource(R.string.clear),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                                modifier = Modifier.size(13.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SpotlightSuggestionList(
    state: SearchSuggestionState,
    activeScope: SearchOverlayScope,
    libraryTitle: String,
    activeLibraryQuery: String,
    metadataService: ScrobblerService?,
    metadataServiceTitle: String,
    rawQuery: String,
    isInlineLoading: Boolean,
    onClearLibraryFilter: () -> Unit,
    onSwitchToExtensions: () -> Unit,
    onSwitchToMetadata: (ScrobblerService) -> Unit,
    onSubmitExtensionsPrompt: () -> Unit,
    onSubmitLibraryQuery: () -> Unit,
    onRetrySuggestions: () -> Unit,
    topPadding: Dp = 0.dp,
    bottomPadding: Dp,
    palette: SpotlightOverlayPalette,
    surfaceStyle: UnifiedSearchSurfaceStyle,
    onRecentQueryClick: (String) -> Unit,
    onRecentQueryCompleteClick: (String) -> Unit,
    onClearSearchHistory: () -> Unit,
    onHintClick: (String) -> Unit,
    onAuthorSuggestionClick: (String) -> Unit,
    onContentSuggestionClick: (Content) -> Unit,
    onLocalEntitySuggestionClick: (LocalEntitySuggestion) -> Unit,
    onTrackingEntitySuggestionClick: (TrackingEntity) -> Unit,
    onTagSuggestionClick: (ContentTag) -> Unit,
    onSourceSuggestionClick: (ContentSource) -> Unit,
    onSourceToggle: (ContentSource, Boolean) -> Unit,
    onDeleteQuery: (String) -> Unit,
    onScrollOverlapChanged: (Float) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val hapticFeedback = LocalHapticFeedback.current
    val density = LocalDensity.current
    val listState = rememberLazyListState()
    val sections = remember(state.items) { state.items.toSuggestionSections() }
    val isQueryBlank = rawQuery.isEmpty()

    LaunchedEffect(listState, density, onScrollOverlapChanged) {
        val rampPx = with(density) { 48.dp.toPx() }
        snapshotFlow {
            when {
                listState.firstVisibleItemIndex > 0 -> 1f
                listState.firstVisibleItemScrollOffset <= 0 || rampPx <= 0f -> 0f
                else -> (listState.firstVisibleItemScrollOffset / rampPx).coerceIn(0f, 1f)
            }
        }
            .distinctUntilChanged()
            .collect(onScrollOverlapChanged)
    }

    LaunchedEffect(activeScope) {
        listState.scrollToItem(0)
    }

    LazyColumn(
        state = listState,
        modifier = modifier
            .fillMaxWidth()
            .then(if (LocalUiPresentationConfig.current.isTv) Modifier.focusGroup() else Modifier),
        contentPadding = PaddingValues(
            top = topPadding + 6.dp,
            bottom = bottomPadding + 24.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {

        if (activeScope == SearchOverlayScope.Extensions && !isQueryBlank) {
            item(key = "extensions_search_prompt", contentType = "extensions_prompt") {
                SpotlightSectionCard(palette = palette) {
                    SpotlightSimpleRow(
                        text = stringResource(R.string.search_extensions_prompt, rawQuery),
                        onClick = onSubmitExtensionsPrompt,
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Filled.Search,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        trailingContent = {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                modifier = Modifier.size(18.dp),
                            )
                        },
                    )
                }
            }
        } else if (activeScope is SearchOverlayScope.Library && !activeScope.scope.previewsMatches && !isQueryBlank) {
            item(key = "library_search_prompt", contentType = "library_prompt") {
                SpotlightSectionCard(palette = palette) {
                    SpotlightSimpleRow(
                        text = stringResource(R.string.search_in_library_action, libraryTitle),
                        onClick = onSubmitLibraryQuery,
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Filled.Search,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        trailingContent = {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                modifier = Modifier.size(18.dp),
                            )
                        },
                    )
                }
            }
        }

        if (activeScope is SearchOverlayScope.Library && isQueryBlank && activeLibraryQuery.isNotEmpty()) {
            item(key = "clear_library_filter", contentType = "clear_library_filter") {
                SpotlightSectionCard(palette = palette) {
                    SpotlightSimpleRow(
                        text = stringResource(R.string.search_clear_library_filter, libraryTitle),
                        onClick = onClearLibraryFilter,
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Filled.Clear,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                    )
                }
            }
        }

        sections.forEach { section ->
            item(key = "section_${section.key}", contentType = "spotlight_section") {
                SpotlightSectionBlock(
                    section = section,
                    isQueryBlank = isQueryBlank,
                    palette = palette,
                    surfaceStyle = surfaceStyle,
                    onClearSearchHistory = onClearSearchHistory,
                    onRecentQueryClick = onRecentQueryClick,
                    onRecentQueryCompleteClick = onRecentQueryCompleteClick,
                    onDeleteQuery = { queryToDelete ->
                        hapticFeedback.performSelectionHapticFeedback()
                        onDeleteQuery(queryToDelete)
                    },
                    onHintClick = onHintClick,
                    onAuthorSuggestionClick = onAuthorSuggestionClick,
                    onContentSuggestionClick = onContentSuggestionClick,
                    onLocalEntitySuggestionClick = onLocalEntitySuggestionClick,
                    onTrackingEntitySuggestionClick = onTrackingEntitySuggestionClick,
                    onTagSuggestionClick = onTagSuggestionClick,
                    onSourceSuggestionClick = onSourceSuggestionClick,
                    onSourceToggle = onSourceToggle,
                )
            }
        }

        if (state.remoteError != null) {
            item(key = "remote_error", contentType = "feedback") {
                SpotlightFeedbackCard(
                    message = stringResource(R.string.search_remote_suggestions_failed),
                    actionLabel = stringResource(R.string.retry),
                    onAction = onRetrySuggestions,
                    palette = palette,
                )
            }
        } else if (!isInlineLoading && !state.isLoading && !state.isRemoteLoading && sections.isEmpty()) {
            if (!isQueryBlank) {
                item(key = "empty_suggestions", contentType = "feedback") {
                    when (activeScope) {
                        is SearchOverlayScope.Library -> if (activeScope.scope.previewsMatches) {
                            SpotlightFeedbackCard(
                                message = stringResource(R.string.library_search_no_matches, libraryTitle),
                                actionLabel = stringResource(R.string.search_scope_extensions),
                                onAction = onSwitchToExtensions,
                                palette = palette,
                            )
                        }

                        is SearchOverlayScope.Metadata -> SpotlightFeedbackCard(
                            message = stringResource(R.string.search_metadata_no_matches, metadataServiceTitle),
                            actionLabel = stringResource(R.string.search_scope_extensions),
                            onAction = onSwitchToExtensions,
                            palette = palette,
                        )

                        SearchOverlayScope.Extensions -> SpotlightFeedbackCard(
                            message = stringResource(R.string.search_no_suggestions),
                            palette = palette,
                        )
                    }
                }
            } else if (metadataService != null) {
                item(key = "blank_discovery_starter", contentType = "feedback") {
                    FrostedMessageCard(
                        surfaceStyle = surfaceStyle,
                        icon = {
                            Icon(
                                imageVector = Icons.Filled.Explore,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(32.dp),
                            )
                        },
                        title = stringResource(R.string.search_discover_on_service, metadataServiceTitle),
                        subtitle = stringResource(R.string.search_empty_hint),
                        primaryLabel = stringResource(R.string.search_switch_to_metadata, metadataServiceTitle),
                        onPrimary = { onSwitchToMetadata(metadataService) },
                        secondaryLabel = null,
                        onSecondary = null,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SpotlightSectionBlock(
    section: SearchSuggestionSection,
    isQueryBlank: Boolean,
    palette: SpotlightOverlayPalette,
    surfaceStyle: UnifiedSearchSurfaceStyle,
    onClearSearchHistory: () -> Unit,
    onRecentQueryClick: (String) -> Unit,
    onRecentQueryCompleteClick: (String) -> Unit,
    onDeleteQuery: (String) -> Unit,
    onHintClick: (String) -> Unit,
    onAuthorSuggestionClick: (String) -> Unit,
    onContentSuggestionClick: (Content) -> Unit,
    onLocalEntitySuggestionClick: (LocalEntitySuggestion) -> Unit,
    onTrackingEntitySuggestionClick: (TrackingEntity) -> Unit,
    onTagSuggestionClick: (ContentTag) -> Unit,
    onSourceSuggestionClick: (ContentSource) -> Unit,
    onSourceToggle: (ContentSource, Boolean) -> Unit,
) {
    val isRecentQueriesSection = section.key == "queries"
    if (isRecentQueriesSection && isQueryBlank) {
        val recentStrings = remember(section.items) {
            section.items.filterIsInstance<SearchSuggestionItem.RecentQuery>().map { it.query }
        }
        CompactRecentQueriesPillSection(
            queries = recentStrings,
            palette = palette,
            onQueryClick = onRecentQueryClick,
            onDeleteQuery = onDeleteQuery,
            onClearAll = onClearSearchHistory,
        )
        return
    }

    val sectionTitle = section.titleArgResId?.let { arg ->
        stringResource(section.titleResId, stringResource(arg))
    } ?: stringResource(section.titleResId)

    // Library blank preview: clean 3-column (5-column tablet/TV) visual poster grid right on canvas!
    val libraryPreview = section.items.singleOrNull() as? SearchSuggestionItem.LibraryPreview
    if (libraryPreview != null) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            EditorialSectionHeader(
                title = sectionTitle,
                count = libraryPreview.items.size,
                showSeeAll = false,
                onSeeAll = {},
                surfaceStyle = surfaceStyle,
            )
            LibraryPreviewPosterGrid(
                items = libraryPreview.items,
                palette = palette,
                onItemClick = onContentSuggestionClick,
            )
        }
        return
    }

    // Quick Sources (blank Extensions): sleek 2-column frosted source tile grid!
    val isQuickSourcesGrid = section.key == "recent_sources" &&
        section.items.all { it is SearchSuggestionItem.SourceTip }
    if (isQuickSourcesGrid) {
        val tips = remember(section.items) {
            section.items.filterIsInstance<SearchSuggestionItem.SourceTip>()
        }
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            EditorialSectionHeader(
                title = sectionTitle,
                count = tips.size,
                showSeeAll = false,
                onSeeAll = {},
                surfaceStyle = surfaceStyle,
            )
            QuickSourcesTileGrid(
                sources = tips,
                palette = palette,
                onSourceClick = onSourceSuggestionClick,
            )
        }
        return
    }

    val isShelfOnlySection = section.items.size == 1 && (
        section.items.first() is SearchSuggestionItem.Tags ||
            section.items.first() is SearchSuggestionItem.ContentList ||
            section.items.first() is SearchSuggestionItem.LocalEntityList
        )

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = sectionTitle,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            if (isRecentQueriesSection) {
                Text(
                    text = stringResource(R.string.search_clear_recent),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onClearSearchHistory)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            } else {
                section.service?.let { service ->
                    Text(
                        text = stringResource(service.titleResId),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        if (isShelfOnlySection) {
            when (val single = section.items.first()) {
                is SearchSuggestionItem.Tags -> {
                    FlowRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(if (LocalUiPresentationConfig.current.isTv) Modifier.focusGroup() else Modifier),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        single.tags.forEach { chip ->
                            val tag = chip.data as? ContentTag
                            SpotlightToolPill(
                                text = chip.title?.toString().orEmpty(),
                                selected = false,
                                onClick = { tag?.let(onTagSuggestionClick) },
                                palette = palette,
                            )
                        }
                    }
                }

                is SearchSuggestionItem.ContentList -> {
                    LazyRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(if (LocalUiPresentationConfig.current.isTv) Modifier.focusGroup() else Modifier),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(
                            items = single.items,
                            key = { content -> content.id },
                            contentType = { "content_card" },
                        ) { content ->
                            ContentPosterTile(
                                content = content,
                                palette = palette,
                                onClick = { onContentSuggestionClick(content) },
                                modifier = Modifier.width(searchSuggestionCardWidth()),
                            )
                        }
                    }
                }

                is SearchSuggestionItem.LocalEntityList -> {
                    LazyRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(if (LocalUiPresentationConfig.current.isTv) Modifier.focusGroup() else Modifier),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(
                            items = single.items,
                            key = { suggestion -> suggestion.entityId ?: suggestion.representative.id },
                            contentType = { "local_entity_card" },
                        ) { suggestion ->
                            ContentPosterTile(
                                content = suggestion.representative,
                                palette = palette,
                                onClick = { onLocalEntitySuggestionClick(suggestion) },
                                modifier = Modifier.width(searchSuggestionCardWidth()),
                            )
                        }
                    }
                }

                else -> Unit
            }
            return
        }

        SpotlightSectionCard(palette = palette) {
            section.items.forEachIndexed { index, item ->
                if (index > 0) {
                    HorizontalDivider(
                        modifier = Modifier.padding(start = 52.dp, end = 12.dp),
                        thickness = 0.5.dp,
                        color = palette.dividerColor,
                    )
                }
                when (item) {
                    is SearchSuggestionItem.LibraryMatch -> {
                        SpotlightLibraryMatchRow(
                            content = item.content,
                            onClick = { onContentSuggestionClick(item.content) },
                            palette = palette,
                        )
                    }

                    is SearchSuggestionItem.RecentQuery -> {
                        val dismissState = rememberSwipeToDismissBoxState()
                        SwipeToDismissBox(
                            state = dismissState,
                            modifier = Modifier.fillMaxWidth(),
                            backgroundContent = {
                                if (dismissState.dismissDirection != SwipeToDismissBoxValue.Settled) {
                                    RecentQueryDismissBackground(dismissState.dismissDirection)
                                }
                            },
                            enableDismissFromStartToEnd = true,
                            enableDismissFromEndToStart = true,
                            onDismiss = { onDeleteQuery(item.query) },
                        ) {
                            SpotlightSimpleRow(
                                text = item.query,
                                onClick = { onRecentQueryClick(item.query) },
                                leadingIcon = {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_history),
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp),
                                    )
                                },
                                trailingContent = {
                                    IconButton(
                                        onClick = { onRecentQueryCompleteClick(item.query) },
                                        modifier = Modifier
                                            .size(36.dp)
                                            .tvFocusable(shape = CircleShape, addFocusTarget = false),
                                    ) {
                                        Icon(
                                            painter = painterResource(
                                                androidx.appcompat.R.drawable.abc_ic_commit_search_api_mtrl_alpha,
                                            ),
                                            contentDescription = stringResource(R.string.search),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                },
                            )
                        }
                    }

                    is SearchSuggestionItem.Hint -> {
                        SpotlightSimpleRow(
                            text = item.query,
                            onClick = { onHintClick(item.query) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Filled.Search,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp),
                                )
                            },
                        )
                    }

                    is SearchSuggestionItem.Author -> {
                        SpotlightSimpleRow(
                            text = item.name,
                            onClick = { onAuthorSuggestionClick(item.name) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Filled.Person,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp),
                                )
                            },
                        )
                    }

                    is SearchSuggestionItem.Source -> {
                        SpotlightSourceRow(
                            source = item.source,
                            isEnabled = item.isEnabled,
                            onClick = { onSourceSuggestionClick(item.source) },
                            onToggle = { onSourceToggle(item.source, it) },
                        )
                    }

                    is SearchSuggestionItem.SourceTip -> {
                        SpotlightSourceRow(
                            source = item.source,
                            isEnabled = item.isEnabled,
                            onClick = { onSourceSuggestionClick(item.source) },
                            onToggle = { onSourceToggle(item.source, it) },
                        )
                    }

                    is SearchSuggestionItem.TrackingEntityList -> {
                        item.items.forEachIndexed { entityIndex, entity ->
                            if (entityIndex > 0) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(start = 66.dp, end = 12.dp),
                                    thickness = 0.5.dp,
                                    color = palette.dividerColor,
                                )
                            }
                            SpotlightTrackingEntityRow(
                                entity = entity,
                                onClick = { onTrackingEntitySuggestionClick(entity) },
                                palette = palette,
                            )
                        }
                    }

                    is SearchSuggestionItem.Text -> {
                        if (item.textResId != 0 || item.error != null) {
                            val context = LocalContext.current
                            Text(
                                text = if (item.textResId != 0) stringResource(item.textResId)
                                else item.error?.getDisplayMessage(context.resources).orEmpty(),
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    is SearchSuggestionItem.LibraryPreview,
                    is SearchSuggestionItem.Tags,
                    is SearchSuggestionItem.ContentList,
                    is SearchSuggestionItem.LocalEntityList,
                    -> Unit
                }
            }
        }
    }
}

@Composable
private fun LibraryPreviewPosterGrid(
    items: List<Content>,
    palette: SpotlightOverlayPalette,
    onItemClick: (Content) -> Unit,
) {
    val isTv = LocalUiPresentationConfig.current.isTv
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val columns = when {
            isTv -> 5
            maxWidth >= 600.dp -> 5
            else -> 3
        }
        val rows = remember(items, columns) { items.chunked(columns) }
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            rows.forEach { rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    rowItems.forEach { content ->
                        Box(modifier = Modifier.weight(1f)) {
                            ContentPosterTile(
                                content = content,
                                palette = palette,
                                onClick = { onItemClick(content) },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                    repeat(columns - rowItems.size) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickSourcesTileGrid(
    sources: List<SearchSuggestionItem.SourceTip>,
    palette: SpotlightOverlayPalette,
    onSourceClick: (ContentSource) -> Unit,
) {
    val rows = remember(sources) { sources.chunked(2) }
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        rows.forEach { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                rowItems.forEach { tip ->
                    val sourceTitle = rememberResolvedSourceTitle(tip.source)
                    val tileShape = RoundedCornerShape(16.dp)
                    val contentAlpha = if (tip.isEnabled) 1f else 0.62f
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .tvFocusable(shape = tileShape, addFocusTarget = false)
                            .clickable { onSourceClick(tip.source) },
                        shape = tileShape,
                        color = palette.sectionCardColor,
                        border = BorderStroke(0.5.dp, palette.sectionBorderColor),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 10.dp)
                                .graphicsLayer { alpha = contentAlpha },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                                contentAlignment = Alignment.Center,
                            ) {
                                ContentSourceIcon(
                                    source = tip.source,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(1.dp),
                            ) {
                                Text(
                                    text = sourceTitle,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = stringResource(tip.source.contentType.titleResId),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
                if (rowItems.size == 1) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun ContentPosterTile(
    content: Content,
    palette: SpotlightOverlayPalette,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val sourceTitle = rememberResolvedSourceTitle(content.source)
    val coverShape = RoundedCornerShape(palette.cardCornerRadius)
    val imageRequest = remember(content.id, content.coverUrl) {
        ImageRequest.Builder(context)
            .data(content.coverUrl)
            .crossfade(true)
            .apply { mangaExtra(content) }
            .build()
    }
    Column(
        modifier = modifier
            .tvFocusable(shape = coverShape, addFocusTarget = false)
            .clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.7f)
                .clip(coverShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                .border(0.5.dp, palette.coverRimColor, coverShape),
        ) {
            AsyncImage(
                model = imageRequest,
                contentDescription = content.title,
                modifier = Modifier.matchParentSize(),
                contentScale = ContentScale.Crop,
            )
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = content.title,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = sourceTitle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.82f),
            )
        }
    }
}

@Composable
private fun SpotlightSectionCard(
    palette: SpotlightOverlayPalette,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(palette.sectionCornerRadius),
        color = palette.sectionCardColor,
        border = BorderStroke(0.5.dp, palette.sectionBorderColor),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            content()
        }
    }
}

@Composable
private fun SpotlightFeedbackCard(
    message: String,
    palette: SpotlightOverlayPalette,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    SpotlightSectionCard(palette = palette) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.Search,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            if (actionLabel != null && onAction != null) {
                Text(
                    text = actionLabel,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(onClick = onAction)
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                )
            }
        }
    }
}

@Composable
private fun RecentQueryDismissBackground(
    dismissDirection: SwipeToDismissBoxValue,
) {
    val contentAlignment = when (dismissDirection) {
        SwipeToDismissBoxValue.StartToEnd -> Alignment.CenterStart
        SwipeToDismissBoxValue.EndToStart -> Alignment.CenterEnd
        SwipeToDismissBoxValue.Settled -> Alignment.CenterEnd
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.errorContainer)
            .padding(horizontal = 20.dp),
        contentAlignment = contentAlignment,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_delete),
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = MaterialTheme.colorScheme.onErrorContainer,
        )
    }
}

@Composable
private fun SpotlightSimpleRow(
    text: String,
    onClick: () -> Unit,
    leadingIcon: @Composable () -> Unit,
    trailingContent: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .tvFocusable(shape = RoundedCornerShape(12.dp), addFocusTarget = false)
            .clickable(onClick = onClick)
            .padding(start = 14.dp, top = 11.dp, end = 10.dp, bottom = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
                leadingIcon()
            }
        }
        Text(
            text = text,
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 12.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        trailingContent?.invoke()
    }
}

@Composable
private fun SpotlightSourceRow(
    source: ContentSource,
    isEnabled: Boolean,
    onClick: () -> Unit,
    onToggle: (Boolean) -> Unit,
) {
    val sourceTitle = rememberResolvedSourceTitle(source)
    val hapticFeedback = LocalHapticFeedback.current
    val contentAlpha = if (isEnabled) 1f else 0.6f
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .tvFocusable(shape = RoundedCornerShape(12.dp), addFocusTarget = false)
            .clickable(onClick = onClick)
            .padding(start = 14.dp, top = 8.dp, end = 10.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(30.dp)
                .graphicsLayer { alpha = contentAlpha }
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            ContentSourceIcon(
                source = source,
                modifier = Modifier.size(20.dp),
            )
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 12.dp)
                .graphicsLayer { alpha = contentAlpha },
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = sourceTitle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = if (isEnabled) {
                    stringResource(source.contentType.titleResId)
                } else {
                    stringResource(source.contentType.titleResId) + " · " + stringResource(R.string.disabled)
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = isEnabled,
            onCheckedChange = { checked ->
                hapticFeedback.performSelectionHapticFeedback()
                onToggle(checked)
            },
            modifier = Modifier
                .semantics { contentDescription = sourceTitle }
                .tvFocusable(shape = CircleShape, addFocusTarget = false),
        )
    }
}

@Composable
private fun SpotlightLibraryMatchRow(
    content: Content,
    onClick: () -> Unit,
    palette: SpotlightOverlayPalette,
) {
    val context = LocalContext.current
    val sourceTitle = rememberResolvedSourceTitle(content.source)
    val coverShape = RoundedCornerShape(palette.cardInnerCornerRadius)
    val imageRequest = remember(content.id, content.coverUrl) {
        ImageRequest.Builder(context)
            .data(content.coverUrl)
            .crossfade(true)
            .apply { mangaExtra(content) }
            .build()
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .tvFocusable(shape = RoundedCornerShape(12.dp), addFocusTarget = false)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AsyncImage(
            model = imageRequest,
            contentDescription = null,
            modifier = Modifier
                .width(42.dp)
                .aspectRatio(0.7f)
                .clip(coverShape)
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .border(0.5.dp, palette.coverRimColor, coverShape),
            contentScale = ContentScale.Crop,
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = content.title,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = sourceTitle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun SpotlightTrackingEntityRow(
    entity: TrackingEntity,
    onClick: () -> Unit,
    palette: SpotlightOverlayPalette,
) {
    val context = LocalContext.current
    val imageRequest = remember(entity.service, entity.entityType, entity.remoteId, entity.coverUrl) {
        ImageRequest.Builder(context)
            .data(entity.coverUrl)
            .crossfade(true)
            .build()
    }
    val isWork = entity.entityType == EntityType.WORK
    val subtitleLine = remember(entity.subtitle, entity.altName, entity.entityType) {
        entity.subtitle?.takeIf { it.isNotBlank() }
            ?: entity.altName?.takeIf { it.isNotBlank() }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .tvFocusable(shape = RoundedCornerShape(12.dp), addFocusTarget = false)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = if (isWork) {
                Modifier
                    .width(44.dp)
                    .aspectRatio(0.7f)
                    .clip(RoundedCornerShape(palette.cardInnerCornerRadius))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
            } else {
                Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant)
            },
            contentAlignment = Alignment.Center,
        ) {
            AsyncImage(
                model = imageRequest,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
            if (entity.coverUrl.isNullOrBlank()) {
                Icon(
                    painter = painterResource(entity.entityType.iconResId()),
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                text = entity.name,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (!subtitleLine.isNullOrBlank()) {
                Text(
                    text = subtitleLine,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        val scoreText = entity.scoreText
        if (!scoreText.isNullOrBlank()) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Star,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(12.dp),
                    )
                    Text(
                        text = scoreText,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
            }
            Spacer(Modifier.width(4.dp))
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
            modifier = Modifier.size(18.dp),
        )
    }
}

private fun EntityType.iconResId(): Int = when (this) {
    EntityType.WORK -> R.drawable.ic_content_manga
    EntityType.CHARACTER -> R.drawable.ic_user
    EntityType.PERSON -> R.drawable.ic_user
    EntityType.ORGANIZATION -> R.drawable.ic_select_group
}

@Composable
private fun overlayContentTypeLabel(contentType: ContentType?): String = when (contentType) {
    null -> stringResource(R.string.all)
    ContentType.MANGA, ContentType.HENTAI_MANGA -> stringResource(R.string.manga)
    ContentType.NOVEL, ContentType.HENTAI_NOVEL -> stringResource(R.string.novel)
    ContentType.VIDEO, ContentType.HENTAI_VIDEO -> stringResource(R.string.video)
    else -> stringResource(R.string.other)
}

/** Softly fades the trailing 20dp of a horizontally scrollable tools row when more pills lie offscreen. */
private fun Modifier.fadingEndEdge(visible: Boolean): Modifier = if (!visible) {
    this
} else {
    graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            val fade = 20.dp.toPx()
            val isRtl = layoutDirection == LayoutDirection.Rtl
            drawRect(
                brush = Brush.horizontalGradient(
                    colors = listOf(Color.Black, Color.Transparent),
                    startX = if (isRtl) fade else size.width - fade,
                    endX = if (isRtl) 0f else size.width,
                ),
                blendMode = BlendMode.DstIn,
            )
        }
}

private fun <T> Set<T>.toggleId(item: T): Set<T> = if (item in this) this - item else this + item
