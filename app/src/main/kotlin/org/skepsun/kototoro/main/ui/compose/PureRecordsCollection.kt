package org.skepsun.kototoro.main.ui.compose

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Badge
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.rememberAsyncImagePainter
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.prefs.InterfaceStyle
import org.skepsun.kototoro.core.prefs.ListMode
import org.skepsun.kototoro.core.ui.compose.CompactPosterCardStyle
import org.skepsun.kototoro.core.ui.compose.gridPosterCardStyle
import org.skepsun.kototoro.core.ui.compose.posterGridRowSpacing
import org.skepsun.kototoro.core.ui.theme.LocalInterfaceStyle
import org.skepsun.kototoro.list.ui.compose.ContentCardBottomProgressBar
import org.skepsun.kototoro.list.ui.compose.ContentCardBottomProgressBarHeight
import org.skepsun.kototoro.list.ui.compose.ContentCardPresentation
import org.skepsun.kototoro.list.ui.compose.ContentCompactCard
import org.skepsun.kototoro.list.ui.compose.ContentPosterCard
import org.skepsun.kototoro.list.ui.compose.GridHorizontalPadding
import org.skepsun.kototoro.list.ui.compose.GridSpacing
import org.skepsun.kototoro.list.ui.compose.rememberCoverRimBorderBrush
import org.skepsun.kototoro.list.ui.compose.resolveGridColumnCount
import org.skepsun.kototoro.list.ui.compose.resolveGridPosterCardStyle

/** Columns and cover size of the records grid; the same arithmetic as the other content grids. */
internal data class PureRecordsGridLayout(val columns: Int, val style: CompactPosterCardStyle) {

    companion object {
        fun of(width: Dp, listMode: ListMode, gridScale: Float): PureRecordsGridLayout {
            val available = (width - GridHorizontalPadding * 2).coerceAtLeast(1.dp)
            val base = listMode.gridPosterCardStyle(gridScale)
            val columns = resolveGridColumnCount(available, base.itemWidth, GridSpacing)
            return PureRecordsGridLayout(columns, resolveGridPosterCardStyle(base, available, columns, GridSpacing))
        }
    }
}

/**
 * The records as compact rows ([ListMode.LIST]) or covers (the grid layouts), under the timeline's date headings.
 * Grid rows are separate lazy items, so the page keeps one scroll container for the statistics and the records.
 */
internal fun LazyListScope.pureRecordsCollection(
    groups: List<PureRecordsDualColumnGroup>,
    listMode: ListMode,
    grid: PureRecordsGridLayout,
    showKindBadge: Boolean,
    onItemClick: (PureRecordsTimelineItem) -> Unit,
) {
    groups.forEach { group ->
        val bucket = group.bucket.name
        item(key = "pure_records_heading_$bucket", contentType = "pure_records_heading") {
            PureRecordsDateHeading(group)
        }
        if (listMode.isGrid) {
            itemsIndexed(
                items = group.allItems.chunked(grid.columns),
                key = { index, _ -> "pure_records_grid_${bucket}_$index" },
                contentType = { _, _ -> "pure_records_grid" },
            ) { _, row ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = GridHorizontalPadding)
                        .padding(bottom = posterGridRowSpacing(listMode.hasTitleOverlay)),
                    horizontalArrangement = Arrangement.spacedBy(GridSpacing),
                    verticalAlignment = Alignment.Top,
                ) {
                    row.forEach { item ->
                        PureRecordsPosterCard(
                            item = item,
                            style = grid.style,
                            titleOnCover = listMode.hasTitleOverlay,
                            showKindBadge = showKindBadge,
                            onClick = { onItemClick(item) },
                        )
                    }
                }
            }
        } else {
            items(
                items = group.allItems,
                key = { "pure_records_row_${it.id}" },
                contentType = { "pure_records_row" },
            ) { item ->
                PureRecordsCompactRow(item, showKindBadge, onClick = { onItemClick(item) })
            }
        }
    }
}

@Composable
private fun PureRecordsDateHeading(group: PureRecordsDualColumnGroup) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(top = 6.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(group.bucket.labelRes),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = stringResource(R.string.pure_records_group_items_count, group.allItems.size),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** What happened: new chapters first, then the position, size or source. */
@Composable
private fun rememberRecordDetail(item: PureRecordsTimelineItem): String {
    val subtitle = rememberTimelineSubtitle(item)
    if (item.kind != PureRecordsTimelineKind.UPDATE || item.newChapters <= 0) return subtitle
    return PureRecordsPolicy.subtitleOf(
        stringResource(R.string.pure_records_new_chapters_count, item.newChapters),
        subtitle,
    )
}

@Composable
private fun PureRecordsPosterCard(
    item: PureRecordsTimelineItem,
    style: CompactPosterCardStyle,
    titleOnCover: Boolean,
    showKindBadge: Boolean,
    onClick: () -> Unit,
) {
    ContentPosterCard(
        model = ContentCardPresentation(
            id = item.content.id,
            title = item.content.title,
            supportingText = if (titleOnCover) null else rememberRecordDetail(item),
        ),
        style = style,
        rimBorderBrush = rememberCoverRimBorderBrush(LocalInterfaceStyle.current == InterfaceStyle.IOS),
        onClick = onClick,
        onLongClick = onClick,
        modifier = Modifier.width(style.itemWidth),
        compactOverlay = titleOnCover,
        titleBottomInset = if (titleOnCover && (item.progress ?: 0f) > 0f) ContentCardBottomProgressBarHeight else 0.dp,
        cellContentPadding = PaddingValues(0.dp),
        cover = {
            Image(
                painter = rememberAsyncImagePainter(item.content.coverUrl),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        },
        overlays = {
            if (showKindBadge) {
                Box(Modifier.align(Alignment.TopStart).padding(5.dp)) {
                    PureRecordsTypeBadge(item.kind, showLabel = false)
                }
            }
            if (item.newChapters > 0) {
                Badge(Modifier.align(Alignment.TopEnd).padding(5.dp)) { Text(item.newChapters.toString()) }
            }
        },
        progress = {
            item.progress?.let {
                ContentCardBottomProgressBar(it, Modifier.align(Alignment.BottomCenter))
            }
        },
    )
}

@Composable
private fun PureRecordsCompactRow(
    item: PureRecordsTimelineItem,
    showKindBadge: Boolean,
    onClick: () -> Unit,
) {
    val time = remember(item.timestampMs) { formatTimelineTimestamp(item.timestampMs) }
    ContentCompactCard(
        model = ContentCardPresentation(
            id = item.content.id,
            title = item.content.title,
            subtitle = PureRecordsPolicy.subtitleOf(time, rememberRecordDetail(item)),
        ),
        onClick = onClick,
        onLongClick = onClick,
        titleLeading = { if (showKindBadge) PureRecordsTypeBadge(item.kind, showLabel = false) },
        cover = {
            PureRecordsCoverThumb(
                coverUrl = item.content.coverUrl,
                widthDp = 36,
                heightDp = 50,
                cornerRadiusDp = 8,
            )
        },
    )
}
