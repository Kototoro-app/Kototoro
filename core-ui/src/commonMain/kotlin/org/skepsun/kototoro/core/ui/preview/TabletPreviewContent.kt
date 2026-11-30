package org.skepsun.kototoro.core.ui.preview

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.skepsun.kototoro.core.ui.compose.DetailsTagChips

/** Android's tablet preview, with image loading, localized values and actions supplied by each host. */
@Composable
fun TabletPreviewContent(
    data: TabletPreviewData,
    labels: TabletPreviewLabels,
    cover: @Composable (Modifier) -> Unit,
    icon: @Composable (TabletPreviewIcon) -> Painter,
    onClose: () -> Unit,
    onRead: () -> Unit,
    onOpenDetails: () -> Unit,
    onAddToFavorites: () -> Unit,
    onOpenChapter: (Long) -> Unit,
    modifier: Modifier = Modifier,
    isLoading: Boolean = false,
    hasLoadError: Boolean = false,
    onRetry: () -> Unit = {},
    controlsEnabled: Boolean = true,
    favouriteEnabled: Boolean = true,
    onReadIncognito: (() -> Unit)? = null,
    onSelectBranch: ((String) -> Unit)? = null,
    style: TabletPreviewCardStyle = TabletPreviewCardStyle.CLASSIC,
    onShare: (() -> Unit)? = null,
    shareIcon: (@Composable () -> Painter)? = null,
) {
    val surfaceColor = MaterialTheme.colorScheme.surface
    BoxWithConstraints(
        modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(28.dp))
            .testTag("tablet-preview-content"),
    ) {
        // Unified blurred cover panorama across the entire card so there is no header/body seam.
        Box(Modifier.matchParentSize()) {
            cover(Modifier.matchParentSize().blur(36.dp).testTag("tablet-preview-artwork"))
            Box(
                Modifier
                    .matchParentSize()
                    .background(
                        Brush.verticalGradient(
                            0f to surfaceColor.copy(alpha = 0.48f),
                            0.28f to surfaceColor.copy(alpha = 0.68f),
                            0.56f to surfaceColor.copy(alpha = 0.86f),
                            1f to surfaceColor.copy(alpha = 0.94f),
                        ),
                    ),
            )
        }
        val compact = maxHeight < 520.dp
        val cardWidth = maxWidth
        when (style) {
            TabletPreviewCardStyle.CLASSIC -> ClassicPreviewLayout(
                data = data,
                labels = labels,
                compact = compact,
                cover = cover,
                icon = icon,
                onClose = onClose,
                onRead = onRead,
                onOpenDetails = onOpenDetails,
                onAddToFavorites = onAddToFavorites,
                onOpenChapter = onOpenChapter,
                isLoading = isLoading,
                hasLoadError = hasLoadError,
                onRetry = onRetry,
                enabled = controlsEnabled,
                favouriteEnabled = favouriteEnabled,
                onReadIncognito = onReadIncognito,
                onSelectBranch = onSelectBranch,
            )

            TabletPreviewCardStyle.APPLE_BOOKS -> AppleBooksPreviewLayout(
                data = data,
                labels = labels,
                compact = compact,
                cardWidth = cardWidth,
                cover = cover,
                icon = icon,
                onClose = onClose,
                onRead = onRead,
                onOpenDetails = onOpenDetails,
                onAddToFavorites = onAddToFavorites,
                onOpenChapter = onOpenChapter,
                isLoading = isLoading,
                hasLoadError = hasLoadError,
                onRetry = onRetry,
                enabled = controlsEnabled,
                favouriteEnabled = favouriteEnabled,
                onReadIncognito = onReadIncognito,
                onSelectBranch = onSelectBranch,
                onShare = onShare,
                shareIcon = shareIcon,
            )

            TabletPreviewCardStyle.APPLE_TV -> AppleTvPreviewLayout(
                data = data,
                labels = labels,
                compact = compact,
                cardWidth = cardWidth,
                cover = cover,
                icon = icon,
                onClose = onClose,
                onRead = onRead,
                onOpenDetails = onOpenDetails,
                onAddToFavorites = onAddToFavorites,
                onOpenChapter = onOpenChapter,
                isLoading = isLoading,
                hasLoadError = hasLoadError,
                onRetry = onRetry,
                enabled = controlsEnabled,
                favouriteEnabled = favouriteEnabled,
                onReadIncognito = onReadIncognito,
                onSelectBranch = onSelectBranch,
                onShare = onShare,
                shareIcon = shareIcon,
            )

            TabletPreviewCardStyle.APPLE_MUSIC -> AppleMusicPreviewLayout(
                data = data,
                labels = labels,
                compact = compact,
                cardWidth = cardWidth,
                cover = cover,
                icon = icon,
                onClose = onClose,
                onRead = onRead,
                onOpenDetails = onOpenDetails,
                onAddToFavorites = onAddToFavorites,
                onOpenChapter = onOpenChapter,
                isLoading = isLoading,
                hasLoadError = hasLoadError,
                onRetry = onRetry,
                enabled = controlsEnabled,
                favouriteEnabled = favouriteEnabled,
                onReadIncognito = onReadIncognito,
                onSelectBranch = onSelectBranch,
                onShare = onShare,
                shareIcon = shareIcon,
            )
        }
    }
}

@Composable
private fun ClassicPreviewLayout(
    data: TabletPreviewData,
    labels: TabletPreviewLabels,
    compact: Boolean,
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
) {
    Column(Modifier.fillMaxSize().then(if (compact) Modifier.verticalScroll(rememberScrollState()) else Modifier)) {
        ClassicPreviewHeader(
            data = data,
            labels = labels,
            compact = compact,
            cover = cover,
            icon = icon,
            onClose = onClose,
            onOpenDetails = onOpenDetails,
            enabled = enabled,
        )
        ClassicPreviewBody(
            data = data,
            labels = labels,
            icon = icon,
            scrollable = !compact,
            isLoading = isLoading,
            hasLoadError = hasLoadError,
            onRetry = onRetry,
            onRead = onRead,
            onOpenDetails = onOpenDetails,
            onAddToFavorites = onAddToFavorites,
            onOpenChapter = onOpenChapter,
            enabled = enabled,
            favouriteEnabled = favouriteEnabled,
            onReadIncognito = onReadIncognito,
            onSelectBranch = onSelectBranch,
        )
    }
}

@Composable
private fun ClassicPreviewHeader(
    data: TabletPreviewData,
    labels: TabletPreviewLabels,
    compact: Boolean,
    cover: @Composable (Modifier) -> Unit,
    icon: @Composable (TabletPreviewIcon) -> Painter,
    onClose: () -> Unit,
    onOpenDetails: () -> Unit,
    enabled: Boolean,
) {
    val coverShape = RoundedCornerShape(14.dp)
    Box(
        Modifier
            .fillMaxWidth()
            .height(if (compact) 132.dp else 200.dp)
            .testTag("tablet-preview-header"),
    ) {
        Row(
            Modifier.fillMaxSize().padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            cover(
                Modifier
                    .size(if (compact) 70.dp else 108.dp, if (compact) 100.dp else 156.dp)
                    .shadow(8.dp, coverShape, clip = false)
                    .clip(coverShape)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f), coverShape)
                    .clickable(enabled = enabled, onClick = onOpenDetails),
            )
            Column(
                Modifier.weight(1f).padding(end = 40.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Text(
                    text = data.title,
                    style = if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = if (compact) 2 else 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clickable(enabled = enabled, onClick = onOpenDetails),
                )
                if (data.authors.isNotBlank()) {
                    Text(
                        text = data.authors,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.60f),
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f)),
                ) {
                    Text(
                        text = data.sourceTitle,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
            }
        }
        Surface(
            onClick = onClose,
            enabled = enabled,
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.62f),
            contentColor = MaterialTheme.colorScheme.onSurface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.38f)),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(12.dp)
                .size(36.dp)
                .testTag("details-close"),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    painter = icon(TabletPreviewIcon.CLOSE),
                    contentDescription = labels.close,
                    tint = LocalContentColor.current,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun ClassicPreviewBody(
    data: TabletPreviewData,
    labels: TabletPreviewLabels,
    icon: @Composable (TabletPreviewIcon) -> Painter,
    scrollable: Boolean,
    isLoading: Boolean,
    hasLoadError: Boolean,
    onRetry: () -> Unit,
    onRead: () -> Unit,
    onOpenDetails: () -> Unit,
    onAddToFavorites: () -> Unit,
    onOpenChapter: (Long) -> Unit,
    enabled: Boolean,
    favouriteEnabled: Boolean,
    onReadIncognito: (() -> Unit)?,
    onSelectBranch: ((String) -> Unit)?,
) {
    var descriptionExpanded by rememberSaveable(data.id) { mutableStateOf(false) }
    val previewTags = rememberPreviewTags(data.tags)
    Column(
        Modifier
            .fillMaxWidth()
            .then(if (scrollable) Modifier.verticalScroll(rememberScrollState()) else Modifier)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        TabletPreviewLoadingAndError(isLoading, hasLoadError, labels.unavailable, labels.retry, enabled, onRetry)
        Row(
            Modifier.fillMaxWidth(),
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
            ClassicPreviewSecondaryPill(
                onClick = onOpenDetails,
                enabled = enabled,
                modifier = Modifier.height(46.dp).testTag("details-expand"),
            ) {
                Text(
                    text = labels.details,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
            ClassicPreviewSecondaryPill(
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
        }
        TabletPreviewIncognitoPill(onReadIncognito, labels.incognito, enabled)
        if (data.ratingText != null || data.chapterCountText != null || data.statusLabel != null) {
            ClassicPreviewFactsCard(
                ratingText = data.ratingText,
                chapterCountText = data.chapterCountText,
                statusLabel = data.statusLabel,
                ratingIcon = icon(TabletPreviewIcon.RATING),
                enabled = enabled,
                onOpenDetails = onOpenDetails,
            )
        }
        if (data.description.isNotBlank()) {
            ClassicPreviewCardGroup {
                Text(
                    text = data.description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f),
                    maxLines = if (descriptionExpanded) Int.MAX_VALUE else 4,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { descriptionExpanded = !descriptionExpanded }
                        .padding(14.dp),
                )
            }
        }
        if (previewTags.isNotEmpty()) {
            DetailsTagChips(tags = previewTags, outlined = true)
        }
        TabletPreviewBranchRow(data.branches, data.selectedBranch, enabled, onSelectBranch)
        data.chapterSections.forEach { section ->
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
                        section.countText?.let {
                            Text(
                                text = it,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.clickable(enabled = enabled, onClick = onOpenDetails),
                            )
                        }
                    }
                    ClassicPreviewCardGroup {
                        section.chapters.forEachIndexed { index, chapter ->
                            if (index > 0) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(horizontal = 14.dp),
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f),
                                )
                            }
                            TabletPreviewChapterRow(chapter, labels.read, icon(TabletPreviewIcon.PLAY), enabled) {
                                onOpenChapter(chapter.id)
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(4.dp))
    }
}

@Composable
private fun ClassicPreviewFactsCard(
    ratingText: String?,
    chapterCountText: String?,
    statusLabel: String?,
    ratingIcon: Painter,
    enabled: Boolean,
    onOpenDetails: () -> Unit,
) {
    val cells = buildList<@Composable () -> Unit> {
        ratingText?.let { rating ->
            add {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        painter = ratingIcon,
                        contentDescription = null,
                        tint = Color(0xFFFFB800),
                        modifier = Modifier.size(15.dp),
                    )
                    Text(
                        text = rating,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                    )
                }
            }
        }
        chapterCountText?.let { count ->
            add {
                Text(
                    text = count,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clickable(enabled = enabled, onClick = onOpenDetails),
                )
            }
        }
        statusLabel?.let { status ->
            add {
                Text(
                    text = status,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
    if (cells.isEmpty()) return
    ClassicPreviewCardGroup {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            cells.forEachIndexed { index, cell ->
                if (index > 0) {
                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .height(20.dp)
                            .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                    )
                }
                Box(
                    modifier = Modifier.weight(1f).padding(horizontal = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    cell()
                }
            }
        }
    }
}

@Composable
private fun ClassicPreviewSecondaryPill(
    onClick: () -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = if (enabled) 0.58f else 0.32f),
        contentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.38f),
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (enabled) 0.38f else 0.20f),
        ),
    ) {
        Box(contentAlignment = Alignment.Center) {
            content()
        }
    }
}

@Composable
private fun ClassicPreviewCardGroup(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.62f),
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.34f)),
    ) {
        Column(content = content)
    }
}

@Composable
fun TabletPreviewChapterRow(
    chapter: TabletPreviewChapter,
    readLabel: String,
    playIcon: Painter,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .testTag("preview-chapter:${chapter.id}")
            .heightIn(min = 52.dp)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = chapter.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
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
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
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
