package org.skepsun.kototoro.main.ui.compose

import android.view.View
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.NewReleases
import androidx.compose.material3.Badge
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalToggleButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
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
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.rememberAsyncImagePainter
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.nav.AppRouter
import org.skepsun.kototoro.core.ui.compose.ScrollToTopEffect
import org.skepsun.kototoro.core.ui.compose.contentCoverSharedKey
import org.skepsun.kototoro.details.ui.model.DetailsOrigin
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.reader.ui.PageSaveHelper
import org.skepsun.kototoro.reader.ui.ReaderState
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

private val TimeFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
private val ShortDateFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd")

/**
 * iOS `LibraryRecordsView.swift`-aligned Records screen (`记录`) for Kototoro Pure in MD3E 1.5
 * + MaterialKolor HCT Monet (zero blur, single full-bleed edge-to-edge scrolling LazyColumn).
 *
 * Sections:
 * 1. Compact Reading Stats Summary Card (`7天 / 30天 / 全部` switcher, real metrics & daily bar chart)
 * 2. 5-Pill Connected Filter Bar (`全部 / 历史 / 书签 / 更新 / 下载`) with unread badge on `更新`
 * 3. Unified Chronological Manga Timeline grouped by `今天 / 昨天 / 更早` in MD3E group cards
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
    var selectedBarDate by remember(uiState.selectedRange) { mutableStateOf<LocalDate?>(null) }

    ScrollToTopEffect {
        listState.animateScrollToItem(0)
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
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // 1. Compact Reading Stats Summary Card
        item(key = "pure_records_stats_card") {
            PureRecordsStatsCard(
                uiState = uiState,
                selectedBarDate = selectedBarDate,
                onSelectRange = { range ->
                    selectedBarDate = null
                    viewModel.selectRange(range)
                },
                onSelectBarDate = { date ->
                    selectedBarDate = if (selectedBarDate == date) null else date
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
            )
        }

        // 2. 5-Pill Connected Filter Bar
        item(key = "pure_records_filter_bar") {
            PureRecordsFilterPillBar(
                selectedFilter = uiState.selectedFilter,
                unreadUpdateCount = uiState.unreadUpdateCount,
                onSelectFilter = viewModel::selectFilter,
                modifier = Modifier.fillMaxWidth(),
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
                        .padding(horizontal = 16.dp),
                )
            }
        }

        // 3. Unified Chronological Manga Timeline or Compact Empty Card
        if (uiState.groupedTimeline.isEmpty() && !uiState.isLoading) {
            item(key = "pure_records_empty_card") {
                PureRecordsCompactEmptyCard(
                    filter = uiState.selectedFilter,
                    hasAnyRecords = uiState.totalMangaTimelineCount > 0,
                    onShowAll = {
                        viewModel.selectFilter(PureRecordsFilter.ALL)
                        viewModel.selectRange(PureRecordsRange.ALL)
                    },
                    onOpenDownloads = appRouter::openDownloads,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                )
            }
        } else {
            uiState.groupedTimeline.forEach { group ->
                item(key = "pure_records_group_${group.bucket.name}") {
                    PureRecordsDateGroupSection(
                        group = group,
                        onItemClick = { item ->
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
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PureRecordsStatsCard(
    uiState: PureRecordsUiState,
    selectedBarDate: LocalDate?,
    onSelectRange: (PureRecordsRange) -> Unit,
    onSelectBarDate: (LocalDate) -> Unit,
    modifier: Modifier = Modifier,
) {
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
                        text = stringResource(R.string.pure_records_stats_title),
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

            // 3 concise summary metrics (duration / pages read / active days)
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

            // Daily Activity Bar Chart in MaterialKolor primary / primaryContainer HCT colors
            if (uiState.dailyBars.isNotEmpty()) {
                val selectedBar = selectedBarDate?.let { date ->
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
                        if (uiState.workCount > 0) {
                            Text(
                                text = stringResource(R.string.pure_records_works_count, uiState.workCount),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    PureRecordsDailyBarChart(
                        bars = uiState.dailyBars,
                        selectedDate = selectedBarDate,
                        showWeekdayLabels = uiState.selectedRange == PureRecordsRange.WEEK,
                        onSelectDate = onSelectBarDate,
                    )
                }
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
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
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
                .height(60.dp),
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

@Composable
private fun PureRecordsDateGroupSection(
    group: PureRecordsDateGroup,
    onItemClick: (PureRecordsTimelineItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(group.bucket.labelRes),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = stringResource(R.string.pure_records_group_items_count, group.items.size),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                group.items.forEachIndexed { index, item ->
                    PureRecordsTimelineRow(
                        item = item,
                        onClick = { onItemClick(item) },
                    )
                    if (index < group.items.lastIndex) {
                        HorizontalDivider(
                            modifier = Modifier.padding(start = 74.dp, end = 16.dp),
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PureRecordsTimelineRow(
    item: PureRecordsTimelineItem,
    onClick: () -> Unit,
) {
    val timeLabel = remember(item.timestampMs) {
        formatTimelineTimestamp(item.timestampMs)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(width = 48.dp, height = 64.dp)
                .clip(RoundedCornerShape(11.dp))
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
                PureRecordsTypeBadge(kind = item.kind)
            }

            if (item.kind == PureRecordsTimelineKind.UPDATE && item.newChapters > 0) {
                Text(
                    text = stringResource(R.string.pure_records_new_chapters_count, item.newChapters) +
                        " · " + item.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                Text(
                    text = item.subtitle,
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

@Composable
private fun PureRecordsTypeBadge(kind: PureRecordsTimelineKind) {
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
                contentDescription = null,
                modifier = Modifier.size(12.dp),
            )
            Text(
                text = stringResource(kind.badgeRes),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun PureRecordsCompactEmptyCard(
    filter: PureRecordsFilter,
    hasAnyRecords: Boolean,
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
    val subtitle = if (hasAnyRecords && filter != PureRecordsFilter.ALL) {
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
            if (filter == PureRecordsFilter.DOWNLOADS) {
                Spacer(modifier = Modifier.height(2.dp))
                FilledTonalButton(onClick = onOpenDownloads) {
                    Text(text = stringResource(R.string.pure_records_open_download_manager))
                }
            } else if (hasAnyRecords) {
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

private fun formatTimelineTimestamp(timestampMs: Long): String {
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
