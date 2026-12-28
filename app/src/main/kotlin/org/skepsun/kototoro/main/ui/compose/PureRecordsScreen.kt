package org.skepsun.kototoro.main.ui.compose

import android.view.View
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.DownloadDone
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.NewReleases
import androidx.compose.material.icons.rounded.AutoGraph
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.NewReleases
import androidx.compose.material3.Badge
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalToggleButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.rememberAsyncImagePainter
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.nav.AppRouter
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.ListMode
import org.skepsun.kototoro.core.prefs.observeAsState
import org.skepsun.kototoro.core.ui.compose.ScrollToTopEffect
import org.skepsun.kototoro.core.ui.compose.contentCoverSharedKey
import org.skepsun.kototoro.core.ui.compose.rememberLiveSourceTitle
import org.skepsun.kototoro.details.ui.model.DetailsOrigin
import org.skepsun.kototoro.list.ui.ListDisplaySection
import org.skepsun.kototoro.list.ui.compose.SectionDisplayOptionsSheet
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.reader.ui.PageSaveHelper
import org.skepsun.kototoro.reader.ui.ReaderState
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/** Same key as the shell gives the records tab. */
private const val PureRecordsOwnerRoute = "records"

private val PureRecordsDisplayKeys: Array<String> = ListDisplaySection.entries
    .flatMap { AppSettings.listModeKeysOf(it) + AppSettings.gridSizeKeysOf(it) }
    .distinct()
    .toTypedArray()

private val TimeFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
private val ShortDateFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd")

/**
 * iOS `LibraryRecordsView.swift`-aligned Records screen (`记录`) for Kototoro Pure in MD3E 1.5
 * + MaterialKolor HCT Monet (zero blur, 120Hz smooth single full-bleed edge-to-edge LazyColumn).
 *
 * Sections:
 * 1. Adaptive Overview / Reading Stats Summary Card (`7天 / 30天 / 全部` switcher, per-filter metrics,
 *    and interactive daily bar chart that filters the timeline by day on tap)
 * 2. 5-Pill Connected Filter Bar (`全部 / 历史 / 书签 / 更新 / 下载`) with unread badge on `更新`
 * 3. iOS-aligned Dual-Column Timeline (`全部` mode):
 *    - Continuous center vertical axis with `今天 / 昨天 / 更早` date pills and per-lane counts
 *    - Left lane (`历史、书签与下载`): tonal cards right-aligned toward the center axis
 *    - Right lane (`发现更新`): flat update rows left-aligned from the center axis with smart folding
 *      and fanned mini-cover stack when bulk updates exceed the paired lane height
 *    - Single-column leading-axis timeline for individual filters (`历史 / 书签 / 更新 / 下载`) and
 *      accessibility font scales (`>= 1.5x`)
 *
 * The timeline is the page's detailed list. The other layouts of the display options replace it with dated rows
 * or covers, see [pureRecordsCollection].
 */
@Composable
internal fun PureRecordsTopLevelRouteContent(
    animatedVisibilityScope: AnimatedVisibilityScope,
    appRouter: AppRouter,
    rootView: View,
    contentPadding: PaddingValues,
    pageSaveHelper: PageSaveHelper,
    onExploreSourceSelectionTopBarChanged: (TopBarOverrideState?) -> Unit,
    onContextualMenuActionsChanged: (RouteScopedTopBarMenuActions) -> Unit,
    navigateToDetailsWithContent: (Content, String?) -> Unit,
    navigateToDetailsWithOrigin: (DetailsOrigin, String?) -> Unit,
) {
    val viewModel = hiltViewModel<PureRecordsViewModel>()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    val layoutDirection = LocalLayoutDirection.current
    val fontScale = LocalDensity.current.fontScale
    val useDualColumnTimeline = PureRecordsPolicy.shouldUseDualColumnTimeline(
        filter = uiState.selectedFilter,
        fontScale = fontScale,
    )
    var expandedUpdateBuckets by remember(uiState.selectedRange, uiState.selectedFilter) {
        mutableStateOf(emptySet<PureRecordsDateBucket>())
    }

    val context = LocalContext.current
    val settings = remember(context.applicationContext) { AppSettings(context.applicationContext) }
    val displaySection = PureRecordsPolicy.displaySectionOf(uiState.selectedFilter)
    val displayPrefs by settings.observeAsState(*PureRecordsDisplayKeys) {
        ListDisplaySection.entries.associateWith { chosenListModeOf(it) to gridSizeOf(it) }
    }
    val (chosenListMode, gridSize) = displayPrefs.getValue(displaySection)
    val listMode = chosenListMode ?: PureRecordsPolicy.DEFAULT_LIST_MODE
    var showDisplayOptions by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        val action = KototoroTopBarMenuAction(R.string.display_options, R.drawable.ic_grid) {
            showDisplayOptions = true
        }
        onContextualMenuActionsChanged(RouteScopedTopBarMenuActions(PureRecordsOwnerRoute, listOf(action)))
        onDispose {
            onContextualMenuActionsChanged(RouteScopedTopBarMenuActions(PureRecordsOwnerRoute, emptyList()))
        }
    }

    ScrollToTopEffect {
        listState.animateScrollToItem(0)
    }

    val onTimelineItemClick: (PureRecordsTimelineItem) -> Unit = { item ->
        val bookmark = item.bookmark
        if (bookmark != null) {
            appRouter.openReader(
                manga = item.content,
                state = ReaderState(
                    chapterId = bookmark.chapterId,
                    page = bookmark.page,
                    scroll = bookmark.scroll,
                ),
            )
        } else {
            val sharedKey = contentCoverSharedKey(
                sourceName = item.content.source.name,
                url = item.content.coverUrl.orEmpty(),
            )
            navigateToDetailsWithContent(item.content, sharedKey)
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val gridWidth = maxWidth - contentPadding.calculateStartPadding(layoutDirection) -
            contentPadding.calculateEndPadding(layoutDirection)
        val grid = remember(gridWidth, listMode, gridSize) {
            PureRecordsGridLayout.of(gridWidth, listMode, gridSize / 100f)
        }
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
            contentPadding = PaddingValues(
                start = contentPadding.calculateStartPadding(layoutDirection),
                end = contentPadding.calculateEndPadding(layoutDirection),
                top = contentPadding.calculateTopPadding() + 4.dp,
                bottom = contentPadding.calculateBottomPadding() + 28.dp,
            ),
            verticalArrangement = Arrangement.Top,
        ) {
            // 1. Overview & Reading Stats Summary Card
            item(key = "pure_records_stats_card") {
                PureRecordsStatsCard(
                    uiState = uiState,
                    onSelectRange = viewModel::selectRange,
                    onSelectBarDate = viewModel::toggleSelectedDate,
                    onClearSelectedDate = viewModel::clearSelectedDate,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .padding(bottom = 14.dp),
                )
            }

            // 2. 5-Pill Connected Filter Bar
            item(key = "pure_records_filter_bar") {
                PureRecordsFilterPillBar(
                    selectedFilter = uiState.selectedFilter,
                    unreadUpdateCount = uiState.unreadUpdateCount,
                    onSelectFilter = viewModel::selectFilter,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp),
                )
            }

            // Downloads quick entry card (matching iOS LibraryRecordsView.swift downloads filter)
            if (uiState.selectedFilter == PureRecordsFilter.DOWNLOADS) {
                item(key = "pure_records_downloads_queue_entry") {
                    PureRecordsActionEntryCard(
                        title = stringResource(R.string.pure_records_open_download_manager),
                        subtitle = stringResource(R.string.pure_records_download_manager_subtitle),
                        onClick = appRouter::openDownloads,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp)
                            .padding(bottom = 12.dp),
                    )
                }
            }

            // Active date filter chip when a daily bar is selected
            val activeSelectedDate = uiState.selectedDate
            if (activeSelectedDate != null) {
                item(key = "pure_records_selected_day_banner") {
                    PureRecordsSelectedDateBanner(
                        date = activeSelectedDate,
                        onClear = viewModel::clearSelectedDate,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp)
                            .padding(bottom = 10.dp),
                    )
                }
            }

            // 3. iOS Dual-Column Timeline (or Single-Column Axis Timeline / Compact Empty Card)
            if (uiState.dualColumnTimeline.isEmpty() && !uiState.isLoading) {
                item(key = "pure_records_empty_card") {
                    PureRecordsCompactEmptyCard(
                        filter = uiState.selectedFilter,
                        hasAnyRecords = uiState.totalMangaTimelineCount > 0,
                        hasSelectedDate = uiState.selectedDate != null,
                        onShowAll = {
                            viewModel.clearSelectedDate()
                            viewModel.selectFilter(PureRecordsFilter.ALL)
                            viewModel.selectRange(PureRecordsRange.ALL)
                        },
                        onOpenDownloads = appRouter::openDownloads,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                    )
                }
            } else if (listMode != ListMode.DETAILED_LIST) {
                pureRecordsCollection(
                    groups = uiState.dualColumnTimeline,
                    listMode = listMode,
                    grid = grid,
                    showKindBadge = uiState.selectedFilter == PureRecordsFilter.ALL,
                    onItemClick = onTimelineItemClick,
                )
            } else if (useDualColumnTimeline) {
                item(key = "pure_records_dual_lane_headers") {
                    PureRecordsDualColumnLaneHeaders(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp),
                    )
                }

                uiState.dualColumnTimeline.forEachIndexed { index, group ->
                    val isExpanded = group.bucket in expandedUpdateBuckets
                    item(key = "pure_records_dual_group_${group.bucket.name}") {
                        PureRecordsDualColumnDateGroupSection(
                            group = group,
                            isLastGroup = index == uiState.dualColumnTimeline.lastIndex,
                            isUpdatesExpanded = isExpanded,
                            onToggleUpdatesExpanded = {
                                expandedUpdateBuckets = if (isExpanded) {
                                    expandedUpdateBuckets - group.bucket
                                } else {
                                    expandedUpdateBuckets + group.bucket
                                }
                            },
                            onItemClick = onTimelineItemClick,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp),
                        )
                    }
                }
            } else {
                uiState.dualColumnTimeline.forEachIndexed { index, group ->
                    item(key = "pure_records_single_group_${group.bucket.name}") {
                        PureRecordsSingleColumnDateGroupSection(
                            group = group,
                            isLastGroup = index == uiState.dualColumnTimeline.lastIndex,
                            showKindBadge = uiState.selectedFilter == PureRecordsFilter.ALL,
                            onItemClick = onTimelineItemClick,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp),
                        )
                    }
                }
            }
        }
    }

    if (showDisplayOptions) {
        SectionDisplayOptionsSheet(
            section = displaySection,
            defaultListMode = PureRecordsPolicy.DEFAULT_LIST_MODE,
            supportsExtraInfoToggle = false,
            onDismissRequest = { showDisplayOptions = false },
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PureRecordsStatsCard(
    uiState: PureRecordsUiState,
    onSelectRange: (PureRecordsRange) -> Unit,
    onSelectBarDate: (LocalDate) -> Unit,
    onClearSelectedDate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val headerTitleRes = when (uiState.selectedFilter) {
        PureRecordsFilter.ALL -> R.string.pure_records_overview_all
        PureRecordsFilter.HISTORY -> R.string.pure_records_stats_title
        PureRecordsFilter.BOOKMARKS -> R.string.pure_records_overview_bookmarks
        PureRecordsFilter.UPDATES -> R.string.pure_records_overview_updates
        PureRecordsFilter.DOWNLOADS -> R.string.pure_records_overview_downloads
    }

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Header + compact time-range segmented switcher
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoGraph,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = stringResource(headerTitleRes),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                PureRecordsRangeSwitcher(
                    selectedRange = uiState.selectedRange,
                    onSelectRange = onSelectRange,
                )
            }

            // Filter-aware overview metrics aligned with iOS RecordsOverview / ReadingStatsOverview
            when (uiState.selectedFilter) {
                PureRecordsFilter.ALL -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        PureRecordsMetricTile(
                            label = stringResource(R.string.pure_records_metric_reading),
                            value = formatReadingDuration(uiState.totalDurationMs),
                            detail = stringResource(R.string.pure_records_works_count, uiState.readingWorkCount),
                            modifier = Modifier.weight(1.15f),
                        )
                        PureRecordsMetricTile(
                            label = stringResource(R.string.pure_records_metric_updates),
                            value = stringResource(R.string.pure_records_chapters_value, uiState.rangeUpdateChapterCount),
                            detail = stringResource(R.string.pure_records_works_count, uiState.updatedWorkCount),
                            modifier = Modifier.weight(1f),
                        )
                        PureRecordsMetricTile(
                            label = stringResource(R.string.pure_records_metric_downloads),
                            value = stringResource(R.string.pure_records_works_count, uiState.downloadWorkCount),
                            detail = if (uiState.downloadTotalBytes > 0L) {
                                PureRecordsPolicy.formatByteSize(uiState.downloadTotalBytes)
                            } else {
                                stringResource(R.string.pure_records_pages_value, uiState.totalPagesRead)
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                PureRecordsFilter.HISTORY -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        PureRecordsMetricTile(
                            label = stringResource(R.string.pure_records_metric_duration),
                            value = formatReadingDuration(uiState.totalDurationMs),
                            modifier = Modifier.weight(1.25f),
                        )
                        PureRecordsMetricTile(
                            label = stringResource(R.string.pure_records_metric_pages),
                            value = stringResource(R.string.pure_records_pages_value, uiState.totalPagesRead),
                            modifier = Modifier.weight(1f),
                        )
                        PureRecordsMetricTile(
                            label = stringResource(R.string.pure_records_metric_active_days),
                            value = stringResource(R.string.pure_records_days_value, uiState.activeDays),
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                PureRecordsFilter.BOOKMARKS -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        PureRecordsMetricTile(
                            label = stringResource(R.string.pure_records_metric_bookmarks),
                            value = stringResource(R.string.pure_records_positions_value, uiState.bookmarkCount),
                            modifier = Modifier.weight(1f),
                        )
                        PureRecordsMetricTile(
                            label = stringResource(R.string.pure_records_metric_bookmark_works),
                            value = stringResource(R.string.pure_records_works_count, uiState.bookmarkWorkCount),
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                PureRecordsFilter.UPDATES -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        PureRecordsMetricTile(
                            label = stringResource(R.string.pure_records_metric_updated_works),
                            value = stringResource(R.string.pure_records_works_count, uiState.updatedWorkCount),
                            modifier = Modifier.weight(1f),
                        )
                        PureRecordsMetricTile(
                            label = stringResource(R.string.pure_records_metric_new_chapters),
                            value = stringResource(R.string.pure_records_chapters_value, uiState.rangeUpdateChapterCount),
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                PureRecordsFilter.DOWNLOADS -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        PureRecordsMetricTile(
                            label = stringResource(R.string.pure_records_metric_downloaded_works),
                            value = stringResource(R.string.pure_records_works_count, uiState.downloadWorkCount),
                            modifier = Modifier.weight(1f),
                        )
                        PureRecordsMetricTile(
                            label = stringResource(R.string.pure_records_metric_storage_size),
                            value = PureRecordsPolicy.formatByteSize(uiState.downloadTotalBytes),
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            // Daily Activity Bar Chart in MaterialKolor primary / primaryContainer HCT colors
            if (
                uiState.dailyBars.isNotEmpty() &&
                (uiState.selectedFilter == PureRecordsFilter.ALL || uiState.selectedFilter == PureRecordsFilter.HISTORY)
            ) {
                val selectedBar = uiState.selectedDate?.let { date ->
                    uiState.dailyBars.firstOrNull { it.date == date }
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (selectedBar != null) {
                                "${selectedBar.date.format(ShortDateFormatter)} · ${formatReadingDuration(selectedBar.durationMs)}"
                            } else {
                                stringResource(
                                    R.string.pure_records_daily_activity_caption,
                                    uiState.dailyBars.size,
                                )
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (selectedBar != null) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            fontWeight = if (selectedBar != null) FontWeight.SemiBold else FontWeight.Medium,
                        )
                        if (selectedBar != null) {
                            Text(
                                text = stringResource(R.string.pure_records_clear_day_filter),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable(onClick = onClearSelectedDate)
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        } else if (uiState.workCount > 0) {
                            Text(
                                text = stringResource(R.string.pure_records_works_count, uiState.workCount),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    PureRecordsDailyBarChart(
                        bars = uiState.dailyBars,
                        selectedDate = uiState.selectedDate,
                        showWeekdayLabels = uiState.selectedRange == PureRecordsRange.WEEK,
                        onSelectDate = onSelectBarDate,
                    )
                }
            }
        }
    }
}

@Composable
private fun PureRecordsSelectedDateBanner(
    date: LocalDate,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.pure_records_selected_day_filter, date.format(ShortDateFormatter)),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable(onClick = onClear)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.pure_records_clear_day_filter),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.pure_records_clear_day_filter),
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PureRecordsRangeSwitcher(
    selectedRange: PureRecordsRange,
    onSelectRange: (PureRecordsRange) -> Unit,
) {
    val ranges = PureRecordsRange.entries
    Row(
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ranges.forEachIndexed { index, range ->
            val isSelected = range == selectedRange
            val shape = when {
                isSelected -> RoundedCornerShape(12.dp)
                index == 0 -> RoundedCornerShape(
                    topStart = 12.dp,
                    bottomStart = 12.dp,
                    topEnd = 5.dp,
                    bottomEnd = 5.dp,
                )
                index == ranges.lastIndex -> RoundedCornerShape(
                    topStart = 5.dp,
                    bottomStart = 5.dp,
                    topEnd = 12.dp,
                    bottomEnd = 12.dp,
                )
                else -> RoundedCornerShape(5.dp)
            }
            val bg by animateColorAsState(
                targetValue = if (isSelected) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                },
                animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
                label = "records_range_bg",
            )
            val fg by animateColorAsState(
                targetValue = if (isSelected) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
                label = "records_range_fg",
            )
            Surface(
                shape = shape,
                color = bg,
                modifier = Modifier
                    .clip(shape)
                    .semantics {
                        role = Role.RadioButton
                        selected = isSelected
                    }
                    .clickable { onSelectRange(range) },
            ) {
                Text(
                    text = stringResource(range.labelRes),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                    color = fg,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
        }
    }
}

@Composable
private fun PureRecordsMetricTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    detail: String? = null,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!detail.isNullOrBlank()) {
                Text(
                    text = detail,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PureRecordsDailyBarChart(
    bars: List<PureRecordsDailyBar>,
    selectedDate: LocalDate?,
    showWeekdayLabels: Boolean,
    onSelectDate: (LocalDate) -> Unit,
) {
    val locale = Locale.getDefault()
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp),
            horizontalArrangement = Arrangement.spacedBy(if (showWeekdayLabels) 8.dp else 4.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            bars.forEach { bar ->
                val isSelected = selectedDate == bar.date
                val hasActivity = bar.durationMs > 0L
                val targetHeightFraction = if (hasActivity) {
                    (0.18f + bar.fraction * 0.82f).coerceIn(0.18f, 1f)
                } else {
                    0.12f
                }
                val animatedFraction by animateFloatAsState(
                    targetValue = targetHeightFraction,
                    animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
                    label = "records_bar_height",
                )
                val barColor = when {
                    isSelected -> MaterialTheme.colorScheme.primary
                    hasActivity && selectedDate == null -> MaterialTheme.colorScheme.primary
                    hasActivity -> MaterialTheme.colorScheme.primary.copy(alpha = 0.42f)
                    else -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onSelectDate(bar.date) },
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .fillMaxHeight(animatedFraction)
                            .clip(RoundedCornerShape(topStart = 7.dp, topEnd = 7.dp, bottomStart = 4.dp, bottomEnd = 4.dp))
                            .background(barColor),
                    )
                }
            }
        }
        if (showWeekdayLabels) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                bars.forEach { bar ->
                    val label = bar.date.dayOfWeek.getDisplayName(TextStyle.NARROW, locale)
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (selectedDate == bar.date) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        fontWeight = if (selectedDate == bar.date) FontWeight.SemiBold else FontWeight.Normal,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        } else if (bars.size >= 2) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = bars.first().date.format(ShortDateFormatter),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = bars[bars.size / 2].date.format(ShortDateFormatter),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = bars.last().date.format(ShortDateFormatter),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PureRecordsFilterPillBar(
    selectedFilter: PureRecordsFilter,
    unreadUpdateCount: Int,
    onSelectFilter: (PureRecordsFilter) -> Unit,
    modifier: Modifier = Modifier,
) {
    val filters = PureRecordsFilter.entries
    Row(
        modifier = modifier
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        filters.forEachIndexed { index, filter ->
            val checked = selectedFilter == filter
            val shapes = when (index) {
                0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                filters.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
            }
            FilledTonalToggleButton(
                checked = checked,
                onCheckedChange = { if (it) onSelectFilter(filter) },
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
                    text = stringResource(filter.labelRes),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (checked) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                )
                if (filter == PureRecordsFilter.UPDATES && unreadUpdateCount > 0) {
                    Spacer(modifier = Modifier.width(6.dp))
                    Badge(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ) {
                        Text(
                            text = if (unreadUpdateCount > 99) "99+" else unreadUpdateCount.toString(),
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PureRecordsActionEntryCard(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.DownloadDone,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(20.dp),
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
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
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * Dual-column lane header matching iOS `LibraryRecordsView.swift` (`历史、书签与下载` | `发现更新`).
 */
@Composable
private fun PureRecordsDualColumnLaneHeaders(
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .background(MaterialTheme.colorScheme.background)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.pure_records_lane_activity),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(modifier = Modifier.width(20.dp))
        Text(
            text = stringResource(R.string.pure_records_lane_updates),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * Dual-column date bucket matching iOS `LibraryRecordsView.swift`:
 * - Continuous 1dp vertical center axis dividing the reader's activity lane (left) and found
 *   updates lane (right)
 * - Centered opaque date pill (`今天 / 昨天 / 更早`) flanked by each lane's item count
 * - Left lane cards sit on `surfaceContainerLow` right-aligned toward the axis; right lane update
 *   rows stay flat left-aligned from the axis, folding bulk updates past `max(3, leftCount)`
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PureRecordsDualColumnDateGroupSection(
    group: PureRecordsDualColumnGroup,
    isLastGroup: Boolean,
    isUpdatesExpanded: Boolean,
    onToggleUpdatesExpanded: () -> Unit,
    onItemClick: (PureRecordsTimelineItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val axisLineColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f)
    val axisRingColor = MaterialTheme.colorScheme.background
    val foldPlan = remember(group.activityLaneItems.size, group.updatesLaneItems, isUpdatesExpanded) {
        PureRecordsPolicy.resolveUpdateFoldPlan(
            activityCount = group.activityLaneItems.size,
            updates = group.updatesLaneItems,
            isExpanded = isUpdatesExpanded,
        )
    }

    Box(
        modifier = modifier.animateContentSize(
            animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
        ),
    ) {
        // Continuous center vertical timeline axis behind both lanes
        Box(
            modifier = Modifier
                .matchParentSize()
                .padding(bottom = if (isLastGroup) 12.dp else 0.dp),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .width(1.dp)
                    .background(axisLineColor),
            )
        }

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Centered date pill with opaque background so the axis breaks cleanly behind it
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.background)
                    .padding(top = 6.dp, bottom = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (group.activityLaneItems.isNotEmpty()) {
                        stringResource(R.string.pure_records_group_items_count, group.activityLaneItems.size)
                    } else {
                        ""
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Text(
                        text = stringResource(group.bucket.labelRes),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                }
                Text(
                    text = if (group.updatesLaneItems.isNotEmpty()) {
                        stringResource(R.string.pure_records_group_items_count, group.updatesLaneItems.size)
                    } else {
                        ""
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Start,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
            }

            // Two independent lanes flanking the 20dp center corridor (10dp each side)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = if (isLastGroup) 4.dp else 12.dp),
                verticalAlignment = Alignment.Top,
            ) {
                // Left lane: History, Bookmarks, Downloads
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 10.dp),
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    group.activityLaneItems.forEach { item ->
                        PureRecordsLeftLaneActivityCard(
                            item = item,
                            axisRingColor = axisRingColor,
                            onClick = { onItemClick(item) },
                        )
                    }
                }

                // Right lane: Found Updates + smart bulk fold row
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 10.dp),
                    horizontalAlignment = Alignment.Start,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    foldPlan.visibleUpdates.forEach { item ->
                        PureRecordsRightLaneUpdateRow(
                            item = item,
                            axisRingColor = axisRingColor,
                            onClick = { onItemClick(item) },
                        )
                    }
                    if (foldPlan.isFoldable) {
                        PureRecordsFoldedUpdatesToggleRow(
                            foldedUpdates = foldPlan.foldedUpdates,
                            expanded = isUpdatesExpanded,
                            onToggle = onToggleUpdatesExpanded,
                        )
                    }
                }
            }
        }
    }
}

/** Source titles are resolved here so rows recover when an extension loads after the timeline. */
@Composable
internal fun rememberTimelineSubtitle(item: PureRecordsTimelineItem): String {
    val sourceTitle = if (item.showsSource) rememberLiveSourceTitle(item.content.source) else null
    return remember(sourceTitle, item.detail) {
        PureRecordsPolicy.subtitleOf(sourceTitle, item.detail)
    }
}

/**
 * Left-lane card (`历史 / 书签 / 下载`): sits on a tonal rounded surface, text right-aligned toward
 * the center axis, manga cover on the right (nearest the axis), and a colored node dot centered on
 * the vertical timeline axis (`+10.dp` beyond the card's trailing edge).
 */
@Composable
private fun PureRecordsLeftLaneActivityCard(
    item: PureRecordsTimelineItem,
    axisRingColor: Color,
    onClick: () -> Unit,
) {
    val subtitle = rememberTimelineSubtitle(item)
    val dotColor = timelineAxisNodeColor(item.kind)
    val timeLabel = remember(item.timestampMs) {
        formatTimelineTimestamp(item.timestampMs)
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .drawWithContent {
                drawContent()
                val nodeCenter = Offset(
                    x = size.width + 10.dp.toPx(),
                    y = 20.dp.toPx(),
                )
                drawCircle(color = axisRingColor, radius = 5.5.dp.toPx(), center = nodeCenter)
                drawCircle(color = dotColor, radius = 3.5.dp.toPx(), center = nodeCenter)
            },
    ) {
        Surface(
            onClick = onClick,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = item.content.title,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.End,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )

                    when (item.kind) {
                        PureRecordsTimelineKind.BOOKMARK -> {
                            PureRecordsInlineKindMeta(
                                icon = Icons.Rounded.Bookmark,
                                text = subtitle,
                                tint = MaterialTheme.colorScheme.tertiary,
                                alignEnd = true,
                            )
                        }

                        PureRecordsTimelineKind.DOWNLOAD -> {
                            PureRecordsInlineKindMeta(
                                icon = Icons.Rounded.DownloadDone,
                                text = subtitle,
                                tint = MaterialTheme.colorScheme.secondary,
                                alignEnd = true,
                            )
                        }

                        PureRecordsTimelineKind.HISTORY,
                        PureRecordsTimelineKind.UPDATE,
                        -> {
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.End,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (item.progress != null) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    LinearProgressIndicator(
                                        progress = { item.progress },
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(3.dp)
                                            .clip(CircleShape),
                                        color = MaterialTheme.colorScheme.primary,
                                        trackColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                                    )
                                    Text(
                                        text = "${(item.progress * 100f).toInt()}%",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }

                    if (timeLabel.isNotEmpty()) {
                        Text(
                            text = timeLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                            textAlign = TextAlign.End,
                            maxLines = 1,
                        )
                    }
                }

                PureRecordsCoverThumb(
                    coverUrl = item.content.coverUrl,
                    widthDp = 34,
                    heightDp = 50,
                    cornerRadiusDp = 6,
                )
            }
        }
    }
}

/**
 * Right-lane update row (`发现更新`): flat against the background to contrast with the reader's
 * elevated activity cards (matching iOS `LibraryRecordsView.swift`), cover on the left nearest the
 * center axis, unread indicator dot, `+N 新章节` highlight, and a staggered axis node dot at `-10.dp`.
 */
@Composable
private fun PureRecordsRightLaneUpdateRow(
    item: PureRecordsTimelineItem,
    axisRingColor: Color,
    onClick: () -> Unit,
) {
    val subtitle = rememberTimelineSubtitle(item)
    val dotColor = timelineAxisNodeColor(item.kind)
    val timeLabel = remember(item.timestampMs) {
        formatTimelineTimestamp(item.timestampMs)
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .drawWithContent {
                drawContent()
                // Staggered slightly higher than left-lane cards (12dp vs 20dp), matching iOS
                // so simultaneous first nodes on both lanes never visually collide.
                val nodeCenter = Offset(
                    x = -10.dp.toPx(),
                    y = 12.dp.toPx(),
                )
                drawCircle(color = axisRingColor, radius = 5.5.dp.toPx(), center = nodeCenter)
                drawCircle(color = dotColor, radius = 3.5.dp.toPx(), center = nodeCenter)
            },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClick = onClick)
                .padding(horizontal = 4.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalAlignment = Alignment.Top,
        ) {
            PureRecordsCoverThumb(
                coverUrl = item.content.coverUrl,
                widthDp = 34,
                heightDp = 50,
                cornerRadiusDp = 6,
            )

            Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = Alignment.Start,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (item.newChapters > 0) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.error),
                        )
                    }
                    Text(
                        text = item.content.title,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Start,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (item.newChapters > 0) {
                    Text(
                        text = stringResource(R.string.pure_records_new_chapters_count, item.newChapters),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                val metaText = remember(subtitle, timeLabel) {
                    listOf(subtitle, timeLabel).filter { it.isNotBlank() }.joinToString(" · ")
                }
                if (metaText.isNotEmpty()) {
                    Text(
                        text = metaText,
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

/**
 * Fanned mini-cover stack button matching iOS `timeline.updates.fold` when bulk updates fold.
 */
@Composable
private fun PureRecordsFoldedUpdatesToggleRow(
    foldedUpdates: List<PureRecordsTimelineItem>,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    val previewCovers = remember(foldedUpdates) { foldedUpdates.take(3) }
    val borderColor = MaterialTheme.colorScheme.background
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onToggle)
            .padding(horizontal = 4.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!expanded && previewCovers.isNotEmpty()) {
            val stackWidth = 20.dp + (previewCovers.size - 1).coerceAtLeast(0).dp * 8
            Box(
                modifier = Modifier
                    .width(stackWidth)
                    .height(28.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                previewCovers.forEachIndexed { index, item ->
                    Box(
                        modifier = Modifier
                            .offset(x = (index * 8).dp)
                            .zIndex((previewCovers.size - index).toFloat())
                            .size(width = 20.dp, height = 28.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .border(1.dp, borderColor, RoundedCornerShape(4.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                    ) {
                        val coverUrl = item.content.coverUrl
                        if (!coverUrl.isNullOrBlank()) {
                            Image(
                                painter = rememberAsyncImagePainter(coverUrl),
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                }
            }
        }
        Text(
            text = if (expanded) {
                stringResource(R.string.pure_records_collapse_updates)
            } else {
                stringResource(R.string.pure_records_more_updates, foldedUpdates.size)
            },
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Icon(
            imageVector = if (expanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(16.dp),
        )
    }
}

/**
 * Single-column leading-axis timeline used when an individual filter (`历史 / 书签 / 更新 / 下载`)
 * is active or when accessibility font scaling (`>= 1.5x`) is enabled — matching iOS `LibraryRecordsView.swift`.
 */
@Composable
private fun PureRecordsSingleColumnDateGroupSection(
    group: PureRecordsDualColumnGroup,
    isLastGroup: Boolean,
    showKindBadge: Boolean,
    onItemClick: (PureRecordsTimelineItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val axisLineColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f)
    val axisRingColor = MaterialTheme.colorScheme.background

    Box(modifier = modifier) {
        // Leading vertical axis at 10.dp from start
        Box(
            modifier = Modifier
                .matchParentSize()
                .padding(start = 10.dp, bottom = if (isLastGroup) 12.dp else 0.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .width(1.dp)
                    .background(axisLineColor),
            )
        }

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.background)
                    .padding(top = 6.dp, bottom = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Text(
                        text = stringResource(group.bucket.labelRes),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                }
                Text(
                    text = stringResource(R.string.pure_records_group_items_count, group.allItems.size),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 22.dp, bottom = if (isLastGroup) 4.dp else 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                group.allItems.forEach { item ->
                    PureRecordsSingleColumnTimelineCard(
                        item = item,
                        showKindBadge = showKindBadge,
                        axisRingColor = axisRingColor,
                        onClick = { onItemClick(item) },
                    )
                }
            }
        }
    }
}

@Composable
private fun PureRecordsSingleColumnTimelineCard(
    item: PureRecordsTimelineItem,
    showKindBadge: Boolean,
    axisRingColor: Color,
    onClick: () -> Unit,
) {
    val subtitle = rememberTimelineSubtitle(item)
    val dotColor = timelineAxisNodeColor(item.kind)
    val timeLabel = remember(item.timestampMs) {
        formatTimelineTimestamp(item.timestampMs)
    }
    val isUpdate = item.kind == PureRecordsTimelineKind.UPDATE

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .drawWithContent {
                drawContent()
                val nodeCenter = Offset(
                    x = -11.5.dp.toPx(),
                    y = 22.dp.toPx(),
                )
                drawCircle(color = axisRingColor, radius = 5.5.dp.toPx(), center = nodeCenter)
                drawCircle(color = dotColor, radius = 3.5.dp.toPx(), center = nodeCenter)
            },
    ) {
        Surface(
            onClick = onClick,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = if (isUpdate) {
                MaterialTheme.colorScheme.surfaceContainerLowest
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            },
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PureRecordsCoverThumb(
                    coverUrl = item.content.coverUrl,
                    widthDp = 44,
                    heightDp = 62,
                    cornerRadiusDp = 9,
                )

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = item.content.title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (showKindBadge) {
                            PureRecordsTypeBadge(kind = item.kind)
                        }
                    }

                    if (isUpdate && item.newChapters > 0) {
                        Text(
                            text = PureRecordsPolicy.subtitleOf(
                                stringResource(R.string.pure_records_new_chapters_count, item.newChapters),
                                subtitle,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    } else {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (item.kind == PureRecordsTimelineKind.HISTORY && item.progress != null) {
                            LinearProgressIndicator(
                                progress = { item.progress },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(4.dp)
                                    .clip(CircleShape),
                                color = MaterialTheme.colorScheme.primary,
                                trackColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                            )
                        } else {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                        if (timeLabel.isNotEmpty()) {
                            Text(
                                text = timeLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PureRecordsInlineKindMeta(
    icon: ImageVector,
    text: String,
    tint: Color,
    alignEnd: Boolean,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!alignEnd) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(12.dp),
            )
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = tint,
            fontWeight = FontWeight.Medium,
            textAlign = if (alignEnd) TextAlign.End else TextAlign.Start,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (alignEnd) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(12.dp),
            )
        }
    }
}

@Composable
internal fun PureRecordsCoverThumb(
    coverUrl: String?,
    widthDp: Int,
    heightDp: Int,
    cornerRadiusDp: Int,
) {
    Box(
        modifier = Modifier
            .size(width = widthDp.dp, height = heightDp.dp)
            .clip(RoundedCornerShape(cornerRadiusDp.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
    ) {
        if (!coverUrl.isNullOrBlank()) {
            Image(
                painter = rememberAsyncImagePainter(coverUrl),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
private fun timelineAxisNodeColor(kind: PureRecordsTimelineKind): Color = when (kind) {
    PureRecordsTimelineKind.HISTORY -> MaterialTheme.colorScheme.primary
    PureRecordsTimelineKind.BOOKMARK -> MaterialTheme.colorScheme.tertiary
    PureRecordsTimelineKind.DOWNLOAD -> MaterialTheme.colorScheme.secondary
    PureRecordsTimelineKind.UPDATE -> MaterialTheme.colorScheme.error
}

@Composable
internal fun PureRecordsTypeBadge(kind: PureRecordsTimelineKind, showLabel: Boolean = true) {
    val containerColor = when (kind) {
        PureRecordsTimelineKind.HISTORY -> MaterialTheme.colorScheme.primaryContainer
        PureRecordsTimelineKind.BOOKMARK -> MaterialTheme.colorScheme.tertiaryContainer
        PureRecordsTimelineKind.UPDATE -> MaterialTheme.colorScheme.secondaryContainer
        PureRecordsTimelineKind.DOWNLOAD -> MaterialTheme.colorScheme.surfaceContainerHighest
    }
    val contentColor = when (kind) {
        PureRecordsTimelineKind.HISTORY -> MaterialTheme.colorScheme.onPrimaryContainer
        PureRecordsTimelineKind.BOOKMARK -> MaterialTheme.colorScheme.onTertiaryContainer
        PureRecordsTimelineKind.UPDATE -> MaterialTheme.colorScheme.onSecondaryContainer
        PureRecordsTimelineKind.DOWNLOAD -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val icon = when (kind) {
        PureRecordsTimelineKind.HISTORY -> Icons.Rounded.History
        PureRecordsTimelineKind.BOOKMARK -> Icons.Rounded.Bookmark
        PureRecordsTimelineKind.UPDATE -> Icons.Rounded.NewReleases
        PureRecordsTimelineKind.DOWNLOAD -> Icons.Rounded.DownloadDone
    }
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = containerColor,
        contentColor = contentColor,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = if (showLabel) null else stringResource(kind.badgeRes),
                modifier = Modifier.size(12.dp),
            )
            if (showLabel) {
                Text(
                    text = stringResource(kind.badgeRes),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun PureRecordsCompactEmptyCard(
    filter: PureRecordsFilter,
    hasAnyRecords: Boolean,
    hasSelectedDate: Boolean,
    onShowAll: () -> Unit,
    onOpenDownloads: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val icon = when (filter) {
        PureRecordsFilter.ALL,
        PureRecordsFilter.HISTORY,
        -> Icons.Outlined.History
        PureRecordsFilter.BOOKMARKS -> Icons.Outlined.BookmarkBorder
        PureRecordsFilter.UPDATES -> Icons.Outlined.NewReleases
        PureRecordsFilter.DOWNLOADS -> Icons.Outlined.DownloadDone
    }
    val title = when (filter) {
        PureRecordsFilter.ALL -> stringResource(R.string.pure_records_empty_title)
        else -> stringResource(
            R.string.pure_records_empty_filtered_title,
            stringResource(filter.labelRes),
        )
    }
    val subtitle = if ((hasAnyRecords && filter != PureRecordsFilter.ALL) || hasSelectedDate) {
        stringResource(R.string.pure_records_empty_filtered_subtitle)
    } else {
        stringResource(R.string.pure_records_empty_subtitle)
    }

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(22.dp),
                )
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            if (filter == PureRecordsFilter.DOWNLOADS && !hasSelectedDate) {
                Spacer(modifier = Modifier.height(2.dp))
                FilledTonalButton(onClick = onOpenDownloads) {
                    Text(text = stringResource(R.string.pure_records_open_download_manager))
                }
            } else if (hasAnyRecords || hasSelectedDate) {
                Spacer(modifier = Modifier.height(2.dp))
                FilledTonalButton(onClick = onShowAll) {
                    Text(text = stringResource(R.string.pure_records_show_all_action))
                }
            }
        }
    }
}

@Composable
private fun formatReadingDuration(durationMs: Long): String {
    val minutes = (durationMs.coerceAtLeast(0L) / 60_000L).toInt()
    if (durationMs > 0L && minutes == 0) {
        return stringResource(R.string.pure_records_duration_under_minute)
    }
    if (minutes < 60) {
        return stringResource(R.string.pure_records_duration_minutes, minutes)
    }
    val hours = minutes / 60
    val remMinutes = minutes % 60
    return if (remMinutes == 0) {
        stringResource(R.string.pure_records_duration_hours, hours)
    } else {
        stringResource(R.string.pure_records_duration_hours_minutes, hours, remMinutes)
    }
}

internal fun formatTimelineTimestamp(timestampMs: Long): String {
    if (timestampMs <= 0L) return ""
    val zoneId = ZoneId.systemDefault()
    val zoned = Instant.ofEpochMilli(timestampMs).atZone(zoneId)
    val today = LocalDate.now(zoneId)
    return if (zoned.toLocalDate() == today) {
        zoned.format(TimeFormatter)
    } else {
        "${zoned.format(ShortDateFormatter)} ${zoned.format(TimeFormatter)}"
    }
}
