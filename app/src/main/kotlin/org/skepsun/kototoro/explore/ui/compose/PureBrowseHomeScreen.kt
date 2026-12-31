package org.skepsun.kototoro.explore.ui.compose

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.model.LocalMangaSource
import org.skepsun.kototoro.core.model.ContentSourceAvailability
import org.skepsun.kototoro.core.model.getTitle
import org.skepsun.kototoro.core.model.isLocal
import org.skepsun.kototoro.core.model.titleResId
import org.skepsun.kototoro.core.model.unwrap
import org.skepsun.kototoro.core.nav.AppRouter
import org.skepsun.kototoro.core.parser.external.ExternalContentSource
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.observeAsState
import org.skepsun.kototoro.core.ui.compose.ContentSourceResolvedIcon
import org.skepsun.kototoro.core.ui.compose.KototoroPullToRefreshBox
import org.skepsun.kototoro.core.ui.compose.ScrollToTopEffect
import org.skepsun.kototoro.core.ui.compose.VerticalScrollbar
import org.skepsun.kototoro.core.ui.compose.clearFailedContentSourceIcons
import org.skepsun.kototoro.core.ui.compose.contentCoverSharedKey
import org.skepsun.kototoro.core.ui.compose.performSelectionHapticFeedback
import org.skepsun.kototoro.core.ui.compose.rememberLiveSourceTitle
import org.skepsun.kototoro.core.ui.compose.sharedCoverMemoryCacheKey
import org.skepsun.kototoro.core.ui.theme.buildCoverTintedGradientColors
import org.skepsun.kototoro.core.ui.theme.isDarkTheme
import org.skepsun.kototoro.core.util.ext.mangaExtra
import org.skepsun.kototoro.core.util.ext.takeIfUsableImageUri
import org.skepsun.kototoro.details.ui.compose.rememberCoverDominantColor
import org.skepsun.kototoro.details.ui.model.DetailsOrigin
import org.skepsun.kototoro.discover.ui.DiscoverViewModel
import org.skepsun.kototoro.discover.ui.model.DiscoverCarouselRow
import org.skepsun.kototoro.explore.domain.PureBrowseHomeMode
import org.skepsun.kototoro.explore.domain.PureBrowseHomePolicy
import org.skepsun.kototoro.explore.domain.PureBrowseRailStyle
import org.skepsun.kototoro.explore.domain.PureTrackingCategoryEntry
import org.skepsun.kototoro.explore.ui.ExploreViewModel
import org.skepsun.kototoro.explore.ui.PureLocalBrowseUiState
import org.skepsun.kototoro.explore.ui.PureLocalBrowseViewModel
import org.skepsun.kototoro.explore.ui.PureLocalHeroEntry
import org.skepsun.kototoro.explore.ui.PureLocalHistoryItem
import org.skepsun.kototoro.explore.ui.PureLocalRecommendationItem
import org.skepsun.kototoro.explore.ui.PureLocalUpdateItem
import org.skepsun.kototoro.explore.ui.model.ContentSourceItem
import org.skepsun.kototoro.list.ui.compose.PureScallopedBadgeShape
import org.skepsun.kototoro.list.ui.model.ContentListModel
import org.skepsun.kototoro.list.ui.model.ListModel
import org.skepsun.kototoro.list.ui.model.LoadingState
import org.skepsun.kototoro.list.ui.model.secondaryTitleText
import org.skepsun.kototoro.list.ui.model.supportingText
import org.skepsun.kototoro.main.ui.compose.LocalPureBrowseHeroCoverSetter
import org.skepsun.kototoro.main.ui.navigation3.MainNavigator
import org.skepsun.kototoro.main.ui.navigation3.RecordsNavKey
import org.skepsun.kototoro.main.ui.navigation3.SuggestionsNavKey
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import kotlin.math.roundToInt

private const val PURE_RAIL_LIMIT = 12
private const val PURE_COVER_WALL_LIMIT = 8
private const val PURE_COVER_WALL_WIDE_LIMIT = 12
private const val PURE_GENRE_WALL_LIMIT = 8
private const val PURE_GENRE_WALL_WIDE_LIMIT = 12
private const val PURE_LOCAL_UPDATES_PER_PAGE = 7

private val PureScallopedUpdateBadgeShape = PureScallopedBadgeShape(lobes = 8, scallopDepth = 0.085f)
private val PureBookSpineCardShape = RoundedCornerShape(
    topStart = 6.dp,
    bottomStart = 6.dp,
    topEnd = 16.dp,
    bottomEnd = 16.dp,
)
private val PureBookSpineGridShape = RoundedCornerShape(
    topStart = 5.dp,
    bottomStart = 5.dp,
    topEnd = 12.dp,
    bottomEnd = 12.dp,
)

private data class PureTrackingRail(
    val row: DiscoverCarouselRow,
    val items: List<ContentListModel>,
)

private data class PureTrackingPrepared(
    val heroRow: DiscoverCarouselRow?,
    val heroItems: List<ContentListModel>,
    val heroRowByItemId: Map<Long, DiscoverCarouselRow>,
    val rails: List<PureTrackingRail>,
    val isLoadingOnly: Boolean,
)

private fun preparePureTrackingContent(items: List<ListModel>): PureTrackingPrepared {
    val rows = items.filterIsInstance<DiscoverCarouselRow>()
    val rails = ArrayList<PureTrackingRail>(rows.size)
    val rowItemLists = ArrayList<List<ContentListModel>>(rows.size)
    val rowByItemId = LinkedHashMap<Long, DiscoverCarouselRow>()

    val seenAcrossRails = HashSet<Long>()
    rows.forEachIndexed { index, row ->
        val rawItems = row.items.filterIsInstance<ContentListModel>()
        if (rawItems.isEmpty()) return@forEachIndexed
        rowItemLists += rawItems
        for (item in rawItems) {
            rowByItemId.putIfAbsent(item.id, row)
        }
        val railItems = if (index == 0) {
            rawItems.take(PURE_RAIL_LIMIT)
        } else {
            val deduped = rawItems.filterNot { it.id in seenAcrossRails }.take(PURE_RAIL_LIMIT)
            if (deduped.size >= 3) deduped else rawItems.take(PURE_RAIL_LIMIT)
        }
        seenAcrossRails.addAll(railItems.map { it.id })
        rails += PureTrackingRail(row = row, items = railItems)
    }

    val heroItems = PureBrowseHomePolicy.buildRoundRobinHeroItems(
        lists = rowItemLists,
        limit = PureBrowseHomePolicy.HERO_CAROUSEL_LIMIT,
        keySelector = { it.id },
    )

    return PureTrackingPrepared(
        heroRow = rows.firstOrNull(),
        heroItems = heroItems,
        heroRowByItemId = rowByItemId,
        rails = rails,
        isLoadingOnly = items.singleOrNull() is LoadingState,
    )
}

/**
 * Unified iOS-aligned Browse home for Kototoro Pure (`浏览`).
 *
 * Mirrors iOS `BrowseHomeView` + `LocalHomeView` + `HomeShelves` in MD3E 1.5 + MaterialKolor HCT
 * Monet (120Hz zero blur):
 * - Site / Mode switching (`本地推荐` and manga-capable tracking sites) lives in the top bar chrome
 *   so there is no duplicate second-row switcher or redundant `全部来源 / 收起` strip.
 * - Smart default choice (`pure_browse_home_choice`): tracking site before reading history exists,
 *   `本地推荐` once reading history exists, while respecting any explicit user selection.
 * - Dynamic cover-adaptive HCT `MaterialExpressiveTheme`: extracts the dominant color of the active
 *   hero slide and smoothly crossfades key theme tokens across the Browse surface, hero CTA,
 *   quick source capsules, and section controls (zero blur, 120Hz smooth).
 * - Multi-tracker mode: iOS-style tall full-bleed immersive manga poster carousel -> Quick Manga
 *   Source Capsules (or 3-action zero-onboarding card) -> Native manga-only discovery rails.
 * - Local recommendation mode: iOS-style tall full-bleed local manga lead carousel -> Quick Manga
 *   Source Capsules -> `最近更新`, `继续阅读`, and `书架精选` (all strictly manga-only).
 */
@OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalMaterial3ExpressiveApi::class,
    ExperimentalFoundationApi::class,
)
@Composable
internal fun PureBrowseHomeRoute(
    appRouter: AppRouter,
    mainNavigator: MainNavigator,
    contentPadding: PaddingValues,
    exploreViewModel: ExploreViewModel,
    discoverViewModel: DiscoverViewModel,
    localBrowseViewModel: PureLocalBrowseViewModel = hiltViewModel(),
    onSourceSelectionTopBarChanged: (ExploreSourceSelectionTopBarState?) -> Unit = {},
    onNavigateToDetailsWithContent: (Content, String?) -> Unit,
    onNavigateToDetailsWithOrigin: (DetailsOrigin, String?) -> Unit,
    onOpenSourceList: (ContentSource) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val activity = context as? androidx.activity.ComponentActivity
    val layoutDirection = LocalLayoutDirection.current
    val configuration = LocalConfiguration.current
    val isWideScreen = configuration.screenWidthDp >= 600
    val hapticFeedback = LocalHapticFeedback.current
    val settings = remember(context.applicationContext) { AppSettings(context.applicationContext) }

    val sourceModels by exploreViewModel.content.collectAsStateWithLifecycle()
    val discoverModels by discoverViewModel.content.collectAsStateWithLifecycle()
    val isDiscoverLoading by discoverViewModel.isLoading.collectAsStateWithLifecycle()
    val rawAvailableServices by discoverViewModel.availableServices.collectAsStateWithLifecycle()
    val activeService by discoverViewModel.activeService.collectAsStateWithLifecycle()
    val localState by localBrowseViewModel.uiState.collectAsStateWithLifecycle()

    val storedBrowseChoice by settings.observeAsState(AppSettings.KEY_PURE_BROWSE_HOME_CHOICE) {
        pureBrowseHomeChoice
    }
    val storedPreferredSite by settings.observeAsState(AppSettings.KEY_PREFERRED_TRACKING_SITE) {
        preferredTrackingSite
    }
    val coverAdaptiveTintEnabled by settings.observeAsState(AppSettings.KEY_PURE_COVER_ADAPTIVE_TINT) {
        isPureCoverAdaptiveTintEnabled
    }
    val exploreSourceRows by settings.observeAsState(AppSettings.KEY_EXPLORE_SOURCE_ROWS) {
        exploreSourceRows
    }

    val mangaServices = remember(rawAvailableServices) {
        PureBrowseHomePolicy.resolveMangaTrackingServices(rawAvailableServices)
    }
    LaunchedEffect(storedPreferredSite, mangaServices, activeService) {
        val target = storedPreferredSite.takeIf { it in mangaServices } ?: return@LaunchedEffect
        if (target != activeService) {
            discoverViewModel.selectService(target)
        }
    }
    val effectiveMode = remember(storedBrowseChoice, localState.hasReadingHistory) {
        PureBrowseHomePolicy.resolveEffectiveMode(
            storedChoice = storedBrowseChoice,
            hasReadingHistory = localState.hasReadingHistory,
        )
    }

    val sources = remember(sourceModels) {
        sourceModels.filterIsInstance<ContentSourceItem>()
            .filterNot { it.source.mangaSource.unwrap().isLocal }
    }
    val isSourcesLoading = remember(sourceModels, sources) {
        sources.isEmpty() && sourceModels.any { it is LoadingState }
    }
    val sourceInfoById = remember(sources) {
        sources.associate { it.id to it.source }
    }

    var selectedSourceIds by rememberSaveable { mutableStateOf(emptySet<Long>()) }
    var isSourcesExpanded by rememberSaveable(exploreSourceRows) { mutableStateOf(false) }
    var showAllCategoriesSheet by rememberSaveable { mutableStateOf(false) }

    val listState = rememberSaveable(effectiveMode.name, saver = LazyListState.Saver) {
        LazyListState()
    }
    ScrollToTopEffect {
        listState.scrollToItem(0)
    }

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

    BackHandler(enabled = selectedSourceIds.isNotEmpty()) {
        selectedSourceIds = emptySet()
    }

    val selectedSources = remember(selectedSourceIds, sourceInfoById) {
        selectedSourceIds.mapNotNull(sourceInfoById::get)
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
        onDispose { onSourceSelectionTopBarChanged(null) }
    }

    val trackingPrepared = remember(discoverModels) {
        preparePureTrackingContent(discoverModels)
    }
    val trackingCategoryEntries = remember(activeService) {
        PureBrowseHomePolicy.resolveMangaCategoryList(activeService)
    }
    val trackingArtworkPool = remember(trackingPrepared) {
        buildList {
            val seen = HashSet<Long>()
            for (item in trackingPrepared.heroItems) {
                if (!item.coverUrl.isNullOrBlank() && seen.add(item.id)) add(item)
            }
            for (rail in trackingPrepared.rails) {
                for (item in rail.items) {
                    if (!item.coverUrl.isNullOrBlank() && seen.add(item.id)) add(item)
                }
            }
        }
    }

    var currentTrackingHeroItem by remember(activeService, trackingPrepared.heroItems) {
        mutableStateOf(trackingPrepared.heroItems.firstOrNull())
    }
    var currentLocalHeroEntry by remember(localState.heroEntries) {
        mutableStateOf(localState.heroEntries.firstOrNull())
    }

    val tintContent = when (effectiveMode) {
        PureBrowseHomeMode.TRACKING -> currentTrackingHeroItem?.manga
        PureBrowseHomeMode.LOCAL -> currentLocalHeroEntry?.content
    }
    val tintCoverUrl = remember(tintContent?.largeCoverUrl, tintContent?.coverUrl) {
        tintContent?.largeCoverUrl?.takeIfUsableImageUri()
            ?: tintContent?.coverUrl?.takeIfUsableImageUri()
    }
    val dominantColor = if (coverAdaptiveTintEnabled && tintCoverUrl != null) {
        rememberCoverDominantColor(content = tintContent, coverUrl = tintCoverUrl)
    } else {
        null
    }
    val effectiveHeroCoverColor = dominantColor.takeIf { coverAdaptiveTintEnabled }
    val setBrowseHeroCoverColor = LocalPureBrowseHeroCoverSetter.current
    LaunchedEffect(effectiveHeroCoverColor) {
        setBrowseHeroCoverColor(effectiveHeroCoverColor)
    }
    DisposableEffect(Unit) {
        onDispose { setBrowseHeroCoverColor(null) }
    }
    val isDark = MaterialTheme.colorScheme.isDarkTheme()

    val startPadding = contentPadding.calculateStartPadding(layoutDirection) + 16.dp
    val endPadding = contentPadding.calculateEndPadding(layoutDirection) + 16.dp

    val openTrackingDetails: (ContentListModel, String) -> Unit = { item, sharedKey ->
        val serviceName = item.manga.source.name.removePrefix("TRACKING_")
        val service = mangaServices.find { it.name == serviceName } ?: activeService
        if (discoverViewModel.supportsDetails(service)) {
            onNavigateToDetailsWithOrigin(
                DetailsOrigin.TrackingItem(
                    serviceId = service.id.toString(),
                    remoteId = item.manga.id,
                    url = item.manga.publicUrl,
                ),
                sharedKey,
            )
        } else {
            val url = item.manga.url.ifBlank { item.manga.publicUrl }
            if (url.isNotBlank()) {
                appRouter.openExternalBrowser(url)
            }
        }
    }

    val handleSourceClick: (ContentSourceItem) -> Unit = { source ->
        if (selectedSourceIds.isNotEmpty()) {
            hapticFeedback.performSelectionHapticFeedback()
            selectedSourceIds = selectedSourceIds.toggleSourceId(source.id)
        } else {
            onOpenSourceList(source.source)
        }
    }
    val handleSourceLongClick: (ContentSourceItem) -> Unit = { source ->
        hapticFeedback.performSelectionHapticFeedback()
        selectedSourceIds = selectedSourceIds.toggleSourceId(source.id)
    }

    val primaryColor = MaterialTheme.colorScheme.primary
    val backgroundColor = MaterialTheme.colorScheme.background
    val topWashBrush = remember(coverAdaptiveTintEnabled, dominantColor, primaryColor, backgroundColor, isDark) {
        if (coverAdaptiveTintEnabled && dominantColor != null) {
            val (topTint, midTint) = buildCoverTintedGradientColors(
                coverColor = dominantColor,
                fallbackPrimary = primaryColor,
                darkTheme = isDark,
            )
            Brush.verticalGradient(
                colorStops = arrayOf(
                    0f to topTint.copy(alpha = if (isDark) 0.50f else 0.36f),
                    0.55f to midTint.copy(alpha = if (isDark) 0.18f else 0.12f),
                    1f to backgroundColor,
                ),
            )
        } else {
            null
        }
    }

    KototoroPullToRefreshBox(
        isRefreshing = when (effectiveMode) {
            PureBrowseHomeMode.TRACKING -> isDiscoverLoading && !trackingPrepared.isLoadingOnly
            PureBrowseHomeMode.LOCAL -> localState.isRefreshingRecommendations
        },
        onRefresh = {
            clearFailedContentSourceIcons()
            when (effectiveMode) {
                PureBrowseHomeMode.TRACKING -> discoverViewModel.refresh()
                PureBrowseHomeMode.LOCAL -> localBrowseViewModel.refreshRecommendations()
            }
        },
        modifier = modifier.fillMaxSize(),
        indicatorTopInset = contentPadding,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(backgroundColor),
        ) {
            val topBarInset = contentPadding.calculateTopPadding()
            val hasFullBleedHero = when (effectiveMode) {
                PureBrowseHomeMode.TRACKING -> trackingPrepared.heroItems.isNotEmpty()
                PureBrowseHomeMode.LOCAL -> localState.heroEntries.isNotEmpty()
            }

            if (topWashBrush != null && !hasFullBleedHero) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(440.dp + contentPadding.calculateTopPadding())
                        .background(topWashBrush),
                )
            }

            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(
                    top = if (hasFullBleedHero) 0.dp else topBarInset + 6.dp,
                    bottom = contentPadding.calculateBottomPadding() + 124.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                when (effectiveMode) {
                    PureBrowseHomeMode.TRACKING -> {
                        // 1a. Multi-Tracker True Full-Bleed Edge-to-Edge Immersive Manga Poster Carousel
                        item(
                            key = "pure_tracking_hero_${activeService.id}",
                            contentType = "pure_tracking_hero",
                        ) {
                            when {
                                trackingPrepared.heroItems.isNotEmpty() -> {
                                    PureTrackingHeroCarousel(
                                        service = activeService,
                                        defaultHeroRow = trackingPrepared.heroRow,
                                        heroRowByItemId = trackingPrepared.heroRowByItemId,
                                        items = trackingPrepared.heroItems,
                                        coverAdaptiveTintEnabled = coverAdaptiveTintEnabled,
                                        isWideScreen = isWideScreen,
                                        topBarInset = topBarInset,
                                        startPadding = startPadding,
                                        endPadding = endPadding,
                                        onActiveItemChanged = { currentTrackingHeroItem = it },
                                        onSectionClick = { row ->
                                            appRouter.openTrackingDiscoveryCategory(
                                                activeService,
                                                row.category.id,
                                                row.category.nameResId,
                                            )
                                        },
                                        onItemClick = openTrackingDetails,
                                    )
                                }

                                trackingPrepared.isLoadingOnly || isDiscoverLoading -> {
                                    PureBrowseHeroSkeleton(
                                        isWideScreen = isWideScreen,
                                        modifier = Modifier.padding(start = startPadding, end = endPadding),
                                    )
                                }

                                else -> {
                                    PureTrackingEmptyCard(
                                        onRetry = discoverViewModel::refresh,
                                        modifier = Modifier.padding(start = startPadding, end = endPadding),
                                    )
                                }
                            }
                        }

                        // 2. Quick Manga Source Capsules (or 3-action zero-onboarding card)
                        pureBrowseSourceShortcutsSection(
                            sources = sources,
                            isLoading = isSourcesLoading,
                            isExpanded = isSourcesExpanded,
                            maxRows = exploreSourceRows,
                            selectedSourceIds = selectedSourceIds,
                            isWideScreen = isWideScreen,
                            startPadding = startPadding,
                            endPadding = endPadding,
                            onToggleExpanded = {
                                val compactCapacity = pureQuickSourceCompactCapacity(
                                    isWideScreen = isWideScreen,
                                    maxRows = exploreSourceRows,
                                )
                                if (sources.size + 1 > compactCapacity || isSourcesExpanded) {
                                    isSourcesExpanded = !isSourcesExpanded
                                } else {
                                    appRouter.openManageSources()
                                }
                            },
                            onManageSources = appRouter::openManageSources,
                            onImportLocal = appRouter::showImportDialog,
                            onRestoreBackup = launchBackupRestore,
                            onOpenLocalManga = { onOpenSourceList(LocalMangaSource) },
                            onSourceClick = handleSourceClick,
                            onSourceLongClick = handleSourceLongClick,
                        )

                        // 3. Native Manga Discovery Rails (varied iOS Browse shelf styles)
                        val rails = trackingPrepared.rails
                        val railStyles = PureBrowseHomePolicy.resolveTrackingRailStyles(
                            rails.map { it.row.category.id },
                        )
                        val siteLabel = context.getString(activeService.titleResId)
                        rails.forEachIndexed { index, rail ->
                            val rawStyle = railStyles.getOrElse(index) { PureBrowseRailStyle.IMMERSIVE_POSTER }
                            val effectiveStyle = when {
                                rawStyle == PureBrowseRailStyle.FEATURED_MIX && rail.items.size < 3 ->
                                    PureBrowseRailStyle.IMMERSIVE_POSTER
                                rawStyle == PureBrowseRailStyle.RANKED_CHART && rail.items.size < 3 ->
                                    PureBrowseRailStyle.IMMERSIVE_POSTER
                                else -> rawStyle
                            }
                            item(
                                key = "pure_rail_${activeService.id}_${rail.row.category.id}",
                                contentType = "pure_rail_${effectiveStyle.name}",
                            ) {
                                Column(
                                    modifier = Modifier.padding(top = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    PureShelfHeader(
                                        title = stringResource(rail.row.category.nameResId),
                                        caption = siteLabel,
                                        onSeeAllClick = {
                                            appRouter.openTrackingDiscoveryCategory(
                                                activeService,
                                                rail.row.category.id,
                                                rail.row.category.nameResId,
                                            )
                                        },
                                        modifier = Modifier.padding(start = startPadding, end = endPadding),
                                    )
                                    when (effectiveStyle) {
                                        PureBrowseRailStyle.COMPACT_COVER_WALL -> PureCompactCoverWall(
                                            items = rail.items.take(
                                                if (isWideScreen) PURE_COVER_WALL_WIDE_LIMIT else PURE_COVER_WALL_LIMIT,
                                            ),
                                            columns = if (isWideScreen) 6 else 4,
                                            sectionId = rail.row.category.id,
                                            onItemClick = openTrackingDetails,
                                            modifier = Modifier.padding(start = startPadding, end = endPadding),
                                        )

                                        PureBrowseRailStyle.FEATURED_MIX -> PureFeaturedMixRail(
                                            items = rail.items,
                                            sectionId = rail.row.category.id,
                                            startPadding = startPadding,
                                            endPadding = endPadding,
                                            onItemClick = openTrackingDetails,
                                        )

                                        PureBrowseRailStyle.EDITORIAL_WIDE -> PureEditorialWideRail(
                                            items = rail.items,
                                            sectionId = rail.row.category.id,
                                            startPadding = startPadding,
                                            endPadding = endPadding,
                                            onItemClick = openTrackingDetails,
                                        )

                                        PureBrowseRailStyle.RANKED_CHART -> PureRankedChartRail(
                                            items = rail.items.take(9),
                                            sectionId = rail.row.category.id,
                                            startPadding = startPadding,
                                            endPadding = endPadding,
                                            onItemClick = openTrackingDetails,
                                        )

                                        PureBrowseRailStyle.IMMERSIVE_POSTER -> PureImmersivePosterRail(
                                            items = rail.items,
                                            sectionId = rail.row.category.id,
                                            startPadding = startPadding,
                                            endPadding = endPadding,
                                            onItemClick = openTrackingDetails,
                                        )
                                    }
                                }
                            }
                        }

                        // 4. iOS-Aligned Manga Tracking Category List (`类别列表` / GenreCoverMosaicGrid)
                        if (trackingCategoryEntries.isNotEmpty()) {
                            item(
                                key = "pure_tracking_categories_${activeService.id}",
                                contentType = "pure_tracking_categories",
                            ) {
                                Column(
                                    modifier = Modifier.padding(top = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    PureShelfHeader(
                                        title = stringResource(R.string.pure_browse_category_list_title),
                                        caption = stringResource(
                                            R.string.pure_browse_category_list_caption_count,
                                            siteLabel,
                                            trackingCategoryEntries.size,
                                        ),
                                        onSeeAllClick = { showAllCategoriesSheet = true },
                                        modifier = Modifier.padding(start = startPadding, end = endPadding),
                                    )
                                    PureGenreCoverMosaicGrid(
                                        entries = trackingCategoryEntries.take(
                                            if (isWideScreen) PURE_GENRE_WALL_WIDE_LIMIT else PURE_GENRE_WALL_LIMIT,
                                        ),
                                        artworkPool = trackingArtworkPool,
                                        columns = if (isWideScreen) 6 else 4,
                                        onCategoryClick = { entry ->
                                            appRouter.openTrackingDiscoveryCategory(
                                                service = entry.service,
                                                categoryId = entry.categoryId,
                                                titleResId = 0,
                                                titleText = "$siteLabel · ${entry.title}",
                                            )
                                        },
                                        modifier = Modifier.padding(start = startPadding, end = endPadding),
                                    )
                                }
                            }
                        }
                    }

                    PureBrowseHomeMode.LOCAL -> {
                        // 1b. Local True Full-Bleed Edge-to-Edge Immersive Manga Poster Carousel
                        if (localState.heroEntries.isNotEmpty()) {
                            item(key = "pure_local_hero", contentType = "pure_local_hero") {
                                PureLocalHeroCarousel(
                                    entries = localState.heroEntries,
                                    coverAdaptiveTintEnabled = coverAdaptiveTintEnabled,
                                    isWideScreen = isWideScreen,
                                    topBarInset = topBarInset,
                                    startPadding = startPadding,
                                    endPadding = endPadding,
                                    onActiveEntryChanged = { currentLocalHeroEntry = it },
                                    onResumeClick = { entry -> appRouter.openReader(entry.content) },
                                    onDetailsClick = { entry, sharedKey ->
                                        onNavigateToDetailsWithContent(entry.content, sharedKey)
                                    },
                                )
                            }
                        }

                        // 2. Quick Manga Source Capsules (shared directly under the lead, matching iOS LocalHomeView)
                        pureBrowseSourceShortcutsSection(
                            sources = sources,
                            isLoading = isSourcesLoading,
                            isExpanded = isSourcesExpanded,
                            maxRows = exploreSourceRows,
                            selectedSourceIds = selectedSourceIds,
                            isWideScreen = isWideScreen,
                            startPadding = startPadding,
                            endPadding = endPadding,
                            onToggleExpanded = {
                                val compactCapacity = pureQuickSourceCompactCapacity(
                                    isWideScreen = isWideScreen,
                                    maxRows = exploreSourceRows,
                                )
                                if (sources.size + 1 > compactCapacity || isSourcesExpanded) {
                                    isSourcesExpanded = !isSourcesExpanded
                                } else {
                                    appRouter.openManageSources()
                                }
                            },
                            onManageSources = appRouter::openManageSources,
                            onImportLocal = appRouter::showImportDialog,
                            onRestoreBackup = launchBackupRestore,
                            onOpenLocalManga = { onOpenSourceList(LocalMangaSource) },
                            onSourceClick = handleSourceClick,
                            onSourceLongClick = handleSourceLongClick,
                        )

                        // 3a. Recent Updates (`最近更新`)
                        if (localState.updates.isNotEmpty()) {
                            item(key = "pure_local_updates", contentType = "pure_local_updates") {
                                Column(
                                    modifier = Modifier.padding(top = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    PureShelfHeader(
                                        title = stringResource(R.string.pure_browse_local_updates_title),
                                        caption = stringResource(
                                            R.string.pure_browse_local_updates_caption,
                                            localState.updates.size,
                                        ),
                                        onSeeAllClick = { mainNavigator.openTopLevel(RecordsNavKey) },
                                        modifier = Modifier.padding(start = startPadding, end = endPadding),
                                    )
                                    PureLocalUpdatesRail(
                                        updates = localState.updates,
                                        startPadding = startPadding,
                                        endPadding = endPadding,
                                        onItemClick = { item, sharedKey ->
                                            onNavigateToDetailsWithContent(item.content, sharedKey)
                                        },
                                    )
                                }
                            }
                        }

                        // 3b. Continue Reading (`继续阅读`)
                        if (localState.continueReading.isNotEmpty()) {
                            item(key = "pure_local_continue", contentType = "pure_local_continue") {
                                Column(
                                    modifier = Modifier.padding(top = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    PureShelfHeader(
                                        title = stringResource(R.string.pure_browse_local_continue_title),
                                        caption = null,
                                        onSeeAllClick = { mainNavigator.openTopLevel(RecordsNavKey) },
                                        modifier = Modifier.padding(start = startPadding, end = endPadding),
                                    )
                                    PureLocalContinueReadingRail(
                                        items = localState.continueReading,
                                        startPadding = startPadding,
                                        endPadding = endPadding,
                                        onResumeClick = { item -> appRouter.openReader(item.content) },
                                        onDetailsClick = { item, sharedKey ->
                                            onNavigateToDetailsWithContent(item.content, sharedKey)
                                        },
                                    )
                                }
                            }
                        }

                        // 3c. Real Local Manga Recommendations (`为你推荐` from SuggestionRepository)
                        item(key = "pure_local_recommendations", contentType = "pure_local_recommendations") {
                            Column(
                                modifier = Modifier.padding(top = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                PureLocalRecommendationsHeader(
                                    title = stringResource(R.string.pure_browse_local_recs_title),
                                    caption = stringResource(R.string.pure_browse_local_recs_caption),
                                    isRefreshing = localState.isRefreshingRecommendations,
                                    canRefresh = localState.hasEnabledOnlineMangaSources,
                                    onRefreshClick = localBrowseViewModel::refreshRecommendations,
                                    onSeeAllClick = { mainNavigator.openTopLevel(SuggestionsNavKey) },
                                    modifier = Modifier.padding(start = startPadding, end = endPadding),
                                )
                                when {
                                    localState.recommendations.isNotEmpty() -> {
                                        if (localState.recommendations.size >= 4) {
                                            PureLocalRecommendationsSpotlightRail(
                                                items = localState.recommendations.take(4),
                                                startPadding = startPadding,
                                                endPadding = endPadding,
                                                onItemClick = { item, sharedKey ->
                                                    onNavigateToDetailsWithContent(item.content, sharedKey)
                                                },
                                            )
                                            val rest = localState.recommendations.drop(4)
                                            if (rest.isNotEmpty()) {
                                                PureLocalRecommendationsGrid(
                                                    items = rest,
                                                    columns = if (isWideScreen) 5 else 3,
                                                    onItemClick = { item, sharedKey ->
                                                        onNavigateToDetailsWithContent(item.content, sharedKey)
                                                    },
                                                    modifier = Modifier.padding(start = startPadding, end = endPadding),
                                                )
                                            }
                                        } else {
                                            PureLocalRecommendationsGrid(
                                                items = localState.recommendations,
                                                columns = if (isWideScreen) 5 else 3,
                                                onItemClick = { item, sharedKey ->
                                                    onNavigateToDetailsWithContent(item.content, sharedKey)
                                                },
                                                modifier = Modifier.padding(start = startPadding, end = endPadding),
                                            )
                                        }

                                        FilledTonalButton(
                                            onClick = { mainNavigator.openTopLevel(SuggestionsNavKey) },
                                            shape = CircleShape,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(start = startPadding, end = endPadding)
                                                .height(44.dp),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.AutoAwesome,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp),
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(
                                                text = stringResource(R.string.pure_browse_local_recs_view_all),
                                                style = MaterialTheme.typography.labelLarge,
                                                fontWeight = FontWeight.SemiBold,
                                            )
                                        }
                                    }

                                    localState.isRefreshingRecommendations -> {
                                        PureLocalRecommendationsComputingCard(
                                            modifier = Modifier.padding(start = startPadding, end = endPadding),
                                        )
                                    }

                                    !localState.hasEnabledOnlineMangaSources -> {
                                        PureLocalRecommendationsEmptyCard(
                                            icon = Icons.Rounded.Extension,
                                            title = stringResource(R.string.pure_browse_local_recs_no_sources_title),
                                            subtitle = stringResource(R.string.pure_browse_local_recs_no_sources_subtitle),
                                            actionLabel = stringResource(R.string.pure_browse_local_recs_manage_sources),
                                            actionIcon = Icons.Rounded.Extension,
                                            onActionClick = appRouter::openManageSources,
                                            modifier = Modifier.padding(start = startPadding, end = endPadding),
                                        )
                                    }

                                    !localState.hasReadingHistory && !localState.hasFavourites -> {
                                        PureLocalRecommendationsEmptyCard(
                                            icon = Icons.Rounded.AutoAwesome,
                                            title = stringResource(R.string.pure_browse_local_recs_need_signal_title),
                                            subtitle = stringResource(R.string.pure_browse_local_recs_need_signal_subtitle),
                                            actionLabel = stringResource(R.string.pure_browse_local_recs_generate_now),
                                            actionIcon = Icons.Rounded.Refresh,
                                            onActionClick = localBrowseViewModel::refreshRecommendations,
                                            modifier = Modifier.padding(start = startPadding, end = endPadding),
                                        )
                                    }

                                    else -> {
                                        PureLocalRecommendationsEmptyCard(
                                            icon = Icons.Rounded.AutoAwesome,
                                            title = stringResource(R.string.pure_browse_local_recs_empty_title),
                                            subtitle = stringResource(R.string.pure_browse_local_recs_empty_subtitle),
                                            actionLabel = stringResource(R.string.pure_browse_local_recs_refresh),
                                            actionIcon = Icons.Rounded.Refresh,
                                            onActionClick = localBrowseViewModel::refreshRecommendations,
                                            modifier = Modifier.padding(start = startPadding, end = endPadding),
                                        )
                                    }
                                }
                            }
                        }

                        // 3d. Quick switch to Tracking recommendations when the whole local home is still empty
                        val isLocalCompletelyEmpty = localState.isInitialized &&
                            localState.heroEntries.isEmpty() &&
                            localState.updates.isEmpty() &&
                            localState.continueReading.isEmpty() &&
                            localState.recommendations.isEmpty() &&
                            !localState.isRefreshingRecommendations
                        if (isLocalCompletelyEmpty) {
                            item(key = "pure_local_empty", contentType = "pure_local_empty") {
                                PureLocalEmptyNoticeCard(
                                    onBrowseTracking = {
                                        settings.pureBrowseHomeChoice = PureBrowseHomePolicy.CHOICE_SITE
                                    },
                                    modifier = Modifier.padding(start = startPadding, end = endPadding),
                                )
                            }
                        }
                    }
                }
            }

            VerticalScrollbar(
                state = listState,
                contentPadding = contentPadding,
            )
        }
    }

    if (showAllCategoriesSheet && effectiveMode == PureBrowseHomeMode.TRACKING && trackingCategoryEntries.isNotEmpty()) {
        val siteLabel = context.getString(activeService.titleResId)
        PureAllCategoriesBottomSheet(
            siteLabel = siteLabel,
            entries = trackingCategoryEntries,
            artworkPool = trackingArtworkPool,
            isWideScreen = isWideScreen,
            onDismiss = { showAllCategoriesSheet = false },
            onCategoryClick = { entry ->
                showAllCategoriesSheet = false
                appRouter.openTrackingDiscoveryCategory(
                    service = entry.service,
                    categoryId = entry.categoryId,
                    titleResId = 0,
                    titleText = "$siteLabel · ${entry.title}",
                )
            },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PureTrackingHeroCarousel(
    service: ScrobblerService,
    defaultHeroRow: DiscoverCarouselRow?,
    heroRowByItemId: Map<Long, DiscoverCarouselRow>,
    items: List<ContentListModel>,
    coverAdaptiveTintEnabled: Boolean,
    isWideScreen: Boolean,
    topBarInset: Dp,
    startPadding: Dp,
    endPadding: Dp,
    onActiveItemChanged: (ContentListModel) -> Unit,
    onSectionClick: (DiscoverCarouselRow) -> Unit,
    onItemClick: (ContentListModel, String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val pagerState = rememberPagerState(pageCount = { items.size })
    val activeItem = items[pagerState.currentPage.coerceIn(0, items.lastIndex)]
    LaunchedEffect(activeItem) {
        onActiveItemChanged(activeItem)
    }

    val context = LocalContext.current
    val backgroundColor = MaterialTheme.colorScheme.background
    val heroHeight = topBarInset + (if (isWideScreen) 328.dp else 352.dp)
    val bottomDissolveBrush = remember(backgroundColor) {
        Brush.verticalGradient(colorStops = buildPureHeroBottomDissolveColorStops(backgroundColor))
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(heroHeight)
            .background(backgroundColor),
    ) {
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize(),
        ) { page ->
            val item = items[page]
            val slideRow = heroRowByItemId[item.id] ?: defaultHeroRow
            val resolvedCoverUrl = remember(item.manga.largeCoverUrl, item.coverUrl) {
                item.manga.largeCoverUrl?.takeIfUsableImageUri()
                    ?: item.coverUrl?.takeIfUsableImageUri()
            }
            val sharedKey = remember(item.id, page) {
                contentCoverSharedKey(
                    item.manga.source.name,
                    item.manga.coverUrl.orEmpty(),
                    instanceKey = "pure_hero_${service.id}_${item.id}_$page",
                )
            }
            val posterRequest = remember(item.id, resolvedCoverUrl) {
                val cacheKey = sharedCoverMemoryCacheKey(
                    sourceName = item.manga.source.name,
                    ownerKey = item.manga.url,
                    url = resolvedCoverUrl,
                )
                ImageRequest.Builder(context)
                    .data(resolvedCoverUrl)
                    .memoryCacheKey(cacheKey)
                    .diskCacheKey(cacheKey)
                    .crossfade(false)
                    .apply { mangaExtra(item.manga) }
                    .build()
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable { onItemClick(item, sharedKey) },
            ) {
                AsyncImage(
                    model = posterRequest,
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )

                // Subtle top scrim behind status bar & floating top-bar pills for crisp legibility
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(topBarInset + 84.dp)
                        .align(Alignment.TopCenter)
                        .background(
                            Brush.verticalGradient(
                                colorStops = arrayOf(
                                    0f to Color.Black.copy(alpha = 0.44f),
                                    0.55f to Color.Black.copy(alpha = 0.16f),
                                    1f to Color.Transparent,
                                ),
                            ),
                        ),
                )

                // Smooth multi-stop smoothstep dissolve directly into the exact page background
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(bottomDissolveBrush),
                )

                // Top overlay below floating top-bar pills: category/site pill on left + index badge (1/N) on right
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .padding(
                            top = topBarInset + 10.dp,
                            start = startPadding,
                            end = endPadding,
                        ),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val eyebrowLabel = buildString {
                        append(stringResource(service.titleResId))
                        slideRow?.let {
                            append(" · ")
                            append(stringResource(it.category.nameResId))
                        }
                    }
                    Surface(
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.44f),
                        contentColor = Color.White,
                        border = BorderStroke(0.75.dp, Color.White.copy(alpha = 0.18f)),
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .clip(CircleShape)
                            .then(
                                if (slideRow != null) {
                                    Modifier.clickable { onSectionClick(slideRow) }
                                } else {
                                    Modifier
                                },
                            ),
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 11.dp, end = 8.dp, top = 5.dp, bottom = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = eyebrowLabel,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (slideRow != null) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                    contentDescription = null,
                                    tint = Color.White.copy(alpha = 0.88f),
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }

                    if (items.size > 1) {
                        Spacer(modifier = Modifier.width(8.dp))
                        PureHeroPageBadge(index = page, count = items.size)
                    }
                }

                // Bottom overlay above seamless dissolve: bold 24sp title, metadata row, expressive pill CTA + indicators
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomStart)
                        .padding(start = startPadding, end = endPadding, bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = item.title,
                        fontSize = 24.sp,
                        lineHeight = 29.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )

                    val secondaryMeta = item.secondaryTitleText()?.takeIf { it.isNotBlank() }
                    val supportingMeta = item.supportingText()?.takeIf { it.isNotBlank() }
                    val scoreText = item.scoreText?.takeIf { it.isNotBlank() }
                    if (scoreText != null || secondaryMeta != null || supportingMeta != null) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (scoreText != null) {
                                PureHeroScorePill(score = scoreText)
                            }
                            val metaLine = listOfNotNull(secondaryMeta, supportingMeta).joinToString(" · ")
                            if (metaLine.isNotBlank()) {
                                Text(
                                    text = metaLine,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(2.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Button(
                            onClick = { onItemClick(item, sharedKey) },
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary,
                            ),
                            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp),
                            modifier = Modifier.height(40.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.pure_browse_view_details),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Spacer(modifier = Modifier.width(3.dp))
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        }

                        if (items.size > 1) {
                            PureHeroPagerIndicators(
                                count = items.size,
                                currentPage = pagerState.currentPage,
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PureLocalHeroCarousel(
    entries: List<PureLocalHeroEntry>,
    coverAdaptiveTintEnabled: Boolean,
    isWideScreen: Boolean,
    topBarInset: Dp,
    startPadding: Dp,
    endPadding: Dp,
    onActiveEntryChanged: (PureLocalHeroEntry) -> Unit,
    onResumeClick: (PureLocalHeroEntry) -> Unit,
    onDetailsClick: (PureLocalHeroEntry, String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val pagerState = rememberPagerState(pageCount = { entries.size })
    val activeEntry = entries[pagerState.currentPage.coerceIn(0, entries.lastIndex)]
    LaunchedEffect(activeEntry) {
        onActiveEntryChanged(activeEntry)
    }

    val context = LocalContext.current
    val backgroundColor = MaterialTheme.colorScheme.background
    val heroHeight = topBarInset + (if (isWideScreen) 328.dp else 352.dp)
    val bottomDissolveBrush = remember(backgroundColor) {
        Brush.verticalGradient(colorStops = buildPureHeroBottomDissolveColorStops(backgroundColor))
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(heroHeight)
            .background(backgroundColor),
    ) {
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize(),
        ) { page ->
            val entry = entries[page]
            val resolvedCoverUrl = remember(entry.content.largeCoverUrl, entry.content.coverUrl) {
                entry.content.largeCoverUrl?.takeIfUsableImageUri()
                    ?: entry.content.coverUrl?.takeIfUsableImageUri()
            }
            val sharedKey = remember(entry.content.id, page) {
                contentCoverSharedKey(
                    entry.content.source.name,
                    entry.content.coverUrl.orEmpty(),
                    instanceKey = "pure_local_hero_${entry.content.id}_$page",
                )
            }
            val posterRequest = remember(entry.content.id, resolvedCoverUrl) {
                val cacheKey = sharedCoverMemoryCacheKey(
                    sourceName = entry.content.source.name,
                    ownerKey = entry.content.url,
                    url = resolvedCoverUrl,
                )
                ImageRequest.Builder(context)
                    .data(resolvedCoverUrl)
                    .memoryCacheKey(cacheKey)
                    .diskCacheKey(cacheKey)
                    .crossfade(false)
                    .apply { mangaExtra(entry.content) }
                    .build()
            }
            val labelText = when {
                entry.newChapters > 0 -> stringResource(R.string.pure_browse_local_has_update)
                entry.isRecommendation -> stringResource(R.string.pure_browse_local_recs_title)
                else -> stringResource(R.string.pure_browse_local_continue_title)
            }
            val sourceTitle = rememberLiveSourceTitle(entry.content.source)
            val detailParts = buildList {
                entry.recommendationReason?.takeIf { it.isNotBlank() }?.let { add(it) }
                entry.progress?.takeIf { it > 0f }?.let { p ->
                    add("${(p * 100f).roundToInt().coerceIn(1, 100)}%")
                }
                if (entry.newChapters > 0) {
                    add(stringResource(R.string.pure_records_new_chapters_count, entry.newChapters))
                }
                if (sourceTitle.isNotBlank()) add(sourceTitle)
            }.joinToString(" · ")

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable { onDetailsClick(entry, sharedKey) },
            ) {
                AsyncImage(
                    model = posterRequest,
                    contentDescription = entry.content.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )

                // Subtle top scrim behind status bar & floating top-bar pills
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(topBarInset + 84.dp)
                        .align(Alignment.TopCenter)
                        .background(
                            Brush.verticalGradient(
                                colorStops = arrayOf(
                                    0f to Color.Black.copy(alpha = 0.44f),
                                    0.55f to Color.Black.copy(alpha = 0.16f),
                                    1f to Color.Transparent,
                                ),
                            ),
                        ),
                )

                // Smooth multi-stop smoothstep dissolve directly into the exact page background
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(bottomDissolveBrush),
                )

                // Top overlay below floating top-bar pills: status pill + index badge
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .padding(
                            top = topBarInset + 10.dp,
                            start = startPadding,
                            end = endPadding,
                        ),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.44f),
                        contentColor = Color.White,
                        border = BorderStroke(0.75.dp, Color.White.copy(alpha = 0.18f)),
                    ) {
                        Text(
                            text = labelText,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
                        )
                    }

                    if (entries.size > 1) {
                        PureHeroPageBadge(index = page, count = entries.size)
                    }
                }

                // Bottom overlay: bold 24sp title, metadata, progress bar, CTA + indicators
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomStart)
                        .padding(start = startPadding, end = endPadding, bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = entry.content.title.ifBlank { stringResource(R.string.untitled_content) },
                        fontSize = 24.sp,
                        lineHeight = 29.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )

                    if (detailParts.isNotBlank()) {
                        Text(
                            text = detailParts,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    if (entry.progress != null && entry.progress > 0f && entry.progress < 0.995f) {
                        LinearProgressIndicator(
                            progress = { entry.progress },
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp)
                                .clip(CircleShape),
                        )
                    }

                    Spacer(modifier = Modifier.height(2.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (entry.resumable) {
                            Button(
                                onClick = { onResumeClick(entry) },
                                shape = CircleShape,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary,
                                ),
                                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp),
                                modifier = Modifier.height(40.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.PlayArrow,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = stringResource(R.string.continue_reading),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        } else {
                            Button(
                                onClick = { onDetailsClick(entry, sharedKey) },
                                shape = CircleShape,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary,
                                ),
                                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp),
                                modifier = Modifier.height(40.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.pure_browse_view_details),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Spacer(modifier = Modifier.width(3.dp))
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }

                        if (entries.size > 1) {
                            PureHeroPagerIndicators(
                                count = entries.size,
                                currentPage = pagerState.currentPage,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PureHeroPageBadge(
    index: Int,
    count: Int,
) {
    val badgeDescription = stringResource(R.string.pure_browse_hero_page_indicator_desc, index + 1, count)
    Surface(
        shape = CircleShape,
        color = Color.Black.copy(alpha = 0.44f),
        contentColor = Color.White,
        border = BorderStroke(0.75.dp, Color.White.copy(alpha = 0.18f)),
        modifier = Modifier.semantics { contentDescription = badgeDescription },
    ) {
        Text(
            text = "${index + 1} / $count",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun PureHeroPagerIndicators(
    count: Int,
    currentPage: Int,
    modifier: Modifier = Modifier,
) {
    if (count <= 1) return
    val windowSize = count.coerceAtMost(5)
    val clampedPage = currentPage.coerceIn(0, count - 1)
    val windowStart = when {
        count <= windowSize -> 0
        clampedPage <= 2 -> 0
        clampedPage >= count - 3 -> count - windowSize
        else -> clampedPage - 2
    }
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (slot in 0 until windowSize) {
            val pageIndex = windowStart + slot
            val isSelected = pageIndex == clampedPage
            val isEdgeOverflow = count > windowSize && (
                (slot == 0 && windowStart > 0) ||
                    (slot == windowSize - 1 && windowStart + windowSize < count)
                )
            val targetWidth = when {
                isSelected -> 18.dp
                isEdgeOverflow -> 4.dp
                else -> 6.dp
            }
            val targetHeight = if (isEdgeOverflow && !isSelected) 4.dp else 6.dp
            val dotWidth by animateDpAsState(
                targetValue = targetWidth,
                animationSpec = tween(durationMillis = 200),
                label = "pure_hero_dot_width_$slot",
            )
            Box(
                modifier = Modifier
                    .width(dotWidth)
                    .height(targetHeight)
                    .clip(CircleShape)
                    .background(
                        when {
                            isSelected -> MaterialTheme.colorScheme.primary
                            isEdgeOverflow -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.22f)
                            else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.36f)
                        },
                    ),
            )
        }
    }
}

/**
 * Multi-stop smoothstep alpha ramp that dissolves the full-bleed Browse hero poster seamlessly into
 * the exact [backgroundColor] with zero harsh dark-to-light band in Light or Dark mode.
 */
internal fun buildPureHeroBottomDissolveColorStops(
    backgroundColor: Color,
): Array<Pair<Float, Color>> = arrayOf(
    0.00f to Color.Transparent,
    0.36f to Color.Transparent,
    0.48f to backgroundColor.copy(alpha = 0.08f),
    0.58f to backgroundColor.copy(alpha = 0.24f),
    0.68f to backgroundColor.copy(alpha = 0.50f),
    0.78f to backgroundColor.copy(alpha = 0.78f),
    0.88f to backgroundColor.copy(alpha = 0.94f),
    0.96f to backgroundColor.copy(alpha = 0.99f),
    1.00f to backgroundColor,
)

@Composable
private fun PureHeroScorePill(score: String) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.88f),
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(
            width = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
        ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Filled.Star,
                contentDescription = null,
                tint = Color(0xFFFFCA28),
                modifier = Modifier.size(13.dp),
            )
            Text(
                text = score,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

internal sealed interface PureQuickSourceGridSlot<out T> {
    data class Source<T>(val item: T) : PureQuickSourceGridSlot<T>
    data object LocalManga : PureQuickSourceGridSlot<Nothing>
    data object AllSources : PureQuickSourceGridSlot<Nothing>
    data object Collapse : PureQuickSourceGridSlot<Nothing>
    data object Empty : PureQuickSourceGridSlot<Nothing>
}

internal fun pureQuickSourceGridColumns(isWideScreen: Boolean): Int =
    if (isWideScreen) 4 else 3

internal fun pureQuickSourceCompactCapacity(
    isWideScreen: Boolean,
    maxRows: Int = AppSettings.EXPLORE_SOURCE_ROWS_DEFAULT,
): Int {
    if (maxRows == AppSettings.EXPLORE_SOURCE_ROWS_ALL || maxRows <= 0) {
        return Int.MAX_VALUE
    }
    return pureQuickSourceGridColumns(isWideScreen) * maxRows.coerceIn(1, 12)
}

/**
 * Builds an equal-width grid of quick manga source pills with exact column alignment across every
 * row. When collapsed with a finite [maxRows] limit (default `2` -> `6` slots on phone / `8` on
 * wide screens), places `AllSources` cleanly in the final equal-width slot when sources overflow
 * (or right after the last source when fewer than a full compact grid). When [maxRows] is
 * [AppSettings.EXPLORE_SOURCE_ROWS_ALL] (`0`), all sources are shown without collapsing. Trailing
 * slots on partial rows are padded with [PureQuickSourceGridSlot.Empty] so every column edge
 * aligns pixel-for-pixel.
 */
internal fun <T> buildPureQuickSourceGridRows(
    sources: List<T>,
    isWideScreen: Boolean,
    isExpanded: Boolean,
    maxRows: Int = AppSettings.EXPLORE_SOURCE_ROWS_DEFAULT,
    includeLocalManga: Boolean = false,
): List<List<PureQuickSourceGridSlot<T>>> {
    if (sources.isEmpty() && !includeLocalManga) return emptyList()
    val columns = pureQuickSourceGridColumns(isWideScreen)
    val isUnlimited = maxRows == AppSettings.EXPLORE_SOURCE_ROWS_ALL || maxRows <= 0
    val compactCapacity = pureQuickSourceCompactCapacity(isWideScreen, maxRows)

    val localCount = if (includeLocalManga) 1 else 0
    val slots = buildList<PureQuickSourceGridSlot<T>> {
        if (includeLocalManga) add(PureQuickSourceGridSlot.LocalManga)
        if (sources.isNotEmpty()) {
            if (isUnlimited) {
                sources.forEach { add(PureQuickSourceGridSlot.Source(it)) }
            } else if (isExpanded) {
                sources.forEach { add(PureQuickSourceGridSlot.Source(it)) }
                add(PureQuickSourceGridSlot.Collapse)
            } else if (sources.size + localCount > compactCapacity) {
                sources.take(compactCapacity - localCount - 1).forEach { add(PureQuickSourceGridSlot.Source(it)) }
                add(PureQuickSourceGridSlot.AllSources)
            } else {
                sources.forEach { add(PureQuickSourceGridSlot.Source(it)) }
                if (sources.size + localCount < compactCapacity) {
                    add(PureQuickSourceGridSlot.AllSources)
                }
            }
        }
        val remainder = size % columns
        if (remainder != 0) {
            repeat(columns - remainder) {
                add(PureQuickSourceGridSlot.Empty)
            }
        }
    }
    return slots.chunked(columns)
}

@OptIn(ExperimentalFoundationApi::class)
private fun LazyListScope.pureBrowseSourceShortcutsSection(
    sources: List<ContentSourceItem>,
    isLoading: Boolean,
    isExpanded: Boolean,
    maxRows: Int,
    selectedSourceIds: Set<Long>,
    isWideScreen: Boolean,
    startPadding: Dp,
    endPadding: Dp,
    onToggleExpanded: () -> Unit,
    onManageSources: () -> Unit,
    onImportLocal: () -> Unit,
    onRestoreBackup: () -> Unit,
    onOpenLocalManga: () -> Unit,
    onSourceClick: (ContentSourceItem) -> Unit,
    onSourceLongClick: (ContentSourceItem) -> Unit,
) {
    val orderedSources = sources.sortedByDescending { it.source.isPinned }
    val gridRows = buildPureQuickSourceGridRows(
        sources = orderedSources,
        isWideScreen = isWideScreen,
        isExpanded = isExpanded,
        maxRows = maxRows,
        includeLocalManga = true,
    )

    item(key = "pure_browse_source_shortcuts", contentType = "pure_browse_source_shortcuts") {
        val context = LocalContext.current
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = startPadding, end = endPadding),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.pure_browse_quick_sources_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.semantics { heading() },
                )
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = onManageSources)
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(1.dp),
                ) {
                    Text(
                        text = stringResource(R.string.extension_management),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                gridRows.forEach { rowSlots ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        rowSlots.forEach { slot ->
                            when (slot) {
                                is PureQuickSourceGridSlot.Source -> {
                                    val item = slot.item
                                    val isSelected = item.id in selectedSourceIds
                                    val title = item.source.mangaSource.getTitle(context)
                                    Surface(
                                        shape = CircleShape,
                                        color = if (isSelected) {
                                            MaterialTheme.colorScheme.secondaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.surfaceContainer
                                        },
                                        contentColor = if (isSelected) {
                                            MaterialTheme.colorScheme.onSecondaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        },
                                        border = BorderStroke(
                                            width = 0.5.dp,
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(
                                                alpha = if (isSelected) 0.45f else 0.28f,
                                            ),
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(36.dp)
                                            .clip(CircleShape)
                                            .combinedClickable(
                                                role = Role.Button,
                                                onClick = { onSourceClick(item) },
                                                onLongClick = { onSourceLongClick(item) },
                                            ),
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .padding(horizontal = 10.dp),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            ContentSourceResolvedIcon(
                                                source = item.source.mangaSource,
                                                modifier = Modifier
                                                    .size(18.dp)
                                                    .clip(CircleShape),
                                                styleResId = R.style.FaviconDrawable_SourceIcon,
                                                throttleNetworkLoad = true,
                                                contentDescription = null,
                                            )
                                            Text(
                                                text = title,
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                softWrap = false,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f),
                                            )
                                        }
                                    }
                                }

                                PureQuickSourceGridSlot.LocalManga -> {
                                    // This built-in entry is navigation only. It is not selectable,
                                    // pinnable or part of the extension/online source inventory.
                                    Surface(
                                        onClick = onOpenLocalManga,
                                        enabled = selectedSourceIds.isEmpty(),
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.surfaceContainer,
                                        contentColor = MaterialTheme.colorScheme.onSurface,
                                        border = BorderStroke(
                                            width = 0.5.dp,
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f),
                                        ),
                                        modifier = Modifier.weight(1f).height(36.dp),
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Icon(
                                                painter = painterResource(R.drawable.ic_storage),
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp),
                                            )
                                            Text(
                                                text = stringResource(R.string.local_manga_storage),
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                softWrap = false,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f),
                                            )
                                        }
                                    }
                                }

                                PureQuickSourceGridSlot.AllSources,
                                PureQuickSourceGridSlot.Collapse,
                                -> {
                                    val isCollapse = slot == PureQuickSourceGridSlot.Collapse
                                    Surface(
                                        onClick = onToggleExpanded,
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.primaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(36.dp),
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .padding(horizontal = 10.dp),
                                            horizontalArrangement = Arrangement.Center,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                text = if (isCollapse) {
                                                    stringResource(R.string.pure_browse_collapse_sources)
                                                } else {
                                                    stringResource(R.string.pure_browse_all_sources)
                                                },
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                softWrap = false,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            if (!isCollapse) {
                                                Spacer(modifier = Modifier.width(2.dp))
                                                Icon(
                                                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(15.dp),
                                                )
                                            }
                                        }
                                    }
                                }

                                PureQuickSourceGridSlot.Empty -> {
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (!isLoading && sources.isEmpty()) {
        item(key = "pure_browse_empty_sources", contentType = "pure_browse_empty_sources") {
            PureBrowseEmptyOnboardingCard(
                onAddSourceRepo = onManageSources,
                onImportLocal = onImportLocal,
                onRestoreBackup = onRestoreBackup,
                modifier = Modifier.padding(start = startPadding, end = endPadding),
            )
        }
    }
}

@Composable
private fun PureShelfHeader(
    title: String,
    caption: String?,
    onSeeAllClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            if (!caption.isNullOrBlank()) {
                Text(
                    text = caption,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(bottom = 1.dp),
                )
            }
        }
        if (onSeeAllClick != null) {
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = onSeeAllClick)
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                Text(
                    text = stringResource(R.string.pure_browse_see_all),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

/**
 * Asymmetric Spotlight Mosaic (`FEATURED_MIX`): 1 large tall hero cover (~168x252dp) paired beside
 * a 2-row horizontal stack of compact small tiles (~80x122dp) for bold internal scale contrast.
 */
@Composable
private fun PureFeaturedMixRail(
    items: List<ContentListModel>,
    sectionId: String,
    startPadding: Dp,
    endPadding: Dp,
    onItemClick: (ContentListModel, String) -> Unit,
) {
    val first = items.firstOrNull() ?: return
    val restPairs = remember(items) {
        val rest = items.drop(1)
        val balanced = if (rest.size >= 2 && rest.size % 2 != 0) rest.dropLast(1) else rest
        balanced.chunked(2)
    }
    val smallWidth = 80.dp
    val smallHeight = 122.dp
    val rowSpacing = 8.dp
    val totalHeight = smallHeight * 2 + rowSpacing // 252.dp
    val largeWidth = 168.dp // exact 2:3 ratio with 252.dp height

    LazyRow(
        contentPadding = PaddingValues(start = startPadding, end = endPadding),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .keepHorizontalScrollInside(),
    ) {
        item(key = "mix_lead_${sectionId}_${first.id}") {
            val sharedKey = contentCoverSharedKey(
                first.manga.source.name,
                first.manga.coverUrl.orEmpty(),
                instanceKey = "pure_mix_${sectionId}_${first.id}",
            )
            PureImmersiveMangaPoster(
                title = first.title,
                coverUrl = first.coverUrl,
                content = first.manga,
                scoreText = first.scoreText,
                subtitle = first.supportingText() ?: first.secondaryTitleText(),
                width = largeWidth,
                height = totalHeight,
                cornerRadius = 18.dp,
                compact = false,
                highlightBorder = true,
                onClick = { onItemClick(first, sharedKey) },
            )
        }
        itemsIndexed(
            items = restPairs,
            key = { colIndex, pair -> "mix_col_${sectionId}_${colIndex}_${pair.first().id}" },
        ) { colIndex, pair ->
            Column(verticalArrangement = Arrangement.spacedBy(rowSpacing)) {
                pair.forEachIndexed { rowIdx, item ->
                    val sharedKey = contentCoverSharedKey(
                        item.manga.source.name,
                        item.manga.coverUrl.orEmpty(),
                        instanceKey = "pure_mix_${sectionId}_${item.id}_${colIndex}_$rowIdx",
                    )
                    PureImmersiveMangaPoster(
                        title = item.title,
                        coverUrl = item.coverUrl,
                        content = item.manga,
                        scoreText = item.scoreText,
                        subtitle = null,
                        width = smallWidth,
                        height = smallHeight,
                        cornerRadius = 10.dp,
                        compact = true,
                        highlightBorder = false,
                        onClick = { onItemClick(item, sharedKey) },
                    )
                }
            }
        }
    }
}

/**
 * Classic Tall Book-Spine Posters (`IMMERSIVE_POSTER`): ~138x208dp vertical 2:3 tankobon cards
 * with editorial book-spine left framing, unobstructed cover art, and clean bottom title/score.
 */
@Composable
private fun PureImmersivePosterRail(
    items: List<ContentListModel>,
    sectionId: String,
    startPadding: Dp,
    endPadding: Dp,
    onItemClick: (ContentListModel, String) -> Unit,
) {
    val context = LocalContext.current
    val borderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f)
    LazyRow(
        contentPadding = PaddingValues(start = startPadding, end = endPadding),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .keepHorizontalScrollInside(),
    ) {
        itemsIndexed(
            items = items,
            key = { index, item -> "poster_${sectionId}_${item.id}_$index" },
        ) { index, item ->
            val sharedKey = contentCoverSharedKey(
                item.manga.source.name,
                item.manga.coverUrl.orEmpty(),
                instanceKey = "pure_rail_${sectionId}_${item.id}_$index",
            )
            val request = remember(item.id, item.coverUrl) {
                ImageRequest.Builder(context)
                    .data(item.coverUrl)
                    .crossfade(false)
                    .apply { mangaExtra(item.manga) }
                    .build()
            }
            val metaLine = remember(item) {
                item.supportingText()?.takeIf { it.isNotBlank() }
                    ?: item.secondaryTitleText()?.takeIf { it.isNotBlank() }
            }
            Column(
                modifier = Modifier
                    .width(138.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { onItemClick(item, sharedKey) },
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .width(138.dp)
                        .height(208.dp)
                        .clip(PureBookSpineCardShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                        .border(0.75.dp, borderColor, PureBookSpineCardShape),
                ) {
                    AsyncImage(
                        model = request,
                        contentDescription = item.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    // Editorial book-spine crease: left dark edge + crisp specular highlight + inner fold
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .align(Alignment.CenterStart),
                    ) {
                        Box(
                            modifier = Modifier
                                .width(5.dp)
                                .fillMaxSize()
                                .background(
                                    Brush.horizontalGradient(
                                        colors = listOf(
                                            Color.Black.copy(alpha = 0.34f),
                                            Color.Black.copy(alpha = 0.08f),
                                        ),
                                    ),
                                ),
                        )
                        Box(
                            modifier = Modifier
                                .width(1.dp)
                                .fillMaxSize()
                                .background(Color.White.copy(alpha = 0.24f)),
                        )
                        Box(
                            modifier = Modifier
                                .width(5.dp)
                                .fillMaxSize()
                                .background(
                                    Brush.horizontalGradient(
                                        colors = listOf(
                                            Color.Black.copy(alpha = 0.16f),
                                            Color.Transparent,
                                        ),
                                    ),
                                ),
                        )
                    }
                    val score = item.scoreText
                    if (!score.isNullOrBlank()) {
                        PureCoverScoreBadge(
                            score = score,
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(7.dp),
                        )
                    }
                }
                Column(
                    modifier = Modifier.padding(horizontal = 2.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!metaLine.isNullOrBlank()) {
                        Text(
                            text = metaLine,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Large Landscape Showcase Cards (`EDITORIAL_WIDE`): ~296x168dp wide 16:9 atmospheric cards with
 * full-bleed cover crop, HCT Monet-tinted gradient overlay (zero blur), bold title, and rating/status pills.
 */
@Composable
private fun PureEditorialWideRail(
    items: List<ContentListModel>,
    sectionId: String,
    startPadding: Dp,
    endPadding: Dp,
    onItemClick: (ContentListModel, String) -> Unit,
) {
    val context = LocalContext.current
    val shape = RoundedCornerShape(22.dp)
    val primaryColor = MaterialTheme.colorScheme.primary
    val borderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.30f)
    val (scrimMid, scrimDeep) = remember(primaryColor) {
        buildCoverTintedGradientColors(
            coverColor = null,
            fallbackPrimary = primaryColor,
            darkTheme = true,
        )
    }

    LazyRow(
        contentPadding = PaddingValues(start = startPadding, end = endPadding),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .keepHorizontalScrollInside(),
    ) {
        itemsIndexed(
            items = items,
            key = { index, item -> "wide_${sectionId}_${item.id}_$index" },
        ) { index, item ->
            val sharedKey = contentCoverSharedKey(
                item.manga.source.name,
                item.manga.coverUrl.orEmpty(),
                instanceKey = "pure_wide_${sectionId}_${item.id}_$index",
            )
            val request = remember(item.id, item.coverUrl, item.manga.largeCoverUrl) {
                ImageRequest.Builder(context)
                    .data(item.manga.largeCoverUrl ?: item.coverUrl)
                    .crossfade(false)
                    .apply { mangaExtra(item.manga) }
                    .build()
            }
            val statusOrTagPill = remember(item, context) {
                item.manga.state?.titleResId?.let { context.getString(it) }?.takeIf { it.isNotBlank() }
                    ?: item.supportingText()?.takeIf { it.isNotBlank() }
            }
            val bottomSubtitle = remember(item, statusOrTagPill) {
                listOfNotNull(
                    item.secondaryTitleText()?.takeIf { it.isNotBlank() && it != statusOrTagPill },
                    item.supportingText()?.takeIf { it.isNotBlank() && it != statusOrTagPill },
                ).joinToString(" · ")
            }
            Box(
                modifier = Modifier
                    .width(296.dp)
                    .height(168.dp)
                    .clip(shape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                    .border(0.75.dp, borderColor, shape)
                    .clickable { onItemClick(item, sharedKey) },
            ) {
                AsyncImage(
                    model = request,
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                // HCT-harmonized atmospheric bottom gradient (zero blur, 120Hz)
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colorStops = arrayOf(
                                    0f to scrimDeep.copy(alpha = 0.14f),
                                    0.38f to scrimMid.copy(alpha = 0.28f),
                                    0.72f to scrimDeep.copy(alpha = 0.80f),
                                    1f to scrimDeep.copy(alpha = 0.94f),
                                ),
                            ),
                        ),
                )
                // Top pills: status/metadata pill on start, star rating pill on end
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (!statusOrTagPill.isNullOrBlank()) {
                        Surface(
                            shape = CircleShape,
                            color = Color.Black.copy(alpha = 0.50f),
                            contentColor = Color.White,
                            border = BorderStroke(0.5.dp, Color.White.copy(alpha = 0.20f)),
                            modifier = Modifier.weight(1f, fill = false),
                        ) {
                            Text(
                                text = statusOrTagPill,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                            )
                        }
                    } else {
                        Spacer(modifier = Modifier.width(1.dp))
                    }
                    val score = item.scoreText
                    if (!score.isNullOrBlank()) {
                        Spacer(modifier = Modifier.width(8.dp))
                        PureCoverScoreBadge(score = score)
                    }
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomStart)
                        .padding(horizontal = 15.dp, vertical = 13.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = item.title,
                        fontSize = 17.sp,
                        lineHeight = 21.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (bottomSubtitle.isNotBlank()) {
                        Text(
                            text = bottomSubtitle,
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White.copy(alpha = 0.84f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Horizontal-paged 3-row Leaderboard Columns (`RANKED_CHART`): ~286dp wide structured columns,
 * each holding 3 compact horizontal rows with 52x72dp cover thumbnails, bold Monet `#1..#9` rank
 * badges, titles, metadata, and score pills.
 */
@Composable
private fun PureRankedChartRail(
    items: List<ContentListModel>,
    sectionId: String,
    startPadding: Dp,
    endPadding: Dp,
    onItemClick: (ContentListModel, String) -> Unit,
) {
    val context = LocalContext.current
    val columns = remember(items) { items.chunked(3) }
    val cardShape = RoundedCornerShape(22.dp)
    val thumbShape = RoundedCornerShape(9.dp)
    val podiumShape = RoundedCornerShape(9.dp)
    val dividerColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.22f)
    val borderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.26f)

    LazyRow(
        contentPadding = PaddingValues(start = startPadding, end = endPadding),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .keepHorizontalScrollInside(),
    ) {
        itemsIndexed(
            items = columns,
            key = { colIdx, col -> "rank_col_${sectionId}_${colIdx}_${col.first().id}" },
        ) { colIdx, colItems ->
            Surface(
                shape = cardShape,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(0.75.dp, borderColor),
                modifier = Modifier.width(286.dp),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                ) {
                    colItems.forEachIndexed { rowIdx, item ->
                        val rank = colIdx * 3 + rowIdx + 1
                        val sharedKey = contentCoverSharedKey(
                            item.manga.source.name,
                            item.manga.coverUrl.orEmpty(),
                            instanceKey = "pure_rank_${sectionId}_${item.id}_$rank",
                        )
                        val request = remember(item.id, item.coverUrl) {
                            ImageRequest.Builder(context)
                                .data(item.coverUrl)
                                .crossfade(false)
                                .apply { mangaExtra(item.manga) }
                                .build()
                        }
                        val rankContainer = when (rank) {
                            1 -> MaterialTheme.colorScheme.primaryContainer
                            2 -> MaterialTheme.colorScheme.tertiaryContainer
                            3 -> MaterialTheme.colorScheme.secondaryContainer
                            else -> Color.Transparent
                        }
                        val rankContent = when (rank) {
                            1 -> MaterialTheme.colorScheme.onPrimaryContainer
                            2 -> MaterialTheme.colorScheme.onTertiaryContainer
                            3 -> MaterialTheme.colorScheme.onSecondaryContainer
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                        val metaLine = remember(item) {
                            listOfNotNull(
                                item.supportingText()?.takeIf { it.isNotBlank() },
                                item.secondaryTitleText()?.takeIf { it.isNotBlank() },
                            ).joinToString(" · ")
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onItemClick(item, sharedKey) }
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(34.dp)
                                    .height(28.dp)
                                    .clip(podiumShape)
                                    .background(rankContainer),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "#$rank",
                                    style = MaterialTheme.typography.labelLarge.copy(
                                        fontSize = if (rank <= 3) 14.sp else 13.sp,
                                        fontWeight = if (rank <= 3) FontWeight.ExtraBold else FontWeight.Bold,
                                        fontFeatureSettings = "tnum",
                                    ),
                                    color = rankContent,
                                    maxLines = 1,
                                )
                            }
                            AsyncImage(
                                model = request,
                                contentDescription = item.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .width(52.dp)
                                    .height(72.dp)
                                    .clip(thumbShape)
                                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                                    .border(0.5.dp, borderColor, thumbShape),
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Text(
                                    text = item.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (metaLine.isNotBlank()) {
                                    Text(
                                        text = metaLine,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                val score = item.scoreText
                                if (!score.isNullOrBlank()) {
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.secondaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                        modifier = Modifier.padding(top = 1.dp),
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.Star,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(11.dp),
                                            )
                                            Text(
                                                text = score,
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        if (rowIdx < colItems.lastIndex) {
                            HorizontalDivider(
                                color = dividerColor,
                                modifier = Modifier.padding(start = 56.dp, end = 12.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Mirrors iOS `GenreCoverMosaicGrid`: 4-column (6 on wide) grid of category cards, each holding
 * an ultra-compact 2x2 textless cover mosaic sourced from already-loaded home works (zero extra
 * network calls) with the category title overlaid on a bottom scrim.
 */
@Composable
private fun PureGenreCoverMosaicGrid(
    entries: List<PureTrackingCategoryEntry>,
    artworkPool: List<ContentListModel>,
    columns: Int,
    onCategoryClick: (PureTrackingCategoryEntry) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val safeColumns = columns.coerceAtLeast(1)
    val rows = remember(entries, safeColumns) { entries.chunked(safeColumns) }
    val cardShape = RoundedCornerShape(12.dp)
    val tileShape = RoundedCornerShape(4.dp)
    val borderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        rows.forEachIndexed { rowIdx, rowEntries ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                rowEntries.forEachIndexed { colIdx, entry ->
                    val entryIndex = rowIdx * safeColumns + colIdx
                    val covers = remember(entry.value, entryIndex, artworkPool) {
                        resolveCategoryMosaicCovers(entry, entryIndex, artworkPool)
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(cardShape)
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .border(0.75.dp, borderColor, cardShape)
                            .clickable(role = Role.Button) { onCategoryClick(entry) },
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(2.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                PureTinyMosaicTile(covers[0], tileShape, context, Modifier.weight(1f))
                                PureTinyMosaicTile(covers[1], tileShape, context, Modifier.weight(1f))
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                PureTinyMosaicTile(covers[2], tileShape, context, Modifier.weight(1f))
                                PureTinyMosaicTile(covers[3], tileShape, context, Modifier.weight(1f))
                            }
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .align(Alignment.BottomStart)
                                .background(
                                    Brush.verticalGradient(
                                        colorStops = arrayOf(
                                            0f to Color.Transparent,
                                            0.45f to Color.Black.copy(alpha = 0.56f),
                                            1f to Color.Black.copy(alpha = 0.86f),
                                        ),
                                    ),
                                )
                                .padding(horizontal = 6.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = entry.title,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                repeat((safeColumns - rowEntries.size).coerceAtLeast(0)) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun PureTinyMosaicTile(
    item: ContentListModel?,
    shape: RoundedCornerShape,
    context: android.content.Context,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .aspectRatio(2f / 3f)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
    ) {
        if (item != null && !item.coverUrl.isNullOrBlank()) {
            val request = remember(item.id, item.coverUrl) {
                ImageRequest.Builder(context)
                    .data(item.coverUrl)
                    .size(220)
                    .crossfade(false)
                    .apply { mangaExtra(item.manga) }
                    .build()
            }
            AsyncImage(
                model = request,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

private fun resolveCategoryMosaicCovers(
    entry: PureTrackingCategoryEntry,
    index: Int,
    pool: List<ContentListModel>,
): List<ContentListModel?> {
    if (pool.isEmpty()) return listOf(null, null, null, null)
    val needleTitle = entry.title.lowercase()
    val needleValue = entry.value.lowercase()
    val picked = ArrayList<ContentListModel>(4)
    val seenUrls = HashSet<String>(4)
    for (item in pool) {
        val url = item.coverUrl ?: continue
        val matches = item.manga.tags.any { tag ->
            val lower = tag.title.lowercase()
            lower == needleTitle || lower == needleValue || lower.contains(needleTitle)
        }
        if (matches && seenUrls.add(url)) {
            picked += item
            if (picked.size == 4) break
        }
    }
    if (picked.size < 4) {
        val start = (index * 4) % pool.size
        for (offset in pool.indices) {
            if (picked.size >= 4) break
            val candidate = pool[(start + offset) % pool.size]
            val url = candidate.coverUrl ?: continue
            if (seenUrls.add(url)) {
                picked += candidate
            }
        }
    }
    return List(4) { i -> picked.getOrNull(i) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PureAllCategoriesBottomSheet(
    siteLabel: String,
    entries: List<PureTrackingCategoryEntry>,
    artworkPool: List<ContentListModel>,
    isWideScreen: Boolean,
    onDismiss: () -> Unit,
    onCategoryClick: (PureTrackingCategoryEntry) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = stringResource(R.string.pure_browse_category_list_all_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = stringResource(
                        R.string.pure_browse_category_list_caption_count,
                        siteLabel,
                        entries.size,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            PureGenreCoverMosaicGrid(
                entries = entries,
                artworkPool = artworkPool,
                columns = if (isWideScreen) 5 else 4,
                onCategoryClick = onCategoryClick,
            )
        }
    }
}

/**
 * High-Density Mini Cover Wall (`COMPACT_COVER_WALL`): 4-column x 2-row (~80x116dp) compact mini
 * covers on phone (6-col on wide screens) for fast visual scanning.
 */
@Composable
private fun PureCompactCoverWall(
    items: List<ContentListModel>,
    columns: Int,
    sectionId: String,
    onItemClick: (ContentListModel, String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val rows = remember(items, columns) { items.chunked(columns.coerceAtLeast(1)) }
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        rows.forEachIndexed { rowIdx, rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                rowItems.forEachIndexed { colIdx, item ->
                    val sharedKey = contentCoverSharedKey(
                        item.manga.source.name,
                        item.manga.coverUrl.orEmpty(),
                        instanceKey = "pure_wall_${sectionId}_${item.id}_${rowIdx}_$colIdx",
                    )
                    PureImmersiveMangaPosterFill(
                        title = item.title,
                        coverUrl = item.coverUrl,
                        content = item.manga,
                        scoreText = item.scoreText,
                        badgeText = null,
                        aspectRatio = 80f / 116f,
                        cornerRadius = 9.dp,
                        singleLineTitle = true,
                        onClick = { onItemClick(item, sharedKey) },
                        modifier = Modifier.weight(1f),
                    )
                }
                repeat((columns - rowItems.size).coerceAtLeast(0)) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun PureImmersiveMangaPoster(
    title: String,
    coverUrl: String?,
    content: Content,
    scoreText: String?,
    subtitle: String?,
    width: Dp,
    height: Dp,
    cornerRadius: Dp,
    compact: Boolean,
    highlightBorder: Boolean = false,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    val shape = RoundedCornerShape(cornerRadius)
    val borderColor = if (highlightBorder) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.34f)
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)
    }
    val borderWidth = if (highlightBorder) 1.dp else 0.5.dp
    val request = remember(content.id, coverUrl) {
        ImageRequest.Builder(context)
            .data(coverUrl)
            .crossfade(false)
            .apply { mangaExtra(content) }
            .build()
    }
    Box(
        modifier = Modifier
            .width(width)
            .height(height)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .border(borderWidth, borderColor, shape)
            .clickable(onClick = onClick),
    ) {
        AsyncImage(
            model = request,
            contentDescription = title,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        // Subtle book-spine left shade matching iOS CoverFrame
        Box(
            modifier = Modifier
                .width(5.dp)
                .fillMaxSize()
                .align(Alignment.CenterStart)
                .background(
                    Brush.horizontalGradient(
                        colors = listOf(Color.Black.copy(alpha = 0.22f), Color.Transparent),
                    ),
                ),
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        colorStops = arrayOf(
                            0f to Color.Transparent,
                            0.42f to Color.Black.copy(alpha = 0.48f),
                            1f to Color.Black.copy(alpha = 0.86f),
                        ),
                    ),
                )
                .padding(
                    horizontal = if (compact) 6.dp else 11.dp,
                    vertical = if (compact) 6.dp else 11.dp,
                ),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = if (compact) {
                        MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp, lineHeight = 13.sp)
                    } else {
                        MaterialTheme.typography.titleSmall
                    },
                    fontWeight = if (compact) FontWeight.SemiBold else FontWeight.Bold,
                    color = Color.White,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!subtitle.isNullOrBlank() && !compact) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.84f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (!scoreText.isNullOrBlank()) {
            PureCoverScoreBadge(
                score = scoreText,
                compact = compact,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(if (compact) 4.dp else 8.dp),
            )
        }
    }
}

@Composable
private fun PureImmersiveMangaPosterFill(
    title: String,
    coverUrl: String?,
    content: Content,
    scoreText: String?,
    badgeText: String?,
    cornerRadius: Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    aspectRatio: Float = 2f / 3f,
    singleLineTitle: Boolean = false,
) {
    val context = LocalContext.current
    val shape = RoundedCornerShape(cornerRadius)
    val borderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)
    val request = remember(content.id, coverUrl) {
        ImageRequest.Builder(context)
            .data(coverUrl)
            .crossfade(false)
            .apply { mangaExtra(content) }
            .build()
    }
    Box(
        modifier = modifier
            .aspectRatio(aspectRatio)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .border(0.5.dp, borderColor, shape)
            .clickable(onClick = onClick),
    ) {
        AsyncImage(
            model = request,
            contentDescription = title,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.84f)),
                    ),
                )
                .padding(horizontal = 5.dp, vertical = 5.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = if (singleLineTitle) 10.5.sp else 11.sp,
                    lineHeight = 13.sp,
                ),
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                maxLines = if (singleLineTitle) 1 else 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (!scoreText.isNullOrBlank()) {
            PureCoverScoreBadge(
                score = scoreText,
                compact = singleLineTitle,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(4.dp),
            )
        } else if (!badgeText.isNullOrBlank()) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(5.dp),
            ) {
                Text(
                    text = badgeText,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
    }
}

@Composable
private fun PureCoverScoreBadge(
    score: String,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    Surface(
        shape = CircleShape,
        color = Color.Black.copy(alpha = 0.64f),
        contentColor = Color.White,
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = if (compact) 5.dp else 6.dp,
                vertical = if (compact) 1.5.dp else 2.5.dp,
            ),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Filled.Star,
                contentDescription = null,
                tint = Color(0xFFFFCA28),
                modifier = Modifier.size(if (compact) 10.dp else 11.dp),
            )
            Text(
                text = score,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = if (compact) 10.sp else 11.sp,
                ),
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

/**
 * Mirrors iOS `LocalHomeView.UpdatesPage`: horizontal pages of 1 large 40%-width feature card
 * beside a 2x3 grid of 6 smaller update tiles (7 updates per page), filling content width cleanly.
 */
@Composable
private fun PureLocalUpdatesRail(
    updates: List<PureLocalUpdateItem>,
    startPadding: Dp,
    endPadding: Dp,
    onItemClick: (PureLocalUpdateItem, String) -> Unit,
) {
    if (updates.isEmpty()) return
    val pages = remember(updates) { updates.chunked(PURE_LOCAL_UPDATES_PER_PAGE) }
    val configuration = LocalConfiguration.current
    val pageWidth = (configuration.screenWidthDp.dp - startPadding - endPadding).coerceIn(280.dp, 540.dp)
    val pageHeight = pageWidth * 0.6f
    val featuredWidth = pageWidth * 0.4f

    LazyRow(
        contentPadding = PaddingValues(start = startPadding, end = endPadding),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .keepHorizontalScrollInside(),
    ) {
        itemsIndexed(
            items = pages,
            key = { pageIdx, page -> "local_upd_page_${pageIdx}_${page.first().content.id}" },
        ) { pageIdx, pageItems ->
            val first = pageItems.first()
            val rest = pageItems.drop(1)
            Row(
                modifier = Modifier
                    .width(pageWidth)
                    .height(pageHeight),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val leadSharedKey = contentCoverSharedKey(
                    first.content.source.name,
                    first.content.coverUrl.orEmpty(),
                    instanceKey = "pure_local_upd_${first.content.id}_p$pageIdx",
                )
                PureLocalUpdateTile(
                    item = first,
                    cornerRadius = 16.dp,
                    featured = true,
                    onClick = { onItemClick(first, leadSharedKey) },
                    modifier = Modifier
                        .width(featuredWidth)
                        .height(pageHeight),
                )
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .height(pageHeight),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (row in 0 until 2) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            for (col in 0 until 3) {
                                val itemIdx = row * 3 + col
                                val update = rest.getOrNull(itemIdx)
                                if (update != null) {
                                    val sharedKey = contentCoverSharedKey(
                                        update.content.source.name,
                                        update.content.coverUrl.orEmpty(),
                                        instanceKey = "pure_local_upd_${update.content.id}_p${pageIdx}_${row}_$col",
                                    )
                                    PureLocalUpdateTile(
                                        item = update,
                                        cornerRadius = 10.dp,
                                        featured = false,
                                        onClick = { onItemClick(update, sharedKey) },
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxSize(),
                                    )
                                } else {
                                    Spacer(modifier = Modifier.weight(1f))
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
private fun PureLocalUpdateTile(
    item: PureLocalUpdateItem,
    cornerRadius: Dp,
    featured: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val shape = RoundedCornerShape(cornerRadius)
    val borderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)
    val request = remember(item.content.id, item.content.coverUrl) {
        ImageRequest.Builder(context)
            .data(item.content.coverUrl ?: item.content.largeCoverUrl)
            .crossfade(false)
            .apply { mangaExtra(item.content) }
            .build()
    }
    Box(
        modifier = modifier
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .border(0.5.dp, borderColor, shape)
            .clickable(onClick = onClick),
    ) {
        AsyncImage(
            model = request,
            contentDescription = item.content.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.84f)),
                    ),
                )
                .padding(horizontal = if (featured) 10.dp else 6.dp, vertical = if (featured) 10.dp else 6.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = item.content.title,
                    style = if (featured) MaterialTheme.typography.titleSmall else MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    maxLines = if (featured) 2 else 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (featured) {
                    Text(
                        text = stringResource(R.string.pure_records_new_chapters_count, item.newChapters),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.85f),
                    )
                }
            }
        }
        PureScallopedCountBadge(
            countText = "+${item.newChapters}",
            large = featured,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(if (featured) 8.dp else 4.dp),
        )
    }
}

@Composable
private fun PureScallopedCountBadge(
    countText: String,
    large: Boolean,
    modifier: Modifier = Modifier,
) {
    val side = if (large) 28.dp else 22.dp
    Box(
        modifier = modifier
            .height(side)
            .widthIn(min = side)
            .clip(PureScallopedUpdateBadgeShape)
            .background(MaterialTheme.colorScheme.primary, PureScallopedUpdateBadgeShape)
            .padding(horizontal = if (large) 7.dp else 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = countText,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = if (large) 11.sp else 10.sp,
                fontWeight = FontWeight.ExtraBold,
                fontFeatureSettings = "tnum",
            ),
            color = MaterialTheme.colorScheme.onPrimary,
            maxLines = 1,
        )
    }
}

/**
 * Wide horizontal progress cards (`~264dp` wide) for Local Home `继续阅读`: left 56x78dp cover,
 * title, progress bar + source meta, and a right-side resume action button — starkly different
 * from both `最近更新` (asymmetric mosaic) and `书架精选` (book-spine poster grid).
 */
@Composable
private fun PureLocalContinueReadingRail(
    items: List<PureLocalHistoryItem>,
    startPadding: Dp,
    endPadding: Dp,
    onResumeClick: (PureLocalHistoryItem) -> Unit,
    onDetailsClick: (PureLocalHistoryItem, String) -> Unit,
) {
    val context = LocalContext.current
    val cardShape = RoundedCornerShape(18.dp)
    val thumbShape = RoundedCornerShape(10.dp)
    val borderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.26f)

    LazyRow(
        contentPadding = PaddingValues(start = startPadding, end = endPadding),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .keepHorizontalScrollInside(),
    ) {
        itemsIndexed(
            items = items,
            key = { index, item -> "local_hist_${item.content.id}_$index" },
        ) { index, item ->
            val sharedKey = contentCoverSharedKey(
                item.content.source.name,
                item.content.coverUrl.orEmpty(),
                instanceKey = "pure_local_hist_${item.content.id}_$index",
            )
            val request = remember(item.content.id, item.content.coverUrl) {
                ImageRequest.Builder(context)
                    .data(item.content.coverUrl ?: item.content.largeCoverUrl)
                    .crossfade(false)
                    .apply { mangaExtra(item.content) }
                    .build()
            }
            val progressValue = item.progress?.takeIf { it > 0f }?.coerceIn(0f, 1f)
            val sourceTitle = rememberLiveSourceTitle(item.content.source)
            val metaLine = remember(progressValue, sourceTitle) {
                buildList {
                    progressValue?.let { add("${(it * 100f).roundToInt().coerceIn(1, 100)}%") }
                    if (sourceTitle.isNotBlank()) add(sourceTitle)
                }.joinToString(" · ")
            }
            Surface(
                shape = cardShape,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(0.75.dp, borderColor),
                modifier = Modifier
                    .width(264.dp)
                    .clip(cardShape)
                    .clickable { onDetailsClick(item, sharedKey) },
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .width(56.dp)
                            .height(78.dp)
                            .clip(thumbShape)
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                            .border(0.5.dp, borderColor, thumbShape),
                    ) {
                        AsyncImage(
                            model = request,
                            contentDescription = item.content.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                        if (item.newChapters > 0) {
                            PureScallopedCountBadge(
                                countText = "+${item.newChapters}",
                                large = false,
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(3.dp),
                            )
                        }
                    }

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Text(
                            text = item.content.title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (metaLine.isNotBlank()) {
                            Text(
                                text = metaLine,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (progressValue != null) {
                            LinearProgressIndicator(
                                progress = { progressValue },
                                color = MaterialTheme.colorScheme.primary,
                                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(5.dp)
                                    .clip(CircleShape),
                            )
                        }
                    }

                    Surface(
                        onClick = { onResumeClick(item) },
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(38.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = stringResource(R.string.continue_reading),
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Header for Local Home `为你推荐` with compact `换一批` refresh pill + `全部 ›` navigation action.
 */
@Composable
private fun PureLocalRecommendationsHeader(
    title: String,
    caption: String,
    isRefreshing: Boolean,
    canRefresh: Boolean,
    onRefreshClick: () -> Unit,
    onSeeAllClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text = caption,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(bottom = 1.dp),
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                onClick = onRefreshClick,
                enabled = canRefresh && !isRefreshing,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f),
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (isRefreshing) {
                        CircularProgressIndicator(
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.size(13.dp),
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                    Text(
                        text = stringResource(
                            if (isRefreshing) {
                                R.string.pure_browse_local_recs_refreshing
                            } else {
                                R.string.pure_browse_local_recs_refresh
                            },
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = onSeeAllClick)
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                Text(
                    text = stringResource(R.string.pure_browse_see_all),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

/**
 * Wide editorial spotlight cards for the lead recommendations in Local Home `为你推荐`,
 * displaying the cover artwork, localized recommendation reason pill, title, and source.
 */
@Composable
private fun PureLocalRecommendationsSpotlightRail(
    items: List<PureLocalRecommendationItem>,
    startPadding: Dp,
    endPadding: Dp,
    onItemClick: (PureLocalRecommendationItem, String) -> Unit,
) {
    val context = LocalContext.current
    val cardShape = RoundedCornerShape(20.dp)
    val borderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.24f)

    LazyRow(
        contentPadding = PaddingValues(start = startPadding, end = endPadding),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .keepHorizontalScrollInside(),
    ) {
        itemsIndexed(
            items = items,
            key = { idx, item -> "local_rec_spot_${item.content.id}_$idx" },
        ) { idx, item ->
            val sharedKey = contentCoverSharedKey(
                item.content.source.name,
                item.content.coverUrl.orEmpty(),
                instanceKey = "pure_local_rec_spot_${item.content.id}_$idx",
            )
            val request = remember(item.content.id, item.content.largeCoverUrl, item.content.coverUrl) {
                ImageRequest.Builder(context)
                    .data(item.content.largeCoverUrl ?: item.content.coverUrl)
                    .crossfade(false)
                    .apply { mangaExtra(item.content) }
                    .build()
            }
            val sourceTitle = rememberLiveSourceTitle(item.content.source)
            Box(
                modifier = Modifier
                    .width(268.dp)
                    .height(154.dp)
                    .clip(cardShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                    .border(0.75.dp, borderColor, cardShape)
                    .clickable { onItemClick(item, sharedKey) },
            ) {
                AsyncImage(
                    model = request,
                    contentDescription = item.content.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colorStops = arrayOf(
                                    0f to Color.Black.copy(alpha = 0.18f),
                                    0.45f to Color.Black.copy(alpha = 0.12f),
                                    1f to Color.Black.copy(alpha = 0.86f),
                                ),
                            ),
                        ),
                )
                item.reasonText?.takeIf { it.isNotBlank() }?.let { reason ->
                    Surface(
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.56f),
                        contentColor = Color.White,
                        border = BorderStroke(0.5.dp, Color.White.copy(alpha = 0.22f)),
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                tint = Color.White.copy(alpha = 0.92f),
                                modifier = Modifier.size(12.dp),
                            )
                            Text(
                                text = reason,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomStart)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = item.content.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (sourceTitle.isNotBlank()) {
                        Text(
                            text = sourceTitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.82f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Medium-tall 2:3 book-spine poster grid for Local Home `为你推荐`: clean unobstructed cover art
 * with subtle spine framing and crisp title + reason/source caption below each volume.
 */
@Composable
private fun PureLocalRecommendationsGrid(
    items: List<PureLocalRecommendationItem>,
    columns: Int,
    onItemClick: (PureLocalRecommendationItem, String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val rows = remember(items, columns) { items.chunked(columns.coerceAtLeast(1)) }
    val borderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.26f)
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        rows.forEachIndexed { rowIdx, rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                rowItems.forEachIndexed { colIdx, item ->
                    val content = item.content
                    val sharedKey = contentCoverSharedKey(
                        content.source.name,
                        content.coverUrl.orEmpty(),
                        instanceKey = "pure_local_rec_${content.id}_${rowIdx}_$colIdx",
                    )
                    val request = remember(content.id, content.coverUrl, content.largeCoverUrl) {
                        ImageRequest.Builder(context)
                            .data(content.coverUrl ?: content.largeCoverUrl)
                            .crossfade(false)
                            .apply { mangaExtra(content) }
                            .build()
                    }
                    val subtitle = item.reasonText?.takeIf { it.isNotBlank() }
                        ?: rememberLiveSourceTitle(content.source)
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onItemClick(item, sharedKey) },
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(2f / 3f)
                                .clip(PureBookSpineGridShape)
                                .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                                .border(0.75.dp, borderColor, PureBookSpineGridShape),
                        ) {
                            AsyncImage(
                                model = request,
                                contentDescription = content.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .align(Alignment.CenterStart),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .width(4.dp)
                                        .fillMaxSize()
                                        .background(
                                            Brush.horizontalGradient(
                                                colors = listOf(
                                                    Color.Black.copy(alpha = 0.30f),
                                                    Color.Black.copy(alpha = 0.06f),
                                                ),
                                            ),
                                        ),
                                )
                                Box(
                                    modifier = Modifier
                                        .width(1.dp)
                                        .fillMaxSize()
                                        .background(Color.White.copy(alpha = 0.22f)),
                                )
                            }
                        }
                        Column(
                            modifier = Modifier.padding(horizontal = 2.dp),
                            verticalArrangement = Arrangement.spacedBy(1.dp),
                        ) {
                            Text(
                                text = content.title,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (subtitle.isNotBlank()) {
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
                repeat((columns - rowItems.size).coerceAtLeast(0)) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun PureLocalRecommendationsComputingCard(
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 18.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularProgressIndicator(
                strokeWidth = 2.5.dp,
                modifier = Modifier.size(24.dp),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = stringResource(R.string.pure_browse_local_recs_computing_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = stringResource(R.string.pure_browse_local_recs_computing_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun PureLocalRecommendationsEmptyCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    actionLabel: String,
    actionIcon: androidx.compose.ui.graphics.vector.ImageVector,
    onActionClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(30.dp),
            )
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FilledTonalButton(
                onClick = onActionClick,
                shape = CircleShape,
            ) {
                Icon(
                    imageVector = actionIcon,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = actionLabel,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
private fun PureBrowseHeroSkeleton(
    isWideScreen: Boolean,
    modifier: Modifier = Modifier,
) {
    val heroHeight = if (isWideScreen) 360.dp else 388.dp
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .height(heroHeight),
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(20.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Box(
                    modifier = Modifier
                        .width(124.dp)
                        .height(26.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                )
                Box(
                    modifier = Modifier
                        .width(42.dp)
                        .height(24.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomStart),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.76f)
                        .height(28.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.48f)
                        .height(16.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .width(118.dp)
                            .height(40.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                    )
                    Box(
                        modifier = Modifier
                            .width(64.dp)
                            .height(8.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                    )
                }
            }
        }
    }
}

@Composable
private fun PureTrackingEmptyCard(
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.Explore,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(32.dp),
            )
            Text(
                text = stringResource(R.string.pure_browse_tracker_empty_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = stringResource(R.string.pure_browse_tracker_empty_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FilledTonalButton(
                onClick = onRetry,
                shape = CircleShape,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(text = stringResource(R.string.try_again))
            }
        }
    }
}

@Composable
private fun PureLocalEmptyNoticeCard(
    onBrowseTracking: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.AutoStories,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(34.dp),
            )
            Text(
                text = stringResource(R.string.pure_browse_local_empty_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = stringResource(R.string.pure_browse_local_empty_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FilledTonalButton(
                onClick = onBrowseTracking,
                shape = CircleShape,
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Explore,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = stringResource(R.string.pure_browse_local_switch_to_tracker),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

private fun Set<Long>.toggleSourceId(id: Long): Set<Long> =
    if (id in this) this - id else this + id
