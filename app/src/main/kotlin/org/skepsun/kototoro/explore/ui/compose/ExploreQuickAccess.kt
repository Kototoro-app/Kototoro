package org.skepsun.kototoro.explore.ui.compose

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.jsonsource.TVBoxRepositorySelection
import org.skepsun.kototoro.core.model.getTitle
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.ui.adaptive.TvTextButton
import org.skepsun.kototoro.core.ui.compose.ContentSourceResolvedIcon
import org.skepsun.kototoro.core.ui.compose.TvDropdownMenuItem
import org.skepsun.kototoro.core.ui.edition.LocalUiEditionPolicy
import org.skepsun.kototoro.discover.ui.compose.DiscoverHeroCarousel
import org.skepsun.kototoro.discover.ui.compose.discoverHeroHeight
import org.skepsun.kototoro.explore.domain.browseHeroHasContent
import org.skepsun.kototoro.explore.ui.model.ContentSourceItem
import org.skepsun.kototoro.list.ui.model.ContentListModel
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService

@Composable
internal fun BrowseHeroBlock(
    title: String,
    heroItems: List<ContentListModel>,
    activeService: ScrobblerService?,
    availableServices: List<ScrobblerService>,
    isLoadingOnly: Boolean,
    topContentInset: androidx.compose.ui.unit.Dp,
    settings: AppSettings,
    onSelectService: (ScrobblerService) -> Unit,
    onOpenSchedule: (() -> Unit)? = null,
    onHeroItemClick: (ContentListModel, String) -> Unit,
    sharedElementKeyForItem: (ContentListModel, Int) -> String,
    modifier: Modifier = Modifier,
    logoUrls: Map<Long, String> = emptyMap(),
) {
    if (!browseHeroHasContent(heroItemCount = heroItems.size, isDiscoverLoading = isLoadingOnly)) {
        // Nothing to show and nothing loading: painting a full-height gradient box here leaves the
        // user staring at an empty band above the content.
        return
    }
    if (heroItems.isNotEmpty()) {
        DiscoverHeroCarousel(
            title = title,
            items = heroItems,
            activeService = activeService,
            availableServices = availableServices,
            onSelectService = onSelectService,
            onOpenSchedule = onOpenSchedule,
            onItemClick = { item, _, sharedElementKey -> onHeroItemClick(item, sharedElementKey) },
            topContentInset = topContentInset,
            detachedBottomContent = true,
            settings = settings,
            sharedElementKeyForItem = sharedElementKeyForItem,
            modifier = modifier,
            logoUrls = logoUrls,
        )
    } else {
        val configuration = LocalConfiguration.current
        val isLandscape = configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        Box(
            modifier = modifier
                .fillMaxWidth()
                .height(
                    topContentInset + discoverHeroHeight(
                        isLandscape = isLandscape,
                        detachedBottomContent = true,
                    ),
                )
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            MaterialTheme.colorScheme.surface.copy(alpha = 0.22f),
                            MaterialTheme.colorScheme.surface.copy(alpha = 0.12f),
                            MaterialTheme.colorScheme.background,
                        ),
                    ),
                )
                .padding(top = topContentInset + 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (isLoadingOnly) {
                BrowseHeroSkeleton()
            }
        }
    }
}

internal fun LazyListScope.sourceQuickAccessItems(
    section: SourceChipSection,
    isExpanded: Boolean,
    gridScale: Float,
    selectedSourceIds: Set<Long>,
    startPadding: androidx.compose.ui.unit.Dp,
    endPadding: androidx.compose.ui.unit.Dp,
    topBackgroundOverlap: androidx.compose.ui.unit.Dp,
    tvBoxRepositorySelection: TVBoxRepositorySelection,
    onTvBoxRepositorySelected: (String) -> Unit,
    onToggleExpanded: () -> Unit,
    onManageClick: () -> Unit,
    onSourceClick: (ContentSourceItem) -> Unit,
    onSourceLongClick: (ContentSourceItem) -> Unit,
) {
    item(key = "source_quick_access_header", contentType = "source_quick_access_header") {
        SourceQuickAccessHeader(
            tvBoxRepositorySelection = tvBoxRepositorySelection,
            onTvBoxRepositorySelected = onTvBoxRepositorySelected,
            onManageClick = onManageClick,
            canToggle = section.canToggle,
            hiddenCount = section.hiddenCount,
            isExpanded = isExpanded,
            onToggleExpanded = onToggleExpanded,
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.background)
                .padding(
                    start = startPadding,
                    end = endPadding,
                    top = topBackgroundOverlap,
                    bottom = 4.dp,
                ),
        )
    }
    itemsIndexed(
        items = section.rows,
        key = { _, row -> "source_row_${row.chips.first().source.id}" },
        contentType = { _, _ -> "source_row" },
    ) { index, row ->
        SourceChipRowContent(
            row = row,
            gridScale = gridScale,
            selectedSourceIds = selectedSourceIds,
            onSourceClick = onSourceClick,
            onSourceLongClick = onSourceLongClick,
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.background)
                .padding(start = startPadding, end = endPadding, top = if (index == 0) 0.dp else SourceChipSpacing),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SourceQuickAccessHeader(
    canToggle: Boolean,
    hiddenCount: Int,
    isExpanded: Boolean,
    onToggleExpanded: () -> Unit,
    tvBoxRepositorySelection: TVBoxRepositorySelection,
    onTvBoxRepositorySelected: (String) -> Unit,
    onManageClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.SpaceBetween,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_extension),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = stringResource(R.string.explore_tab_sources),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
        FlowRow(
            horizontalArrangement = Arrangement.End,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            if (!LocalUiEditionPolicy.current.mangaOnly && tvBoxRepositorySelection.options.isNotEmpty()) {
                TVBoxRepositorySelector(
                    selection = tvBoxRepositorySelection,
                    onRepositorySelected = onTvBoxRepositorySelected,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                TvTextButton(
                    onClick = onManageClick,
                    modifier = Modifier.weight(1f, fill = false),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                ) {
                    Text(
                        text = stringResource(R.string.extension_management),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                if (canToggle) {
                    TvTextButton(
                        onClick = onToggleExpanded,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    ) {
                        if (!isExpanded) {
                            Text(
                                text = stringResource(R.string.explore_sources_more_count, hiddenCount),
                                modifier = Modifier.clearAndSetSemantics {},
                            )
                        }
                        Icon(
                            imageVector = if (isExpanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                            contentDescription = if (isExpanded) {
                                stringResource(R.string.show_less)
                            } else {
                                pluralStringResource(R.plurals.explore_sources_show_more, hiddenCount, hiddenCount)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TVBoxRepositorySelector(
    selection: TVBoxRepositorySelection,
    onRepositorySelected: (String) -> Unit,
) {
    var expanded by rememberSaveable(selection.activeId) { mutableStateOf(false) }
    Box {
        TvTextButton(
            onClick = { expanded = true },
            modifier = Modifier.widthIn(max = 200.dp),
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
        ) {
            Text(
                text = stringResource(
                    R.string.tvbox_repository_selector,
                    selection.active?.title.orEmpty(),
                ),
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(
                imageVector = Icons.Filled.KeyboardArrowDown,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            selection.options.forEach { repository ->
                TvDropdownMenuItem(
                    text = {
                        Text(
                            text = repository.title,
                            fontWeight = if (repository.id == selection.activeId) {
                                FontWeight.Bold
                            } else {
                                FontWeight.Normal
                            },
                        )
                    },
                    onClick = {
                        expanded = false
                        onRepositorySelected(repository.id)
                    },
                )
            }
        }
    }
}

internal const val PURE_QUICK_SOURCE_CAPSULE_LIMIT = 8

/**
 * Compact Pure quick manga source capsules row: up to 8 pinned/recent manga sources plus an
 * "All Sources" capsule that expands the full list or opens extension management.
 */
@OptIn(ExperimentalFoundationApi::class)
internal fun LazyListScope.pureQuickSourceCapsuleItems(
    sources: List<ContentSourceItem>,
    selectedSourceIds: Set<Long>,
    startPadding: Dp,
    endPadding: Dp,
    topBackgroundOverlap: Dp,
    maxItems: Int = PURE_QUICK_SOURCE_CAPSULE_LIMIT,
    onAllSourcesClick: () -> Unit,
    onManageClick: () -> Unit,
    onSourceClick: (ContentSourceItem) -> Unit,
    onSourceLongClick: (ContentSourceItem) -> Unit,
) {
    val quickSources = sources
        .sortedByDescending { it.source.isPinned }
        .let { ordered -> if (maxItems == Int.MAX_VALUE) ordered else ordered.take(maxItems) }

    item(key = "pure_quick_sources_capsule_block", contentType = "pure_quick_sources_capsule_block") {
        val context = LocalContext.current
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.background)
                .padding(top = topBackgroundOverlap, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = startPadding, end = endPadding),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.pure_browse_quick_sources_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                TvTextButton(
                    onClick = onManageClick,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                ) {
                    Text(
                        text = stringResource(R.string.extension_management),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }

            LazyRow(
                contentPadding = PaddingValues(start = startPadding, end = endPadding),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                items(quickSources, key = { "pure_cap_${it.id}" }) { item ->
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
                            .clip(CircleShape)
                            .combinedClickable(
                                role = Role.Button,
                                onClick = { onSourceClick(item) },
                                onLongClick = { onSourceLongClick(item) },
                            ),
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 6.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ContentSourceResolvedIcon(
                                source = item.source.mangaSource,
                                modifier = Modifier
                                    .size(22.dp)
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
                            )
                        }
                    }
                }

                item(key = "pure_cap_all_sources") {
                    Surface(
                        onClick = onAllSourcesClick,
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Apps,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = stringResource(R.string.pure_browse_all_sources),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}
