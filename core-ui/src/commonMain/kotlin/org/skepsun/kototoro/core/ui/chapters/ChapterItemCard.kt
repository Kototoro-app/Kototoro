package org.skepsun.kototoro.core.ui.chapters

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.skepsun.kototoro.reader.ui.compose.design.ReaderPanelIcons

internal fun chapterCardContentAlpha(isUnread: Boolean, isHighlighted: Boolean): Float =
    if (isUnread || isHighlighted) 1f else .6f

@Composable
private fun chapterGridTitleStyle(cellWidth: Dp): TextStyle = when {
    cellWidth < 56.dp -> MaterialTheme.typography.labelSmall
    cellWidth < 72.dp -> MaterialTheme.typography.bodySmall
    cellWidth < 88.dp -> MaterialTheme.typography.bodyMedium
    else -> MaterialTheme.typography.titleMedium
}

/** Resolved presentation only; chapter identity, resources and persistence stay in each host. */
@Immutable
data class ChapterCardData(
    val title: String,
    val description: String? = null,
    val isCurrent: Boolean = false,
    val isUnread: Boolean = true,
    val isBookmarked: Boolean = false,
    val isDownloaded: Boolean = false,
    val isNew: Boolean = false,
    /** A background translation of this chapter already finished with the current settings. */
    val isTranslated: Boolean = false,
    /** Pixels exist but were produced by other translation settings; the row offers a re-translate. */
    val isTranslationStale: Boolean = false,
)

/** Android's chapter row, including current/read, selection, bookmark and download presentation. */
@Composable
fun ChapterListCard(
    item: ChapterCardData,
    isSelected: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    focusRequester: FocusRequester? = null,
    modifier: Modifier = Modifier,
    focusModifier: Modifier = Modifier,
    enabled: Boolean = true,
    actions: (@Composable RowScope.() -> Unit)? = null,
    thumbnail: (@Composable BoxScope.() -> Unit)? = null,
    /** Width over height of [thumbnail]: 16:9 for episode artwork, portrait for a chapter's first page. */
    thumbnailAspectRatio: Float = EPISODE_THUMBNAIL_ASPECT_RATIO,
) {
    val titleColor = when {
        item.isCurrent -> MaterialTheme.colorScheme.primary
        item.isUnread -> MaterialTheme.colorScheme.onSurface
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val alphaFactor = chapterCardContentAlpha(item.isUnread, item.isCurrent)
    // The trailing actions are a separate focus stop: a D-pad cannot steer into a child that sits
    // inside the focused node's bounds, so the click target covers the text area only and the
    // buttons stay outside it. Touch is unchanged — the whole text row is still one big target.
    Row(
        modifier = modifier.fillMaxWidth()
            // Inset so a highlighted row reads as a card rather than an edge-to-edge band.
            .padding(horizontal = 8.dp)
            .then(when {
                isSelected -> Modifier.background(
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = .5f), RoundedCornerShape(8.dp))
                // The small marker alone is hard to spot while scanning a long list.
                item.isCurrent -> Modifier.background(
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = .45f), RoundedCornerShape(12.dp))
                else -> Modifier
            })
            // The click target is the inner row, so a disabled card has to say so here: TalkBack otherwise
            // announces a plain row, and any test tag on the card would look enabled.
            .semantics { if (!enabled) disabled() },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier.weight(1f)
                .then(focusRequester?.let { Modifier.focusRequester(it) } ?: Modifier)
                .then(focusModifier)
                .combinedClickable(enabled = enabled, onClick = onClick, onLongClick = onLongClick)
                .heightIn(min = 56.dp).padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (thumbnail != null) {
                // Landscape artwork keeps the 80dp row thumbnail; a portrait page is narrower so the row stays short.
                val thumbnailWidth = if (thumbnailAspectRatio >= 1f) 80.dp else 48.dp
                Box(
                    Modifier.padding(end = 12.dp).width(thumbnailWidth).aspectRatio(thumbnailAspectRatio)
                        .clip(RoundedCornerShape(6.dp)),
                ) {
                    thumbnail()
                }
            }
            if (item.isCurrent) {
                Icon(ReaderPanelIcons.CurrentChapter, null, tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(end = 8.dp).size(16.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(item.title, style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (item.isCurrent) FontWeight.Bold else null,
                    color = titleColor.copy(alpha = titleColor.alpha * alphaFactor),
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!item.description.isNullOrBlank()) {
                    Text(item.description, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alphaFactor), maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                }
            }
            if (item.isBookmarked) {
                Icon(ReaderPanelIcons.Bookmark, "Bookmarked", tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 8.dp).size(24.dp))
            }
            if (item.isDownloaded) {
                Icon(ReaderPanelIcons.Storage, "Downloaded", tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 8.dp).size(24.dp))
            }
            if (item.isTranslated || item.isTranslationStale) {
                // A filled chip, so the "translated" mark cannot be mistaken for the row's translate button.
                Box(
                    modifier = Modifier
                        .padding(start = 8.dp)
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(
                            if (item.isTranslationStale) {
                                MaterialTheme.colorScheme.secondary.copy(alpha = 0.55f)
                            } else {
                                MaterialTheme.colorScheme.primary
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = ReaderPanelIcons.Translate,
                        contentDescription = if (item.isTranslationStale) {
                            "Translated with older settings"
                        } else {
                            "Translated"
                        },
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(13.dp),
                    )
                }
            }
        }
        actions?.invoke(this)
    }
}

/** Chapter grid card; hosts supply episode artwork while status, title and interaction stay shared. */
@Composable
fun ChapterGridCard(
    item: ChapterCardData,
    isSelected: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    focusRequester: FocusRequester? = null,
    modifier: Modifier = Modifier,
    focusModifier: Modifier = Modifier,
    enabled: Boolean = true,
    actions: (@Composable RowScope.() -> Unit)? = null,
    thumbnail: (@Composable BoxScope.(alpha: Float) -> Unit)? = null,
    /** Width over height of [thumbnail]: 16:9 for episode artwork, portrait for a chapter's first page. */
    thumbnailAspectRatio: Float = EPISODE_THUMBNAIL_ASPECT_RATIO,
    highlightCurrent: Boolean = false,
    cellWidth: Dp = Dp.Unspecified,
) {
    val isCurrentHighlighted = highlightCurrent && item.isCurrent
    val contentAlpha = chapterCardContentAlpha(item.isUnread, isCurrentHighlighted)
    val baseTitleColor = when {
        isCurrentHighlighted -> MaterialTheme.colorScheme.primary
        item.isUnread -> MaterialTheme.colorScheme.onSurface
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val titleColor = baseTitleColor.copy(alpha = baseTitleColor.alpha * contentAlpha)
    // Apply read dimming directly to paints/thumbnails rather than wrapping the whole card in
    // Modifier.alpha(), which forces a full card-sized hardware saveLayer for every read item.
    Column(
        modifier = modifier.fillMaxWidth()
            .then(focusRequester?.let { Modifier.focusRequester(it) } ?: Modifier)
            .then(focusModifier)
            .combinedClickable(enabled = enabled, onClick = onClick, onLongClick = onLongClick)
            // A disabled card drops its click action, so the state is declared explicitly for a11y and tests.
            .semantics { if (!enabled) disabled() },
    ) {
    Card(
        modifier = Modifier.fillMaxWidth().aspectRatio(if (thumbnail == null) 1f else thumbnailAspectRatio),
        shape = RoundedCornerShape(8.dp),
        colors = CardDefaults.cardColors(
            containerColor = when {
                isSelected -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = contentAlpha)
                // Keep dimmed thumbnail cards transparent behind the artwork so alpha-blended covers
                // do not pick up a washed-out backing tint; hosts draw the placeholder only while loading.
                thumbnail != null && contentAlpha < 1f -> Color.Transparent
                else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .5f * contentAlpha)
            },
        ),
        // A thumbnail covers the container colour, so selection also needs the bookmark cards' thick border.
        border = when {
            isSelected -> BorderStroke(4.dp, MaterialTheme.colorScheme.primary.copy(alpha = contentAlpha))
            isCurrentHighlighted -> BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
            !item.isUnread -> null
            else -> CardDefaults.outlinedCardBorder()
        },
    ) {
        Box(Modifier.fillMaxSize()) {
            if (thumbnail != null) {
                thumbnail(contentAlpha)
                if (isSelected) {
                    Box(
                        Modifier.matchParentSize().background(
                            MaterialTheme.colorScheme.primary.copy(alpha = .3f * contentAlpha),
                        ),
                    )
                }
            } else if (cellWidth != Dp.Unspecified) {
                Text(
                    item.title,
                    style = chapterGridTitleStyle(cellWidth),
                    color = titleColor,
                    maxLines = 1,
                    textAlign = TextAlign.Center,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.align(Alignment.Center),
                )
            } else {
                BoxWithConstraints(Modifier.matchParentSize()) {
                    Text(
                        item.title,
                        style = chapterGridTitleStyle(maxWidth),
                        color = titleColor,
                        maxLines = 1,
                        textAlign = TextAlign.Center,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.align(Alignment.Center),
                    )
                }
            }
            if (item.isDownloaded || item.isTranslated || item.isTranslationStale || item.isBookmarked) {
                Row(
                    Modifier.align(Alignment.BottomEnd).padding(6.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (item.isDownloaded) {
                        Icon(
                            ReaderPanelIcons.SaveOk,
                            "Downloaded",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = contentAlpha),
                            modifier = Modifier.size(14.dp),
                        )
                    }
                    if (item.isTranslated || item.isTranslationStale) {
                        Icon(
                            ReaderPanelIcons.Translate,
                            "Translated",
                            tint = MaterialTheme.colorScheme.primary.copy(alpha = contentAlpha),
                            modifier = Modifier.size(14.dp),
                        )
                    }
                    if (item.isBookmarked) {
                        Icon(
                            ReaderPanelIcons.Bookmark,
                            "Bookmarked",
                            tint = MaterialTheme.colorScheme.primary.copy(alpha = contentAlpha),
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
            }
            if (item.isNew) {
                Icon(
                    ReaderPanelIcons.New,
                    "New",
                    tint = MaterialTheme.colorScheme.primary.copy(alpha = contentAlpha),
                    modifier = Modifier.align(Alignment.TopEnd).padding(10.dp).size(8.dp),
                )
            }
            if (item.isCurrent) {
                Icon(
                    ReaderPanelIcons.CurrentChapter,
                    "Current",
                    tint = MaterialTheme.colorScheme.primary.copy(alpha = contentAlpha),
                    modifier = Modifier.align(Alignment.TopStart).padding(6.dp).size(16.dp),
                )
            }
        }
    }
    if (thumbnail != null) {
        Text(item.title, style = MaterialTheme.typography.labelMedium, color = titleColor, maxLines = 2,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
    }
    if (actions != null) {
        Row(
            Modifier.fillMaxWidth().then(
                if (contentAlpha < 1f) {
                    Modifier.graphicsLayer {
                        alpha = contentAlpha
                        compositingStrategy = CompositingStrategy.ModulateAlpha
                    }
                } else {
                    Modifier
                },
            ),
            horizontalArrangement = Arrangement.End,
            content = actions,
        )
    }
    }
}

/** Episode artwork from video sources is landscape. */
const val EPISODE_THUMBNAIL_ASPECT_RATIO: Float = 16f / 9f

/** A manga chapter's first page shown as its thumbnail, in the usual cover proportion. */
const val PAGE_THUMBNAIL_ASPECT_RATIO: Float = 2f / 3f
