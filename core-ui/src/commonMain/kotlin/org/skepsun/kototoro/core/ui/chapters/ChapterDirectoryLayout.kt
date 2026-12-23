package org.skepsun.kototoro.core.ui.chapters

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first
import org.skepsun.kototoro.core.ui.gestures.mouseDragScroll
import kotlin.math.roundToInt
import org.skepsun.kototoro.core.ui.progress.CircularProgressIndicator

/** Android's chapter directory layout; hosts adapt models, focus, nested scroll and scrollbar rendering. */
@Composable
fun <T> ChapterDirectoryLayout(
    items: List<T>,
    itemKey: (T) -> String,
    isSectionHeader: (T) -> Boolean,
    isGridView: Boolean,
    gridScale: Float,
    modifier: Modifier = Modifier,
    isScrollEnabled: Boolean = true,
    isLoading: Boolean = false,
    emptyMessage: String? = null,
    initialItemIndex: Int? = null,
    locateRequest: Int = 0,
    listState: LazyListState = rememberLazyListState(),
    gridState: LazyGridState = rememberLazyGridState(),
    contentModifier: Modifier = Modifier,
    scrollableModifier: Modifier = Modifier,
    leadingContent: (@Composable () -> Unit)? = null,
    filters: @Composable () -> Unit = {},
    listScrollbar: @Composable BoxScope.() -> Unit = {},
    gridScrollbar: @Composable BoxScope.() -> Unit = {},
    itemContent: @Composable (index: Int, item: T, isGrid: Boolean) -> Unit,
) {
    val positionKeys = remember(items, itemKey) { items.map(itemKey) }
    val leadingCount = if (leadingContent == null) 0 else 1
    val motion = LocalChapterDirectoryMotion.current
    val beltBend = remember { ChapterBeltBend() }
    val beltExtent = remember(isGridView, listState, gridState) {
        { if (isGridView) gridState.beltExtent() else listState.beltExtent() }
    }
    val overscan = if (motion == null) 0.dp else ChapterBeltOverscan
    val density = LocalDensity.current
    val overscanPx = with(density) { overscan.roundToPx() }
    LaunchedEffect(initialItemIndex, positionKeys, isGridView, locateRequest, leadingCount, motion != null) {
        val index = initialItemIndex?.takeIf { it in items.indices } ?: return@LaunchedEffect
        val target = index + leadingCount
        val currentIndex = if (isGridView) gridState.firstVisibleItemIndex else listState.firstVisibleItemIndex
        val currentOffset = if (isGridView) gridState.firstVisibleItemScrollOffset else listState.firstVisibleItemScrollOffset
        if (motion == null && currentIndex == target && currentOffset == 0) return@LaunchedEffect
        // On a belt the located chapter rests below the curved edge, where it is flat and fully legible.
        val offset = if (motion == null || target == 0) 0 else -with(density) { ChapterLocateInset.roundToPx() }
        if (isGridView) gridState.scrollToItem(target, offset) else listState.scrollToItem(target, offset)
    }
    // A loading indicator is laid out as well, but the entrance waits for chapters.
    if (motion != null && items.isNotEmpty()) LaunchedEffect(motion, listState, gridState) {
        snapshotFlow {
            listState.layoutInfo.visibleItemsInfo.isNotEmpty() || gridState.layoutInfo.visibleItemsInfo.isNotEmpty()
        }.first { it }
        motion.hasChapters = true
    }
    val gridCells = remember(gridScale) { ChapterGridCells(gridScale) }
    val measureHeightFractionProvider = LocalChapterDirectoryMeasureHeightFractionProvider.current
    val stagedMeasureModifier = remember(measureHeightFractionProvider) {
        Modifier.layout { measurable, constraints ->
            val fraction = measureHeightFractionProvider().coerceIn(0f, 1f)
            if (fraction <= 0f) {
                layout(constraints.maxWidth, constraints.maxHeight) {}
            } else {
                val targetMaxHeight = if (fraction >= 1f || !constraints.hasBoundedHeight) {
                    constraints.maxHeight
                } else {
                    (constraints.maxHeight * fraction).roundToInt().coerceAtLeast(1)
                }
                val placeable = measurable.measure(
                    constraints.copy(
                        minHeight = constraints.minHeight.coerceAtMost(targetMaxHeight),
                        maxHeight = targetMaxHeight,
                    ),
                )
                layout(placeable.width, constraints.maxHeight) {
                    placeable.place(0, 0)
                }
            }
        }
    }
    val viewportModifier = if (motion == null) stagedMeasureModifier else {
        stagedMeasureModifier.chapterBelt(motion, beltBend, beltExtent)
    }
    Column(modifier.fillMaxSize().testTag("chapter-directory-content")) {
        filters()
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                leadingContent == null && items.isEmpty() && (isLoading || emptyMessage != null) ->
                    ChapterDirectoryEmptyState(isLoading, emptyMessage, Modifier.fillMaxSize())
                isGridView -> Box(Modifier.fillMaxSize().then(contentModifier)) {
                    LazyVerticalGrid(
                        state = gridState,
                        columns = gridCells,
                        contentPadding = PaddingValues(
                            horizontal = ChapterDirectoryGridPadding,
                            vertical = ChapterDirectoryGridPadding + overscan,
                        ),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        userScrollEnabled = isScrollEnabled,
                        modifier = Modifier.fillMaxSize().then(viewportModifier).then(scrollableModifier)
                            .mouseDragScroll(gridState, Orientation.Vertical, enabled = isScrollEnabled)
                            .testTag("chapter-directory-grid"),
                    ) {
                        if (leadingContent != null) {
                            item(
                                key = "chapter-directory-leading",
                                span = { GridItemSpan(maxLineSpan) },
                                contentType = "chapter-directory-leading",
                            ) {
                                leadingContent()
                            }
                        }
                        items(
                            count = items.size,
                            // Sources can repeat chapter ids and group names. Keep positions unambiguous on both hosts.
                            key = { index -> "${positionKeys[index]}_$index" },
                            span = { index -> GridItemSpan(if (isSectionHeader(items[index])) maxLineSpan else 1) },
                            contentType = { index ->
                                if (isSectionHeader(items[index])) "chapter-directory-header" else "chapter-directory-item"
                            },
                        ) { index ->
                            ChapterMotionItem(
                                motion?.let {
                                    Modifier.chapterEntrance(it) { gridState.entranceRow(index + leadingCount, overscanPx) }
                                },
                            ) { itemContent(index, items[index], true) }
                        }
                        if (items.isEmpty() && (isLoading || emptyMessage != null)) {
                            item(
                                key = "chapter-directory-empty",
                                span = { GridItemSpan(maxLineSpan) },
                                contentType = "chapter-directory-empty",
                            ) {
                                ChapterDirectoryEmptyState(isLoading, emptyMessage,
                                    Modifier.fillMaxWidth().heightIn(min = 160.dp))
                            }
                        }
                    }
                    gridScrollbar()
                }
                else -> {
                    LazyColumn(
                        state = listState,
                        contentPadding = PaddingValues(vertical = 16.dp + overscan),
                        userScrollEnabled = isScrollEnabled,
                        modifier = Modifier.fillMaxSize().then(viewportModifier).then(scrollableModifier).then(contentModifier)
                            .mouseDragScroll(listState, Orientation.Vertical, enabled = isScrollEnabled)
                            .testTag("chapter-directory-list"),
                    ) {
                        if (leadingContent != null) {
                            item(key = "chapter-directory-leading", contentType = "chapter-directory-leading") {
                                leadingContent()
                            }
                        }
                        items(
                            count = items.size,
                            key = { index -> "${positionKeys[index]}_$index" },
                            contentType = { index ->
                                if (isSectionHeader(items[index])) "chapter-directory-header" else "chapter-directory-item"
                            },
                        ) { index ->
                            ChapterMotionItem(
                                motion?.let {
                                    Modifier.chapterEntrance(it) { listState.entranceRow(index + leadingCount, overscanPx) }
                                },
                            ) { itemContent(index, items[index], false) }
                        }
                        if (items.isEmpty() && (isLoading || emptyMessage != null)) {
                            item(key = "chapter-directory-empty", contentType = "chapter-directory-empty") {
                                ChapterDirectoryEmptyState(isLoading, emptyMessage,
                                    Modifier.fillMaxWidth().heightIn(min = 160.dp))
                            }
                        }
                    }
                    listScrollbar()
                }
            }
        }
    }
}

@Composable
private fun ChapterMotionItem(motionModifier: Modifier?, content: @Composable () -> Unit) {
    if (motionModifier == null) content() else Box(motionModifier, propagateMinConstraints = true) { content() }
}

/** Empty results keep a stacked details header reachable instead of replacing the entire page. */
@Composable
private fun ChapterDirectoryEmptyState(isLoading: Boolean, message: String?, modifier: Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        if (isLoading) CircularProgressIndicator()
        else if (message != null) Text(message, style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
            modifier = Modifier.padding(16.dp))
    }
}

/**
 * Columns of the chapter grid for [width]: a card is about 80dp at 100%. The top of [ChapterGridSizeRange] reaches one
 * card per row on a phone, for chapters shown as their first page.
 */
fun chapterGridColumns(width: Dp, gridScale: Float): Int {
    val targetWidth = (gridScale * 80).dp.coerceIn(48.dp, 320.dp)
    return (width / targetWidth).roundToInt().coerceAtLeast(1)
}

/**
 * Optional fraction of available height to measure the chapter list/grid viewport with, read
 * during layout so hosts can progressively stage first-open item composition across invisible
 * pre-reveal frames without recomposing or shrinking the visible panel.
 */
val LocalChapterDirectoryMeasureHeightFractionProvider = staticCompositionLocalOf<() -> Float> { { 1f } }

private val ChapterDirectoryGridPadding = 16.dp

internal class ChapterGridCells(private val gridScale: Float) : GridCells {
    override fun Density.calculateCrossAxisCellSizes(availableSize: Int, spacing: Int): List<Int> {
        val fullWidth = availableSize.toDp() + ChapterDirectoryGridPadding * 2
        val columns = chapterGridColumns(fullWidth, gridScale)
        val gridSizeWithoutSpacing = (availableSize - spacing * (columns - 1)).coerceAtLeast(0)
        val slotSize = gridSizeWithoutSpacing / columns
        val remainingPixels = gridSizeWithoutSpacing % columns
        return List(columns) { index ->
            slotSize + if (index < remainingPixels) 1 else 0
        }
    }

    override fun equals(other: Any?): Boolean = other is ChapterGridCells && gridScale == other.gridScale
    override fun hashCode(): Int = gridScale.hashCode()
}

/** Chapter grid size in percent; wider than the page-preview grid so page thumbnails can go one or two per row. */
val ChapterGridSizeRange: IntRange = 50..400
