package org.skepsun.kototoro.explore.ui.compose


import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.yield
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.model.ContentSourceAvailability
import org.skepsun.kototoro.core.model.isLocal
import org.skepsun.kototoro.core.model.unwrap
import org.skepsun.kototoro.core.nav.AppRouter
import org.skepsun.kototoro.core.parser.external.ExternalContentSource
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.ListMode
import org.skepsun.kototoro.core.prefs.observeAsState
import org.skepsun.kototoro.core.ui.compose.AppLayoutTokens
import org.skepsun.kototoro.core.ui.compose.CompactTopBarHorizontalPadding
import org.skepsun.kototoro.core.ui.compose.KototoroPullToRefreshBox
import org.skepsun.kototoro.core.ui.compose.ScrollToTopEffect
import org.skepsun.kototoro.core.ui.compose.VerticalRailAnimatedVisibility
import org.skepsun.kototoro.core.ui.compose.VerticalScrollbar
import org.skepsun.kototoro.core.ui.compose.clearFailedContentSourceIcons
import org.skepsun.kototoro.core.ui.compose.compactPosterRailCardStyle
import org.skepsun.kototoro.core.ui.compose.contentCoverSharedKey
import org.skepsun.kototoro.core.ui.compose.performSelectionHapticFeedback
import org.skepsun.kototoro.core.ui.edition.LocalUiEditionPolicy
import org.skepsun.kototoro.details.ui.model.DetailsOrigin
import org.skepsun.kototoro.discover.ui.DiscoverViewModel
import org.skepsun.kototoro.discover.ui.compose.discoverHeroHeight
import org.skepsun.kototoro.discover.ui.model.DiscoverCarouselRow
import org.skepsun.kototoro.explore.domain.shouldReserveBrowseHeroSpace
import org.skepsun.kototoro.explore.ui.ExploreViewModel
import org.skepsun.kototoro.explore.ui.model.BrowseGroupTab
import org.skepsun.kototoro.explore.ui.model.ContentSourceItem
import org.skepsun.kototoro.list.ui.model.ContentListModel
import org.skepsun.kototoro.list.ui.model.EmptyHint
import org.skepsun.kototoro.list.ui.model.ListModel
import org.skepsun.kototoro.list.ui.model.LoadingState
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteCategory

private const val BrowseLoadMoreBuffer = 4
private val BrowseHeroContentOverlap = 56.dp
private val SourceGridHorizontalPadding = AppLayoutTokens.compactItemHorizontalPadding

private inline fun traceExploreRoute(message: () -> String) = Unit


@Immutable
private data class ExploreScreenPrefs(
    val gridScale: Float,
    val isSourcesGroupedByLanguage: Boolean,
    val browseListMode: ListMode,
    val isBrowseTrackingRecommendationsEnabled: Boolean,
    val isBrowseMoreTrackingRecommendationsEnabled: Boolean,
    val panoramaCoverBlur: Int,
    val sourceRows: Int,
    val sourcePills: Boolean,
    val stackCategories: Boolean,
)

internal data class SourceQuickAccessGroup(
    val title: String?,
    val sources: List<ContentSourceItem>,
)

private data class BrowseSourceItems(
    val sources: List<ContentSourceItem>,
    val isLoadingOnly: Boolean,
    /** Why the section is empty, when it is; the page renders this instead of a blank area. */
    val emptyHint: EmptyHint?,
)

private fun prepareBrowseSourceItems(items: List<ListModel>): BrowseSourceItems {
    val sources = ArrayList<ContentSourceItem>()
    var emptyHint: EmptyHint? = null
    items.forEach { item ->
        when (item) {
            is ContentSourceItem -> sources += item
            is EmptyHint -> if (emptyHint == null) emptyHint = item
        }
    }
    return BrowseSourceItems(
        sources = sources,
        isLoadingOnly = sources.isEmpty() && items.any { it is LoadingState },
        emptyHint = emptyHint,
    )
}

internal data class BrowseShowcaseRow(
    val row: DiscoverCarouselRow,
    val items: List<ContentListModel>,
)

internal data class BrowsePopularRanking(
    val category: TrackingSiteCategory,
    val items: List<ContentListModel>,
) {
    fun itemKey(item: ContentListModel): String = "popular_${category.id}_${item.id}"
}

internal data class BrowseDiscoverItems(
    val heroRow: DiscoverCarouselRow?,
    val heroItems: List<ContentListModel>,
    val showcaseRows: List<BrowseShowcaseRow>,
    val popularRankings: List<BrowsePopularRanking>,
    val isLoadingOnly: Boolean,
)

// AniList, Shikimori and Simkl use a suffix, MyAnimeList uses bypopularity and TMDB prefixes the media type.
private fun isPopularityCategory(id: String): Boolean =
    id.endsWith("_popular") || id.endsWith("_bypopularity") || id.startsWith("tmdb_popular_")

internal fun prepareBrowseDiscoverItems(items: List<ListModel>): BrowseDiscoverItems {
    var heroRow: DiscoverCarouselRow? = null
    var heroItems: List<ContentListModel> = emptyList()
    val showcaseCandidates = ArrayList<BrowseShowcaseRow>()
    val popularRows = linkedMapOf<String, Pair<TrackingSiteCategory, MutableList<ContentListModel>>>()

    for (row in items) {
        if (row !is DiscoverCarouselRow) continue
        val rowItems = row.items
            .asSequence()
            .filterIsInstance<ContentListModel>()
            .toList()
        if (heroRow == null && rowItems.isNotEmpty()) {
            heroRow = row
            heroItems = rowItems.take(6)
        } else if (rowItems.isNotEmpty()) {
            showcaseCandidates += BrowseShowcaseRow(row = row, items = rowItems.take(12))
        }
        if (rowItems.isNotEmpty() && isPopularityCategory(row.category.id)) {
            val (_, ranking) = popularRows.getOrPut(row.category.id) { row.category to mutableListOf() }
            ranking += rowItems
        }
    }

    return BrowseDiscoverItems(
        heroRow = heroRow,
        heroItems = heroItems,
        showcaseRows = showcaseCandidates,
        // Independent endpoints have independent ranks and may reuse numeric IDs (e.g. MAL manga vs anime).
        popularRankings = popularRows.values.map { (category, itemsInCategory) ->
            BrowsePopularRanking(category, itemsInCategory.distinctBy { it.id })
        },
        isLoadingOnly = items.singleOrNull() is LoadingState,
    )
}

/**
 * Columns of the source tile grid. [fontScale] is the system font scale: a tile's title is one line of text that grows
 * with it while the tile stays a fixed number of dp wide, so at 1.5x four columns on a phone cut every name to
 * "Constellar…". The width a tile needs grows with the font, and the preferred column count shrinks with it (never
 * below two), the same idea as the home quick access grid.
 */
internal fun calculateSourceGridColumns(
    availableWidth: androidx.compose.ui.unit.Dp,
    metrics: SourceQuickAccessMetrics,
    browseListMode: ListMode,
    fontScale: Float = 1f,
): Int {
    if (!browseListMode.isGrid) {
        return 1
    }
    val scale = fontScale.coerceIn(1f, 2f)
    val spacing = metrics.gridSpacing
    val rawColumns = ((availableWidth + spacing) / (metrics.minCardWidth * scale + spacing))
        .toInt()
        .coerceAtLeast(1)
    val preferred = (metrics.preferredColumns / scale).toInt().coerceAtLeast(2)
    return rawColumns.coerceAtLeast(preferred)
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun KototoroExploreHostRoute(
    appRouter: AppRouter,
    contentPadding: PaddingValues,
    exploreViewModel: ExploreViewModel = hiltViewModel(),
    discoverViewModel: DiscoverViewModel = hiltViewModel(),
    onSourceSelectionTopBarChanged: (ExploreSourceSelectionTopBarState?) -> Unit = {},
    onNavigateToDetails: ((DetailsOrigin, String?) -> Unit)? = null,
    onOpenSourceList: ((org.skepsun.kototoro.parsers.model.ContentSource) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val sourceItems by exploreViewModel.content.collectAsStateWithLifecycle()
    val tvBoxRepositorySelection by exploreViewModel.tvBoxRepositorySelection.collectAsStateWithLifecycle()
    val discoverItems by discoverViewModel.content.collectAsStateWithLifecycle()
    val isDiscoverLoading by discoverViewModel.isLoading.collectAsStateWithLifecycle()
    val availableServices by discoverViewModel.availableServices.collectAsStateWithLifecycle()
    val activeService by discoverViewModel.activeService.collectAsStateWithLifecycle()
    val heroLogos by discoverViewModel.heroLogos.collectAsStateWithLifecycle()
    val query by discoverViewModel.query.collectAsStateWithLifecycle()
    val listState = rememberSaveable(saver = LazyListState.Saver) {
        LazyListState()
    }
    ScrollToTopEffect {
        listState.scrollToItem(0)
    }
    var savedBrowseListIndex by rememberSaveable { mutableIntStateOf(0) }
    var savedBrowseListOffset by rememberSaveable { mutableIntStateOf(0) }
    var shouldRestoreBrowseScroll by rememberSaveable { mutableStateOf(false) }
    var hasLeftBrowse by rememberSaveable { mutableStateOf(false) }
    var canRestoreBrowseScroll by rememberSaveable { mutableStateOf(false) }
    val density = LocalDensity.current
    val context = LocalContext.current
    val uiPolicy = LocalUiEditionPolicy.current
    val backupRestoreLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        uri?.let(appRouter::showBackupRestoreDialog)
    }
    val launchBackupRestore: () -> Unit = {
        runCatching { backupRestoreLauncher.launch(arrayOf("*/*")) }
            .onFailure {
                Toast.makeText(context, R.string.operation_not_supported, Toast.LENGTH_SHORT).show()
            }
    }
    LaunchedEffect(discoverViewModel, context) {
        discoverViewModel.bangumiRecommendationLoadFailures.collect {
            Toast.makeText(context, R.string.bangumi_recommendations_load_failed_hint, Toast.LENGTH_LONG).show()
        }
    }
    val configuration = LocalConfiguration.current
    val layoutDirection = LocalLayoutDirection.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val activity = context as? androidx.activity.ComponentActivity
    val settings = remember(context.applicationContext) { AppSettings(context.applicationContext) }
    val screenPrefs by settings.observeAsState(
        AppSettings.KEY_GRID_SIZE,
        AppSettings.gridSizeKeyOf(org.skepsun.kototoro.list.ui.ListDisplaySection.BROWSE),
        AppSettings.KEY_SOURCES_GROUPED_BY_LANGUAGE,
        AppSettings.KEY_LIST_MODE_BROWSE,
        AppSettings.KEY_BROWSE_TRACKING_RECOMMENDATIONS,
        AppSettings.KEY_BROWSE_MORE_TRACKING_RECOMMENDATIONS,
        AppSettings.KEY_PANORAMA_BLUR,
        AppSettings.KEY_EXPLORE_SOURCE_ROWS,
        AppSettings.KEY_EXPLORE_SOURCE_PILLS,
        AppSettings.KEY_EXPLORE_STACK_CATEGORIES,
    ) {
        ExploreScreenPrefs(
            gridScale = gridSizeOf(org.skepsun.kototoro.list.ui.ListDisplaySection.BROWSE) / 100f,
            isSourcesGroupedByLanguage = isSourcesGroupedByLanguage,
            browseListMode = browseListMode,
            isBrowseTrackingRecommendationsEnabled = isBrowseTrackingRecommendationsEnabled,
            isBrowseMoreTrackingRecommendationsEnabled = isBrowseMoreTrackingRecommendationsEnabled,
            panoramaCoverBlur = panoramaCoverBlur,
            sourceRows = exploreSourceRows,
            sourcePills = exploreSourcePills,
            stackCategories = exploreStackCategories,
        )
    }
    val sourceRowsLimit = screenPrefs.sourceRows
    val sourceCollapsedLines = if (sourceRowsLimit == AppSettings.EXPLORE_SOURCE_ROWS_ALL) {
        Int.MAX_VALUE
    } else {
        sourceRowsLimit
    }
    val gridScale = screenPrefs.gridScale
    val panoramaCoverBlur = screenPrefs.panoramaCoverBlur
    val isSourcesGroupedByLanguage = screenPrefs.isSourcesGroupedByLanguage
    val browseListMode = screenPrefs.browseListMode
    val useSourcePills = !browseListMode.isGrid || screenPrefs.sourcePills
    val isBrowseTrackingRecommendationsEnabled = screenPrefs.isBrowseTrackingRecommendationsEnabled
    val isBrowseMoreTrackingRecommendationsEnabled = screenPrefs.isBrowseMoreTrackingRecommendationsEnabled
    val posterStyle = remember(gridScale) { compactPosterRailCardStyle(gridScale) }
    val isLandscape = configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    val browseHeroHeight = discoverHeroHeight(
        isLandscape = isLandscape,
        detachedBottomContent = true,
    ) + contentPadding.calculateTopPadding()
    val browseHeroHeightPx = with(density) { browseHeroHeight.toPx() }
    // 实时读取 LazyColumn 第一个 item 的滚动偏移，驱动 Hero 跟随滚动
    var selectedSourceIds by rememberSaveable { mutableStateOf(emptySet<Long>()) }
    var selectedShowcaseId by rememberSaveable { mutableStateOf<String?>(null) }
    val hapticFeedback = LocalHapticFeedback.current
    val browseSourceItems = remember(sourceItems) {
        prepareBrowseSourceItems(sourceItems)
    }
    val sources = browseSourceItems.sources
    val sourceInfoById = remember(sources) {
        buildMap(sources.size) {
            sources.forEach { source ->
                put(source.id, source.source)
            }
        }
    }
    val browseDiscoverItems = remember(discoverItems) { prepareBrowseDiscoverItems(discoverItems) }
    val heroRow = if (isBrowseTrackingRecommendationsEnabled) browseDiscoverItems.heroRow else null
    val heroItems = if (isBrowseTrackingRecommendationsEnabled) browseDiscoverItems.heroItems else emptyList()
    val shouldShowMoreTrackingRecommendations = isBrowseTrackingRecommendationsEnabled &&
        isBrowseMoreTrackingRecommendationsEnabled
    val showcaseRows = if (shouldShowMoreTrackingRecommendations) browseDiscoverItems.showcaseRows else emptyList()
    val popularRankings = if (shouldShowMoreTrackingRecommendations) browseDiscoverItems.popularRankings else emptyList()
    val isSourcesLoadingOnly = browseSourceItems.isLoadingOnly
    val sourcesEmptyHint = browseSourceItems.emptyHint
    val isDiscoverLoadingOnly = browseDiscoverItems.isLoadingOnly
    // Reserve the hero band only when it can paint something; an empty hero used to leave a dead
    // band of empty space above the source list.
    val shouldShowBrowseHero = shouldReserveBrowseHeroSpace(
        trackingRecommendationsEnabled = isBrowseTrackingRecommendationsEnabled,
        heroItemCount = heroItems.size,
        isDiscoverLoading = isDiscoverLoading,
    )
    val isBrowseContentReady = sources.isNotEmpty() ||
        heroItems.isNotEmpty() ||
        showcaseRows.isNotEmpty() ||
        popularRankings.isNotEmpty()
    val currentSourceTrace by rememberUpdatedState(sourceItems.size to sources.size)
    LaunchedEffect(sourceItems, discoverItems, isDiscoverLoading) {
        traceExploreRoute {
            "content emitted lifecycle=${lifecycleOwner.lifecycle.currentState} " +
                "sourceModels=${sourceItems.size} sources=${sources.size} sourceLoading=$isSourcesLoadingOnly " +
                "discoverModels=${discoverItems.size} discoverLoading=$isDiscoverLoading"
        }
    }
    LaunchedEffect(contentPadding.calculateTopPadding(), contentPadding.calculateBottomPadding()) {
        traceExploreRoute {
            "insets top=${contentPadding.calculateTopPadding()} bottom=${contentPadding.calculateBottomPadding()} " +
                "list=${listState.firstVisibleItemIndex}:${listState.firstVisibleItemScrollOffset} " +
                "saved=$savedBrowseListIndex:$savedBrowseListOffset restore=$shouldRestoreBrowseScroll " +
                "left=$hasLeftBrowse canRestore=$canRestoreBrowseScroll"
        }
    }
    val heroOverlapDp = if (shouldShowBrowseHero) {
        BrowseHeroContentOverlap
    } else {
        0.dp
    }
    val heroHeightDp by remember(browseHeroHeight, heroOverlapDp, shouldShowBrowseHero) {
        derivedStateOf {
            if (!shouldShowBrowseHero) {
                0.dp
            } else {
                (browseHeroHeight - heroOverlapDp).coerceAtLeast(0.dp)
            }
        }
    }
    val selectedSources = remember(selectedSourceIds, sourceInfoById) {
        selectedSourceIds.mapNotNull(sourceInfoById::get)
    }
    val sourceMetrics = remember(gridScale) { sourceQuickAccessMetrics(gridScale) }
    val sourceGridStartPadding = contentPadding.calculateStartPadding(layoutDirection) + SourceGridHorizontalPadding
    val sourceGridEndPadding = contentPadding.calculateEndPadding(layoutDirection) + SourceGridHorizontalPadding
    var isSourcesExpanded by rememberSaveable(
        browseListMode.isGrid, isSourcesGroupedByLanguage, sourceRowsLimit, screenPrefs.sourcePills,
    ) {
        mutableStateOf(false)
    }
    val sourceGroups = remember(sources, isSourcesGroupedByLanguage, context) {
        sources.toQuickAccessGroups(
            isGroupedByLanguage = isSourcesGroupedByLanguage,
            context = context,
        )
    }

    BackHandler(enabled = selectedSourceIds.isNotEmpty()) {
        selectedSourceIds = emptySet()
    }

    SideEffect {
        if (selectedSourceIds.isNotEmpty()) {
            val isSingleSelection = selectedSources.size == 1
            val canPin = selectedSources.isNotEmpty() && selectedSources.all { !it.isPinned }
            val canUnpin = selectedSources.isNotEmpty() && selectedSources.all { it.isPinned }
            val canDisable = selectedSources.isNotEmpty() && !exploreViewModel.isAllSourcesEnabled.value && selectedSources.all {
                val unwrapped = it.mangaSource.unwrap()
                !unwrapped.isLocal && unwrapped !is ExternalContentSource
            }
            val canDelete = selectedSources.isNotEmpty() && selectedSources.all { it.mangaSource is ExternalContentSource }
            val markEmptyTitleRes = if (selectedSources.all { it.availability == ContentSourceAvailability.EMPTY }) {
                R.string.source_mark_available
            } else {
                R.string.source_mark_empty
            }

            onSourceSelectionTopBarChanged(
                ExploreSourceSelectionTopBarState(
                    selectedCount = selectedSourceIds.size,
                    isSingleSelection = isSingleSelection,
                    canPin = canPin,
                    canUnpin = canUnpin,
                    canDisable = canDisable,
                    canDelete = canDelete,
                    markEmptyTitleRes = markEmptyTitleRes,
                    onClearSelection = { selectedSourceIds = emptySet() },
                    onSettings = {
                        selectedSources.singleOrNull()?.let { appRouter.openSourceSettings(it) }
                        selectedSourceIds = emptySet()
                    },
                    onDisable = {
                        exploreViewModel.disableSources(selectedSources)
                        selectedSourceIds = emptySet()
                    },
                    onDelete = {
                        selectedSources.forEach { item ->
                            (item.mangaSource as? ExternalContentSource)?.let { source ->
                                val intent = android.content.Intent(
                                    android.content.Intent.ACTION_DELETE,
                                    android.net.Uri.parse("package:${source.packageName}"),
                                )
                                activity?.startActivity(intent)
                            }
                        }
                        selectedSourceIds = emptySet()
                    },
                    onShortcut = {
                        selectedSources.singleOrNull()?.let { exploreViewModel.requestPinShortcut(it) }
                        selectedSourceIds = emptySet()
                    },
                    onPin = {
                        exploreViewModel.setSourcesPinned(selectedSources, isPinned = true)
                        selectedSourceIds = emptySet()
                    },
                    onUnpin = {
                        exploreViewModel.setSourcesPinned(selectedSources, isPinned = false)
                        selectedSourceIds = emptySet()
                    },
                    onToggleEmptyAvailability = {
                        exploreViewModel.toggleEmptySourceAvailability(selectedSources)
                        selectedSourceIds = emptySet()
                    },
                ),
            )
        } else {
            onSourceSelectionTopBarChanged(null)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            onSourceSelectionTopBarChanged(null)
        }
    }

    DisposableEffect(lifecycleOwner) {
        traceExploreRoute {
            "route mounted lifecycle=${lifecycleOwner.lifecycle.currentState} " +
                "list=${listState.firstVisibleItemIndex}:${listState.firstVisibleItemScrollOffset} " +
                "saved=$savedBrowseListIndex:$savedBrowseListOffset restore=$shouldRestoreBrowseScroll " +
                "left=$hasLeftBrowse canRestore=$canRestoreBrowseScroll"
        }
        val observer = LifecycleEventObserver { _, event ->
            traceExploreRoute {
                val (sourceModelCount, sourceCount) = currentSourceTrace
                "lifecycle event=$event state=${lifecycleOwner.lifecycle.currentState} " +
                    "sourceModels=$sourceModelCount sources=$sourceCount " +
                    "list=${listState.firstVisibleItemIndex}:${listState.firstVisibleItemScrollOffset} " +
                    "saved=$savedBrowseListIndex:$savedBrowseListOffset restore=$shouldRestoreBrowseScroll " +
                    "left=$hasLeftBrowse canRestore=$canRestoreBrowseScroll"
            }
            when (event) {
                Lifecycle.Event.ON_PAUSE,
                Lifecycle.Event.ON_STOP -> {
                    if (shouldRestoreBrowseScroll) {
                        hasLeftBrowse = true
                        canRestoreBrowseScroll = false
                        return@LifecycleEventObserver
                    }
                    val index = listState.firstVisibleItemIndex
                    val offset = listState.firstVisibleItemScrollOffset
                    if (index != 0 || offset != 0) {
                        savedBrowseListIndex = index
                        savedBrowseListOffset = offset
                        shouldRestoreBrowseScroll = true
                    } else {
                        savedBrowseListIndex = 0
                        savedBrowseListOffset = 0
                        shouldRestoreBrowseScroll = true
                    }
                    hasLeftBrowse = true
                    canRestoreBrowseScroll = false
                }
                Lifecycle.Event.ON_START,
                Lifecycle.Event.ON_RESUME -> {
                    if (shouldRestoreBrowseScroll && hasLeftBrowse) {
                        canRestoreBrowseScroll = true
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            traceExploreRoute {
                "route disposed lifecycle=${lifecycleOwner.lifecycle.currentState} " +
                    "list=${listState.firstVisibleItemIndex}:${listState.firstVisibleItemScrollOffset} " +
                    "saved=$savedBrowseListIndex:$savedBrowseListOffset restore=$shouldRestoreBrowseScroll " +
                    "left=$hasLeftBrowse canRestore=$canRestoreBrowseScroll"
            }
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val currentDiscoverLoading = androidx.compose.runtime.rememberUpdatedState(isDiscoverLoading)

    LaunchedEffect(
        isBrowseContentReady,
        shouldRestoreBrowseScroll,
        canRestoreBrowseScroll,
        savedBrowseListIndex,
        savedBrowseListOffset,
        shouldShowBrowseHero,
    ) {
        if (shouldRestoreBrowseScroll || canRestoreBrowseScroll) {
            traceExploreRoute {
                "restore evaluate contentReady=$isBrowseContentReady hero=$shouldShowBrowseHero " +
                    "list=${listState.firstVisibleItemIndex}:${listState.firstVisibleItemScrollOffset} " +
                    "saved=$savedBrowseListIndex:$savedBrowseListOffset restore=$shouldRestoreBrowseScroll " +
                    "left=$hasLeftBrowse canRestore=$canRestoreBrowseScroll"
            }
        }
        if (!shouldRestoreBrowseScroll || !canRestoreBrowseScroll || !isBrowseContentReady) {
            return@LaunchedEffect
        }
        if (savedBrowseListIndex == 0 &&
            savedBrowseListOffset == 0 &&
            isBrowseTrackingRecommendationsEnabled &&
            !shouldShowBrowseHero
        ) {
            return@LaunchedEffect
        }
        val targetIndex = savedBrowseListIndex.coerceAtLeast(0)
        val totalItems = snapshotFlow { listState.layoutInfo.totalItemsCount }
            .filter { it > targetIndex }
            .first()
        val restoreIndex = targetIndex.coerceAtMost(totalItems - 1)
        val restoreOffset = savedBrowseListOffset
        if (listState.firstVisibleItemIndex == restoreIndex &&
            listState.firstVisibleItemScrollOffset == restoreOffset
        ) {
            traceExploreRoute { "restore skipped alreadyAt=$restoreIndex:$restoreOffset" }
            shouldRestoreBrowseScroll = false
            hasLeftBrowse = false
            canRestoreBrowseScroll = false
            return@LaunchedEffect
        }
        traceExploreRoute {
            "restore started target=$restoreIndex:$restoreOffset totalItems=$totalItems " +
                "current=${listState.firstVisibleItemIndex}:${listState.firstVisibleItemScrollOffset}"
        }
        repeat(if (restoreIndex == 0 && restoreOffset == 0) 3 else 1) {
            listState.scrollToItem(
                index = restoreIndex,
                scrollOffset = restoreOffset,
            )
            yield()
            if (listState.firstVisibleItemIndex == restoreIndex &&
                listState.firstVisibleItemScrollOffset == restoreOffset
            ) {
                return@repeat
            }
        }
        if (listState.firstVisibleItemIndex != restoreIndex ||
            listState.firstVisibleItemScrollOffset != restoreOffset
        ) {
            traceExploreRoute {
                "restore mismatch target=$restoreIndex:$restoreOffset " +
                    "actual=${listState.firstVisibleItemIndex}:${listState.firstVisibleItemScrollOffset}"
            }
            return@LaunchedEffect
        }
        traceExploreRoute {
            "restore completed target=$restoreIndex:$restoreOffset " +
                "actual=${listState.firstVisibleItemIndex}:${listState.firstVisibleItemScrollOffset}"
        }
        shouldRestoreBrowseScroll = false
        hasLeftBrowse = false
        canRestoreBrowseScroll = false
    }

    LaunchedEffect(listState, query, popularRankings) {
        val lastRanking = popularRankings.lastOrNull()
        if (query.isNotBlank() || lastRanking == null) {
            return@LaunchedEffect
        }
        listState.maybeTriggerBrowseLoadMore(
            thresholdKeys = lastRanking.items.takeLast(BrowseLoadMoreBuffer).mapTo(HashSet(), lastRanking::itemKey),
            isLoading = { currentDiscoverLoading.value },
            onLoadMore = discoverViewModel::loadNextPage,
        )
    }

    fun markBrowseDetailsNavigation() {
        savedBrowseListIndex = listState.firstVisibleItemIndex
        savedBrowseListOffset = listState.firstVisibleItemScrollOffset
        shouldRestoreBrowseScroll = true
        hasLeftBrowse = false
        canRestoreBrowseScroll = false
    }

    KototoroPullToRefreshBox(
        isRefreshing = isDiscoverLoading && !isDiscoverLoadingOnly,
        onRefresh = {
            clearFailedContentSourceIcons()
            discoverViewModel.refresh()
        },
        modifier = modifier.fillMaxSize(),
        indicatorTopInset = contentPadding,
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
        ) {
            val sourceWidth = with(density) {
                (constraints.maxWidth - sourceGridStartPadding.roundToPx() - sourceGridEndPadding.roundToPx())
                    .coerceAtLeast(0).toDp()
            }
            val sourceSection = rememberSourceChipRows(
                groups = sourceGroups,
                availableWidth = sourceWidth,
                isExpanded = isSourcesExpanded,
                listMode = browseListMode,
                gridScale = gridScale,
                collapsedLines = sourceCollapsedLines,
                tileMetrics = sourceMetrics.takeUnless { useSourcePills },
            )
            // ===== 内容流 =====
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(
                    top = if (shouldShowBrowseHero) 0.dp else contentPadding.calculateTopPadding(),
                    bottom = contentPadding.calculateBottomPadding() + 120.dp,
                ),
                verticalArrangement = Arrangement.Top,
                modifier = Modifier.fillMaxSize(),
            ) {
                // 占位 Spacer，给 Hero Overlay 留空间
                if (shouldShowBrowseHero) {
                    item(key = "discover_hero_spacer") {
                        Spacer(modifier = Modifier.height(heroHeightDp))
                    }
                }

                val pureQuickCapacity = pureQuickSourceCompactCapacity(
                    isWideScreen = configuration.screenWidthDp >= 600,
                    maxRows = sourceRowsLimit,
                )
                if (
                    uiPolicy.isPureEdition &&
                    sources.isNotEmpty() &&
                    !isSourcesExpanded &&
                    sourceRowsLimit != AppSettings.EXPLORE_SOURCE_ROWS_ALL
                ) {
                    pureQuickSourceCapsuleItems(
                        sources = sources,
                        selectedSourceIds = selectedSourceIds,
                        startPadding = sourceGridStartPadding,
                        endPadding = sourceGridEndPadding,
                        topBackgroundOverlap = heroOverlapDp,
                        maxItems = pureQuickCapacity,
                        onAllSourcesClick = {
                            if (sources.size > pureQuickCapacity) {
                                isSourcesExpanded = true
                            } else {
                                appRouter.openManageSources()
                            }
                        },
                        onManageClick = appRouter::openManageSources,
                        onSourceClick = { source ->
                            if (selectedSourceIds.isNotEmpty()) {
                                hapticFeedback.performSelectionHapticFeedback()
                                selectedSourceIds = selectedSourceIds.toggle(source.id)
                            } else {
                                onOpenSourceList?.invoke(source.source) ?: appRouter.openList(source.source, null, null)
                            }
                        },
                        onSourceLongClick = { source ->
                            selectedSourceIds = selectedSourceIds.toggle(source.id)
                        },
                    )
                } else if (!uiPolicy.isPureEdition || sources.isNotEmpty()) {
                    sourceQuickAccessItems(
                        section = sourceSection,
                        isExpanded = isSourcesExpanded,
                        gridScale = gridScale,
                        selectedSourceIds = selectedSourceIds,
                        startPadding = sourceGridStartPadding,
                        endPadding = sourceGridEndPadding,
                        topBackgroundOverlap = heroOverlapDp,
                        tvBoxRepositorySelection = tvBoxRepositorySelection,
                        onTvBoxRepositorySelected = exploreViewModel::selectTvBoxRepository,
                        onToggleExpanded = {
                            val sourceHeaderIndex = if (shouldShowBrowseHero) 1 else 0
                            if (isSourcesExpanded && listState.firstVisibleItemIndex > sourceHeaderIndex + 1) {
                                listState.requestScrollToItem(sourceHeaderIndex)
                            }
                            isSourcesExpanded = !isSourcesExpanded
                        },
                        onManageClick = appRouter::openManageSources,
                        onSourceClick = { source ->
                            if (selectedSourceIds.isNotEmpty()) {
                                hapticFeedback.performSelectionHapticFeedback()
                                selectedSourceIds = selectedSourceIds.toggle(source.id)
                            } else {
                                onOpenSourceList?.invoke(source.source) ?: appRouter.openList(source.source, null, null)
                            }
                        },
                        onSourceLongClick = { source ->
                            selectedSourceIds = selectedSourceIds.toggle(source.id)
                        },
                    )
                }
                if (isSourcesLoadingOnly) {
                    item(key = "source_quick_access_loading", contentType = "source_quick_access_loading") {
                        BrowseSourcesSkeleton(
                            metrics = sourceMetrics,
                            pills = useSourcePills,
                            columns = calculateSourceGridColumns(
                                availableWidth = sourceWidth,
                                metrics = sourceMetrics,
                                browseListMode = browseListMode,
                                fontScale = density.fontScale,
                            ).coerceAtMost(4),
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(MaterialTheme.colorScheme.background)
                                .padding(
                                    start = sourceGridStartPadding,
                                    end = sourceGridEndPadding,
                                    bottom = 36.dp,
                                ),
                        )
                    }
                } else if (sources.isEmpty() && sourcesEmptyHint != null) {
                    // The source section is empty: say which kind of empty it is and give the next step,
                    // instead of leaving a blank page under the Sources / Extension management tabs.
                    item(key = "sources_empty_hint", contentType = "sources_empty_hint") {
                        ExploreSourcesEmptyHint(
                            hint = sourcesEmptyHint,
                            onCreateShortcut = appRouter::openManageSources,
                            onResetFilters = {
                                exploreViewModel.setSelectedSourceTags(emptySet())
                                exploreViewModel.setSelectedGroupTab(BrowseGroupTab.All)
                            },
                            onImportLocal = appRouter::showImportDialog,
                            onRestoreBackup = launchBackupRestore,
                            modifier = Modifier.padding(
                                start = sourceGridStartPadding,
                                end = sourceGridEndPadding,
                            ),
                        )
                    }
                } else if (uiPolicy.isPureEdition && sources.isEmpty()) {
                    item(key = "pure_sources_empty_onboarding", contentType = "sources_empty_hint") {
                        PureBrowseEmptyOnboardingCard(
                            onAddSourceRepo = appRouter::openManageSources,
                            onImportLocal = appRouter::showImportDialog,
                            onRestoreBackup = launchBackupRestore,
                            modifier = Modifier.padding(
                                start = sourceGridStartPadding,
                                end = sourceGridEndPadding,
                            ),
                        )
                    }
                }

                if (showcaseRows.isNotEmpty()) {
                    val stacked = screenPrefs.stackCategories
                    val visibleRows = if (stacked) showcaseRows else listOf(
                        showcaseRows.firstOrNull { it.row.category.id == selectedShowcaseId } ?: showcaseRows.first(),
                    )
                    itemsIndexed(
                        items = visibleRows,
                        key = { _, row -> if (stacked) "category_${row.row.category.id}" else "showcase_tabs" },
                        contentType = { _, _ -> "showcase" },
                    ) { _, activeRow ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = CompactTopBarHorizontalPadding, vertical = 5.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (stacked) {
                                    Text(
                                        text = stringResource(activeRow.row.category.nameResId),
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.weight(1f).semantics { heading() },
                                    )
                                } else {
                                    ExploreCategoryTabs(
                                        tabs = showcaseRows.map { row ->
                                            val category = row.row.category
                                            ExploreCategoryTab(category.id, stringResource(category.nameResId))
                                        },
                                        selectedId = activeRow.row.category.id,
                                        onSelect = { selectedShowcaseId = it },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                ExploreCategoriesMoreChip(
                                    onClick = {
                                        appRouter.openTrackingDiscoveryCategory(
                                            activeService,
                                            activeRow.row.category.id,
                                            activeRow.row.category.nameResId,
                                        )
                                    },
                                )
                            }
                            TrackingCategoryRow(
                                rowKey = activeRow.row.category.id,
                                title = stringResource(activeRow.row.category.nameResId),
                                items = activeRow.items,
                                posterStyle = posterStyle,
                                onItemClick = { item, sharedElementKey ->
                                    markBrowseDetailsNavigation()
                                    val didNavigate = openTrackingItem(
                                        appRouter = appRouter,
                                        discoverViewModel = discoverViewModel,
                                        availableServices = availableServices,
                                        item = item,
                                        sharedElementKey = sharedElementKey,
                                        onNavigateToDetails = onNavigateToDetails,
                                    )
                                    if (!didNavigate) {
                                        shouldRestoreBrowseScroll = false
                                    }
                                },
                            )
                        }
                    }
                }

                popularRankings.forEach { ranking ->
                    item(key = "popular_header_${ranking.category.id}") {
                        BrowsePopularHeader(
                            title = stringResource(ranking.category.nameResId),
                            modifier = Modifier.padding(horizontal = CompactTopBarHorizontalPadding, vertical = 5.dp),
                        )
                    }
                    itemsIndexed(
                        items = ranking.items,
                        key = { _, item -> ranking.itemKey(item) },
                        contentType = { _, _ -> "popular_item" },
                    ) { index, item ->
                        val popularItemKey = ranking.itemKey(item)
                        VerticalRailAnimatedVisibility(
                            animationKey = popularItemKey,
                            index = index + (if (showcaseRows.isNotEmpty()) 1 else 0) + 1,
                            listState = listState,
                            enableScrollLinkedAnimation = false,
                            scaleFactor = 0f,
                        ) { animatedModifier ->
                            val sharedElementKey = contentCoverSharedKey(
                                item.manga.source.name,
                                item.manga.coverUrl.orEmpty(),
                                instanceKey = "explore_$popularItemKey",
                            )
                            BrowsePopularListItem(
                                item = item,
                                posterStyle = posterStyle,
                                sharedElementKey = sharedElementKey,
                                panoramaCoverBlur = panoramaCoverBlur,
                                modifier = animatedModifier.padding(horizontal = CompactTopBarHorizontalPadding, vertical = 5.dp),
                                onClick = {
                                    markBrowseDetailsNavigation()
                                    val didNavigate = openTrackingItem(
                                        appRouter = appRouter,
                                        discoverViewModel = discoverViewModel,
                                        availableServices = availableServices,
                                        item = item,
                                        sharedElementKey = sharedElementKey,
                                        onNavigateToDetails = onNavigateToDetails,
                                    )
                                    if (!didNavigate) {
                                        shouldRestoreBrowseScroll = false
                                    }
                                },
                            )
                        }
                    }
                }

                if (isDiscoverLoading && popularRankings.isNotEmpty()) {
                    item(key = "popular_loading") {
                        BrowsePopularLoadingSection(
                            posterStyle = posterStyle,
                        modifier = Modifier.padding(horizontal = CompactTopBarHorizontalPadding, vertical = 5.dp),
                        )
                    }
                }
            }

            // ===== Hero Overlay（跟随滚动，无 spacing 污染）=====
            if (shouldShowBrowseHero) {
                BrowseHeroBlock(
                    title = heroRow?.category?.let { stringResource(it.nameResId) }
                        ?: stringResource(R.string.discover),
                    heroItems = heroItems,
                    logoUrls = heroLogos,
                    activeService = activeService,
                    availableServices = availableServices,
                    isLoadingOnly = isDiscoverLoadingOnly,
                    topContentInset = contentPadding.calculateTopPadding(),
                    settings = settings,
                    onSelectService = discoverViewModel::selectService,
                    onOpenSchedule = if (uiPolicy.mangaOnly) {
                        null
                    } else {
                        activeService?.let { service ->
                            val scheduleCategory = discoverViewModel.getScheduleCategory(service)
                            if (scheduleCategory == null) {
                                null
                            } else {
                                {
                                    appRouter.openTrackingDiscoveryCategory(
                                        service,
                                        scheduleCategory.id,
                                        scheduleCategory.nameResId,
                                    )
                                }
                            }
                        }
                    },
                    onHeroItemClick = { item, sharedElementKey ->
                        markBrowseDetailsNavigation()
                        val didNavigate = openTrackingItem(
                            appRouter = appRouter,
                            discoverViewModel = discoverViewModel,
                            availableServices = availableServices,
                            item = item,
                            sharedElementKey = sharedElementKey,
                            onNavigateToDetails = onNavigateToDetails,
                        )
                        if (!didNavigate) {
                            shouldRestoreBrowseScroll = false
                        }
                    },
                    sharedElementKeyForItem = { item, _ ->
                        contentCoverSharedKey(
                            item.manga.source.name,
                            item.manga.coverUrl.orEmpty(),
                            instanceKey = "explore_hero_${item.id}",
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopStart)
                        // A layout offset, not a draw-phase graphicsLayer: the cover's
                        // shared-element rect is measured from this subtree's layout
                        // coordinates, and a layer-only translation never re-places the node
                        // -- the return flight then aims at where the hero sat before the list
                        // was scrolled (too low) and only snaps to the real rect afterwards.
                        // Modifier.offset re-places the node per scroll frame.
                        .offset {
                            val scrollOffset = if (listState.firstVisibleItemIndex == 0) {
                                listState.firstVisibleItemScrollOffset
                            } else {
                                browseHeroHeightPx.toInt()
                            }
                            IntOffset(x = 0, y = -scrollOffset)
                        },
                )
            }

            VerticalScrollbar(
                state = listState,
                contentPadding = contentPadding,
            )
        }
    }
}

private suspend fun LazyListState.maybeTriggerBrowseLoadMore(
    thresholdKeys: Set<String>,
    isLoading: () -> Boolean,
    onLoadMore: () -> Unit,
) {
    // Source rows can expand or reflow above the rankings, so match the ranking keys directly.
    snapshotFlow { layoutInfo.visibleItemsInfo.lastOrNull { it.key in thresholdKeys }?.key }
        .collect { visibleThresholdKey ->
            if (visibleThresholdKey != null && !isLoading()) {
                onLoadMore()
            }
        }
}

private fun openTrackingItem(
    appRouter: AppRouter,
    discoverViewModel: DiscoverViewModel,
    availableServices: List<ScrobblerService>,
    item: ContentListModel,
    sharedElementKey: String? = null,
    onNavigateToDetails: ((DetailsOrigin, String?) -> Unit)? = null,
) : Boolean {
    val serviceName = item.manga.source.name.removePrefix("TRACKING_")
    val trackingService = availableServices.find { it.name == serviceName } ?: return false
    if (discoverViewModel.supportsDetails(trackingService)) {
        if (onNavigateToDetails != null) {
            onNavigateToDetails(
                DetailsOrigin.TrackingItem(
                    serviceId = trackingService.id.toString(),
                    remoteId = item.manga.id,
                    url = item.manga.publicUrl,
                ),
                sharedElementKey,
            )
        } else {
            appRouter.openTrackingSiteDetails(trackingService, item.manga.id, item.manga.publicUrl)
        }
        return true
    } else {
        val url = item.manga.url ?: item.manga.publicUrl
        if (!url.isNullOrBlank()) {
            appRouter.openExternalBrowser(url)
            return true
        }
    }
    return false
}
