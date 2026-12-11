package org.skepsun.kototoro.explore.ui.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.model.ContentSourceAvailability
import org.skepsun.kototoro.core.model.getTitle
import org.skepsun.kototoro.core.prefs.ListMode
import org.skepsun.kototoro.core.ui.adaptive.LocalUiPresentationConfig
import org.skepsun.kototoro.core.ui.adaptive.tvFocusable
import org.skepsun.kototoro.core.ui.compose.ContentSourceResolvedIcon
import org.skepsun.kototoro.explore.ui.model.ContentSourceItem

/** Collapsed height of the explore source chips; the issue (#908) asks for a compact two-row default. */
internal const val SOURCE_CHIPS_COLLAPSED_LINES = 2

internal data class SourceChipSlot(val line: Int, val x: Int)

internal data class SourceChipFlowPlan(
    /** Positions of the first `chips.size` sources, in order. */
    val chips: List<SourceChipSlot>,
    /** Where the trailing toggle chip goes (`+N` or "show less"), or null when there is none. */
    val toggle: SourceChipSlot?,
    /** Sources left out of [chips]; equals N in the `+N` chip. */
    val hiddenCount: Int,
) {
    val isOverflowing: Boolean get() = hiddenCount > 0
}

/**
 * Line breaking for the source chips. Each chip goes after the previous one on the same line when it fits and on a new
 * line otherwise; [startsGroup] forces a new line (a language group header sits above it). When the chips need more
 * than [maxLines] lines, as many leading chips are kept as still leave room for the `+N` toggle on the last kept line,
 * so N counts both the chips past the limit and the ones dropped to make room for the toggle.
 *
 * [chipWidth] is asked for chips in order and only as far as needed, so a collapsed flow measures only the chips it
 * can show plus one. [expandToggleWidth] gives the `+N` chip width for a hidden count (its digits change the width);
 * [collapseToggleWidth], when set, is appended after a flow that shows everything.
 */
internal fun planSourceChipFlow(
    count: Int,
    chipWidth: (Int) -> Int,
    startsGroup: (Int) -> Boolean,
    maxWidth: Int,
    spacing: Int,
    maxLines: Int,
    expandToggleWidth: (hidden: Int) -> Int,
    collapseToggleWidth: Int?,
): SourceChipFlowPlan {
    require(maxLines >= 1)
    val slots = ArrayList<SourceChipSlot>()
    val ends = ArrayList<Int>()
    var line = -1
    var x = 0
    var fitting = count
    for (i in 0 until count) {
        val width = chipWidth(i).coerceAtMost(maxWidth)
        val newLine = line < 0 || startsGroup(i) || x + spacing + width > maxWidth
        val nextLine = if (newLine) line + 1 else line
        if (nextLine >= maxLines) {
            fitting = i
            break
        }
        val start = if (newLine) 0 else x + spacing
        line = nextLine
        slots += SourceChipSlot(line, start)
        x = start + width
        ends += x
    }
    if (fitting == count) {
        val toggle = collapseToggleWidth?.let { width -> slotAfter(slots, ends, width, maxWidth, spacing) }
        return SourceChipFlowPlan(slots, toggle, hiddenCount = 0)
    }
    var kept = fitting
    while (kept > 0) {
        val toggle = slotAfter(
            slots.subList(0, kept),
            ends.subList(0, kept),
            expandToggleWidth(count - kept).coerceAtMost(maxWidth),
            maxWidth,
            spacing,
        )
        if (toggle.line < maxLines) {
            return SourceChipFlowPlan(slots.subList(0, kept).toList(), toggle, hiddenCount = count - kept)
        }
        kept--
    }
    return SourceChipFlowPlan(emptyList(), SourceChipSlot(0, 0), hiddenCount = count)
}

private fun slotAfter(
    slots: List<SourceChipSlot>,
    ends: List<Int>,
    width: Int,
    maxWidth: Int,
    spacing: Int,
): SourceChipSlot {
    val last = slots.lastOrNull() ?: return SourceChipSlot(0, 0)
    val end = ends.last()
    return if (end + spacing + width <= maxWidth) {
        SourceChipSlot(last.line, end + spacing)
    } else {
        SourceChipSlot(last.line + 1, 0)
    }
}

internal data class SourceChipEntry(
    val source: ContentSourceItem,
    val title: String,
    val width: Dp,
    val showEmptyBadge: Boolean,
    val showPin: Boolean,
)

internal data class SourceChipRow(
    val heading: String?,
    val chips: List<SourceChipEntry>,
    val toggleText: String?,
    val toggleWidth: Dp,
    val hiddenCount: Int,
)

internal val SourceChipSpacing = 8.dp
private val SourceChipIconSize = 24.dp
private val SourceChipContentSpacing = 6.dp
private val SourceChipStartPadding = 4.dp
private val SourceChipEndPadding = 12.dp
private val SourceChipPinSize = 12.dp
private val SourceChipBadgePadding = 4.dp
private val SourceChipTogglePadding = 12.dp

@Composable
internal fun rememberSourceChipRows(
    groups: List<SourceQuickAccessGroup>,
    availableWidth: Dp,
    isExpanded: Boolean,
    listMode: ListMode,
    gridScale: Float,
    collapsedLines: Int = SOURCE_CHIPS_COLLAPSED_LINES,
): List<SourceChipRow> {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val style = sourceChipTitleStyle(gridScale)
    val toggleStyle = sourceChipToggleStyle()
    val badgeStyle = MaterialTheme.typography.labelSmall
    val emptyBadge = stringResource(R.string.source_empty_badge_short)
    val showLess = stringResource(R.string.show_less)

    return remember(
        groups, availableWidth, isExpanded, listMode, collapsedLines, context, configuration, density,
        measurer, style, toggleStyle, badgeStyle, emptyBadge, showLess,
    ) {
        if (groups.isEmpty() || availableWidth <= 0.dp) return@remember emptyList()
        with(density) {
            val maxWidth = availableWidth.roundToPx()
            val chipLimit = if (listMode.isGrid) {
                (200.dp * fontScale.coerceIn(1f, 1.6f)).roundToPx().coerceAtMost(maxWidth)
            } else {
                maxWidth
            }
            val sources = groups.flatMap { it.sources }
            val groupStarts = buildMap {
                var index = 0
                for (group in groups) {
                    if (group.sources.isEmpty()) continue
                    put(index, group.title)
                    index += group.sources.size
                }
            }
            val entries = HashMap<Int, SourceChipEntry>()
            val spacing = SourceChipSpacing.roundToPx()
            val contentSpacing = SourceChipContentSpacing.roundToPx()
            val baseWidth = SourceChipStartPadding.roundToPx() + SourceChipEndPadding.roundToPx() +
                SourceChipIconSize.roundToPx() + contentSpacing
            val badgeWidth = measurer.measure(emptyBadge, style = badgeStyle, maxLines = 1, softWrap = false)
                .size.width + 2 * SourceChipBadgePadding.roundToPx() + contentSpacing
            val pinWidth = SourceChipPinSize.roundToPx() + contentSpacing

            fun entry(index: Int) = entries.getOrPut(index) {
                val source = sources[index]
                val title = source.source.mangaSource.getTitle(context)
                val titleWidth = if (listMode.isGrid) {
                    measurer.measure(title, style = style, maxLines = 1, softWrap = false).size.width
                } else {
                    maxWidth
                }
                // Leave room for the name when the width is tight. The full status stays in the semantics.
                val hasBadgeRoom = baseWidth + badgeWidth + 32.dp.roundToPx() <= chipLimit
                val showEmptyBadge = source.source.availability == ContentSourceAvailability.EMPTY && hasBadgeRoom
                val used = baseWidth + if (showEmptyBadge) badgeWidth else 0
                val showPin = source.source.isPinned && used + pinWidth + 32.dp.roundToPx() <= chipLimit
                val width = if (listMode.isGrid) {
                    (used + titleWidth + if (showPin) pinWidth else 0)
                        .coerceIn(48.dp.roundToPx().coerceAtMost(chipLimit), chipLimit)
                } else {
                    maxWidth
                }
                SourceChipEntry(source, title, width.toDp(), showEmptyBadge, showPin)
            }

            fun moreText(hidden: Int) = context.getString(R.string.explore_sources_more_count, hidden)
            fun toggleWidth(text: String): Int {
                val textWidth = measurer.measure(text, style = toggleStyle, maxLines = 1, softWrap = false).size.width
                return (textWidth + 2 * SourceChipTogglePadding.roundToPx())
                    .coerceAtLeast(48.dp.roundToPx()).coerceAtMost(maxWidth)
            }

            val plan = planSourceChipFlow(
                count = sources.size,
                chipWidth = { entry(it).width.roundToPx() },
                startsGroup = { it > 0 && it in groupStarts },
                maxWidth = maxWidth,
                spacing = spacing,
                maxLines = if (isExpanded) Int.MAX_VALUE else collapsedLines,
                expandToggleWidth = { toggleWidth(moreText(it)) },
                collapseToggleWidth = if (isExpanded) toggleWidth(showLess) else null,
            )
            val showCollapse = isExpanded &&
                (plan.chips.lastOrNull()?.line ?: -1) >= collapsedLines
            val toggle = plan.toggle.takeIf { plan.isOverflowing || showCollapse }
            val lastLine = maxOf(plan.chips.lastOrNull()?.line ?: -1, toggle?.line ?: -1)
            var index = 0
            List(lastLine + 1) { line ->
                val heading = groupStarts[index]
                val first = index
                while (index < plan.chips.size && plan.chips[index].line == line) index++
                val text = when {
                    toggle?.line != line -> null
                    plan.isOverflowing -> moreText(plan.hiddenCount)
                    else -> showLess
                }
                SourceChipRow(
                    heading = heading.takeIf { index > first },
                    chips = (first until index).map(::entry),
                    toggleText = text,
                    toggleWidth = text?.let { toggleWidth(it).toDp() } ?: 0.dp,
                    hiddenCount = plan.hiddenCount,
                )
            }
        }
    }
}

@Composable
internal fun SourceChipRowContent(
    row: SourceChipRow,
    gridScale: Float,
    selectedSourceIds: Set<Long>,
    onToggleExpanded: () -> Unit,
    onSourceClick: (ContentSourceItem) -> Unit,
    onSourceLongClick: (ContentSourceItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        row.heading?.let { title ->
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 2.dp, top = 4.dp, bottom = 6.dp)
                    .semantics { heading() },
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(SourceChipSpacing),
            verticalAlignment = Alignment.CenterVertically,
            modifier = if (LocalUiPresentationConfig.current.isTv) Modifier.focusGroup() else Modifier,
        ) {
            val titleStyle = sourceChipTitleStyle(gridScale)
            for (entry in row.chips) {
                key(entry.source.id) {
                    SourceChip(
                        entry = entry,
                        titleStyle = titleStyle,
                        isSelected = entry.source.id in selectedSourceIds,
                        selectionActive = selectedSourceIds.isNotEmpty(),
                        onClick = { onSourceClick(entry.source) },
                        onLongClick = { onSourceLongClick(entry.source) },
                    )
                }
            }
            row.toggleText?.let { text ->
                SourceChipToggle(
                    text = text,
                    description = if (row.hiddenCount > 0) {
                        pluralStringResource(R.plurals.explore_sources_show_more, row.hiddenCount, row.hiddenCount)
                    } else {
                        text
                    },
                    width = row.toggleWidth,
                    onClick = onToggleExpanded,
                )
            }
        }
    }
}

@Composable
private fun sourceChipTitleStyle(gridScale: Float) = MaterialTheme.typography.labelLarge.copy(
    fontSize = resolveSourceQuickAccessTitleTextSize(gridScale),
    fontWeight = FontWeight.Medium,
)

@Composable
private fun sourceChipToggleStyle() = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)

@Composable
private fun chipMinHeight() = if (LocalUiPresentationConfig.current.isTv) 48.dp else 40.dp

@Composable
private fun SourceChip(
    entry: SourceChipEntry,
    titleStyle: TextStyle,
    isSelected: Boolean,
    selectionActive: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val source = entry.source.source
    val actualSource = source.mangaSource
    // The plate only frames the letter/glyph stand-in; the source's own artwork is shown without a second frame.
    var showsArtwork by remember(actualSource.name) { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val empty = if (source.availability == ContentSourceAvailability.EMPTY) {
        stringResource(R.string.source_empty_badge_short)
    } else {
        null
    }
    val pinned = if (source.isPinned) stringResource(R.string.source_pinned) else null
    Row(
        modifier = Modifier
            .width(entry.width)
            .heightIn(min = chipMinHeight())
            .clip(CircleShape)
            .background(if (isSelected) colors.secondaryContainer else colors.surfaceContainerHigh)
            .tvFocusable(shape = CircleShape, borderWidth = 2.dp, addFocusTarget = false)
            .combinedClickable(role = Role.Button, onClick = onClick, onLongClick = onLongClick)
            .semantics {
                if (selectionActive) selected = isSelected
                contentDescription = listOfNotNull(entry.title, empty, pinned).joinToString(", ")
            }
            .padding(start = SourceChipStartPadding, end = SourceChipEndPadding, top = 4.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(SourceChipContentSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(SourceChipIconSize)
                .clip(CircleShape)
                .then(if (showsArtwork) Modifier else Modifier.background(colors.surfaceVariant)),
            contentAlignment = Alignment.Center,
        ) {
            ContentSourceResolvedIcon(
                source = actualSource,
                modifier = if (showsArtwork) Modifier.fillMaxSize() else Modifier.size(16.dp),
                styleResId = R.style.FaviconDrawable_SourceIcon,
                throttleNetworkLoad = true,
                contentDescription = null,
                onArtworkChange = { showsArtwork = it },
            )
        }
        Text(
            text = entry.title,
            style = titleStyle,
            color = if (isSelected) colors.onSecondaryContainer else colors.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).clearAndSetSemantics { },
        )
        if (entry.showEmptyBadge && empty != null) {
            Text(
                text = empty,
                style = MaterialTheme.typography.labelSmall,
                color = colors.onError,
                maxLines = 1,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(colors.error)
                    .padding(horizontal = SourceChipBadgePadding, vertical = 1.dp)
                    .clearAndSetSemantics { },
            )
        }
        if (entry.showPin) {
            Icon(
                painter = painterResource(R.drawable.ic_pin_small),
                contentDescription = null,
                tint = colors.primary,
                modifier = Modifier.size(SourceChipPinSize),
            )
        }
    }
}

@Composable
private fun SourceChipToggle(
    text: String,
    description: String,
    width: Dp,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .width(width)
            .heightIn(min = chipMinHeight())
            .clip(CircleShape)
            .background(colors.secondaryContainer)
            .tvFocusable(shape = CircleShape, borderWidth = 2.dp, addFocusTarget = false)
            .combinedClickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description }
            .padding(horizontal = minOf(SourceChipTogglePadding, width / 8), vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = sourceChipToggleStyle(),
            color = colors.onSecondaryContainer,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.clearAndSetSemantics { },
        )
    }
}
