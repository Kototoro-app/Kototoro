package org.skepsun.kototoro.main.ui.compose

import android.view.View
import androidx.compose.animation.AnimatedVisibilityScope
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.DownloadDone
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.NewReleases
import androidx.compose.material3.Badge
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalToggleButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.rememberAsyncImagePainter
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.nav.AppRouter
import org.skepsun.kototoro.core.ui.compose.EmptyStatePanel
import org.skepsun.kototoro.details.ui.model.DetailsOrigin
import org.skepsun.kototoro.history.ui.HistoryListViewModel
import org.skepsun.kototoro.list.ui.compose.contentListSharedElementKey
import org.skepsun.kototoro.list.ui.model.CollapsibleListHeader
import org.skepsun.kototoro.list.ui.model.ContentListModel
import org.skepsun.kototoro.list.ui.model.ListHeader
import org.skepsun.kototoro.list.ui.model.ListModel
import org.skepsun.kototoro.local.ui.LocalListViewModel
import org.skepsun.kototoro.notes.domain.BookNotesSummary
import org.skepsun.kototoro.notes.ui.NotesViewModel
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.reader.ui.PageSaveHelper
import org.skepsun.kototoro.space.ui.spaceBoundHiltViewModel
import org.skepsun.kototoro.tracker.ui.updates.UpdatesViewModel

internal enum class PureRecordsFilter(val labelRes: Int) {
    ALL(R.string.pure_records_filter_all),
    HISTORY(R.string.pure_records_filter_history),
    BOOKMARKS(R.string.pure_records_filter_bookmarks),
    UPDATES(R.string.pure_records_filter_updates),
    DOWNLOADS(R.string.pure_records_filter_downloads),
}

/**
 * Unified 5-pill Records screen (`记录`) for Kototoro Pure combining History, Bookmarks, Updates,
 * and Local/Downloaded manga. Reuses existing ViewModels and embedded route composables without
 * duplicating business logic.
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
    var selectedFilter by rememberSaveable { mutableStateOf(PureRecordsFilter.ALL) }
    val updatesViewModel = spaceBoundHiltViewModel<UpdatesViewModel>("updated")
    val derivedUpdateGroups by updatesViewModel.derivedGroups.collectAsStateWithLifecycle()
    val unreadUpdateCount = remember(derivedUpdateGroups) {
        derivedUpdateGroups.sumOf { it.totalNewChapters }
    }

    val layoutDirection = LocalLayoutDirection.current
    val childContentPadding = PaddingValues(
        start = contentPadding.calculateStartPadding(layoutDirection),
        end = contentPadding.calculateEndPadding(layoutDirection),
        top = 4.dp,
        bottom = contentPadding.calculateBottomPadding(),
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        PureRecordsFilterPillBar(
            selectedFilter = selectedFilter,
            unreadUpdateCount = unreadUpdateCount,
            onSelectFilter = { selectedFilter = it },
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = contentPadding.calculateStartPadding(layoutDirection),
                    end = contentPadding.calculateEndPadding(layoutDirection),
                    top = contentPadding.calculateTopPadding() + 4.dp,
                    bottom = 6.dp,
                ),
        )

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            when (selectedFilter) {
                PureRecordsFilter.ALL -> PureRecordsAllTimeline(
                    appRouter = appRouter,
                    contentPadding = childContentPadding,
                    updatesViewModel = updatesViewModel,
                    onSelectFilter = { selectedFilter = it },
                    onOpenContent = navigateToDetailsWithContent,
                )

                PureRecordsFilter.HISTORY -> HistoryTopLevelRouteContent(
                    animatedVisibilityScope = animatedVisibilityScope,
                    appRouter = appRouter,
                    rootView = rootView,
                    contentPadding = childContentPadding,
                    onExploreSourceSelectionTopBarChanged = onExploreSourceSelectionTopBarChanged,
                    onContextualMenuActionsChanged = onContextualMenuActionsChanged,
                    navigateToDetailsWithContent = navigateToDetailsWithContent,
                    navigateToDetailsWithOrigin = navigateToDetailsWithOrigin,
                )

                PureRecordsFilter.BOOKMARKS -> BookmarksTopLevelRouteContent(
                    appRouter = appRouter,
                    contentPadding = childContentPadding,
                    pageSaveHelper = pageSaveHelper,
                    onExploreSourceSelectionTopBarChanged = onExploreSourceSelectionTopBarChanged,
                )

                PureRecordsFilter.UPDATES -> UpdatedTopLevelRouteContent(
                    animatedVisibilityScope = animatedVisibilityScope,
                    appRouter = appRouter,
                    contentPadding = childContentPadding,
                    onExploreSourceSelectionTopBarChanged = onExploreSourceSelectionTopBarChanged,
                    navigateToDetailsWithContent = navigateToDetailsWithContent,
                    navigateToDetailsWithOrigin = navigateToDetailsWithOrigin,
                )

                PureRecordsFilter.DOWNLOADS -> LocalTopLevelRouteContent(
                    animatedVisibilityScope = animatedVisibilityScope,
                    appRouter = appRouter,
                    contentPadding = childContentPadding,
                    onExploreSourceSelectionTopBarChanged = onExploreSourceSelectionTopBarChanged,
                    onContextualMenuActionsChanged = onContextualMenuActionsChanged,
                    navigateToDetailsWithContent = navigateToDetailsWithContent,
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
                    checkedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                    checkedContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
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

private data class HistoryDateGroup(
    val headerLabel: String?,
    val items: List<ContentListModel>,
)

private fun groupHistoryForTimeline(models: List<ListModel>, maxItems: Int = 12): List<HistoryDateGroup> {
    val groups = mutableListOf<HistoryDateGroup>()
    var currentLabel: String? = null
    var currentItems = mutableListOf<ContentListModel>()
    var count = 0

    for (model in models) {
        if (count >= maxItems) break
        when (model) {
            is CollapsibleListHeader -> {
                if (currentItems.isNotEmpty()) {
                    groups += HistoryDateGroup(currentLabel, currentItems)
                    currentItems = mutableListOf()
                }
                currentLabel = model.text.toString()
            }
            is ListHeader -> {
                if (currentItems.isNotEmpty()) {
                    groups += HistoryDateGroup(currentLabel, currentItems)
                    currentItems = mutableListOf()
                }
                currentLabel = null
            }
            is ContentListModel -> {
                currentItems += model
                count += 1
            }
            else -> Unit
        }
    }
    if (currentItems.isNotEmpty()) {
        groups += HistoryDateGroup(currentLabel, currentItems)
    }
    return groups
}

@Composable
private fun PureRecordsAllTimeline(
    appRouter: AppRouter,
    contentPadding: PaddingValues,
    updatesViewModel: UpdatesViewModel,
    onSelectFilter: (PureRecordsFilter) -> Unit,
    onOpenContent: (Content, String?) -> Unit,
) {
    val historyViewModel = spaceBoundHiltViewModel<HistoryListViewModel>("history")
    val notesViewModel = spaceBoundHiltViewModel<NotesViewModel>("notes")
    val localViewModel = spaceBoundHiltViewModel<LocalListViewModel>("local")

    val updatesModels by updatesViewModel.content.collectAsStateWithLifecycle()
    val historyModels by historyViewModel.content.collectAsStateWithLifecycle()
    val notesState by notesViewModel.uiState.collectAsStateWithLifecycle()
    val localModels by localViewModel.content.collectAsStateWithLifecycle()

    val updateCards = remember(updatesModels) {
        updatesModels.filterIsInstance<ContentListModel>().take(8)
    }
    val historyGroups = remember(historyModels) {
        groupHistoryForTimeline(historyModels, maxItems = 10)
    }
    val bookmarkSummaries = remember(notesState.summaries) {
        notesState.summaries.take(6)
    }
    val localCards = remember(localModels) {
        localModels.filterIsInstance<ContentListModel>().take(8)
    }

    val isAllEmpty = updateCards.isEmpty() &&
        historyGroups.isEmpty() &&
        bookmarkSummaries.isEmpty() &&
        localCards.isEmpty()

    if (isAllEmpty) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(contentPadding),
            contentAlignment = Alignment.Center,
        ) {
            EmptyStatePanel(
                icon = Icons.Outlined.History,
                title = stringResource(R.string.pure_records_empty_title),
                message = stringResource(R.string.pure_records_empty_subtitle),
                actionLabel = stringResource(R.string.pure_records_open_download_manager),
                onAction = appRouter::openDownloads,
            )
        }
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            top = contentPadding.calculateTopPadding() + 4.dp,
            bottom = contentPadding.calculateBottomPadding() + 24.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (updateCards.isNotEmpty()) {
            item(key = "records_updates_section") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PureRecordsSectionHeader(
                        icon = Icons.Outlined.NewReleases,
                        title = stringResource(R.string.pure_records_section_updates),
                        actionLabel = stringResource(R.string.pure_records_see_all),
                        onAction = { onSelectFilter(PureRecordsFilter.UPDATES) },
                    )
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(updateCards, key = { "upd_${it.id}" }) { item ->
                            PureRecordsCoverCard(
                                title = item.title,
                                coverUrl = item.coverUrl,
                                badgeText = item.counter.takeIf { it > 0 }?.let {
                                    stringResource(R.string.pure_records_new_chapters_count, it)
                                },
                                onClick = {
                                    onOpenContent(
                                        item.toContentWithOverride(),
                                        contentListSharedElementKey(item, "pure_records_upd"),
                                    )
                                },
                            )
                        }
                    }
                }
            }
        }

        if (historyGroups.isNotEmpty()) {
            item(key = "records_history_header") {
                PureRecordsSectionHeader(
                    icon = Icons.Outlined.History,
                    title = stringResource(R.string.pure_records_section_history),
                    actionLabel = stringResource(R.string.pure_records_see_all),
                    onAction = { onSelectFilter(PureRecordsFilter.HISTORY) },
                )
            }
            historyGroups.forEachIndexed { groupIdx, group ->
                if (!group.headerLabel.isNullOrBlank()) {
                    item(key = "records_history_date_${groupIdx}_${group.headerLabel}") {
                        Text(
                            text = group.headerLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                    }
                }
                items(group.items, key = { "hist_${it.id}" }) { item ->
                    PureRecordsTimelineRow(
                        title = item.title,
                        subtitle = item.manga.source.name,
                        coverUrl = item.coverUrl,
                        onClick = {
                            onOpenContent(
                                item.toContentWithOverride(),
                                contentListSharedElementKey(item, "pure_records_hist"),
                            )
                        },
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
            }
        }

        if (bookmarkSummaries.isNotEmpty()) {
            item(key = "records_bookmarks_section") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PureRecordsSectionHeader(
                        icon = Icons.Outlined.BookmarkBorder,
                        title = stringResource(R.string.pure_records_section_bookmarks),
                        actionLabel = stringResource(R.string.pure_records_see_all),
                        onAction = { onSelectFilter(PureRecordsFilter.BOOKMARKS) },
                    )
                    Column(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        bookmarkSummaries.forEach { summary ->
                            PureRecordsBookmarkRow(
                                summary = summary,
                                onClick = {
                                    notesViewModel.selectBook(summary.mangaId)
                                    onSelectFilter(PureRecordsFilter.BOOKMARKS)
                                },
                            )
                        }
                    }
                }
            }
        }

        if (localCards.isNotEmpty()) {
            item(key = "records_downloads_section") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PureRecordsSectionHeader(
                        icon = Icons.Outlined.DownloadDone,
                        title = stringResource(R.string.pure_records_section_downloads),
                        actionLabel = stringResource(R.string.pure_records_open_download_manager),
                        onAction = appRouter::openDownloads,
                    )
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(localCards, key = { "loc_${it.id}" }) { item ->
                            PureRecordsCoverCard(
                                title = item.title,
                                coverUrl = item.coverUrl,
                                badgeText = null,
                                onClick = {
                                    onOpenContent(
                                        item.toContentWithOverride(),
                                        contentListSharedElementKey(item, "pure_records_loc"),
                                    )
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PureRecordsSectionHeader(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    actionLabel: String,
    onAction: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        TextButton(onClick = onAction) {
            Text(text = actionLabel, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun PureRecordsCoverCard(
    title: String,
    coverUrl: String?,
    badgeText: String?,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .width(104.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(144.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        ) {
            if (!coverUrl.isNullOrBlank()) {
                Image(
                    painter = rememberAsyncImagePainter(coverUrl),
                    contentDescription = title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (!badgeText.isNullOrBlank()) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp),
                ) {
                    Text(
                        text = badgeText,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
        }
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PureRecordsTimelineRow(
    title: String,
    subtitle: String,
    coverUrl: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(width = 44.dp, height = 60.dp)
                    .clip(RoundedCornerShape(10.dp))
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
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun PureRecordsBookmarkRow(
    summary: BookNotesSummary,
    onClick: () -> Unit,
) {
    PureRecordsTimelineRow(
        title = summary.title,
        subtitle = stringResource(R.string.pure_records_notes_count, summary.totalCount),
        coverUrl = summary.coverUrl,
        onClick = onClick,
    )
}
