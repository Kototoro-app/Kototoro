package org.skepsun.kototoro.search.ui.compose

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.jsonsource.SourceType
import org.skepsun.kototoro.core.model.isLocal
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.InterfaceStyle
import org.skepsun.kototoro.core.prefs.observeAsState
import org.skepsun.kototoro.core.ui.adaptive.LocalUiPresentationConfig
import org.skepsun.kototoro.core.ui.adaptive.tvTextInputFocusEscape
import org.skepsun.kototoro.core.ui.buttons.TextButton
import org.skepsun.kototoro.core.ui.compose.CompactPosterCardStyle
import org.skepsun.kototoro.core.ui.compose.ImmersiveEdge
import org.skepsun.kototoro.core.ui.compose.ImmersiveEdgeBlur
import org.skepsun.kototoro.core.ui.compose.ImmersiveEdgeBlurTintScale
import org.skepsun.kototoro.core.ui.compose.ImmersiveEdgeGradient
import org.skepsun.kototoro.core.ui.compose.LocalArtworkBackdrop
import org.skepsun.kototoro.core.ui.compose.LocalLiquidGlassBackdrop
import org.skepsun.kototoro.core.ui.compose.LocalLiquidGlassLayerBackdrop
import org.skepsun.kototoro.core.ui.compose.immersiveEdgeBlurRadius
import org.skepsun.kototoro.core.ui.compose.performSelectionHapticFeedback
import org.skepsun.kototoro.core.ui.glass.LocalGlassPrefs
import org.skepsun.kototoro.core.ui.glass.rememberGlassPrefsOrFallback
import org.skepsun.kototoro.core.ui.theme.LocalInterfaceStyle
import org.skepsun.kototoro.core.ui.theme.isDarkTheme
import org.skepsun.kototoro.favourites.domain.FavouriteSearchMatch
import org.skepsun.kototoro.list.ui.compose.ContentCardUiPrefs
import org.skepsun.kototoro.list.ui.compose.KototoroSelectionTopBar
import org.skepsun.kototoro.list.ui.compose.SelectionAction
import org.skepsun.kototoro.list.ui.compose.contentListSharedElementKey
import org.skepsun.kototoro.main.ui.compose.SearchFilterSheet
import org.skepsun.kototoro.main.ui.compose.TopBarControlSurface
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.search.domain.AdvancedSearchParams
import org.skepsun.kototoro.search.domain.SearchContentKind
import org.skepsun.kototoro.search.domain.SearchKind
import org.skepsun.kototoro.search.ui.multi.SearchResultsListModel
import org.skepsun.kototoro.search.ui.multi.SearchViewModel
import org.skepsun.kototoro.search.ui.multi.sectionKey

private val SearchFixedCardWidth = 108.dp
private val SearchFixedCardHeight = SearchFixedCardWidth / 0.7f
private val SearchFixedCardCornerRadius = 14.dp

// Five posters per 1920px row (24dp shelf padding + 16dp gaps). The phone-sized 108dp thumbnail reads
// as a stamp from the couch, so the TV shelf gets its own card instead of scaling the shared style.
private val SearchTvCardWidth = 174.dp
private val SearchTvCardHeight = SearchTvCardWidth / 0.7f
private val SearchTvCardCornerRadius = 16.dp

private fun fixedSearchPosterCardStyle(isTv: Boolean = false): CompactPosterCardStyle {
    return if (isTv) {
        CompactPosterCardStyle(
            itemWidth = SearchTvCardWidth,
            posterHeight = SearchTvCardHeight,
            cornerRadius = SearchTvCardCornerRadius,
        )
    } else {
        CompactPosterCardStyle(
            itemWidth = SearchFixedCardWidth,
            posterHeight = SearchFixedCardHeight,
            cornerRadius = SearchFixedCardCornerRadius,
        )
    }
}

@Immutable
private data class SearchResultsScreenPrefs(
    val cardUiPrefs: ContentCardUiPrefs,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchResultsRoute(
    viewModel: SearchViewModel,
    onBackClick: () -> Unit,
    onOpenContent: (Content, String?) -> Unit,
    onPickContent: (Content) -> Unit,
    onOpenSourceResults: (SearchResultsListModel) -> Unit,
    onOpenFavouriteCategory: (FavouriteSearchMatch, String) -> Unit,
    onManageLanguagePresets: () -> Unit,
    onOpenGlobalTagBlacklist: () -> Unit,
    onSubmitSearch: (
        query: String,
        kind: SearchKind,
        sourceTypes: Set<SourceType>,
        contentKinds: Set<SearchContentKind>,
        advancedQuery: AdvancedSearchParams?,
        pinnedOnly: Boolean,
        hideEmpty: Boolean,
    ) -> Unit,
    onShareSelection: (Set<Content>) -> Unit,
    onSaveSelection: (Set<Content>) -> Unit,
    onFavouriteSelection: (Set<Content>) -> Unit,
    isPickMode: Boolean,
) {
    val listModels by viewModel.list.collectAsStateWithLifecycle()
    val searchState by viewModel.searchState.collectAsStateWithLifecycle()
    val filters by viewModel.filters.collectAsStateWithLifecycle()
    val languagePresets by viewModel.languagePresets.collectAsStateWithLifecycle()
    val activeLanguagePresetId by viewModel.activeLanguagePresetId.collectAsStateWithLifecycle()
    val globalTagBlacklist by viewModel.globalTagBlacklist.collectAsStateWithLifecycle()
    val favouriteMatches by viewModel.favouriteMatches.collectAsStateWithLifecycle()
    val context = LocalContext.current

    LaunchedEffect(favouriteMatches) {
        favouriteMatches?.singleOrNull()?.let { match ->
            viewModel.dismissFavouriteCategories()
            onOpenFavouriteCategory(match, viewModel.query)
        }
    }
    favouriteMatches?.takeUnless { it.size == 1 }?.let { matches ->
        AlertDialog(
            onDismissRequest = viewModel::dismissFavouriteCategories,
            title = { Text(stringResource(R.string.favourites)) },
            text = {
                LazyColumn {
                    if (matches.isEmpty()) item { Text(stringResource(R.string.nothing_found)) }
                    items(matches.size) { index ->
                        val match = matches[index]
                        TextButton(onClick = {
                            viewModel.dismissFavouriteCategories()
                            onOpenFavouriteCategory(match, viewModel.query)
                        }) {
                            Text(stringResource(R.string.favourite_search_category, match.category.title, match.mangaIds.size))
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = viewModel::dismissFavouriteCategories) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
        )
    }

    val settings = remember(context.applicationContext) { AppSettings(context.applicationContext) }
    val screenPrefs by settings.observeAsState(
        AppSettings.KEY_CARD_BADGES,
        AppSettings.KEY_CARD_PROGRESS_STYLE,
    ) {
        SearchResultsScreenPrefs(
            cardUiPrefs = ContentCardUiPrefs(
                badges = cardBadges,
                cardProgressStyle = cardProgressStyle,
            ),
        )
    }
    val cardUiPrefs = screenPrefs.cardUiPrefs
    val isTvPresentation = LocalUiPresentationConfig.current.isTv
    val posterStyle = remember(isTvPresentation) { fixedSearchPosterCardStyle(isTvPresentation) }

    var query by rememberSaveable(viewModel.query) { mutableStateOf(viewModel.query) }
    var advancedValues by rememberSaveable(stateSaver = SearchAdvancedValues.Saver) {
        mutableStateOf(SearchAdvancedValues.from(viewModel.advancedQuery))
    }
    // Applied criteria show as chips above the results; the panel starts open only when there is nothing to show.
    var isAdvancedExpanded by rememberSaveable {
        mutableStateOf(viewModel.kind == SearchKind.ADVANCED && advancedValues.isBlank)
    }
    var revealAdvanced by remember { mutableStateOf(false) }
    var showOptionsSheet by remember { mutableStateOf(false) }
    val selectedSourceTypes = filters.sourceTypes
    val selectedContentKinds = filters.contentKinds
    val pinnedOnly = filters.pinnedOnly
    val hideEmpty = filters.hideEmpty
    var selectedItemsIds by rememberSaveable { mutableStateOf(emptySet<Long>()) }
    val searchFocusRequester = remember { FocusRequester() }
    var focusedSectionKey by rememberSaveable { mutableStateOf<String?>(null) }
    var focusedContentId by rememberSaveable { mutableStateOf<Long?>(null) }
    var restoreResultFocus by remember { mutableStateOf(focusedContentId != null) }
    var hasRequestedInitialSearchFocus by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(isTvPresentation, isPickMode) {
        if (isTvPresentation && !isPickMode && selectedItemsIds.isEmpty() &&
            !hasRequestedInitialSearchFocus && focusedContentId == null
        ) {
            withFrameNanos { }
            if (searchFocusRequester.requestFocus()) {
                hasRequestedInitialSearchFocus = true
            }
        }
    }
    val hapticFeedback = LocalHapticFeedback.current
    val keyboardController = LocalSoftwareKeyboardController.current

    val sections = remember(listModels) { listModels.filterIsInstance<SearchResultsListModel>() }
    val resultsListState = rememberLazyListState()
    // Counted over every section, so hiding empty sources does not hide their failures from the card.
    val resultCount = remember(searchState.sections) {
        searchState.sections.sumOf { section -> section.list.distinctBy { it.id }.size }
    }
    val statusModel = searchStatusModel(searchState, resultCount)
    val headerItemCount = (if (isAdvancedExpanded) 1 else 0) + (if (statusModel != null) 1 else 0)
    LaunchedEffect(revealAdvanced) {
        // The panel is the first list item: opening it while scrolled down would otherwise change nothing visible.
        if (revealAdvanced) {
            resultsListState.scrollToItem(0)
            revealAdvanced = false
        }
    }
    val savedSection = sections.firstOrNull { it.sectionKey == focusedSectionKey }
    val savedItem = savedSection?.list?.firstOrNull { it.id == focusedContentId }
    // While sources are loading, keep waiting for the original result instead of jumping to another source.
    val restoreSection = if (savedItem != null) savedSection else if (!searchState.isSearching) {
        savedSection?.takeIf { it.list.isNotEmpty() } ?: sections.firstOrNull { it.list.isNotEmpty() }
    } else {
        null
    }
    val restoreContentId = savedItem?.id ?: restoreSection?.list?.firstOrNull()?.id
    LaunchedEffect(isTvPresentation, restoreResultFocus, restoreSection?.sectionKey) {
        if (isTvPresentation && restoreResultFocus && restoreSection != null) {
            if (resultsListState.layoutInfo.visibleItemsInfo.none { it.key == restoreSection.sectionKey }) {
                val sectionIndex = sections.indexOf(restoreSection) + headerItemCount
                resultsListState.scrollToItem(sectionIndex)
            }
        }
    }
    LaunchedEffect(isTvPresentation, restoreResultFocus, restoreContentId, searchState.isSearching) {
        if (isTvPresentation && restoreResultFocus && restoreContentId == null && !searchState.isSearching) {
            withFrameNanos { }
            if (searchFocusRequester.requestFocus()) restoreResultFocus = false
        }
    }
    val selectedItems = remember(selectedItemsIds, listModels, viewModel) {
        viewModel.getItems(selectedItemsIds)
    }
    val isAllNonLocal = selectedItems.none { it.isLocal }
    val submitSearch: () -> Unit = submit@{
        val request = resolveSearchRequest(query, advancedValues, viewModel.kind)
        if (request.isEmpty) {
            return@submit
        }
        keyboardController?.hide()
        onSubmitSearch(
            request.query,
            request.kind,
            selectedSourceTypes,
            selectedContentKinds,
            request.advanced,
            pinnedOnly,
            hideEmpty,
        )
    }
    val removeCriterion: (SearchAdvancedField) -> Unit = { field ->
        val wasApplied = SearchAdvancedValues.from(viewModel.advancedQuery)[field].isNotBlank()
        advancedValues = advancedValues.with(field, "")
        // The results on screen were narrowed by it, so they are searched again without it.
        if (wasApplied) submitSearch()
    }

    val bottomInsetPadding = WindowInsets.navigationBars.union(WindowInsets.ime).asPaddingValues().calculateBottomPadding()
    val resultsPaneTitle = stringResource(R.string.search_results)
    val isIosStyle = LocalInterfaceStyle.current == InterfaceStyle.IOS
    val surfaceStyle = rememberUnifiedSearchSurfaceStyle(frosted = isIosStyle)

    SearchResultsBackdropScaffold(
        modifier = Modifier.semantics { paneTitle = resultsPaneTitle },
        topBar = { edgeBackdrop, onHeightMeasured ->
            if (selectedItemsIds.isNotEmpty() && !isPickMode) {
                KototoroSelectionTopBar(
                    selectedCount = selectedItemsIds.size,
                    isAllNonLocal = isAllNonLocal,
                    isSingleSelection = selectedItemsIds.size == 1,
                    supportedActions = buildSet {
                        add(SelectionAction.SHARE)
                        add(SelectionAction.FAVOURITE)
                        if (isAllNonLocal) {
                            add(SelectionAction.SAVE)
                        }
                    },
                    includeContextualActions = false,
                    onClearSelection = { selectedItemsIds = emptySet() },
                    onActionClick = { action ->
                        when (action) {
                            SelectionAction.SHARE -> {
                                onShareSelection(selectedItems)
                                selectedItemsIds = emptySet()
                            }

                            SelectionAction.FAVOURITE -> {
                                onFavouriteSelection(selectedItems)
                                selectedItemsIds = emptySet()
                            }

                            SelectionAction.SAVE -> {
                                if (isAllNonLocal) {
                                    onSaveSelection(selectedItems)
                                    selectedItemsIds = emptySet()
                                }
                            }

                            else -> Unit
                        }
                    },
                )
            } else {
                SearchResultsFloatingTopBar(
                    allTvBoxRepositories = filters.allTvBoxRepositories,
                    query = query,
                    onQueryChange = { query = it },
                    onBackClick = onBackClick,
                    onSearchClick = submitSearch,
                    isLoading = searchState.isSearching,
                    onOptionsClick = {
                        keyboardController?.hide()
                        showOptionsSheet = true
                    },
                    selectedSourceTypes = selectedSourceTypes,
                    selectedContentKinds = selectedContentKinds,
                    pinnedOnly = pinnedOnly,
                    hideEmpty = hideEmpty,
                    languagePresetTitle = languagePresets
                        .firstOrNull { it.id == filters.resolveLanguagePresetId(activeLanguagePresetId) }
                        ?.title,
                    isAdvancedExpanded = isAdvancedExpanded,
                    onAdvancedExpandedChange = {
                        isAdvancedExpanded = it
                        revealAdvanced = it
                    },
                    advancedValues = advancedValues,
                    onRemoveCriterion = removeCriterion,
                    edgeBackdrop = edgeBackdrop,
                    onHeightMeasured = onHeightMeasured,
                    searchFocusRequester = searchFocusRequester.takeIf {
                        isTvPresentation && selectedItemsIds.isEmpty() && !isPickMode
                    },
                    onMoveFocusToResults = ({ restoreResultFocus = true }).takeIf {
                        sections.any { it.list.isNotEmpty() }
                    },
                )
            }
        },
    ) { topOverlayHeight ->
        UnifiedExtensionResultsContent(
            listModels = listModels,
            searchState = searchState,
            posterStyle = posterStyle,
            cardUiPrefs = cardUiPrefs,
            surfaceStyle = surfaceStyle,
            selectedItemsIds = selectedItemsIds,
            selectionEnabled = selectedItemsIds.isNotEmpty() && !isPickMode,
            topPadding = topOverlayHeight,
            bottomPadding = bottomInsetPadding,
            listState = resultsListState,
            header = if (isAdvancedExpanded) {
                {
                    SearchAdvancedFields(
                        values = advancedValues,
                        onValuesChange = { advancedValues = it },
                        onSearch = submitSearch,
                        searchEnabled = query.isNotBlank() || !advancedValues.isBlank,
                    )
                }
            } else {
                null
            },
            onRetryFailed = { viewModel.retryFailedSources() },
            onRetrySource = { section -> viewModel.retrySource(section) },
            onSectionClick = { section ->
                if (section.titleResId == R.string.favourites) {
                    viewModel.showFavouriteCategories(section.list.map { it.id })
                } else {
                    onOpenSourceResults(section)
                }
            },
            onItemClick = { item ->
                if (selectedItemsIds.isNotEmpty() && !isPickMode) {
                    hapticFeedback.performSelectionHapticFeedback()
                    selectedItemsIds = selectedItemsIds.toggle(item.id)
                } else if (isPickMode) {
                    onPickContent(item.toContentWithOverride())
                } else {
                    val content = item.toContentWithOverride()
                    onOpenContent(
                        content,
                        contentListSharedElementKey(item, null),
                    )
                }
            },
            onItemLongClick = { item ->
                if (!isPickMode) {
                    selectedItemsIds = selectedItemsIds.toggle(item.id)
                }
            },
            onContinueSearch = { viewModel.continueSearch() },
            onAdjustFilters = { showOptionsSheet = true },
            restoreFocusSectionKey = restoreSection?.sectionKey.takeIf { restoreResultFocus },
            restoreFocusContentId = restoreContentId.takeIf { restoreResultFocus },
            onItemFocused = { section, item ->
                focusedSectionKey = section.sectionKey
                focusedContentId = item.id
                restoreResultFocus = false
            },
            onMoveVerticalFocus = { section, delta ->
                val sectionIndex = sections.indexOf(section)
                val candidates = if (delta > 0) {
                    sections.drop(sectionIndex + 1)
                } else {
                    sections.take(sectionIndex).asReversed()
                }
                val targetSection = candidates.firstOrNull { it.list.isNotEmpty() }
                if (targetSection == null) {
                    false
                } else {
                    val itemIndex = section.list.distinctBy { it.id }
                        .indexOfFirst { it.id == focusedContentId }.coerceAtLeast(0)
                    val targetItems = targetSection.list.distinctBy { it.id }
                    focusedSectionKey = targetSection.sectionKey
                    focusedContentId = targetItems[itemIndex.coerceAtMost(targetItems.lastIndex)].id
                    restoreResultFocus = true
                    true
                }
            },
        )
    }

    if (showOptionsSheet) {
        SearchFilterSheet(
            sourceTypes = selectedSourceTypes,
            contentKinds = selectedContentKinds,
            pinnedOnly = pinnedOnly,
            hideEmpty = hideEmpty,
            languagePresets = languagePresets,
            allTvBoxRepositories = filters.allTvBoxRepositories,
            // The draft edits the search scope (tier 2), never the global browsing preset; the global one only
            // resolves what a still-following scope highlights.
            activeLanguagePresetId = filters.languagePresetId,
            resolvedLanguagePresetId = activeLanguagePresetId,
            blacklistedTagCount = globalTagBlacklist.size,
            onApply = viewModel::applyFilters,
            onManageLanguagePresets = onManageLanguagePresets,
            onOpenGlobalTagBlacklist = onOpenGlobalTagBlacklist,
            onDismissRequest = { showOptionsSheet = false },
        )
    }
}

/**
 * Non-cyclic backdrop container matching [SearchContentListScreen]: only the scrolling body is
 * recorded into [layerBackdrop], while the floating top bar samples it through
 * [LocalLiquidGlassBackdrop] and [ImmersiveEdgeBlur].
 */
@Composable
private fun SearchResultsBackdropScaffold(
    topBar: @Composable (edgeBackdrop: Backdrop?, onHeightMeasured: (Dp) -> Unit) -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.(topOverlayHeight: Dp) -> Unit,
) {
    val backdropBackground = MaterialTheme.colorScheme.background
    val artworkBackdrop = LocalArtworkBackdrop.current
    val opaqueFallbackBackground = resolveOpaqueFilterBackdropBaseColor(
        background = backdropBackground,
        surface = MaterialTheme.colorScheme.surface,
    )
    val isIosStyle = LocalInterfaceStyle.current == InterfaceStyle.IOS
    val iosLayerBackdrop = if (isIosStyle) {
        rememberLayerBackdrop {
            drawRect(if (artworkBackdrop != null) backdropBackground else opaqueFallbackBackground)
            drawContent()
        }
    } else {
        null
    }
    val resolvedGlassBackdrop = when {
        !isIosStyle || iosLayerBackdrop == null -> null
        artworkBackdrop != null -> rememberCombinedBackdrop(artworkBackdrop, iosLayerBackdrop)
        else -> iosLayerBackdrop
    }
    val isTopEdgeBlurred = immersiveEdgeBlurRadius() > 0.dp &&
        LocalGlassPrefs.current?.isTopImmersiveEdgeEnabled != false
    val materialEdgeLayer = if (!isIosStyle && isTopEdgeBlurred) {
        rememberLayerBackdrop {
            drawRect(if (artworkBackdrop != null) backdropBackground else opaqueFallbackBackground)
            drawContent()
        }
    } else {
        null
    }
    val topEdgeBackdrop = when {
        isIosStyle -> resolvedGlassBackdrop
        materialEdgeLayer == null -> null
        artworkBackdrop != null -> rememberCombinedBackdrop(artworkBackdrop, materialEdgeLayer)
        else -> materialEdgeLayer
    }
    val contentRecordModifier = when {
        isIosStyle && iosLayerBackdrop != null -> Modifier.layerBackdrop(iosLayerBackdrop)
        materialEdgeLayer != null -> Modifier.layerBackdrop(materialEdgeLayer)
        else -> Modifier
    }
    var topOverlayHeight by remember { mutableStateOf(0.dp) }

    CompositionLocalProvider(
        LocalLiquidGlassBackdrop provides resolvedGlassBackdrop,
        LocalLiquidGlassLayerBackdrop provides iosLayerBackdrop,
    ) {
        Surface(
            modifier = modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
            contentColor = MaterialTheme.colorScheme.onBackground,
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(contentRecordModifier),
                ) {
                    content(topOverlayHeight)
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter),
                ) {
                    topBar(topEdgeBackdrop) { measuredHeight ->
                        if (measuredHeight != topOverlayHeight) {
                            topOverlayHeight = measuredHeight
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchResultsFloatingTopBar(
    allTvBoxRepositories: Boolean,
    query: String,
    onQueryChange: (String) -> Unit,
    onBackClick: () -> Unit,
    onSearchClick: () -> Unit,
    isLoading: Boolean,
    onOptionsClick: () -> Unit,
    selectedSourceTypes: Set<SourceType>,
    selectedContentKinds: Set<SearchContentKind>,
    pinnedOnly: Boolean,
    hideEmpty: Boolean,
    languagePresetTitle: String?,
    isAdvancedExpanded: Boolean,
    onAdvancedExpandedChange: (Boolean) -> Unit,
    advancedValues: SearchAdvancedValues,
    onRemoveCriterion: (SearchAdvancedField) -> Unit,
    edgeBackdrop: Backdrop?,
    onHeightMeasured: (Dp) -> Unit,
    searchFocusRequester: FocusRequester? = null,
    onMoveFocusToResults: (() -> Unit)? = null,
) {
    val isTvPresentation = LocalUiPresentationConfig.current.isTv
    val isIosStyle = LocalInterfaceStyle.current == InterfaceStyle.IOS
    val density = LocalDensity.current
    val glassPrefs = rememberGlassPrefsOrFallback()
    val immersiveStrength = glassPrefs.immersiveStrengthPercent.coerceIn(0, 100) / 100f
    val immersiveBaseColor = MaterialTheme.colorScheme.surface.copy(alpha = 1f)
    val isTopImmersiveEdge = glassPrefs.isTopImmersiveEdgeEnabled
    val edgeBlurRadius = if (edgeBackdrop != null) immersiveEdgeBlurRadius() else 0.dp
    val edgeTintScale = if (edgeBlurRadius > 0.dp) ImmersiveEdgeBlurTintScale else 1f
    var chromeHeightPx by remember { mutableIntStateOf(0) }
    val topEdgeHeight = with(density) { chromeHeightPx.toDp() }
    val colorScheme = MaterialTheme.colorScheme
    val isDark = colorScheme.isDarkTheme()

    Box(modifier = Modifier.fillMaxWidth()) {
        if (isTopImmersiveEdge && topEdgeHeight > 0.dp) {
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
                    alpha = (0.74f + (0.96f - 0.74f) * immersiveStrength) * edgeTintScale,
                ),
                edge = ImmersiveEdge.TOP,
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(topEdgeHeight),
                color = colorScheme.surface.copy(alpha = if (isIosStyle) 0.92f else 0.98f),
            ) {}
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .onSizeChanged { size ->
                    if (size.height != chromeHeightPx) {
                        chromeHeightPx = size.height
                        onHeightMeasured(with(density) { size.height.toDp() })
                    }
                }
                .statusBarsPadding()
                .padding(bottom = 6.dp)
                .then(if (isTvPresentation) Modifier.focusGroup() else Modifier)
                .onKeyEvent { event ->
                    if (isTvPresentation &&
                        !isAdvancedExpanded &&
                        event.key == Key.DirectionDown && onMoveFocusToResults != null
                    ) {
                        if (event.type == KeyEventType.KeyDown) onMoveFocusToResults()
                        true
                    } else {
                        false
                    }
                },
        ) {
            SearchPillTopBar(
                query = query,
                onQueryChange = onQueryChange,
                onBackClick = onBackClick,
                onSubmit = onSearchClick,
                placeholder = stringResource(R.string.search_content),
                submitEnabled = query.isNotBlank() || !advancedValues.isBlank,
                isLoading = isLoading,
                fieldModifier = Modifier
                    .then(searchFocusRequester?.let { Modifier.focusRequester(it) } ?: Modifier)
                    .tvTextInputFocusEscape(horizontalWhenIdle = true),
                pillColor = if (isIosStyle) {
                    if (isDark) colorScheme.surfaceContainerHigh.copy(alpha = 0.62f)
                    else colorScheme.surface.copy(alpha = 0.78f)
                } else {
                    searchPillColor()
                },
                pillContainer = if (isIosStyle) {
                    { mod, content ->
                        TopBarControlSurface(
                            allowBackdrop = true,
                            pressFeedbackEnabled = false,
                            modifier = mod,
                        ) {
                            content()
                        }
                    }
                } else {
                    null
                },
                backContainer = { button ->
                    if (isIosStyle) {
                        TopBarControlSurface(allowBackdrop = true) { button() }
                    } else {
                        button()
                    }
                },
            )

            SearchToolsRow(
                advancedExpanded = isAdvancedExpanded,
                onAdvancedClick = { onAdvancedExpandedChange(!isAdvancedExpanded) },
                advancedValues = advancedValues,
                onRemoveCriterion = onRemoveCriterion,
                onFiltersClick = onOptionsClick,
                filterSummary = searchFilterSummaryLabels(
                    allTvBoxRepositories = allTvBoxRepositories,
                    sourceTypes = selectedSourceTypes,
                    contentKinds = selectedContentKinds,
                    pinnedOnly = pinnedOnly,
                    hideEmpty = hideEmpty,
                    languagePresetTitle = languagePresetTitle,
                ),
                modifier = Modifier.fillMaxWidth(),
            )

            if (!isTopImmersiveEdge) {
                HorizontalDivider(
                    modifier = Modifier.padding(top = 4.dp),
                    color = colorScheme.outlineVariant.copy(alpha = 0.36f),
                )
            }
        }
    }
}

private fun <T> Set<T>.toggle(item: T): Set<T> {
    return if (item in this) this - item else this + item
}
