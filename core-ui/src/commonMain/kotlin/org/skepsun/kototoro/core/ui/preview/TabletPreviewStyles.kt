package org.skepsun.kototoro.core.ui.preview

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.skepsun.kototoro.core.ui.buttons.Button
import org.skepsun.kototoro.core.ui.buttons.FilledTonalButton
import org.skepsun.kototoro.core.ui.buttons.TextButton
import org.skepsun.kototoro.core.ui.chips.CompactChoicePill
import org.skepsun.kototoro.core.ui.chips.choicePillPosition
import org.skepsun.kototoro.core.ui.compose.DetailsTagChip
import org.skepsun.kototoro.core.ui.compose.DetailsTagChips
import org.skepsun.kototoro.core.ui.progress.LinearProgressIndicator

@Composable
internal fun rememberPreviewTags(tags: List<String>): List<DetailsTagChip<Int>> =
    remember(tags) {
        buildList {
            tags.take(6).forEachIndexed { index, tag ->
                add(DetailsTagChip(index, tag))
            }
            if (tags.size > 6) {
                add(DetailsTagChip(-1, "+${tags.size - 6}"))
            }
        }
    }

@Composable
internal fun TabletPreviewCloseButton(
    icon: Painter,
    contentDescription: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = if (enabled) 0.78f else 0.42f),
        contentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.38f),
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (enabled) 0.36f else 0.20f),
        ),
        modifier = modifier.size(36.dp).testTag("details-close"),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(painter = icon, contentDescription = contentDescription, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
internal fun TabletPreviewCoverPoster(
    cover: @Composable (Modifier) -> Unit,
    width: Dp,
    height: Dp,
    enabled: Boolean,
    onClick: () -> Unit,
    cornerRadius: Dp = 14.dp,
) {
    val shape = RoundedCornerShape(cornerRadius)
    cover(
        Modifier
            .size(width, height)
            .shadow(10.dp, shape, clip = false)
            .clip(shape)
            .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f), shape)
            .clickable(enabled = enabled, onClick = onClick),
    )
}

@Composable
internal fun TabletPreviewInlineBadge(
    text: String,
    accent: Boolean = false,
) {
    Surface(
        shape = RoundedCornerShape(7.dp),
        color = if (accent) {
            MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.72f)
        } else {
            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f)
        },
        contentColor = if (accent) {
            MaterialTheme.colorScheme.onTertiaryContainer
        } else {
            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f)
        },
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TabletPreviewHeaderBadges(
    sourceTitle: String,
    contentRatingLabel: String?,
    modifier: Modifier = Modifier,
    horizontalArrangement: Arrangement.Horizontal = Arrangement.spacedBy(6.dp),
) {
    FlowRow(
        modifier = modifier,
        horizontalArrangement = horizontalArrangement,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        TabletPreviewInlineBadge(sourceTitle)
        contentRatingLabel?.let { TabletPreviewInlineBadge(it, accent = true) }
    }
}

@Composable
private fun rememberHeaderBadgesFitColumn(
    sourceTitle: String,
    contentRatingLabel: String?,
    availableWidth: Dp,
): Boolean {
    if (contentRatingLabel == null) return true
    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()
    val badgeStyle = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium)
    return remember(sourceTitle, contentRatingLabel, availableWidth, badgeStyle, density) {
        val sourceWidth = with(density) {
            textMeasurer.measure(text = sourceTitle, style = badgeStyle, maxLines = 1).size.width.toDp()
        } + 16.dp
        val ratingWidth = with(density) {
            textMeasurer.measure(text = contentRatingLabel, style = badgeStyle, maxLines = 1).size.width.toDp()
        } + 16.dp
        maxOf(sourceWidth, ratingWidth) <= availableWidth
    }
}

@Composable
internal fun TabletPreviewTonalPill(
    onClick: () -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 0.11f else 0.05f),
        contentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.38f),
    ) {
        Box(contentAlignment = Alignment.Center, content = content)
    }
}

@Composable
internal fun TabletPreviewTonalPlate(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 18.dp,
    alpha: Float = 0.08f,
    subtleSheen: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(cornerRadius)
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha),
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = if (subtleSheen) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f))
        } else {
            null
        },
    ) {
        Column(content = content)
    }
}

@Composable
internal fun TabletPreviewPrimaryReadButton(
    label: String,
    playIcon: Painter,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 46.dp,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        contentPadding = PaddingValues(horizontal = 16.dp),
        modifier = modifier.height(height).testTag("preview-read"),
    ) {
        Icon(playIcon, null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(label, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun TabletPreviewIncognitoPill(
    onReadIncognito: (() -> Unit)?,
    label: String?,
    enabled: Boolean,
) {
    if (onReadIncognito != null && label != null) {
        FilledTonalButton(
            onClick = onReadIncognito,
            enabled = enabled,
            shape = CircleShape,
            modifier = Modifier.fillMaxWidth().height(40.dp).testTag("preview-incognito"),
        ) {
            Text(label, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
internal fun TabletPreviewLoadingAndError(
    isLoading: Boolean,
    hasLoadError: Boolean,
    unavailableLabel: String,
    retryLabel: String,
    enabled: Boolean,
    onRetry: () -> Unit,
) {
    if (isLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (hasLoadError) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = unavailableLabel,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.weight(1f),
            )
            TextButton(onRetry, enabled = enabled) { Text(retryLabel) }
        }
    }
}

@Composable
internal fun TabletPreviewBranchRow(
    branches: List<String>,
    selectedBranch: String?,
    enabled: Boolean,
    onSelectBranch: ((String) -> Unit)?,
) {
    if (onSelectBranch != null && branches.size > 1) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).testTag("preview-branches"),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            branches.forEachIndexed { index, branch ->
                CompactChoicePill(
                    selected = branch == selectedBranch,
                    onClick = { onSelectBranch(branch) },
                    label = branch,
                    enabled = enabled,
                    position = choicePillPosition(index, branches.size),
                    dense = true,
                    modifier = Modifier.testTag("preview-branch:$branch"),
                )
            }
        }
    }
}

private data class StatEntry(
    val caption: String,
    val value: String,
    val showStar: Boolean = false,
    val onClick: (() -> Unit)? = null,
)

@Composable
internal fun TabletPreviewStatStrip(
    data: TabletPreviewData,
    labels: TabletPreviewLabels,
    enabled: Boolean,
    onOpenDetails: () -> Unit,
    tonalContainer: Boolean,
) {
    val entries = buildList {
        val chaptersVal = data.chapterCountValue ?: data.chapterCountText
        if (chaptersVal != null) {
            add(StatEntry(labels.chaptersCaption, chaptersVal, onClick = { if (enabled) onOpenDetails() }))
        }
        data.statusLabel?.let { add(StatEntry(labels.statusCaption, it)) }
        data.updatedText?.let { add(StatEntry(labels.updatedCaption, it)) }
        data.ratingText?.let { add(StatEntry(labels.ratingCaption, it, showStar = true)) }
    }
    if (entries.isEmpty()) return

    val rowContent: @Composable () -> Unit = {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp, horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            entries.forEachIndexed { index, entry ->
                if (index > 0) {
                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .height(26.dp)
                            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)),
                    )
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .then(
                            if (entry.onClick != null) {
                                Modifier.clickable(enabled = enabled, onClick = entry.onClick)
                            } else {
                                Modifier
                            },
                        )
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = entry.caption.uppercase(),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 10.sp,
                            letterSpacing = 0.6.sp,
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        if (entry.showStar) {
                            Text(
                                text = "★",
                                style = MaterialTheme.typography.labelMedium,
                                color = Color(0xFFFFB800),
                            )
                        }
                        Text(
                            text = entry.value,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }

    if (tonalContainer) {
        TabletPreviewTonalPlate(cornerRadius = 16.dp, alpha = 0.08f) {
            rowContent()
        }
    } else {
        Column(modifier = Modifier.fillMaxWidth()) {
            HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f))
            rowContent()
            HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f))
        }
    }
}

@Composable
internal fun TabletPreviewAboutBlock(
    id: Long,
    description: String,
    aboutLabel: String,
    showMoreLabel: String,
    showLessLabel: String,
    tonalPlate: Boolean,
    subtleSheen: Boolean = false,
) {
    if (description.isBlank()) return
    var expanded by rememberSaveable(id) { mutableStateOf(false) }
    val inner: @Composable ColumnScope.() -> Unit = {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = aboutLabel,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = if (expanded) showLessLabel else showMoreLabel,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Text(
            text = description,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f),
            maxLines = if (expanded) Int.MAX_VALUE else 4,
            overflow = TextOverflow.Ellipsis,
        )
    }
    if (tonalPlate) {
        TabletPreviewTonalPlate(
            cornerRadius = 18.dp,
            alpha = 0.08f,
            subtleSheen = subtleSheen,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                content = inner,
            )
        }
    } else {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable { expanded = !expanded }
                .padding(vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            content = inner,
        )
    }
}

@Composable
internal fun TabletPreviewHorizontalTagRail(tags: List<DetailsTagChip<Int>>) {
    if (tags.isEmpty()) return
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        tags.forEach { tag ->
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.52f),
                contentColor = MaterialTheme.colorScheme.onSurface,
            ) {
                Text(
                    text = tag.title,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
        }
    }
}

@Composable
internal fun TabletPreviewEditorialChapters(
    sections: List<TabletPreviewSection>,
    readLabel: String,
    playIcon: Painter,
    enabled: Boolean,
    subtleSheen: Boolean,
    showFooterLink: Boolean,
    onOpenDetails: () -> Unit,
    onOpenChapter: (Long) -> Unit,
) {
    sections.forEach { section ->
        if (section.chapters.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = section.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    if (!showFooterLink) {
                        section.countText?.let {
                            Text(
                                text = it,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.clickable(enabled = enabled, onClick = onOpenDetails),
                            )
                        }
                    }
                }
                TabletPreviewTonalPlate(
                    cornerRadius = 18.dp,
                    alpha = 0.08f,
                    subtleSheen = subtleSheen,
                ) {
                    section.chapters.forEachIndexed { index, chapter ->
                        if (index > 0) {
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 14.dp),
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                            )
                        }
                        EditorialChapterRow(
                            chapter = chapter,
                            readLabel = readLabel,
                            playIcon = playIcon,
                            enabled = enabled,
                            onClick = { onOpenChapter(chapter.id) },
                        )
                    }
                    if (showFooterLink && section.countText != null) {
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 14.dp),
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = enabled, role = Role.Button, onClick = onOpenDetails)
                                .padding(horizontal = 14.dp, vertical = 11.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = section.countText,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = "›",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EditorialChapterRow(
    chapter: TabletPreviewChapter,
    readLabel: String,
    playIcon: Painter,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .testTag("preview-chapter:${chapter.id}")
            .heightIn(min = 54.dp)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        chapter.numberBadge?.let { badge ->
            Surface(
                shape = RoundedCornerShape(9.dp),
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f),
                contentColor = MaterialTheme.colorScheme.onSurface,
            ) {
                Text(
                    text = badge,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    modifier = Modifier.widthIn(min = 34.dp).padding(horizontal = 8.dp, vertical = 6.dp),
                    textAlign = TextAlign.Center,
                )
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = chapter.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (chapter.metadata.isNotBlank()) {
                Text(
                    text = chapter.metadata,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = playIcon,
                contentDescription = readLabel,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}

@Composable
private fun TabletPreviewSecondaryActionRow(
    detailsLabel: String,
    favoriteDescription: String,
    shareDescription: String,
    favoriteIcon: Painter,
    onOpenDetails: () -> Unit,
    onAddToFavorites: () -> Unit,
    onShare: (() -> Unit)?,
    shareIcon: (@Composable () -> Painter)?,
    enabled: Boolean,
    favouriteEnabled: Boolean,
    pillHeight: Dp,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TabletPreviewTonalPill(
            onClick = onOpenDetails,
            enabled = enabled,
            modifier = Modifier.weight(1f).height(pillHeight).testTag("details-expand"),
        ) {
            Text(
                text = detailsLabel,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 12.dp),
            )
        }
        TabletPreviewTonalPill(
            onClick = onAddToFavorites,
            enabled = enabled && favouriteEnabled,
            modifier = Modifier.size(pillHeight).testTag("preview-favourite"),
        ) {
            Icon(
                painter = favoriteIcon,
                contentDescription = favoriteDescription,
                modifier = Modifier.size(18.dp),
            )
        }
        if (onShare != null && shareIcon != null) {
            TabletPreviewTonalPill(
                onClick = onShare,
                enabled = enabled,
                modifier = Modifier.size(pillHeight).testTag("preview-share"),
            ) {
                Icon(
                    painter = shareIcon(),
                    contentDescription = shareDescription,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
internal fun AppleBooksPreviewLayout(
    data: TabletPreviewData,
    labels: TabletPreviewLabels,
    compact: Boolean,
    cardWidth: Dp,
    cover: @Composable (Modifier) -> Unit,
    icon: @Composable (TabletPreviewIcon) -> Painter,
    onClose: () -> Unit,
    onRead: () -> Unit,
    onOpenDetails: () -> Unit,
    onAddToFavorites: () -> Unit,
    onOpenChapter: (Long) -> Unit,
    isLoading: Boolean,
    hasLoadError: Boolean,
    onRetry: () -> Unit,
    enabled: Boolean,
    favouriteEnabled: Boolean,
    onReadIncognito: (() -> Unit)?,
    onSelectBranch: ((String) -> Unit)?,
    onShare: (() -> Unit)?,
    shareIcon: (@Composable () -> Painter)?,
) {
    val previewTags = rememberPreviewTags(data.tags)
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 14.dp, start = 16.dp, end = 16.dp, bottom = 6.dp)
                    .testTag("tablet-preview-header"),
            ) {
                if (compact) {
                    TabletPreviewCloseButton(
                        icon = icon(TabletPreviewIcon.CLOSE),
                        contentDescription = labels.close,
                        enabled = enabled,
                        onClick = onClose,
                        modifier = Modifier.align(Alignment.TopEnd),
                    )
                }
                Column(
                    modifier = Modifier.fillMaxWidth().padding(top = if (compact) 4.dp else 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TabletPreviewCoverPoster(
                        cover = cover,
                        width = if (compact) 72.dp else 128.dp,
                        height = if (compact) 102.dp else 182.dp,
                        enabled = enabled,
                        onClick = onOpenDetails,
                        cornerRadius = 16.dp,
                    )
                    Text(
                        text = data.title,
                        style = if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 24.dp).clickable(enabled = enabled, onClick = onOpenDetails),
                    )
                    if (data.authors.isNotBlank()) {
                        Text(
                            text = data.authors,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    TabletPreviewHeaderBadges(
                        sourceTitle = data.sourceTitle,
                        contentRatingLabel = data.contentRatingLabel,
                        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                    )
                }
            }
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                TabletPreviewLoadingAndError(isLoading, hasLoadError, labels.unavailable, labels.retry, enabled, onRetry)
                TabletPreviewPrimaryReadButton(
                    label = labels.read,
                    playIcon = icon(TabletPreviewIcon.PLAY),
                    enabled = enabled,
                    onClick = onRead,
                    modifier = Modifier.fillMaxWidth(),
                )
                TabletPreviewSecondaryActionRow(
                    detailsLabel = labels.details,
                    favoriteDescription = labels.addToFavorites,
                    shareDescription = labels.share,
                    favoriteIcon = icon(TabletPreviewIcon.FAVOURITE),
                    onOpenDetails = onOpenDetails,
                    onAddToFavorites = onAddToFavorites,
                    onShare = onShare,
                    shareIcon = shareIcon,
                    enabled = enabled,
                    favouriteEnabled = favouriteEnabled,
                    pillHeight = 40.dp,
                )
                TabletPreviewIncognitoPill(onReadIncognito, labels.incognito, enabled)
                TabletPreviewStatStrip(data, labels, enabled, onOpenDetails, tonalContainer = false)
                TabletPreviewAboutBlock(
                    id = data.id,
                    description = data.description,
                    aboutLabel = labels.about,
                    showMoreLabel = labels.showMore,
                    showLessLabel = labels.showLess,
                    tonalPlate = true,
                )
                if (previewTags.isNotEmpty()) {
                    DetailsTagChips(tags = previewTags, outlined = false)
                }
                TabletPreviewBranchRow(data.branches, data.selectedBranch, enabled, onSelectBranch)
                TabletPreviewEditorialChapters(
                    sections = data.chapterSections,
                    readLabel = labels.read,
                    playIcon = icon(TabletPreviewIcon.PLAY),
                    enabled = enabled,
                    subtleSheen = false,
                    showFooterLink = false,
                    onOpenDetails = onOpenDetails,
                    onOpenChapter = onOpenChapter,
                )
                Spacer(Modifier.height(4.dp))
            }
        }
        if (!compact) {
            TabletPreviewCloseButton(
                icon = icon(TabletPreviewIcon.CLOSE),
                contentDescription = labels.close,
                enabled = enabled,
                onClick = onClose,
                modifier = Modifier.align(Alignment.TopEnd).padding(12.dp),
            )
        }
    }
}

@Composable
internal fun AppleTvPreviewLayout(
    data: TabletPreviewData,
    labels: TabletPreviewLabels,
    compact: Boolean,
    cardWidth: Dp,
    cover: @Composable (Modifier) -> Unit,
    icon: @Composable (TabletPreviewIcon) -> Painter,
    onClose: () -> Unit,
    onRead: () -> Unit,
    onOpenDetails: () -> Unit,
    onAddToFavorites: () -> Unit,
    onOpenChapter: (Long) -> Unit,
    isLoading: Boolean,
    hasLoadError: Boolean,
    onRetry: () -> Unit,
    enabled: Boolean,
    favouriteEnabled: Boolean,
    onReadIncognito: (() -> Unit)?,
    onSelectBranch: ((String) -> Unit)?,
    onShare: (() -> Unit)?,
    shareIcon: (@Composable () -> Painter)?,
) {
    val previewTags = rememberPreviewTags(data.tags)
    val surfaceColor = MaterialTheme.colorScheme.surface
    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()
    val hasShare = onShare != null && shareIcon != null
    val posterWidth = if (compact) 70.dp else 104.dp
    val sideColumnWidth = (cardWidth - 32.dp - posterWidth - 14.dp).coerceAtLeast(0.dp)
    val showBadgesInHeader = rememberHeaderBadgesFitColumn(data.sourceTitle, data.contentRatingLabel, sideColumnWidth)
    val detailsLabelStyle = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium)
    val readLabelStyle = LocalTextStyle.current.copy(fontWeight = FontWeight.SemiBold)
    val singleRowFits = remember(labels.read, labels.details, cardWidth, hasShare, detailsLabelStyle, readLabelStyle, density) {
        val readWidth = with(density) {
            textMeasurer.measure(text = labels.read, style = readLabelStyle, maxLines = 1).size.width.toDp()
        } + 64.dp
        val detailsWidth = with(density) {
            textMeasurer.measure(text = labels.details, style = detailsLabelStyle, maxLines = 1).size.width.toDp()
        } + 34.dp
        val iconsAndGaps = if (hasShare) 116.dp else 62.dp
        (cardWidth - 32.dp).coerceAtLeast(0.dp) >= (readWidth + detailsWidth + iconsAndGaps)
    }
    val actionBar: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (singleRowFits) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TabletPreviewPrimaryReadButton(
                        label = labels.read,
                        playIcon = icon(TabletPreviewIcon.PLAY),
                        enabled = enabled,
                        onClick = onRead,
                        modifier = Modifier.weight(1f),
                    )
                    TabletPreviewTonalPill(
                        onClick = onOpenDetails,
                        enabled = enabled,
                        modifier = Modifier.height(46.dp).testTag("details-expand"),
                    ) {
                        Text(
                            text = labels.details,
                            style = detailsLabelStyle,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                    }
                    TabletPreviewTonalPill(
                        onClick = onAddToFavorites,
                        enabled = enabled && favouriteEnabled,
                        modifier = Modifier.size(46.dp).testTag("preview-favourite"),
                    ) {
                        Icon(
                            painter = icon(TabletPreviewIcon.FAVOURITE),
                            contentDescription = labels.addToFavorites,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    if (hasShare) {
                        TabletPreviewTonalPill(
                            onClick = onShare!!,
                            enabled = enabled,
                            modifier = Modifier.size(46.dp).testTag("preview-share"),
                        ) {
                            Icon(
                                painter = shareIcon!!(),
                                contentDescription = labels.share,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            } else {
                TabletPreviewPrimaryReadButton(
                    label = labels.read,
                    playIcon = icon(TabletPreviewIcon.PLAY),
                    enabled = enabled,
                    onClick = onRead,
                    modifier = Modifier.fillMaxWidth(),
                )
                TabletPreviewSecondaryActionRow(
                    detailsLabel = labels.details,
                    favoriteDescription = labels.addToFavorites,
                    shareDescription = labels.share,
                    favoriteIcon = icon(TabletPreviewIcon.FAVOURITE),
                    onOpenDetails = onOpenDetails,
                    onAddToFavorites = onAddToFavorites,
                    onShare = onShare,
                    shareIcon = shareIcon,
                    enabled = enabled,
                    favouriteEnabled = favouriteEnabled,
                    pillHeight = 46.dp,
                )
            }
            TabletPreviewIncognitoPill(onReadIncognito, labels.incognito, enabled)
        }
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = if (compact) 132.dp else 188.dp)
                        .testTag("tablet-preview-header"),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().align(Alignment.BottomStart).padding(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        TabletPreviewCoverPoster(
                            cover = cover,
                            width = posterWidth,
                            height = if (compact) 100.dp else 148.dp,
                            enabled = enabled,
                            onClick = onOpenDetails,
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = data.title,
                                style = if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(end = 40.dp).clickable(enabled = enabled, onClick = onOpenDetails),
                            )
                            if (!data.altTitle.isNullOrBlank()) {
                                Text(
                                    text = data.altTitle,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(end = 40.dp),
                                )
                            }
                            if (data.authors.isNotBlank()) {
                                Text(
                                    text = data.authors,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (showBadgesInHeader) {
                                TabletPreviewHeaderBadges(data.sourceTitle, data.contentRatingLabel)
                            }
                        }
                    }
                    if (compact) {
                        TabletPreviewCloseButton(
                            icon = icon(TabletPreviewIcon.CLOSE),
                            contentDescription = labels.close,
                            enabled = enabled,
                            onClick = onClose,
                            modifier = Modifier.align(Alignment.TopEnd).padding(12.dp),
                        )
                    }
                }
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (!showBadgesInHeader) {
                        TabletPreviewHeaderBadges(data.sourceTitle, data.contentRatingLabel)
                    }
                    TabletPreviewLoadingAndError(isLoading, hasLoadError, labels.unavailable, labels.retry, enabled, onRetry)
                    if (compact) {
                        actionBar()
                    }
                    TabletPreviewStatStrip(data, labels, enabled, onOpenDetails, tonalContainer = false)
                    TabletPreviewHorizontalTagRail(previewTags)
                    TabletPreviewAboutBlock(
                        id = data.id,
                        description = data.description,
                        aboutLabel = labels.about,
                        showMoreLabel = labels.showMore,
                        showLessLabel = labels.showLess,
                        tonalPlate = false,
                    )
                    TabletPreviewBranchRow(data.branches, data.selectedBranch, enabled, onSelectBranch)
                    TabletPreviewEditorialChapters(
                        sections = data.chapterSections,
                        readLabel = labels.read,
                        playIcon = icon(TabletPreviewIcon.PLAY),
                        enabled = enabled,
                        subtleSheen = false,
                        showFooterLink = false,
                        onOpenDetails = onOpenDetails,
                        onOpenChapter = onOpenChapter,
                    )
                }
            }
            if (!compact) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                0f to surfaceColor.copy(alpha = 0.72f),
                                0.30f to surfaceColor.copy(alpha = 0.90f),
                                1f to surfaceColor.copy(alpha = 0.96f),
                            ),
                        )
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    actionBar()
                }
            }
        }
        if (!compact) {
            TabletPreviewCloseButton(
                icon = icon(TabletPreviewIcon.CLOSE),
                contentDescription = labels.close,
                enabled = enabled,
                onClick = onClose,
                modifier = Modifier.align(Alignment.TopEnd).padding(12.dp),
            )
        }
    }
}

@Composable
internal fun AppleMusicPreviewLayout(
    data: TabletPreviewData,
    labels: TabletPreviewLabels,
    compact: Boolean,
    cardWidth: Dp,
    cover: @Composable (Modifier) -> Unit,
    icon: @Composable (TabletPreviewIcon) -> Painter,
    onClose: () -> Unit,
    onRead: () -> Unit,
    onOpenDetails: () -> Unit,
    onAddToFavorites: () -> Unit,
    onOpenChapter: (Long) -> Unit,
    isLoading: Boolean,
    hasLoadError: Boolean,
    onRetry: () -> Unit,
    enabled: Boolean,
    favouriteEnabled: Boolean,
    onReadIncognito: (() -> Unit)?,
    onSelectBranch: ((String) -> Unit)?,
    onShare: (() -> Unit)?,
    shareIcon: (@Composable () -> Painter)?,
) {
    val previewTags = rememberPreviewTags(data.tags)
    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()
    val hasShare = onShare != null && shareIcon != null
    val detailsLabelStyle = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold)
    val posterWidth = if (compact) 70.dp else 114.dp
    val sideColumnWidth = (cardWidth - 32.dp - posterWidth - 14.dp).coerceAtLeast(0.dp)
    val showBadgesInHeader = rememberHeaderBadgesFitColumn(data.sourceTitle, data.contentRatingLabel, sideColumnWidth)
    val showActionsInline = remember(labels.details, sideColumnWidth, hasShare, detailsLabelStyle, density) {
        val detailsTextWidth = with(density) {
            textMeasurer.measure(text = labels.details, style = detailsLabelStyle, maxLines = 1).size.width.toDp()
        }
        val inlineIconsAndGaps = if (hasShare) 80.dp else 40.dp
        sideColumnWidth >= (detailsTextWidth + 28.dp + inlineIconsAndGaps)
    }

    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = if (compact) 132.dp else 196.dp)
                    .testTag("tablet-preview-header"),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    TabletPreviewCoverPoster(
                        cover = cover,
                        width = posterWidth,
                        height = if (compact) 100.dp else 162.dp,
                        enabled = enabled,
                        onClick = onOpenDetails,
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = data.title,
                            style = if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(end = 40.dp).clickable(enabled = enabled, onClick = onOpenDetails),
                        )
                        if (data.authors.isNotBlank()) {
                            Text(
                                text = data.authors,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(end = 40.dp),
                            )
                        }
                        if (showBadgesInHeader) {
                            TabletPreviewHeaderBadges(data.sourceTitle, data.contentRatingLabel)
                        }
                        if (showActionsInline) {
                            Row(
                                modifier = Modifier.padding(top = 2.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                TabletPreviewTonalPill(
                                    onClick = onOpenDetails,
                                    enabled = enabled,
                                    modifier = Modifier.weight(1f, fill = false).height(34.dp).testTag("details-expand"),
                                ) {
                                    Text(
                                        text = labels.details,
                                        style = detailsLabelStyle,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(horizontal = 12.dp),
                                    )
                                }
                                TabletPreviewTonalPill(
                                    onClick = onAddToFavorites,
                                    enabled = enabled && favouriteEnabled,
                                    modifier = Modifier.size(34.dp).testTag("preview-favourite"),
                                ) {
                                    Icon(
                                        painter = icon(TabletPreviewIcon.FAVOURITE),
                                        contentDescription = labels.addToFavorites,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                                if (hasShare) {
                                    TabletPreviewTonalPill(
                                        onClick = onShare!!,
                                        enabled = enabled,
                                        modifier = Modifier.size(34.dp).testTag("preview-share"),
                                    ) {
                                        Icon(
                                            painter = shareIcon!!(),
                                            contentDescription = labels.share,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                if (compact) {
                    TabletPreviewCloseButton(
                        icon = icon(TabletPreviewIcon.CLOSE),
                        contentDescription = labels.close,
                        enabled = enabled,
                        onClick = onClose,
                        modifier = Modifier.align(Alignment.TopEnd).padding(12.dp),
                    )
                }
            }
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (!showBadgesInHeader) {
                    TabletPreviewHeaderBadges(data.sourceTitle, data.contentRatingLabel)
                }
                TabletPreviewLoadingAndError(isLoading, hasLoadError, labels.unavailable, labels.retry, enabled, onRetry)
                TabletPreviewPrimaryReadButton(
                    label = labels.read,
                    playIcon = icon(TabletPreviewIcon.PLAY),
                    enabled = enabled,
                    onClick = onRead,
                    modifier = Modifier.fillMaxWidth(),
                    height = 48.dp,
                )
                if (!showActionsInline) {
                    TabletPreviewSecondaryActionRow(
                        detailsLabel = labels.details,
                        favoriteDescription = labels.addToFavorites,
                        shareDescription = labels.share,
                        favoriteIcon = icon(TabletPreviewIcon.FAVOURITE),
                        onOpenDetails = onOpenDetails,
                        onAddToFavorites = onAddToFavorites,
                        onShare = onShare,
                        shareIcon = shareIcon,
                        enabled = enabled,
                        favouriteEnabled = favouriteEnabled,
                        pillHeight = 40.dp,
                    )
                }
                TabletPreviewIncognitoPill(onReadIncognito, labels.incognito, enabled)
                TabletPreviewStatStrip(data, labels, enabled, onOpenDetails, tonalContainer = true)
                TabletPreviewAboutBlock(
                    id = data.id,
                    description = data.description,
                    aboutLabel = labels.about,
                    showMoreLabel = labels.showMore,
                    showLessLabel = labels.showLess,
                    tonalPlate = true,
                    subtleSheen = true,
                )
                if (previewTags.isNotEmpty()) {
                    DetailsTagChips(tags = previewTags, outlined = false)
                }
                TabletPreviewBranchRow(data.branches, data.selectedBranch, enabled, onSelectBranch)
                TabletPreviewEditorialChapters(
                    sections = data.chapterSections,
                    readLabel = labels.read,
                    playIcon = icon(TabletPreviewIcon.PLAY),
                    enabled = enabled,
                    subtleSheen = true,
                    showFooterLink = true,
                    onOpenDetails = onOpenDetails,
                    onOpenChapter = onOpenChapter,
                )
                Spacer(Modifier.height(4.dp))
            }
        }
        if (!compact) {
            TabletPreviewCloseButton(
                icon = icon(TabletPreviewIcon.CLOSE),
                contentDescription = labels.close,
                enabled = enabled,
                onClick = onClose,
                modifier = Modifier.align(Alignment.TopEnd).padding(12.dp),
            )
        }
    }
}
