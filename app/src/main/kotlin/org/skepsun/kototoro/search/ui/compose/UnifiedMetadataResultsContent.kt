package org.skepsun.kototoro.search.ui.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import kotlinx.coroutines.flow.distinctUntilChanged
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.ui.adaptive.LocalUiPresentationConfig
import org.skepsun.kototoro.core.ui.adaptive.TvTextButton
import org.skepsun.kototoro.core.ui.adaptive.tvFocusable
import org.skepsun.kototoro.core.ui.buttons.FilledTonalButton
import org.skepsun.kototoro.core.ui.buttons.OutlinedButton
import org.skepsun.kototoro.core.ui.progress.CircularProgressIndicator
import org.skepsun.kototoro.core.ui.theme.isDarkTheme
import org.skepsun.kototoro.core.util.ext.getDisplayMessage
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.search.ui.multi.MetadataEntityFilter
import org.skepsun.kototoro.search.ui.multi.MetadataSearchUiState
import org.skepsun.kototoro.tracking.discovery.domain.EntityType
import org.skepsun.kototoro.tracking.discovery.domain.TrackingEntitySearchResult
import org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteCategory
import org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteItem
import org.skepsun.kototoro.tracking.discovery.domain.displayCardMetaText
import org.skepsun.kototoro.tracking.discovery.domain.displayScoreText
import org.skepsun.kototoro.tracking.discovery.domain.displaySecondaryTitle
import org.skepsun.kototoro.tracking.discovery.domain.displayTitle
import org.skepsun.kototoro.tracking.discovery.domain.resolveCardContentType

@Immutable
data class UnifiedSearchSurfaceStyle(
    val trayColor: Color,
    val trayBorderColor: Color,
    val avatarRingColor: Color,
    val coverRimColor: Color,
    val dividerColor: Color,
    val countPillColor: Color,
)

@Composable
fun rememberUnifiedSearchSurfaceStyle(frosted: Boolean): UnifiedSearchSurfaceStyle {
    val colorScheme = MaterialTheme.colorScheme
    val isDark = colorScheme.isDarkTheme()
    return if (frosted) {
        UnifiedSearchSurfaceStyle(
            trayColor = if (isDark) {
                colorScheme.surfaceContainerHighest.copy(alpha = 0.44f)
            } else {
                colorScheme.surface.copy(alpha = 0.78f)
            },
            trayBorderColor = if (isDark) {
                Color.White.copy(alpha = 0.11f)
            } else {
                colorScheme.outlineVariant.copy(alpha = 0.30f)
            },
            avatarRingColor = if (isDark) {
                Color.White.copy(alpha = 0.22f)
            } else {
                colorScheme.outlineVariant.copy(alpha = 0.42f)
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
            countPillColor = if (isDark) {
                Color.White.copy(alpha = 0.10f)
            } else {
                colorScheme.surfaceContainerHighest.copy(alpha = 0.72f)
            },
        )
    } else {
        UnifiedSearchSurfaceStyle(
            trayColor = colorScheme.surfaceContainerLow,
            trayBorderColor = colorScheme.outlineVariant.copy(alpha = 0.26f),
            avatarRingColor = colorScheme.outlineVariant.copy(alpha = 0.36f),
            coverRimColor = colorScheme.outlineVariant.copy(alpha = 0.22f),
            dividerColor = colorScheme.outlineVariant.copy(alpha = 0.24f),
            countPillColor = colorScheme.surfaceContainerHighest,
        )
    }
}

/**
 * Rich Apple TV / App Store-inspired discovery home displayed when the Metadata scope is active
 * and the search query is blank. Combines compact Recent Search pills, interactive site/Space
 * category tabs, and a cached-first 3-column (5-column on tablet/TV) ranked poster grid.
 */
private fun computeScrollOverlapFraction(
    firstVisibleItemIndex: Int,
    firstVisibleItemScrollOffset: Int,
    rampPx: Float,
    leadingEmptyItemCount: Int = 0,
): Float = when {
    firstVisibleItemIndex > leadingEmptyItemCount -> 1f
    firstVisibleItemIndex < leadingEmptyItemCount -> 0f
    firstVisibleItemScrollOffset <= 0 || rampPx <= 0f -> 0f
    else -> (firstVisibleItemScrollOffset / rampPx).coerceIn(0f, 1f)
}

@Composable
fun UnifiedMetadataBrowseContent(
    state: MetadataSearchUiState,
    serviceTitle: String,
    surfaceStyle: UnifiedSearchSurfaceStyle,
    bottomPadding: Dp,
    onSelectCategory: (String) -> Unit,
    onWorkClick: (TrackingSiteItem) -> Unit,
    onRetry: () -> Unit,
    recentQueriesSlot: (@Composable () -> Unit)? = null,
    topPadding: Dp = 0.dp,
    onScrollOverlapChanged: (Float) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val isTv = LocalUiPresentationConfig.current.isTv
    val density = LocalDensity.current
    val listState = rememberLazyListState()
    val hasRecentSlot = recentQueriesSlot != null

    LaunchedEffect(listState, density, onScrollOverlapChanged, hasRecentSlot) {
        val rampPx = with(density) { 48.dp.toPx() }
        val leadingEmptyItemCount = if (hasRecentSlot) 0 else 1
        snapshotFlow {
            computeScrollOverlapFraction(
                firstVisibleItemIndex = listState.firstVisibleItemIndex,
                firstVisibleItemScrollOffset = listState.firstVisibleItemScrollOffset,
                rampPx = rampPx,
                leadingEmptyItemCount = leadingEmptyItemCount,
            )
        }
            .distinctUntilChanged()
            .collect(onScrollOverlapChanged)
    }

    // Keep index 0 pinned at the top if Recent Queries finishes loading after cached browse items.
    LaunchedEffect(hasRecentSlot) {
        if (hasRecentSlot && listState.firstVisibleItemIndex <= 1 && listState.firstVisibleItemScrollOffset == 0) {
            listState.scrollToItem(0)
        }
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val gridColumns = when {
            isTv -> 5
            maxWidth >= 600.dp -> 5
            else -> 3
        }
        val rows = remember(state.browseItems, gridColumns) {
            state.browseItems.chunked(gridColumns)
        }

        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = topPadding + 6.dp, bottom = bottomPadding + 24.dp),
            verticalArrangement = Arrangement.spacedBy(0.dp),
        ) {
            // Always anchor index 0 so async Recent Queries never insert offscreen above the viewport,
            // while adding zero vertical gap when there are no recent queries.
            item(key = "browse_recent_anchor", contentType = "browse_recent") {
                if (recentQueriesSlot != null) {
                    Column {
                        recentQueriesSlot()
                        Spacer(Modifier.height(14.dp))
                    }
                }
            }

            if (state.browseCategories.isNotEmpty() || state.browseItems.isNotEmpty() || state.isBrowseLoading) {
                item(key = "browse_header", contentType = "browse_header") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        EditorialSectionHeader(
                            title = stringResource(R.string.search_discover_on_service, serviceTitle),
                            count = state.browseItems.size.takeIf { it > 0 },
                            showSeeAll = false,
                            onSeeAll = {},
                            surfaceStyle = surfaceStyle,
                        )
                        if (state.browseCategories.size > 1) {
                            BrowseCategoryPillStrip(
                                categories = state.browseCategories,
                                selectedCategoryId = state.selectedBrowseCategoryId,
                                surfaceStyle = surfaceStyle,
                                onSelectCategory = onSelectCategory,
                            )
                        }
                    }
                }
            }

            when {
                state.isBrowseLoading && state.browseItems.isEmpty() -> {
                    item(key = "browse_loading", contentType = "browse_loading") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 44.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.5.dp)
                        }
                    }
                }

                state.browseError != null && state.browseItems.isEmpty() -> {
                    item(key = "browse_error", contentType = "browse_error") {
                        val context = LocalContext.current
                        FrostedMessageCard(
                            surfaceStyle = surfaceStyle,
                            icon = {
                                Icon(
                                    imageVector = Icons.Outlined.ErrorOutline,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(30.dp),
                                )
                            },
                            title = state.browseError.getDisplayMessage(context.resources),
                            subtitle = null,
                            primaryLabel = stringResource(R.string.retry),
                            onPrimary = onRetry,
                            secondaryLabel = null,
                            onSecondary = null,
                        )
                    }
                }

                rows.isNotEmpty() -> {
                    items(
                        count = rows.size,
                        key = { rowIndex -> "browse_row_${state.selectedBrowseCategoryId}_$rowIndex" },
                        contentType = { "browse_poster_row" },
                    ) { rowIndex ->
                        val rowItems = rows[rowIndex]
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 14.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            rowItems.forEachIndexed { colIndex, item ->
                                val rank = rowIndex * gridColumns + colIndex + 1
                                Box(modifier = Modifier.weight(1f)) {
                                    AppleMetadataWorkCard(
                                        item = item,
                                        surfaceStyle = surfaceStyle,
                                        fallbackContentType = state.contentType,
                                        rankBadge = rank.takeIf { it <= 3 },
                                        onClick = { onWorkClick(item) },
                                    )
                                }
                            }
                            repeat(gridColumns - rowItems.size) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }

                else -> {
                    item(key = "browse_prompt", contentType = "browse_prompt") {
                        FrostedMessageCard(
                            surfaceStyle = surfaceStyle,
                            icon = {
                                Icon(
                                    imageVector = Icons.Rounded.Search,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(30.dp),
                                )
                            },
                            title = stringResource(R.string.search_metadata_placeholder, serviceTitle),
                            subtitle = stringResource(R.string.search_metadata_type_to_search, serviceTitle),
                            primaryLabel = null,
                            onPrimary = null,
                            secondaryLabel = null,
                            onSecondary = null,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BrowseCategoryPillStrip(
    categories: List<TrackingSiteCategory>,
    selectedCategoryId: String?,
    surfaceStyle: UnifiedSearchSurfaceStyle,
    onSelectCategory: (String) -> Unit,
) {
    val scrollState = rememberScrollState()
    val colorScheme = MaterialTheme.colorScheme
    val isDark = colorScheme.isDarkTheme()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(scrollState),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        categories.forEach { category ->
            val selected = category.id == selectedCategoryId
            val shape = RoundedCornerShape(16.dp)
            CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 36.dp) {
                Surface(
                    onClick = { onSelectCategory(category.id) },
                    modifier = Modifier.tvFocusable(shape = shape, addFocusTarget = false),
                    shape = shape,
                    color = if (selected) {
                        if (isDark) Color.White.copy(alpha = 0.18f) else colorScheme.primaryContainer
                    } else {
                        surfaceStyle.trayColor
                    },
                    contentColor = if (selected) {
                        if (isDark) Color.White else colorScheme.onPrimaryContainer
                    } else {
                        colorScheme.onSurfaceVariant
                    },
                    border = BorderStroke(
                        width = 0.5.dp,
                        color = if (selected) {
                            if (isDark) Color.White.copy(alpha = 0.28f) else colorScheme.primary.copy(alpha = 0.32f)
                        } else {
                            surfaceStyle.trayBorderColor
                        },
                    ),
                ) {
                    Text(
                        text = stringResource(category.nameResId),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    )
                }
            }
        }
    }
}

/**
 * Apple TV / Spotlight-inspired Metadata results inside the unified frosted search overlay.
 *
 * - In [MetadataEntityFilter.ALL] (default), shows **Works + Characters + People** together
 *   directly on the clean frosted canvas (no heavy wireframe boxes):
 *   - While typing (`isTypingPhase = true`), Works uses a compact horizontal poster rail so
 *     Characters stay visible above the keyboard.
 *   - Once submitted / keyboard closed (`isTypingPhase = false`), the #1 match elevates into a
 *     luminous **Top Hit** Spotlight hero card, followed by the remaining works in an adaptive
 *     poster grid preview (`See all ›`).
 *   - Characters & People adapt gracefully: 1–2 matches render as sleek full-width Spotlight
 *     entity cards (never leaving a giant empty box), while 3+ render as an Apple TV circular
 *     portrait rail.
 * - In [MetadataEntityFilter.WORK] / [MetadataEntityFilter.CHARACTER] / [MetadataEntityFilter.PERSON],
 *   renders a full infinite-scrolling paginated grid reusing page-0 data with zero loading flash.
 */
@Composable
fun UnifiedMetadataResultsContent(
    state: MetadataSearchUiState,
    isTypingPhase: Boolean,
    surfaceStyle: UnifiedSearchSurfaceStyle,
    topPadding: Dp,
    bottomPadding: Dp,
    horizontalPadding: Dp = 12.dp,
    onWorkClick: (TrackingSiteItem) -> Unit,
    onEntityClick: (TrackingEntitySearchResult) -> Unit,
    onSeeAllFilter: (MetadataEntityFilter) -> Unit,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    onSwitchToExtensions: () -> Unit,
    modifier: Modifier = Modifier,
    onRetryLoadMore: () -> Unit = onLoadMore,
    onRetryEntity: (MetadataEntityFilter) -> Unit = { onRetry() },
    onScrollOverlapChanged: (Float) -> Unit = {},
) {
    val activeCount = state.activeItemCount
    val activeError = state.activeEntityError
    val activeLoading = state.activeEntityLoading

    when {
        activeLoading && activeCount == 0 -> {
            LaunchedEffect(Unit) { onScrollOverlapChanged(0f) }
            Box(
                modifier = modifier
                    .fillMaxSize()
                    .padding(top = topPadding, bottom = bottomPadding),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator()
            }
        }

        activeError != null && activeCount == 0 -> {
            LaunchedEffect(Unit) { onScrollOverlapChanged(0f) }
            val context = LocalContext.current
            Box(
                modifier = modifier
                    .fillMaxSize()
                    .padding(
                        start = horizontalPadding,
                        top = topPadding + 12.dp,
                        end = horizontalPadding,
                        bottom = bottomPadding + 16.dp,
                    ),
                contentAlignment = Alignment.TopCenter,
            ) {
                FrostedMessageCard(
                    surfaceStyle = surfaceStyle,
                    icon = {
                        Icon(
                            imageVector = Icons.Outlined.ErrorOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(34.dp),
                        )
                    },
                    title = activeError.getDisplayMessage(context.resources),
                    subtitle = null,
                    primaryLabel = stringResource(R.string.retry),
                    onPrimary = {
                        if (state.entityFilter == MetadataEntityFilter.ALL) {
                            onRetry()
                        } else {
                            onRetryEntity(state.entityFilter)
                        }
                    },
                    secondaryLabel = stringResource(R.string.search_switch_to_extensions),
                    onSecondary = onSwitchToExtensions,
                )
            }
        }

        !activeLoading && activeCount == 0 -> {
            LaunchedEffect(Unit) { onScrollOverlapChanged(0f) }
            val serviceName = stringResource(state.service.titleResId)
            Box(
                modifier = modifier
                    .fillMaxSize()
                    .padding(
                        start = horizontalPadding,
                        top = topPadding + 12.dp,
                        end = horizontalPadding,
                        bottom = bottomPadding + 16.dp,
                    ),
                contentAlignment = Alignment.TopCenter,
            ) {
                FrostedMessageCard(
                    surfaceStyle = surfaceStyle,
                    icon = {
                        Icon(
                            imageVector = Icons.Filled.SearchOff,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(34.dp),
                        )
                    },
                    title = stringResource(R.string.discover_search_empty_title),
                    subtitle = stringResource(R.string.search_metadata_no_matches, serviceName),
                    primaryLabel = stringResource(R.string.search_switch_to_extensions),
                    onPrimary = onSwitchToExtensions,
                    secondaryLabel = null,
                    onSecondary = null,
                )
            }
        }

        state.entityFilter == MetadataEntityFilter.ALL && !state.isFilteredBrowse -> {
            UnifiedMetadataAllSections(
                state = state,
                isTypingPhase = isTypingPhase,
                surfaceStyle = surfaceStyle,
                topPadding = topPadding,
                bottomPadding = bottomPadding,
                horizontalPadding = horizontalPadding,
                onWorkClick = onWorkClick,
                onEntityClick = onEntityClick,
                onSeeAllFilter = onSeeAllFilter,
                onRetryEntity = onRetryEntity,
                onScrollOverlapChanged = onScrollOverlapChanged,
                modifier = modifier,
            )
        }

        else -> {
            UnifiedMetadataDrillDownGrid(
                state = state,
                surfaceStyle = surfaceStyle,
                topPadding = topPadding,
                bottomPadding = bottomPadding,
                horizontalPadding = horizontalPadding,
                onWorkClick = onWorkClick,
                onEntityClick = onEntityClick,
                onLoadMore = onLoadMore,
                onRetryLoadMore = onRetryLoadMore,
                onScrollOverlapChanged = onScrollOverlapChanged,
                modifier = modifier,
            )
        }
    }
}

@Composable
private fun UnifiedMetadataAllSections(
    state: MetadataSearchUiState,
    isTypingPhase: Boolean,
    surfaceStyle: UnifiedSearchSurfaceStyle,
    topPadding: Dp,
    bottomPadding: Dp,
    horizontalPadding: Dp,
    onWorkClick: (TrackingSiteItem) -> Unit,
    onEntityClick: (TrackingEntitySearchResult) -> Unit,
    onSeeAllFilter: (MetadataEntityFilter) -> Unit,
    onRetryEntity: (MetadataEntityFilter) -> Unit,
    onScrollOverlapChanged: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    val isTv = LocalUiPresentationConfig.current.isTv
    val density = LocalDensity.current

    LaunchedEffect(listState, density, onScrollOverlapChanged) {
        val rampPx = with(density) { 48.dp.toPx() }
        snapshotFlow {
            computeScrollOverlapFraction(
                firstVisibleItemIndex = listState.firstVisibleItemIndex,
                firstVisibleItemScrollOffset = listState.firstVisibleItemScrollOffset,
                rampPx = rampPx,
            )
        }
            .distinctUntilChanged()
            .collect(onScrollOverlapChanged)
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val gridColumns = when {
            isTv -> 5
            maxWidth >= 600.dp -> 5
            else -> 3
        }
        val showTopHitHero = !isTypingPhase && state.works.isNotEmpty()
        val topHit = if (showTopHitHero) state.works.firstOrNull() else null
        val remainingWorks = if (showTopHitHero) state.works.drop(1) else state.works
        val previewWorkLimit = gridColumns * 2
        val worksPreview = remember(remainingWorks, previewWorkLimit) {
            remainingWorks.take(previewWorkLimit)
        }

        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = horizontalPadding,
                top = topPadding + 8.dp,
                end = horizontalPadding,
                bottom = bottomPadding + 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            if (topHit != null) {
                item(key = "meta_top_hit", contentType = "meta_top_hit") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        EditorialSectionHeader(
                            title = stringResource(R.string.search_top_hit),
                            count = null,
                            showSeeAll = state.works.size == 1 &&
                                (state.worksHasMore || MetadataEntityFilter.WORK in state.supportedEntityFilters),
                            onSeeAll = { onSeeAllFilter(MetadataEntityFilter.WORK) },
                            surfaceStyle = surfaceStyle,
                        )
                        TopHitSpotlightCard(
                            item = topHit,
                            surfaceStyle = surfaceStyle,
                            fallbackContentType = state.contentType,
                            onClick = { onWorkClick(topHit) },
                        )
                    }
                }
            }

            if (remainingWorks.isNotEmpty()) {
                item(key = "meta_works_section", contentType = "meta_works") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        EditorialSectionHeader(
                            title = if (topHit != null) {
                                stringResource(R.string.search_more_works)
                            } else {
                                stringResource(R.string.entity_graph_type_work)
                            },
                            count = state.works.size,
                            showSeeAll = state.works.size > previewWorkLimit ||
                                state.worksHasMore ||
                                MetadataEntityFilter.WORK in state.supportedEntityFilters,
                            onSeeAll = { onSeeAllFilter(MetadataEntityFilter.WORK) },
                            surfaceStyle = surfaceStyle,
                        )
                        if (isTypingPhase) {
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                items(
                                    items = remainingWorks.take(12),
                                    key = { "work_rail_${it.service.name}_${it.remoteId}" },
                                ) { item ->
                                    Box(modifier = Modifier.width(if (isTv) 150.dp else 108.dp)) {
                                        AppleMetadataWorkCard(
                                            item = item,
                                            surfaceStyle = surfaceStyle,
                                            fallbackContentType = state.contentType,
                                            onClick = { onWorkClick(item) },
                                        )
                                    }
                                }
                            }
                        } else {
                            val rows = remember(worksPreview, gridColumns) {
                                worksPreview.chunked(gridColumns)
                            }
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                rows.forEach { rowItems ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        rowItems.forEach { item ->
                                            Box(modifier = Modifier.weight(1f)) {
                                                AppleMetadataWorkCard(
                                                    item = item,
                                                    surfaceStyle = surfaceStyle,
                                                    fallbackContentType = state.contentType,
                                                    onClick = { onWorkClick(item) },
                                                )
                                            }
                                        }
                                        repeat(gridColumns - rowItems.size) {
                                            Spacer(modifier = Modifier.weight(1f))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (state.works.isEmpty() && state.worksError != null) {
                item(key = "meta_works_error", contentType = "meta_section_error") {
                    PartialSectionErrorCard(
                        sectionLabel = stringResource(R.string.entity_graph_type_work),
                        error = state.worksError,
                        surfaceStyle = surfaceStyle,
                        onRetry = { onRetryEntity(MetadataEntityFilter.WORK) },
                    )
                }
            }

            if (state.characters.isNotEmpty()) {
                item(key = "meta_characters_section", contentType = "meta_people") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (state.works.isNotEmpty()) {
                            HorizontalDivider(thickness = 0.5.dp, color = surfaceStyle.dividerColor)
                        }
                        EditorialSectionHeader(
                            title = stringResource(R.string.entity_graph_type_character),
                            count = state.characters.size,
                            showSeeAll = MetadataEntityFilter.CHARACTER in state.supportedEntityFilters,
                            onSeeAll = { onSeeAllFilter(MetadataEntityFilter.CHARACTER) },
                            surfaceStyle = surfaceStyle,
                        )
                        AdaptiveEntityCollection(
                            entities = state.characters,
                            surfaceStyle = surfaceStyle,
                            onEntityClick = onEntityClick,
                        )
                    }
                }
            } else if (state.charactersError != null) {
                item(key = "meta_characters_error", contentType = "meta_section_error") {
                    PartialSectionErrorCard(
                        sectionLabel = stringResource(R.string.entity_graph_type_character),
                        error = state.charactersError,
                        surfaceStyle = surfaceStyle,
                        onRetry = { onRetryEntity(MetadataEntityFilter.CHARACTER) },
                    )
                }
            }

            if (state.persons.isNotEmpty()) {
                item(key = "meta_persons_section", contentType = "meta_people") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (state.works.isNotEmpty() || state.characters.isNotEmpty()) {
                            HorizontalDivider(thickness = 0.5.dp, color = surfaceStyle.dividerColor)
                        }
                        EditorialSectionHeader(
                            title = stringResource(R.string.entity_graph_type_person),
                            count = state.persons.size,
                            showSeeAll = MetadataEntityFilter.PERSON in state.supportedEntityFilters,
                            onSeeAll = { onSeeAllFilter(MetadataEntityFilter.PERSON) },
                            surfaceStyle = surfaceStyle,
                        )
                        AdaptiveEntityCollection(
                            entities = state.persons,
                            surfaceStyle = surfaceStyle,
                            onEntityClick = onEntityClick,
                        )
                    }
                }
            } else if (state.personsError != null) {
                item(key = "meta_persons_error", contentType = "meta_section_error") {
                    PartialSectionErrorCard(
                        sectionLabel = stringResource(R.string.entity_graph_type_person),
                        error = state.personsError,
                        surfaceStyle = surfaceStyle,
                        onRetry = { onRetryEntity(MetadataEntityFilter.PERSON) },
                    )
                }
            }
        }
    }
}

@Composable
private fun TopHitSpotlightCard(
    item: TrackingSiteItem,
    surfaceStyle: UnifiedSearchSurfaceStyle,
    fallbackContentType: ContentType?,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    val coverShape = RoundedCornerShape(12.dp)
    val cardShape = RoundedCornerShape(20.dp)
    val imageRequest = remember(item.remoteId, item.coverUrl) {
        ImageRequest.Builder(context)
            .data(item.coverUrl)
            .crossfade(true)
            .build()
    }
    val title = remember(item.title, item.primaryTitle) { item.displayTitle() }
    val secondaryTitle = remember(item.secondaryTitle, item.altTitle, item.primaryTitle, item.title) {
        item.displaySecondaryTitle()
    }
    val supportingText = remember(item.status, item.startYear, item.subtitle) {
        item.displayCardMetaText()
    }
    val badgeContentType = remember(item.mediaType, item.subtitle, item.url, fallbackContentType) {
        item.resolveCardContentType() ?: fallbackContentType
    }
    val scoreText = remember(item.score, item.scoreMax) { item.displayScoreText() }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .tvFocusable(shape = cardShape, addFocusTarget = false)
            .clickable(onClick = onClick),
        shape = cardShape,
        color = surfaceStyle.trayColor,
        border = BorderStroke(0.5.dp, surfaceStyle.trayBorderColor),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                modifier = Modifier
                    .width(74.dp)
                    .aspectRatio(0.7f)
                    .clip(coverShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                    .border(0.5.dp, surfaceStyle.coverRimColor, coverShape),
            ) {
                AsyncImage(
                    model = imageRequest,
                    contentDescription = title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize(),
                )
                if (badgeContentType != null) {
                    PosterCornerMediaBadge(
                        contentType = badgeContentType,
                        modifier = Modifier.align(Alignment.BottomEnd),
                    )
                }
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!secondaryTitle.isNullOrBlank()) {
                    Text(
                        text = secondaryTitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (scoreText != null || !supportingText.isNullOrBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (scoreText != null) {
                            val isDark = MaterialTheme.colorScheme.isDarkTheme()
                            val starAccent = if (isDark) Color(0xFFFFD54F) else Color(0xFFB27B00)
                            Surface(
                                shape = CircleShape,
                                color = starAccent.copy(alpha = if (isDark) 0.16f else 0.14f),
                                border = BorderStroke(0.5.dp, starAccent.copy(alpha = if (isDark) 0.32f else 0.36f)),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Star,
                                        contentDescription = null,
                                        tint = starAccent,
                                        modifier = Modifier.size(12.dp),
                                    )
                                    Text(
                                        text = scoreText,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                            }
                        }
                        if (!supportingText.isNullOrBlank()) {
                            Surface(
                                shape = CircleShape,
                                color = surfaceStyle.countPillColor,
                            ) {
                                Text(
                                    text = supportingText,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                }
            }
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun AdaptiveEntityCollection(
    entities: List<TrackingEntitySearchResult>,
    surfaceStyle: UnifiedSearchSurfaceStyle,
    onEntityClick: (TrackingEntitySearchResult) -> Unit,
) {
    if (entities.size <= 2) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            entities.forEach { entity ->
                SpotlightEntityRowCard(
                    entity = entity,
                    surfaceStyle = surfaceStyle,
                    onClick = { onEntityClick(entity) },
                )
            }
        }
    } else {
        CircularPortraitRail(
            entities = entities,
            surfaceStyle = surfaceStyle,
            onEntityClick = onEntityClick,
        )
    }
}

@Composable
private fun SpotlightEntityRowCard(
    entity: TrackingEntitySearchResult,
    surfaceStyle: UnifiedSearchSurfaceStyle,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    val cardShape = RoundedCornerShape(18.dp)
    val imageRequest = remember(entity.remoteId, entity.coverUrl) {
        ImageRequest.Builder(context)
            .data(entity.coverUrl)
            .crossfade(true)
            .build()
    }
    val roleLabel = when (entity.entityType) {
        EntityType.CHARACTER -> stringResource(R.string.entity_graph_type_character)
        EntityType.PERSON -> stringResource(R.string.entity_graph_type_person)
        EntityType.WORK -> stringResource(R.string.entity_graph_type_work)
        EntityType.ORGANIZATION -> stringResource(R.string.entity_graph_type_organization)
    }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .tvFocusable(shape = cardShape, addFocusTarget = false)
            .clickable(onClick = onClick),
        shape = cardShape,
        color = surfaceStyle.trayColor,
        border = BorderStroke(0.5.dp, surfaceStyle.trayBorderColor),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(54.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                    .border(0.75.dp, surfaceStyle.avatarRingColor, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.Person,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                    modifier = Modifier.size(26.dp),
                )
                if (!entity.coverUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = imageRequest,
                        contentDescription = entity.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.matchParentSize(),
                    )
                }
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = entity.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val subtitle = entity.altName?.takeIf { it.isNotBlank() } ?: roleLabel
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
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
}

@Composable
private fun PartialSectionErrorCard(
    sectionLabel: String,
    error: Throwable,
    surfaceStyle: UnifiedSearchSurfaceStyle,
    onRetry: () -> Unit,
) {
    val context = LocalContext.current
    val cardShape = RoundedCornerShape(16.dp)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = cardShape,
        color = surfaceStyle.trayColor,
        border = BorderStroke(0.5.dp, surfaceStyle.trayBorderColor),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.ErrorOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(18.dp),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = stringResource(R.string.search_section_load_failed, sectionLabel),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = error.getDisplayMessage(context.resources),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            TvTextButton(onClick = onRetry) {
                Text(stringResource(R.string.retry))
            }
        }
    }
}

@Composable
private fun UnifiedMetadataDrillDownGrid(
    state: MetadataSearchUiState,
    surfaceStyle: UnifiedSearchSurfaceStyle,
    topPadding: Dp,
    bottomPadding: Dp,
    horizontalPadding: Dp,
    onWorkClick: (TrackingSiteItem) -> Unit,
    onEntityClick: (TrackingEntitySearchResult) -> Unit,
    onLoadMore: () -> Unit,
    onRetryLoadMore: () -> Unit,
    onScrollOverlapChanged: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val isTv = LocalUiPresentationConfig.current.isTv
    val density = LocalDensity.current
    val gridState = rememberLazyGridState()
    val itemCount = state.activeItemCount
    val appendError = state.appendError

    LaunchedEffect(gridState, density, onScrollOverlapChanged) {
        val rampPx = with(density) { 48.dp.toPx() }
        snapshotFlow {
            computeScrollOverlapFraction(
                firstVisibleItemIndex = gridState.firstVisibleItemIndex,
                firstVisibleItemScrollOffset = gridState.firstVisibleItemScrollOffset,
                rampPx = rampPx,
            )
        }
            .distinctUntilChanged()
            .collect(onScrollOverlapChanged)
    }

    LaunchedEffect(
        gridState,
        state.hasMore,
        state.isLoading,
        state.isLoadingMore,
        appendError,
        itemCount,
        state.entityFilter,
    ) {
        if (!state.hasMore || state.isLoading || state.isLoadingMore || appendError != null || itemCount == 0) {
            return@LaunchedEffect
        }
        snapshotFlow {
            val lastVisible = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
            lastVisible >= itemCount - 6
        }
            .distinctUntilChanged()
            .collect { nearEnd ->
                if (nearEnd) onLoadMore()
            }
    }

    val isWorks = state.isFilteredBrowse || state.entityFilter == MetadataEntityFilter.WORK
    val minCellSize = when {
        isTv -> 160.dp
        isWorks -> 108.dp
        else -> 104.dp
    }

    LazyVerticalGrid(
        state = gridState,
        columns = GridCells.Adaptive(minSize = minCellSize),
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = horizontalPadding,
            top = topPadding + 8.dp,
            end = horizontalPadding,
            bottom = bottomPadding + 24.dp,
        ),
        horizontalArrangement = Arrangement.spacedBy(if (isTv) 16.dp else 10.dp),
        verticalArrangement = Arrangement.spacedBy(if (isTv) 18.dp else 14.dp),
    ) {
        if (isWorks) {
            items(
                items = state.works,
                key = { "work_grid_${it.service.name}_${it.remoteId}" },
                contentType = { "metadata_work" },
            ) { item ->
                AppleMetadataWorkCard(
                    item = item,
                    surfaceStyle = surfaceStyle,
                    fallbackContentType = state.contentType,
                    onClick = { onWorkClick(item) },
                )
            }
        } else {
            items(
                items = state.activeEntities,
                key = { "entity_grid_${it.service.name}_${it.entityType.name}_${it.remoteId}" },
                contentType = { "metadata_entity" },
            ) { entity ->
                AppleMetadataEntityGridCard(
                    entity = entity,
                    surfaceStyle = surfaceStyle,
                    onClick = { onEntityClick(entity) },
                )
            }
        }

        if (state.isLoadingMore) {
            item(
                key = "metadata_loading_more",
                span = { GridItemSpan(maxLineSpan) },
                contentType = "metadata_loading_more",
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(26.dp), strokeWidth = 2.5.dp)
                }
            }
        } else if (appendError != null) {
            item(
                key = "metadata_append_error",
                span = { GridItemSpan(maxLineSpan) },
                contentType = "metadata_append_error",
            ) {
                val context = LocalContext.current
                val cardShape = RoundedCornerShape(16.dp)
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    shape = cardShape,
                    color = surfaceStyle.trayColor,
                    border = BorderStroke(0.5.dp, surfaceStyle.trayBorderColor),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.ErrorOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = appendError.getDisplayMessage(context.resources),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        TvTextButton(onClick = onRetryLoadMore) {
                            Text(stringResource(R.string.retry))
                        }
                    }
                }
            }
        }
    }
}

/**
 * Airy Apple TV / App Store editorial section header sitting directly on the frosted backdrop.
 */
@Composable
internal fun EditorialSectionHeader(
    title: String,
    count: Int?,
    showSeeAll: Boolean,
    onSeeAll: () -> Unit,
    surfaceStyle: UnifiedSearchSurfaceStyle,
    modifier: Modifier = Modifier,
    leadingIcon: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            leadingIcon?.invoke()
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (count != null && count > 0) {
                Surface(
                    shape = CircleShape,
                    color = surfaceStyle.countPillColor,
                ) {
                    Text(
                        text = count.toString(),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
            }
        }
        if (showSeeAll) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .tvFocusable(shape = RoundedCornerShape(10.dp), addFocusTarget = false)
                    .clickable(onClick = onSeeAll)
                    .padding(start = 8.dp, top = 4.dp, end = 2.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = stringResource(R.string.search_see_all),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                )
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
private fun CircularPortraitRail(
    entities: List<TrackingEntitySearchResult>,
    surfaceStyle: UnifiedSearchSurfaceStyle,
    onEntityClick: (TrackingEntitySearchResult) -> Unit,
) {
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        items(
            items = entities,
            key = { "${it.service.name}_${it.entityType.name}_${it.remoteId}" },
        ) { entity ->
            AppleCircularEntityItem(
                entity = entity,
                surfaceStyle = surfaceStyle,
                onClick = { onEntityClick(entity) },
            )
        }
    }
}

@Composable
private fun AppleCircularEntityItem(
    entity: TrackingEntitySearchResult,
    surfaceStyle: UnifiedSearchSurfaceStyle,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    val imageRequest = remember(entity.remoteId, entity.coverUrl) {
        ImageRequest.Builder(context)
            .data(entity.coverUrl)
            .crossfade(true)
            .build()
    }
    Column(
        modifier = Modifier
            .width(82.dp)
            .clip(RoundedCornerShape(12.dp))
            .tvFocusable(shape = RoundedCornerShape(12.dp), addFocusTarget = false)
            .clickable(onClick = onClick)
            .padding(vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(72.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                .border(0.75.dp, surfaceStyle.avatarRingColor, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Filled.Person,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                modifier = Modifier.size(30.dp),
            )
            if (!entity.coverUrl.isNullOrBlank()) {
                AsyncImage(
                    model = imageRequest,
                    contentDescription = entity.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize(),
                )
            }
        }
        Text(
            text = entity.name,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 2.dp),
        )
        if (!entity.altName.isNullOrBlank()) {
            Text(
                text = entity.altName,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 2.dp),
            )
        }
    }
}

@Composable
private fun AppleMetadataEntityGridCard(
    entity: TrackingEntitySearchResult,
    surfaceStyle: UnifiedSearchSurfaceStyle,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    val imageRequest = remember(entity.remoteId, entity.coverUrl) {
        ImageRequest.Builder(context)
            .data(entity.coverUrl)
            .crossfade(true)
            .build()
    }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .tvFocusable(shape = RoundedCornerShape(18.dp), addFocusTarget = false)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(18.dp),
        color = surfaceStyle.trayColor,
        border = BorderStroke(0.5.dp, surfaceStyle.trayBorderColor),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(76.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                    .border(0.75.dp, surfaceStyle.avatarRingColor, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.Person,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                    modifier = Modifier.size(32.dp),
                )
                if (!entity.coverUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = imageRequest,
                        contentDescription = entity.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.matchParentSize(),
                    )
                }
            }
            Text(
                text = entity.name,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!entity.altName.isNullOrBlank()) {
                Text(
                    text = entity.altName,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
internal fun AppleMetadataWorkCard(
    item: TrackingSiteItem,
    surfaceStyle: UnifiedSearchSurfaceStyle,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    fallbackContentType: ContentType? = null,
    rankBadge: Int? = null,
) {
    val context = LocalContext.current
    val coverShape = RoundedCornerShape(14.dp)
    val imageRequest = remember(item.remoteId, item.coverUrl) {
        ImageRequest.Builder(context)
            .data(item.coverUrl)
            .crossfade(true)
            .build()
    }
    val scoreText = remember(item.score, item.scoreMax) { item.displayScoreText() }
    val supportingText = remember(item.status, item.startYear, item.subtitle) {
        item.displayCardMetaText()
    }
    val badgeContentType = remember(item.mediaType, item.subtitle, item.url, fallbackContentType) {
        item.resolveCardContentType() ?: fallbackContentType
    }
    val title = remember(item.title, item.primaryTitle) { item.displayTitle() }

    // Clip ONLY the poster box with coverShape — never clip the outer Column, so bottom-left
    // characters are never shaved off by the poster's corner radius.
    Column(
        modifier = modifier
            .fillMaxWidth()
            .tvFocusable(shape = RoundedCornerShape(14.dp), addFocusTarget = false)
            .clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.7f)
                .clip(coverShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                .border(0.5.dp, surfaceStyle.coverRimColor, coverShape),
        ) {
            AsyncImage(
                model = imageRequest,
                contentDescription = title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize(),
            )
            if (rankBadge != null) {
                Surface(
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.66f),
                    contentColor = Color.White,
                    border = BorderStroke(0.5.dp, Color.White.copy(alpha = 0.22f)),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp),
                ) {
                    Text(
                        text = "#$rankBadge",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
            if (scoreText != null) {
                Surface(
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.64f),
                    contentColor = Color.White,
                    border = BorderStroke(0.5.dp, Color.White.copy(alpha = 0.18f)),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Star,
                            contentDescription = null,
                            tint = Color(0xFFFFD54F),
                            modifier = Modifier.size(11.dp),
                        )
                        Text(
                            text = scoreText,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                    }
                }
            }
            if (badgeContentType != null) {
                PosterCornerMediaBadge(
                    contentType = badgeContentType,
                    modifier = Modifier.align(Alignment.BottomEnd),
                )
            }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!supportingText.isNullOrBlank()) {
                Text(
                    text = supportingText,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.82f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * Sleek bottom-right corner triangle on the poster thumbnail displaying the Manga / Novel / Anime
 * media-type icon cleanly without cluttering the text line below the cover.
 */
@Composable
private fun PosterCornerMediaBadge(
    contentType: ContentType,
    modifier: Modifier = Modifier,
) {
    val iconRes = when (contentType) {
        ContentType.NOVEL, ContentType.HENTAI_NOVEL -> R.drawable.ic_content_novel
        ContentType.VIDEO, ContentType.HENTAI_VIDEO -> R.drawable.ic_content_video
        else -> R.drawable.ic_content_manga
    }
    Box(
        modifier = modifier.size(34.dp),
        contentAlignment = Alignment.BottomEnd,
    ) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val isRtl = layoutDirection == LayoutDirection.Rtl
            val triangle = Path().apply {
                if (isRtl) {
                    moveTo(0f, 0f)
                    lineTo(0f, size.height)
                    lineTo(size.width, size.height)
                } else {
                    moveTo(size.width, 0f)
                    lineTo(size.width, size.height)
                    lineTo(0f, size.height)
                }
                close()
            }
            drawPath(
                path = triangle,
                color = Color.Black.copy(alpha = 0.72f),
            )
            drawLine(
                color = Color.White.copy(alpha = 0.24f),
                start = if (isRtl) Offset(0f, 0f) else Offset(0f, size.height),
                end = if (isRtl) Offset(size.width, size.height) else Offset(size.width, 0f),
                strokeWidth = 1.dp.toPx(),
            )
        }
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier
                .padding(end = 4.dp, bottom = 4.dp)
                .size(13.dp),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FrostedMessageCard(
    surfaceStyle: UnifiedSearchSurfaceStyle,
    icon: @Composable () -> Unit,
    title: String,
    subtitle: String?,
    primaryLabel: String?,
    onPrimary: (() -> Unit)?,
    secondaryLabel: String?,
    onSecondary: (() -> Unit)?,
    modifier: Modifier = Modifier,
    tertiaryLabel: String? = null,
    onTertiary: (() -> Unit)? = null,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = surfaceStyle.trayColor,
        border = BorderStroke(0.5.dp, surfaceStyle.trayBorderColor),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            icon()
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
            val hasActions = (primaryLabel != null && onPrimary != null) ||
                (secondaryLabel != null && onSecondary != null) ||
                (tertiaryLabel != null && onTertiary != null)
            if (hasActions) {
                Spacer(Modifier.height(4.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (primaryLabel != null && onPrimary != null) {
                        FilledTonalButton(
                            onClick = onPrimary,
                            modifier = Modifier.tvFocusable(shape = CircleShape, addFocusTarget = false),
                        ) {
                            Text(primaryLabel, maxLines = 1)
                        }
                    }
                    if (secondaryLabel != null && onSecondary != null) {
                        OutlinedButton(
                            onClick = onSecondary,
                            modifier = Modifier.tvFocusable(shape = CircleShape, addFocusTarget = false),
                        ) {
                            Text(secondaryLabel, maxLines = 1)
                        }
                    }
                    if (tertiaryLabel != null && onTertiary != null) {
                        OutlinedButton(
                            onClick = onTertiary,
                            modifier = Modifier.tvFocusable(shape = CircleShape, addFocusTarget = false),
                        ) {
                            Text(tertiaryLabel, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun metadataEntityFilterLabel(filter: MetadataEntityFilter): String = when (filter) {
    MetadataEntityFilter.ALL -> stringResource(R.string.all)
    MetadataEntityFilter.WORK -> stringResource(R.string.entity_graph_type_work)
    MetadataEntityFilter.CHARACTER -> stringResource(R.string.entity_graph_type_character)
    MetadataEntityFilter.PERSON -> stringResource(R.string.entity_graph_type_person)
}
