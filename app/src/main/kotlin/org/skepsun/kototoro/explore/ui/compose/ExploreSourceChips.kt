package org.skepsun.kototoro.explore.ui.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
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
import org.skepsun.kototoro.core.ui.compose.LocalArtworkBackdrop
import org.skepsun.kototoro.core.ui.glass.GlassComponentRole
import org.skepsun.kototoro.core.ui.glass.GlassDefaults
import org.skepsun.kototoro.core.ui.glass.GlassSurface
import org.skepsun.kototoro.core.ui.glass.rememberGlassControlPressIndication
import org.skepsun.kototoro.core.ui.source.TabletSourceTile
import org.skepsun.kototoro.core.ui.theme.LocalMaterialExpressiveComponentsEnabled
import org.skepsun.kototoro.explore.ui.model.ContentSourceItem

/** Collapsed height of the explore source chips; the issue (#908) asks for a compact two-row default. */
internal const val SOURCE_CHIPS_COLLAPSED_LINES = 2

internal data class SourceChipEntry(
    val source: ContentSourceItem,
    val title: String,
    val width: Dp,
    val emptyMarker: EmptySourceMarker,
    val showPin: Boolean,
)

internal data class SourceChipRow(
    val heading: String?,
    val chips: List<SourceChipEntry>,
    val tileMetrics: SourceQuickAccessMetrics?,
)

internal data class SourceChipSection(
    val rows: List<SourceChipRow>,
    val hiddenCount: Int,
    val canToggle: Boolean,
)

internal val SourceChipSpacing = 8.dp
private val SourceChipIconSize = 24.dp
private val SourceChipContentSpacing = 6.dp
private val SourceChipStartPadding = 4.dp
private val SourceChipEndPadding = 12.dp
private val SourceChipPinSize = 12.dp
private val SourceChipBadgePadding = 4.dp

@Composable
internal fun rememberSourceChipRows(
    groups: List<SourceQuickAccessGroup>,
    availableWidth: Dp,
    isExpanded: Boolean,
    listMode: ListMode,
    gridScale: Float,
    tileMetrics: SourceQuickAccessMetrics?,
    collapsedLines: Int = SOURCE_CHIPS_COLLAPSED_LINES,
): SourceChipSection {
    val context = LocalContext.current
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val badgeStyle = MaterialTheme.typography.labelSmall
    val emptyBadge = stringResource(R.string.source_empty_badge_short)

    return remember(
        groups, availableWidth, isExpanded, listMode, gridScale, collapsedLines,
        tileMetrics, context, density, measurer, badgeStyle, emptyBadge,
    ) {
        if (groups.isEmpty() || availableWidth <= 0.dp) return@remember SourceChipSection(emptyList(), 0, false)
        with(density) {
            // Keep the name usable even when font or grid scale is increased.
            val textScale = (resolveSourceQuickAccessTitleTextSize(gridScale).value /
                resolveSourceQuickAccessTitleTextSize(1f).value).coerceAtLeast(1f)
            val minCell = (104.dp * fontScale.coerceAtLeast(1f) * textScale).roundToPx()
            val spacing = (tileMetrics?.gridSpacing ?: SourceChipSpacing).roundToPx()
            val maxWidth = availableWidth.roundToPx()
            val columns = when {
                tileMetrics != null -> calculateSourceGridColumns(availableWidth, tileMetrics, listMode, fontScale)
                listMode.isGrid -> sourceChipColumnCount(maxWidth, spacing, minCell)
                else -> 1
            }
            val cellWidth = sourceChipCellWidth(maxWidth, spacing, columns)
            val plan = planSourceChipRows(groups.map { it.sources.size }, columns, collapsedLines, isExpanded)
            val contentSpacing = SourceChipContentSpacing.roundToPx()
            val baseWidth = SourceChipStartPadding.roundToPx() + SourceChipEndPadding.roundToPx() +
                SourceChipIconSize.roundToPx() + contentSpacing
            val badgeWidth = measurer.measure(emptyBadge, style = badgeStyle, maxLines = 1, softWrap = false)
                .size.width + 2 * SourceChipBadgePadding.roundToPx() + contentSpacing
            val pinWidth = SourceChipPinSize.roundToPx() + contentSpacing
            val nameSpace = (32.dp * fontScale.coerceAtLeast(1f)).roundToPx()
            val rows = plan.rows.map { row ->
                val group = groups[row.groupIndex]
                SourceChipRow(
                    tileMetrics = tileMetrics,
                    heading = group.title.takeIf { row.start == 0 },
                    chips = group.sources.subList(row.start, row.end).map { source ->
                        // Same persisted verdict that "Hide empty sources" filters on (#1200).
                        val isEmpty = source.source.availability == ContentSourceAvailability.EMPTY
                        val showPin = source.source.isPinned && baseWidth + pinWidth + nameSpace <= cellWidth
                        val used = baseWidth + if (showPin) pinWidth else 0
                        SourceChipEntry(
                            source = source,
                            title = source.source.mangaSource.getTitle(context),
                            width = cellWidth.toDp(),
                            emptyMarker = emptySourceMarker(isEmpty, cellWidth - used - nameSpace, badgeWidth),
                            showPin = showPin,
                        )
                    },
                )
            }
            SourceChipSection(rows, plan.hiddenCount, plan.canToggle)
        }
    }
}

@Composable
internal fun SourceChipRowContent(
    row: SourceChipRow,
    gridScale: Float,
    selectedSourceIds: Set<Long>,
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
            horizontalArrangement = Arrangement.spacedBy(row.tileMetrics?.gridSpacing ?: SourceChipSpacing),
            verticalAlignment = Alignment.CenterVertically,
            modifier = if (LocalUiPresentationConfig.current.isTv) Modifier.focusGroup() else Modifier,
        ) {
            val titleStyle = sourceChipTitleStyle(gridScale)
            for (entry in row.chips) {
                key(entry.source.id) {
                    SourceChip(
                        entry = entry,
                        tileMetrics = row.tileMetrics,
                        titleStyle = titleStyle,
                        isSelected = entry.source.id in selectedSourceIds,
                        selectionActive = selectedSourceIds.isNotEmpty(),
                        onClick = { onSourceClick(entry.source) },
                        onLongClick = { onSourceLongClick(entry.source) },
                    )
                }
            }
        }
    }
}

// The theme's error color is a pale pink in dark themes and disappears into glass over artwork (#1237).
private val EmptySourceTint = Color(0xFFE53935)

@Composable
private fun sourceChipTitleStyle(gridScale: Float) = MaterialTheme.typography.labelLarge.copy(
    fontSize = resolveSourceQuickAccessTitleTextSize(gridScale),
    fontWeight = FontWeight.Medium,
)

@Composable
private fun chipMinHeight() = if (LocalUiPresentationConfig.current.isTv) 48.dp else 40.dp

@Composable
private fun SourceChip(
    entry: SourceChipEntry,
    tileMetrics: SourceQuickAccessMetrics?,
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
    val empty = if (entry.emptyMarker != EmptySourceMarker.NONE) {
        stringResource(R.string.source_empty_badge_short)
    } else {
        null
    }
    val pinned = if (source.isPinned) stringResource(R.string.source_pinned) else null
    val expressive = LocalMaterialExpressiveComponentsEnabled.current
    val semantics = Modifier.semantics {
        if (selectionActive) selected = isSelected
        contentDescription = listOfNotNull(entry.title, empty, pinned).joinToString(", ")
    }
    @Composable
    fun SourceIcon(modifier: Modifier) {
        ContentSourceResolvedIcon(
            source = actualSource,
            modifier = modifier,
            styleResId = R.style.FaviconDrawable_SourceIcon,
            throttleNetworkLoad = true,
            contentDescription = null,
            onArtworkChange = { showsArtwork = it },
        )
    }

    @Composable
    fun EmptyBadge(modifier: Modifier = Modifier) {
        if (empty != null) {
            Text(
                text = empty,
                style = MaterialTheme.typography.labelSmall,
                color = colors.onError,
                maxLines = 1,
                modifier = modifier
                    .clip(CircleShape)
                    .background(colors.error)
                    .padding(horizontal = SourceChipBadgePadding, vertical = 1.dp)
                    .clearAndSetSemantics { },
            )
        }
    }

    if (tileMetrics != null) {
        val shape = RoundedCornerShape(if (expressive) 20.dp else 14.dp)
        TabletSourceTile(
            title = entry.title,
            quality = entry.source.quality,
            cardHeight = tileMetrics.cardHeight,
            iconContainerSize = tileMetrics.iconContainerSize,
            iconSize = tileMetrics.iconSize,
            titleTextSize = tileMetrics.titleTextSize,
            modifier = Modifier.width(entry.width).then(semantics),
            selected = isSelected,
            expressive = expressive,
            cardShape = shape,
            focusModifier = Modifier.tvFocusable(shape = shape, borderWidth = 3.dp, addFocusTarget = false),
            onClick = onClick,
            onLongClick = onLongClick,
            iconPlate = !showsArtwork,
            icon = { SourceIcon(it) },
            badges = {
                EmptyBadge(Modifier.align(Alignment.TopEnd))
                if (source.isPinned) {
                    Icon(
                        painter = painterResource(R.drawable.ic_pin_small),
                        contentDescription = null,
                        tint = colors.primary,
                        modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp)
                            .background(colors.surface, CircleShape).padding(3.dp).size(SourceChipPinSize),
                    )
                }
            },
        )
        return
    }

    val shape = if (expressive && isSelected) RoundedCornerShape(14.dp) else CircleShape
    val baseModifier = Modifier.width(entry.width)
        .tvFocusable(shape = shape, borderWidth = 2.dp, addFocusTarget = false)
    // Draw above either glass or solid surfaces without taking space from the title or pin.
    val marker = if (entry.emptyMarker == EmptySourceMarker.TINT) {
        Modifier.border(2.dp, EmptySourceTint, shape)
            .then(if (isSelected) Modifier else Modifier.background(EmptySourceTint.copy(alpha = 0.28f), shape))
    } else {
        Modifier
    }
    val content: @Composable () -> Unit = {
        Row(
            modifier = Modifier.width(entry.width)
                .heightIn(min = chipMinHeight())
                .then(marker)
                .padding(start = SourceChipStartPadding, end = SourceChipEndPadding, top = 4.dp, bottom = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(SourceChipContentSpacing),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier.size(SourceChipIconSize)
                    .clip(CircleShape)
                    .then(if (showsArtwork) Modifier else Modifier.background(colors.surfaceVariant)),
                contentAlignment = Alignment.Center,
            ) {
                SourceIcon(if (showsArtwork) Modifier.fillMaxSize() else Modifier.size(16.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    text = entry.title,
                    style = titleStyle,
                    color = if (isSelected) colors.onSecondaryContainer else colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clearAndSetSemantics { },
                )
                org.skepsun.kototoro.core.ui.source.SourceQualityBadges(entry.source.quality)
            }
            if (entry.emptyMarker == EmptySourceMarker.LABEL) EmptyBadge()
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
    if (isSelected || expressive) {
        val fill = if (isSelected) colors.secondaryContainer else colors.surfaceContainerHigh
        val solidAction = baseModifier
            .clip(shape)
            .combinedClickable(role = Role.Button, onClick = onClick, onLongClick = onLongClick)
            .then(semantics)
        Box(solidAction.background(fill)) { content() }
    } else {
        val artworkBackdrop = LocalArtworkBackdrop.current
        val pressIndication = rememberGlassControlPressIndication(
            componentRole = GlassComponentRole.PillControl,
            backdropOverride = artworkBackdrop,
        )
        GlassSurface(
            modifier = Modifier.width(entry.width),
            shape = shape,
            style = GlassDefaults.subtleStyle(),
            componentRole = GlassComponentRole.PillControl,
            backdropOverride = artworkBackdrop,
        ) {
            Box(
                modifier = baseModifier
                    .combinedClickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = pressIndication,
                        role = Role.Button,
                        onClick = onClick,
                        onLongClick = onLongClick,
                    )
                    .then(semantics),
            ) {
                content()
            }
        }
    }
}
