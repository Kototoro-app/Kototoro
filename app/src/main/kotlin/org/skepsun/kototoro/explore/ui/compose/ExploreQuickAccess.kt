package org.skepsun.kototoro.explore.ui.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.jsonsource.TVBoxRepositorySelection
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.ui.adaptive.TvTextButton
import org.skepsun.kototoro.core.ui.compose.TvDropdownMenuItem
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
            if (tvBoxRepositorySelection.options.isNotEmpty()) {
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
