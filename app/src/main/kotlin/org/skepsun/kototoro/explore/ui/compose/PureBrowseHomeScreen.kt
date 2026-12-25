package org.skepsun.kototoro.explore.ui.compose

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.model.ContentSourceAvailability
import org.skepsun.kototoro.core.model.getTitle
import org.skepsun.kototoro.core.model.isLocal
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
import org.skepsun.kototoro.core.ui.compose.rememberSafePainter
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
import org.skepsun.kototoro.explore.ui.ExploreViewModel
import org.skepsun.kototoro.explore.ui.PureLocalBrowseUiState
import org.skepsun.kototoro.explore.ui.PureLocalBrowseViewModel
import org.skepsun.kototoro.explore.ui.PureLocalHeroEntry
import org.skepsun.kototoro.explore.ui.PureLocalHistoryItem
import org.skepsun.kototoro.explore.ui.PureLocalUpdateItem
import org.skepsun.kototoro.explore.ui.model.ContentSourceItem
import org.skepsun.kototoro.list.ui.model.ContentListModel
import org.skepsun.kototoro.list.ui.model.EmptyHint
import org.skepsun.kototoro.list.ui.model.ListModel
import org.skepsun.kototoro.list.ui.model.LoadingState
import org.skepsun.kototoro.list.ui.model.secondaryTitleText
import org.skepsun.kototoro.list.ui.model.supportingText
import org.skepsun.kototoro.main.ui.navigation3.FavoritesNavKey
import org.skepsun.kototoro.main.ui.navigation3.MainNavigator
import org.skepsun.kototoro.main.ui.navigation3.RecordsNavKey
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import org.skepsun.kototoro.scrobbling.common.ui.scrobblerIconTint
import kotlin.math.roundToInt

private const val PURE_HERO_LIMIT = 6
private const val PURE_RAIL_LIMIT = 12
private const val PURE_COVER_WALL_LIMIT = 6

private data class PureTrackingRail(
    val row: DiscoverCarouselRow,
    val items: List<ContentListModel>,
)

private data class PureTrackingPrepared(
    val heroRow: DiscoverCarouselRow?,
    val heroItems: List<ContentListModel>,
    val rails: List<PureTrackingRail>,
    val isLoadingOnly: Boolean,
)

private fun preparePureTrackingContent(items: List<ListModel>): PureTrackingPrepared {
    val rows = items.filterIsInstance<DiscoverCarouselRow>()
    var heroRow: DiscoverCarouselRow? = null
    var heroItems: List<ContentListModel> = emptyList()
    val rails = ArrayList<PureTrackingRail>(rows.size)

    val seenAcrossRails = HashSet<Long>()
    rows.forEachIndexed { index, row ->
        val rawItems = row.items.filterIsInstance<ContentListModel>()
        if (rawItems.isEmpty()) return@forEachIndexed
        if (heroRow == null) {
            heroRow = row
            heroItems = rawItems.take(PURE_HERO_LIMIT)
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

    return PureTrackingPrepared(
        heroRow = heroRow,
        heroItems = heroItems,
        rails = rails,
        isLoadingOnly = items.singleOrNull() is LoadingState,
    )
}

/**
 * Unified iOS-aligned Browse home for Kototoro Pure (`浏览`).
 *
 * Mirrors iOS `BrowseHomeView` + `LocalHomeView` + `HomeShelves` in MD3E 1.5 + MaterialKolor HCT
 * Monet (120Hz zero blur):
 * - Always-accessible top Site / Mode selector pill switching between `本地推荐` and all
 *   manga-capable tracking sites (`Bangumi`, `AniList`, `MyAnimeList`, `Kitsu`, `Shikimori`,
 *   `MangaUpdates`, `MangaBaka`, `ComicK`; strictly excluding TMDB / SIMKL).
 * - Smart default choice (`pure_browse_home_choice`): tracking site before reading history exists,
 *   `本地推荐` once reading history exists, while respecting any explicit user selection.
 * - Multi-tracker mode: HCT cover-tinted manga lead carousel -> Quick Manga Source Capsules (or
 *   3-action zero-onboarding card) -> Native manga-only discovery rails (`全部 >` drill-down).
 * - Local recommendation mode: HCT cover-tinted local manga lead carousel -> Quick Manga Source
 *   Capsules -> `最近更新`, `继续阅读`, and `书架精选 / 猜你喜欢` (all strictly manga-only).
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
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
    val coverAdaptiveTintEnabled by settings.observeAsState(AppSettings.KEY_PURE_COVER_ADAPTIVE_TINT) {
        isPureCoverAdaptiveTintEnabled
    }

    val mangaServices = remember(rawAvailableServices) {
        PureBrowseHomePolicy.resolveMangaTrackingServices(rawAvailableServices)
    }
    val effectiveMode = remember(storedBrowseChoice, localState.hasReadingHistory) {
        PureBrowseHomePolicy.resolveEffectiveMode(
            storedChoice = storedBrowseChoice,
            hasReadingHistory = localState.hasReadingHistory,
        )
    }

    val sources = remember(sourceModels) {
        sourceModels.filterIsInstance<ContentSourceItem>()
    }
    val isSourcesLoading = remember(sourceModels, sources) {
        sources.isEmpty() && sourceModels.any { it is LoadingState }
    }
    val sourcesEmptyHint = remember(sourceModels) {
        sourceModels.filterIsInstance<EmptyHint>().firstOrNull()
    }
    val sourceInfoById = remember(sources) {
        sources.associate { it.id to it.source }
    }

    var selectedSourceIds by rememberSaveable { mutableStateOf(emptySet<Long>()) }
    var isSourcesExpanded by rememberSaveable { mutableStateOf(false) }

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
    val tintCoverUrl = remember(tintContent?.coverUrl, tintContent?.largeCoverUrl) {
        tintContent?.coverUrl?.takeIfUsableImageUri()
            ?: tintContent?.largeCoverUrl?.takeIfUsableImageUri()
    }
    val dominantColor = if (coverAdaptiveTintEnabled && tintCoverUrl != null) {
        rememberCoverDominantColor(content = tintContent, coverUrl = tintCoverUrl)
    } else {
        null
    }
    val isDark = MaterialTheme.colorScheme.isDarkTheme()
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
                    0f to topTint.copy(alpha = if (isDark) 0.42f else 0.34f),
                    0.55f to midTint.copy(alpha = if (isDark) 0.16f else 0.12f),
                    1f to backgroundColor,
                ),
            )
        } else {
            null
        }
    }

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

    KototoroPullToRefreshBox(
        isRefreshing = effectiveMode == PureBrowseHomeMode.TRACKING &&
            isDiscoverLoading &&
            !trackingPrepared.isLoadingOnly,
        onRefresh = {
            clearFailedContentSourceIcons()
            if (effectiveMode == PureBrowseHomeMode.TRACKING) {
                discoverViewModel.refresh()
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
            if (topWashBrush != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(340.dp + contentPadding.calculateTopPadding())
                        .background(topWashBrush),
                )
            }

            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(
                    top = contentPadding.calculateTopPadding() + 4.dp,
                    bottom = contentPadding.calculateBottomPadding() + 124.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(20.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                // 1. iOS-aligned Site / Mode Selector Bar (`本地推荐` + Multi-Tracker Picker)
                item(key = "pure_browse_site_bar", contentType = "pure_browse_site_bar") {
                    PureBrowseSiteSelectorRow(
                        mode = effectiveMode,
                        activeService = activeService,
                        mangaServices = mangaServices,
                        isSourcesExpanded = isSourcesExpanded,
                        hasSources = sources.isNotEmpty(),
                        onSelectLocal = {
                            settings.pureBrowseHomeChoice = PureBrowseHomePolicy.CHOICE_LOCAL
                        },
                        onSelectService = { service ->
                            settings.pureBrowseHomeChoice = PureBrowseHomePolicy.CHOICE_SITE
                            discoverViewModel.selectService(service)
                        },
                        onToggleAllSources = {
                            if (sources.isNotEmpty()) {
                                isSourcesExpanded = !isSourcesExpanded
                            } else {
                                appRouter.openManageSources()
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = startPadding, end = endPadding),
                    )
                }

                when (effectiveMode) {
                    PureBrowseHomeMode.TRACKING -> {
                        // 2a. Multi-Tracker Immersive Manga Lead Carousel
                        item(
                            key = "pure_tracking_hero_${activeService.id}",
                            contentType = "pure_tracking_hero",
                        ) {
                            when {
                                trackingPrepared.heroItems.isNotEmpty() -> {
                                    PureTrackingHeroCarousel(
                                        service = activeService,
                                        heroRow = trackingPrepared.heroRow,
                                        items = trackingPrepared.heroItems,
                                        coverAdaptiveTintEnabled = coverAdaptiveTintEnabled,
                                        onActiveItemChanged = { currentTrackingHeroItem = it },
                                        onSectionClick = { row ->
                                            appRouter.openTrackingDiscoveryCategory(
                                                activeService,
                                                row.category.id,
                                                row.category.nameResId,
                                            )
                                        },
                                        onItemClick = openTrackingDetails,
                                        modifier = Modifier.padding(start = startPadding, end = endPadding),
                                    )
                                }

                                trackingPrepared.isLoadingOnly || isDiscoverLoading -> {
                                    PureBrowseHeroSkeleton(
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

                        // 3. Quick Manga Source Capsules (or 3-action zero-onboarding card)
                        pureBrowseSourceShortcutsSection(
                            sources = sources,
                            isLoading = isSourcesLoading,
                            emptyHint = sourcesEmptyHint,
                            isExpanded = isSourcesExpanded,
                            selectedSourceIds = selectedSourceIds,
                            isWideScreen = isWideScreen,
                            startPadding = startPadding,
                            endPadding = endPadding,
                            onToggleExpanded = {
                                if (sources.size > PURE_QUICK_SOURCE_CAPSULE_LIMIT || isSourcesExpanded) {
                                    isSourcesExpanded = !isSourcesExpanded
                                } else {
                                    appRouter.openManageSources()
                                }
                            },
                            onManageSources = appRouter::openManageSources,
                            onImportLocal = appRouter::showImportDialog,
                            onRestoreBackup = launchBackupRestore,
                            onSourceClick = handleSourceClick,
                            onSourceLongClick = handleSourceLongClick,
                        )

                        // 4. Native Manga Discovery Rails
                        val rails = trackingPrepared.rails
                        val siteLabel = context.getString(activeService.titleResId)
                        rails.forEachIndexed { index, rail ->
                            val isCoverWall = rails.size >= 2 && index == rails.lastIndex
                            val isFeaturedMix = index == 0 && rail.items.size >= 3
                            item(
                                key = "pure_rail_${activeService.id}_${rail.row.category.id}",
                                contentType = when {
                                    isCoverWall -> "pure_rail_wall"
                                    isFeaturedMix -> "pure_rail_featured_mix"
                                    else -> "pure_rail_posters"
                                },
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
                                    when {
                                        isCoverWall -> PureCompactCoverWall(
                                            items = rail.items.take(if (isWideScreen) 10 else PURE_COVER_WALL_LIMIT),
                                            columns = if (isWideScreen) 5 else 3,
                                            sectionId = rail.row.category.id,
                                            onItemClick = openTrackingDetails,
                                            modifier = Modifier.padding(start = startPadding, end = endPadding),
                                        )

                                        isFeaturedMix -> PureFeaturedMixRail(
                                            items = rail.items,
                                            sectionId = rail.row.category.id,
                                            startPadding = startPadding,
                                            endPadding = endPadding,
                                            onItemClick = openTrackingDetails,
                                        )

                                        else -> PureImmersivePosterRail(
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
                    }

                    PureBrowseHomeMode.LOCAL -> {
                        // 2b. Local Immersive Manga Lead Carousel
                        if (localState.heroEntries.isNotEmpty()) {
                            item(key = "pure_local_hero", contentType = "pure_local_hero") {
                                PureLocalHeroCarousel(
                                    entries = localState.heroEntries,
                                    coverAdaptiveTintEnabled = coverAdaptiveTintEnabled,
                                    onActiveEntryChanged = { currentLocalHeroEntry = it },
                                    onResumeClick = { entry -> appRouter.openReader(entry.content) },
                                    onDetailsClick = { entry, sharedKey ->
                                        onNavigateToDetailsWithContent(entry.content, sharedKey)
                                    },
                                    modifier = Modifier.padding(start = startPadding, end = endPadding),
                                )
                            }
                        }

                        // 3. Quick Manga Source Capsules (shared directly under the lead, matching iOS LocalHomeView)
                        pureBrowseSourceShortcutsSection(
                            sources = sources,
                            isLoading = isSourcesLoading,
                            emptyHint = sourcesEmptyHint,
                            isExpanded = isSourcesExpanded,
                            selectedSourceIds = selectedSourceIds,
                            isWideScreen = isWideScreen,
                            startPadding = startPadding,
                            endPadding = endPadding,
                            onToggleExpanded = {
                                if (sources.size > PURE_QUICK_SOURCE_CAPSULE_LIMIT || isSourcesExpanded) {
                                    isSourcesExpanded = !isSourcesExpanded
                                } else {
                                    appRouter.openManageSources()
                                }
                            },
                            onManageSources = appRouter::openManageSources,
                            onImportLocal = appRouter::showImportDialog,
                            onRestoreBackup = launchBackupRestore,
                            onSourceClick = handleSourceClick,
                            onSourceLongClick = handleSourceLongClick,
                        )

                        // 4a. Recent Updates (`最近更新`)
                        if (localState.updates.isNotEmpty()) {
                            item(key = "pure_local_updates", contentType = "pure_local_updates") {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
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

                        // 4b. Continue Reading (`继续阅读`)
                        if (localState.continueReading.isNotEmpty()) {
                            item(key = "pure_local_continue", contentType = "pure_local_continue") {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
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

                        // 4c. Library Picks / Local Recommendations (`书架精选`)
                        if (localState.libraryPicks.isNotEmpty()) {
                            item(key = "pure_local_picks", contentType = "pure_local_picks") {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    PureShelfHeader(
                                        title = stringResource(R.string.pure_browse_local_picks_title),
                                        caption = stringResource(R.string.pure_browse_local_picks_caption),
                                        onSeeAllClick = { mainNavigator.openTopLevel(FavoritesNavKey) },
                                        modifier = Modifier.padding(start = startPadding, end = endPadding),
                                    )
                                    PureLocalPicksGrid(
                                        items = localState.libraryPicks,
                                        columns = if (isWideScreen) 5 else 3,
                                        onItemClick = { content, sharedKey ->
                                            onNavigateToDetailsWithContent(content, sharedKey)
                                        },
                                        modifier = Modifier.padding(start = startPadding, end = endPadding),
                                    )
                                }
                            }
                        }

                        // 4d. Local Empty Notice (when history, updates, and favourites are all empty)
                        val isLocalEmpty = localState.isInitialized &&
                            localState.heroEntries.isEmpty() &&
                            localState.updates.isEmpty() &&
                            localState.continueReading.isEmpty() &&
                            localState.libraryPicks.isEmpty()
                        if (isLocalEmpty) {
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
}

@Composable
private fun PureBrowseSiteSelectorRow(
    mode: PureBrowseHomeMode,
    activeService: ScrobblerService,
    mangaServices: List<ScrobblerService>,
    isSourcesExpanded: Boolean,
    hasSources: Boolean,
    onSelectLocal: () -> Unit,
    onSelectService: (ScrobblerService) -> Unit,
    onToggleAllSources: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var menuExpanded by remember { mutableStateOf(false) }

    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box {
            Surface(
                onClick = { menuExpanded = true },
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.onSurface,
                border = BorderStroke(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
                ),
            ) {
                Row(
                    modifier = Modifier.padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (mode == PureBrowseHomeMode.LOCAL) {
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
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
                shape = RoundedCornerShape(22.dp),
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.widthIn(min = 228.dp),
            ) {
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(
                                text = stringResource(R.string.pure_browse_local_home),
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = if (mode == PureBrowseHomeMode.LOCAL) FontWeight.SemiBold else FontWeight.Normal,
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
                    trailingIcon = if (mode == PureBrowseHomeMode.LOCAL) {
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
                        onSelectLocal()
                    },
                )

                if (mangaServices.isNotEmpty()) {
                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 4.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                    )
                    mangaServices.forEach { candidate ->
                        val isSelected = mode == PureBrowseHomeMode.TRACKING && candidate == activeService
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
                                onSelectService(candidate)
                            },
                        )
                    }
                }
            }
        }

        Surface(
            onClick = onToggleAllSources,
            shape = CircleShape,
            color = if (isSourcesExpanded) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerHigh
            },
            contentColor = if (isSourcesExpanded) {
                MaterialTheme.colorScheme.onPrimaryContainer
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Apps,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = if (isSourcesExpanded && hasSources) {
                        stringResource(R.string.pure_browse_collapse_sources)
                    } else {
                        stringResource(R.string.pure_browse_all_sources)
                    },
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PureTrackingHeroCarousel(
    service: ScrobblerService,
    heroRow: DiscoverCarouselRow?,
    items: List<ContentListModel>,
    coverAdaptiveTintEnabled: Boolean,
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
    val isDark = MaterialTheme.colorScheme.isDarkTheme()
    val primaryColor = MaterialTheme.colorScheme.primary
    val coverUrl = remember(activeItem.coverUrl, activeItem.manga.largeCoverUrl) {
        activeItem.coverUrl?.takeIfUsableImageUri()
            ?: activeItem.manga.largeCoverUrl?.takeIfUsableImageUri()
    }
    val dominantColor = if (coverAdaptiveTintEnabled && coverUrl != null) {
        rememberCoverDominantColor(content = activeItem.manga, coverUrl = coverUrl)
    } else {
        null
    }
    val cardGradient = remember(coverAdaptiveTintEnabled, dominantColor, primaryColor, isDark) {
        if (coverAdaptiveTintEnabled) {
            val (top, bottom) = buildCoverTintedGradientColors(
                coverColor = dominantColor,
                fallbackPrimary = primaryColor,
                darkTheme = isDark,
            )
            Brush.verticalGradient(listOf(top, bottom))
        } else {
            null
        }
    }

    val cardShape = RoundedCornerShape(28.dp)
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = cardShape,
        color = if (cardGradient != null) Color.Transparent else MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (cardGradient != null) Modifier.background(cardGradient, cardShape) else Modifier),
        ) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxWidth(),
            ) { page ->
                val item = items[page]
                val sharedKey = remember(item.id, page) {
                    contentCoverSharedKey(
                        item.manga.source.name,
                        item.manga.coverUrl.orEmpty(),
                        instanceKey = "pure_hero_${service.id}_${item.id}_$page",
                    )
                }
                val posterRequest = remember(item.id, item.coverUrl) {
                    val cacheKey = sharedCoverMemoryCacheKey(
                        sourceName = item.manga.source.name,
                        ownerKey = item.manga.url,
                        url = item.coverUrl,
                    )
                    ImageRequest.Builder(context)
                        .data(item.coverUrl)
                        .memoryCacheKey(cacheKey)
                        .diskCacheKey(cacheKey)
                        .crossfade(true)
                        .apply { mangaExtra(item.manga) }
                        .build()
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onItemClick(item, sharedKey) }
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    // Eyebrow row: "Site · Section >" + "1/N" badge
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val eyebrowLabel = buildString {
                            append(stringResource(service.titleResId))
                            heroRow?.let {
                                append(" · ")
                                append(stringResource(it.category.nameResId))
                            }
                        }
                        Row(
                            modifier = Modifier
                                .clip(CircleShape)
                                .then(
                                    if (heroRow != null) {
                                        Modifier.clickable { onSectionClick(heroRow) }
                                    } else {
                                        Modifier
                                    },
                                )
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = eyebrowLabel,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (heroRow != null) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }

                        if (items.size > 1) {
                            PureHeroPageBadge(index = page, count = items.size)
                        }
                    }

                    // Cover + Metadata + Details CTA
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .width(104.dp)
                                .aspectRatio(2f / 3f)
                                .clip(RoundedCornerShape(16.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                        ) {
                            AsyncImage(
                                model = posterRequest,
                                contentDescription = item.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }

                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = item.title,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )

                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                item.scoreText?.takeIf { it.isNotBlank() }?.let { score ->
                                    PureScorePill(score = score)
                                }
                                item.secondaryTitleText()?.takeIf { it.isNotBlank() }?.let { secondary ->
                                    Text(
                                        text = secondary,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }

                            item.supportingText()?.takeIf { it.isNotBlank() }?.let { supporting ->
                                Text(
                                    text = supporting,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }

                            Spacer(modifier = Modifier.height(2.dp))

                            FilledTonalButton(
                                onClick = { onItemClick(item, sharedKey) },
                                shape = CircleShape,
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                modifier = Modifier.height(36.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.pure_browse_view_details),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Spacer(modifier = Modifier.width(2.dp))
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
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
    val isDark = MaterialTheme.colorScheme.isDarkTheme()
    val primaryColor = MaterialTheme.colorScheme.primary
    val coverUrl = remember(activeEntry.content.coverUrl, activeEntry.content.largeCoverUrl) {
        activeEntry.content.coverUrl?.takeIfUsableImageUri()
            ?: activeEntry.content.largeCoverUrl?.takeIfUsableImageUri()
    }
    val dominantColor = if (coverAdaptiveTintEnabled && coverUrl != null) {
        rememberCoverDominantColor(content = activeEntry.content, coverUrl = coverUrl)
    } else {
        null
    }
    val cardGradient = remember(coverAdaptiveTintEnabled, dominantColor, primaryColor, isDark) {
        if (coverAdaptiveTintEnabled) {
            val (top, bottom) = buildCoverTintedGradientColors(
                coverColor = dominantColor,
                fallbackPrimary = primaryColor,
                darkTheme = isDark,
            )
            Brush.verticalGradient(listOf(top, bottom))
        } else {
            null
        }
    }

    val cardShape = RoundedCornerShape(28.dp)
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = cardShape,
        color = if (cardGradient != null) Color.Transparent else MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (cardGradient != null) Modifier.background(cardGradient, cardShape) else Modifier),
        ) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxWidth(),
            ) { page ->
                val entry = entries[page]
                val sharedKey = remember(entry.content.id, page) {
                    contentCoverSharedKey(
                        entry.content.source.name,
                        entry.content.coverUrl.orEmpty(),
                        instanceKey = "pure_local_hero_${entry.content.id}_$page",
                    )
                }
                val posterRequest = remember(entry.content.id, entry.content.coverUrl) {
                    ImageRequest.Builder(context)
                        .data(entry.content.coverUrl ?: entry.content.largeCoverUrl)
                        .crossfade(true)
                        .apply { mangaExtra(entry.content) }
                        .build()
                }
                val labelText = when {
                    entry.newChapters > 0 -> stringResource(R.string.pure_browse_local_has_update)
                    entry.isLibraryPick -> stringResource(R.string.pure_browse_local_picks_title)
                    else -> stringResource(R.string.pure_browse_local_continue_title)
                }
                val detailParts = buildList {
                    entry.progress?.takeIf { it > 0f }?.let { p ->
                        add("${(p * 100f).roundToInt().coerceIn(1, 100)}%")
                    }
                    if (entry.newChapters > 0) {
                        add(stringResource(R.string.pure_records_new_chapters_count, entry.newChapters))
                    }
                    add(entry.content.source.getTitle(context))
                }.joinToString(" · ")

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onDetailsClick(entry, sharedKey) }
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = labelText,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        if (entries.size > 1) {
                            PureHeroPageBadge(index = page, count = entries.size)
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .width(104.dp)
                                .aspectRatio(2f / 3f)
                                .clip(RoundedCornerShape(16.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                            contentAlignment = Alignment.Center,
                        ) {
                            AsyncImage(
                                model = posterRequest,
                                contentDescription = entry.content.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }

                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = entry.content.title.ifBlank { stringResource(R.string.untitled_content) },
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )

                            Text(
                                text = detailParts,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )

                            if (entry.progress != null && entry.progress > 0f && entry.progress < 0.995f) {
                                LinearProgressIndicator(
                                    progress = { entry.progress },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(4.dp)
                                        .clip(CircleShape),
                                )
                            }

                            if (entry.resumable) {
                                Button(
                                    onClick = { onResumeClick(entry) },
                                    shape = CircleShape,
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                    modifier = Modifier.height(36.dp),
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
                                FilledTonalButton(
                                    onClick = { onDetailsClick(entry, sharedKey) },
                                    shape = CircleShape,
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                    modifier = Modifier.height(36.dp),
                                ) {
                                    Text(
                                        text = stringResource(R.string.pure_browse_view_details),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Spacer(modifier = Modifier.width(2.dp))
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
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

@Composable
private fun PureHeroPageBadge(
    index: Int,
    count: Int,
) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
    ) {
        Text(
            text = "${index + 1}/$count",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

@Composable
private fun PureScorePill(score: String) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Filled.Star,
                contentDescription = null,
                tint = Color(0xFFFFB300),
                modifier = Modifier.size(13.dp),
            )
            Text(
                text = score,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
private fun LazyListScope.pureBrowseSourceShortcutsSection(
    sources: List<ContentSourceItem>,
    isLoading: Boolean,
    emptyHint: EmptyHint?,
    isExpanded: Boolean,
    selectedSourceIds: Set<Long>,
    isWideScreen: Boolean,
    startPadding: Dp,
    endPadding: Dp,
    onToggleExpanded: () -> Unit,
    onManageSources: () -> Unit,
    onImportLocal: () -> Unit,
    onRestoreBackup: () -> Unit,
    onSourceClick: (ContentSourceItem) -> Unit,
    onSourceLongClick: (ContentSourceItem) -> Unit,
) {
    if (isLoading) return
    if (sources.isEmpty()) {
        item(key = "pure_browse_empty_sources", contentType = "pure_browse_empty_sources") {
            PureBrowseEmptyOnboardingCard(
                onAddSourceRepo = onManageSources,
                onImportLocal = onImportLocal,
                onRestoreBackup = onRestoreBackup,
                modifier = Modifier.padding(start = startPadding, end = endPadding),
            )
        }
        return
    }

    val limit = if (isWideScreen) 12 else PURE_QUICK_SOURCE_CAPSULE_LIMIT
    val orderedSources = sources.sortedByDescending { it.source.isPinned }
    val shownSources = if (isExpanded) orderedSources else orderedSources.take(limit)

    item(key = "pure_browse_source_shortcuts", contentType = "pure_browse_source_shortcuts") {
        val context = LocalContext.current
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = startPadding, end = endPadding),
            verticalArrangement = Arrangement.spacedBy(10.dp),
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
                TextButton(
                    onClick = onManageSources,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                ) {
                    Text(
                        text = stringResource(R.string.extension_management),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                shownSources.forEach { item ->
                    val isSelected = item.id in selectedSourceIds
                    val title = item.source.mangaSource.getTitle(context)
                    Surface(
                        shape = CircleShape,
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.secondaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                        contentColor = if (isSelected) {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        modifier = Modifier
                            .heightIn(min = 34.dp)
                            .clip(CircleShape)
                            .combinedClickable(
                                role = Role.Button,
                                onClick = { onSourceClick(item) },
                                onLongClick = { onSourceLongClick(item) },
                            ),
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 7.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ContentSourceResolvedIcon(
                                source = item.source.mangaSource,
                                modifier = Modifier
                                    .size(20.dp)
                                    .clip(CircleShape),
                                styleResId = R.style.FaviconDrawable_SourceIcon,
                                throttleNetworkLoad = true,
                                contentDescription = null,
                            )
                            Text(
                                text = title,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.widthIn(max = 128.dp),
                            )
                        }
                    }
                }

                Surface(
                    onClick = onToggleExpanded,
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.heightIn(min = 34.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (isExpanded) {
                                stringResource(R.string.pure_browse_collapse_sources)
                            } else {
                                stringResource(R.string.pure_browse_all_sources)
                            },
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                        if (!isExpanded) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }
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
 * Mirrors iOS `FeaturedMixRail`: left 1 large 2:3 poster aligned flush with a 2-row horizontal
 * scroll of compact 2:3 immersive manga posters.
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
    val restPairs = remember(items) { items.drop(1).chunked(2) }
    val smallWidth = 92.dp
    val smallHeight = 138.dp
    val rowSpacing = 8.dp
    val totalHeight = smallHeight * 2 + rowSpacing
    val largeWidth = totalHeight * 2f / 3f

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
                cornerRadius = 16.dp,
                compact = false,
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
                        cornerRadius = 12.dp,
                        compact = true,
                        onClick = { onItemClick(item, sharedKey) },
                    )
                }
            }
        }
    }
}

@Composable
private fun PureImmersivePosterRail(
    items: List<ContentListModel>,
    sectionId: String,
    startPadding: Dp,
    endPadding: Dp,
    onItemClick: (ContentListModel, String) -> Unit,
) {
    LazyRow(
        contentPadding = PaddingValues(start = startPadding, end = endPadding),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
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
            PureImmersiveMangaPoster(
                title = item.title,
                coverUrl = item.coverUrl,
                content = item.manga,
                scoreText = item.scoreText,
                subtitle = null,
                width = 114.dp,
                height = 171.dp,
                cornerRadius = 14.dp,
                compact = true,
                onClick = { onItemClick(item, sharedKey) },
            )
        }
    }
}

/**
 * Mirrors iOS `CompactCoverWall`: clean 3-column (5 on tablet) high-density cover grid for
 * all-time manga rankings.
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
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        rows.forEachIndexed { rowIdx, rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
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
                        cornerRadius = 12.dp,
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
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    val shape = RoundedCornerShape(cornerRadius)
    val request = remember(content.id, coverUrl) {
        ImageRequest.Builder(context)
            .data(coverUrl)
            .crossfade(true)
            .apply { mangaExtra(content) }
            .build()
    }
    Box(
        modifier = Modifier
            .width(width)
            .height(height)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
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
                        colorStops = arrayOf(
                            0f to Color.Transparent,
                            0.45f to Color.Black.copy(alpha = 0.45f),
                            1f to Color.Black.copy(alpha = 0.84f),
                        ),
                    ),
                )
                .padding(
                    horizontal = if (compact) 7.dp else 10.dp,
                    vertical = if (compact) 7.dp else 10.dp,
                ),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = if (compact) MaterialTheme.typography.labelSmall else MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!subtitle.isNullOrBlank() && !compact) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.82f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (!scoreText.isNullOrBlank()) {
            PureCoverScoreBadge(
                score = scoreText,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(if (compact) 5.dp else 7.dp),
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
) {
    val context = LocalContext.current
    val shape = RoundedCornerShape(cornerRadius)
    val request = remember(content.id, coverUrl) {
        ImageRequest.Builder(context)
            .data(coverUrl)
            .crossfade(true)
            .apply { mangaExtra(content) }
            .build()
    }
    Box(
        modifier = modifier
            .aspectRatio(2f / 3f)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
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
                        colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.82f)),
                    ),
                )
                .padding(horizontal = 6.dp, vertical = 6.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (!scoreText.isNullOrBlank()) {
            PureCoverScoreBadge(
                score = scoreText,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(5.dp),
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
) {
    Surface(
        shape = CircleShape,
        color = Color.Black.copy(alpha = 0.62f),
        contentColor = Color.White,
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Filled.Star,
                contentDescription = null,
                tint = Color(0xFFFFCA28),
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

@Composable
private fun PureLocalUpdatesRail(
    updates: List<PureLocalUpdateItem>,
    startPadding: Dp,
    endPadding: Dp,
    onItemClick: (PureLocalUpdateItem, String) -> Unit,
) {
    val first = updates.firstOrNull() ?: return
    val restPairs = remember(updates) { updates.drop(1).chunked(2) }
    val smallWidth = 88.dp
    val smallHeight = 132.dp
    val rowSpacing = 8.dp
    val totalHeight = smallHeight * 2 + rowSpacing
    val featuredWidth = totalHeight * 2f / 3f

    LazyRow(
        contentPadding = PaddingValues(start = startPadding, end = endPadding),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .keepHorizontalScrollInside(),
    ) {
        item(key = "local_upd_lead_${first.content.id}") {
            val sharedKey = contentCoverSharedKey(
                first.content.source.name,
                first.content.coverUrl.orEmpty(),
                instanceKey = "pure_local_upd_${first.content.id}",
            )
            PureLocalUpdateTile(
                item = first,
                width = featuredWidth,
                height = totalHeight,
                cornerRadius = 16.dp,
                featured = true,
                onClick = { onItemClick(first, sharedKey) },
            )
        }
        itemsIndexed(
            items = restPairs,
            key = { colIdx, pair -> "local_upd_col_${colIdx}_${pair.first().content.id}" },
        ) { colIdx, pair ->
            Column(verticalArrangement = Arrangement.spacedBy(rowSpacing)) {
                pair.forEachIndexed { rowIdx, update ->
                    val sharedKey = contentCoverSharedKey(
                        update.content.source.name,
                        update.content.coverUrl.orEmpty(),
                        instanceKey = "pure_local_upd_${update.content.id}_${colIdx}_$rowIdx",
                    )
                    PureLocalUpdateTile(
                        item = update,
                        width = smallWidth,
                        height = smallHeight,
                        cornerRadius = 10.dp,
                        featured = false,
                        onClick = { onItemClick(update, sharedKey) },
                    )
                }
            }
        }
    }
}

@Composable
private fun PureLocalUpdateTile(
    item: PureLocalUpdateItem,
    width: Dp,
    height: Dp,
    cornerRadius: Dp,
    featured: Boolean,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    val shape = RoundedCornerShape(cornerRadius)
    val request = remember(item.content.id, item.content.coverUrl) {
        ImageRequest.Builder(context)
            .data(item.content.coverUrl ?: item.content.largeCoverUrl)
            .crossfade(true)
            .apply { mangaExtra(item.content) }
            .build()
    }
    Box(
        modifier = Modifier
            .width(width)
            .height(height)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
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
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(if (featured) 8.dp else 5.dp),
        ) {
            Text(
                text = "+${item.newChapters}",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = if (featured) 7.dp else 5.dp, vertical = 2.dp),
            )
        }
    }
}

@Composable
private fun PureLocalContinueReadingRail(
    items: List<PureLocalHistoryItem>,
    startPadding: Dp,
    endPadding: Dp,
    onResumeClick: (PureLocalHistoryItem) -> Unit,
    onDetailsClick: (PureLocalHistoryItem, String) -> Unit,
) {
    val context = LocalContext.current
    LazyRow(
        contentPadding = PaddingValues(start = startPadding, end = endPadding),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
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
                    .crossfade(true)
                    .apply { mangaExtra(item.content) }
                    .build()
            }
            val showProgress = item.progress != null && item.progress > 0f && item.progress < 0.995f
            val shape = RoundedCornerShape(14.dp)
            Box(
                modifier = Modifier
                    .width(106.dp)
                    .height(159.dp)
                    .clip(shape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                    .clickable { onDetailsClick(item, sharedKey) },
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
                        .padding(start = 6.dp, end = 34.dp, top = 22.dp, bottom = if (showProgress) 11.dp else 7.dp),
                ) {
                    Text(
                        text = item.content.title,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                val progressValue = item.progress
                if (progressValue != null && progressValue > 0f && progressValue < 0.995f) {
                    LinearProgressIndicator(
                        progress = { progressValue },
                        color = Color.White,
                        trackColor = Color.White.copy(alpha = 0.28f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.BottomCenter)
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                            .height(3.dp)
                            .clip(CircleShape),
                    )
                }
                if (item.newChapters > 0) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(5.dp),
                    ) {
                        Text(
                            text = "+${item.newChapters}",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                        )
                    }
                }
                Surface(
                    onClick = { onResumeClick(item) },
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 6.dp, bottom = if (showProgress) 10.dp else 6.dp)
                        .size(26.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.MenuBook,
                            contentDescription = stringResource(R.string.continue_reading),
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PureLocalPicksGrid(
    items: List<Content>,
    columns: Int,
    onItemClick: (Content, String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val rows = remember(items, columns) { items.chunked(columns.coerceAtLeast(1)) }
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        rows.forEachIndexed { rowIdx, rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                rowItems.forEachIndexed { colIdx, content ->
                    val sharedKey = contentCoverSharedKey(
                        content.source.name,
                        content.coverUrl.orEmpty(),
                        instanceKey = "pure_local_pick_${content.id}_${rowIdx}_$colIdx",
                    )
                    PureImmersiveMangaPosterFill(
                        title = content.title,
                        coverUrl = content.coverUrl ?: content.largeCoverUrl,
                        content = content,
                        scoreText = null,
                        badgeText = null,
                        cornerRadius = 12.dp,
                        onClick = { onItemClick(content, sharedKey) },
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
private fun PureBrowseHeroSkeleton(
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .height(216.dp),
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .width(104.dp)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.5f)
                        .height(14.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.9f)
                        .height(22.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.7f)
                        .height(16.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                )
                Box(
                    modifier = Modifier
                        .width(108.dp)
                        .height(34.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                )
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
