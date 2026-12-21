package org.skepsun.kototoro.reader.novel.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.skepsun.kototoro.core.ui.adaptive.LocalUiPresentationConfig
import org.skepsun.kototoro.core.ui.adaptive.tvFocusable
import org.skepsun.kototoro.core.ui.adaptive.tvTextInputFocusEscape
import org.skepsun.kototoro.core.ui.buttons.IconButton
import org.skepsun.kototoro.core.ui.progress.CircularProgressIndicator
import org.skepsun.kototoro.reader.ui.compose.design.ReaderPanelIcons
import org.skepsun.kototoro.reader.ui.compose.design.currentReaderPanelColors

@Immutable
data class NovelChapterDirectoryLabels(val search: String, val clear: String, val reverse: String, val unnamed: String)

@Composable
fun NovelChapterLocateButton(description: String, enabled: Boolean, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.testTag("novel-directory-locate")) {
        Icon(imageVector = ReaderPanelIcons.CurrentChapter, contentDescription = description)
    }
}

@Composable
fun NovelChapterDirectoryContent(
    chapters: List<NovelChapterDirectoryEntry>,
    labels: NovelChapterDirectoryLabels,
    volumeTitle: (Int) -> String,
    currentIndex: Int,
    onChapterSelected: (Int) -> Unit,
    locateRequest: Int = 0,
    dragModifier: Modifier = Modifier,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    /** Per-row translate action; null hides the translate button. */
    onChapterTranslate: ((NovelChapterDirectoryEntry) -> Unit)? = null,
    /** Accessibility label of the per-row translate button. */
    translateContentDescription: String = "",
    /** Per-row download action; null hides the download button. */
    onChapterDownload: ((NovelChapterDirectoryEntry) -> Unit)? = null,
    /** Accessibility label of the per-row download button. */
    downloadContentDescription: String = "",
    /** Accessibility label of the offline marker shown instead of the download button. */
    downloadedContentDescription: String = "",
) {
    val colors = currentReaderPanelColors()
    var reversed by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val items = remember(chapters, reversed, query, volumeTitle) {
        buildNovelChapterDirectoryItems(chapters, reversed, query, volumeTitle)
    }
    val currentPosition = novelDirectoryPositionForCurrent(items, currentIndex)
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = currentPosition.coerceAtLeast(0))
    LaunchedEffect(locateRequest) {
        if (locateRequest > 0) query = ""
    }
    LaunchedEffect(reversed, query, locateRequest, chapters, currentIndex) {
        if (items.isNotEmpty()) {
            val position = if (query.isBlank()) currentPosition else 0
            if (position >= 0) listState.scrollToItem(position)
        }
    }
    // A remote never scrolls the list by touch, so open the directory on the row being read:
    // one down press then reaches the next chapter instead of walking through every header.
    val isTvPresentation = LocalUiPresentationConfig.current.isTv
    val currentChapterKey = remember(items, currentPosition) {
        (items.getOrNull(currentPosition) as? NovelChapterDirectoryItem.Chapter)?.key
    }
    val initialFocusRequester = remember { FocusRequester() }
    var hasRequestedInitialFocus by remember { mutableStateOf(false) }
    LaunchedEffect(isTvPresentation, currentChapterKey) {
        if (isTvPresentation && !hasRequestedInitialFocus && currentChapterKey != null) {
            withFrameNanos { }
            if (runCatching { initialFocusRequester.requestFocus() }.isSuccess) {
                hasRequestedInitialFocus = true
            }
        }
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier
            .fillMaxWidth()
            .testTag("novel-directory-content")
            .imePadding()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = dragModifier.fillMaxWidth(),
        ) {
            SharedNovelReaderSearchField(
                value = query,
                onValueChange = { query = it },
                placeholder = labels.search,
                clearContentDescription = labels.clear,
                modifier = Modifier.weight(1f),
            )
            IconButton(
                onClick = { reversed = !reversed },
                modifier = Modifier.testTag("novel-directory-reverse").semantics { selected = reversed },
            ) {
                Icon(
                    imageVector = ReaderPanelIcons.SortDesc,
                    contentDescription = labels.reverse,
                    tint = if (reversed) colors.accent else colors.contentSecondary,
                )
            }
        }
        LazyColumn(
            state = listState,
            verticalArrangement = Arrangement.spacedBy(2.dp),
            contentPadding = PaddingValues(top = 4.dp, bottom = 12.dp),
            modifier = Modifier.fillMaxWidth().weight(1f).testTag("novel-directory-list"),
        ) {
            items(items, key = NovelChapterDirectoryItem::key) { item ->
                when (item) {
                    is NovelChapterDirectoryItem.Header -> {
                        Text(
                            item.title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.accent,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                        )
                    }
                    is NovelChapterDirectoryItem.Chapter -> {
                        NovelChapterRow(
                            number = item.originalIndex + 1,
                            title = item.chapter.title ?: labels.unnamed,
                            state = novelChapterReadState(item.originalIndex, currentIndex),
                            onClick = { onChapterSelected(item.originalIndex) },
                            enabled = enabled,
                            modifier = Modifier
                                .testTag("novel-directory-chapter:${item.chapter.id}:${item.originalIndex}")
                                .then(
                                    if (item.key == currentChapterKey) {
                                        Modifier.focusRequester(initialFocusRequester)
                                    } else {
                                        Modifier
                                    },
                                ),
                            onTranslate = onChapterTranslate?.let { translate -> { translate(item.chapter) } },
                            isTranslated = item.chapter.isTranslated,
                            translationProgress = item.chapter.translationProgress,
                            translateContentDescription = translateContentDescription,
                            onDownload = onChapterDownload
                                ?.takeIf { !item.chapter.isDownloaded }
                                ?.let { download -> { download(item.chapter) } },
                            isDownloaded = item.chapter.isDownloaded,
                            downloadContentDescription = downloadContentDescription,
                            downloadedContentDescription = downloadedContentDescription,
                        )
                    }
                }
            }
        }
    }
}

internal fun novelChapterRowContentAlpha(state: NovelChapterReadState): Float =
    if (state == NovelChapterReadState.READ) 0.6f else 1f

/** A light row: read chapters fade, the current one gets a tinted background and an accent bar. */
@Composable
private fun NovelChapterRow(
    number: Int,
    title: String,
    state: NovelChapterReadState,
    onClick: () -> Unit,
    enabled: Boolean,
    modifier: Modifier,
    onTranslate: (() -> Unit)? = null,
    isTranslated: Boolean = false,
    translationProgress: Float? = null,
    translateContentDescription: String = "",
    onDownload: (() -> Unit)? = null,
    isDownloaded: Boolean = false,
    downloadContentDescription: String = "",
    downloadedContentDescription: String = "",
) {
    val colors = currentReaderPanelColors()
    val current = state == NovelChapterReadState.CURRENT
    val contentAlpha = novelChapterRowContentAlpha(state)
    val shape = RoundedCornerShape(12.dp)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .semantics { selected = current }
            .fillMaxWidth()
            .clip(shape)
            .background(if (current) colors.selectedContainer else Color.Transparent)
            // A remote has no pointer to show where it is, so the focused chapter needs an outline.
            // It stays before clickable: onFocusChanged only sees the focus target that follows it.
            .tvFocusable(shape = shape, addFocusTarget = false)
            .clickable(enabled = enabled, onClick = onClick)
            .heightIn(min = 48.dp),
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .height(24.dp)
                .background(if (current) colors.accent else Color.Transparent, RoundedCornerShape(2.dp)),
        )
        Text(
            text = number.toString(),
            style = MaterialTheme.typography.labelMedium,
            color = colors.contentSecondary.copy(alpha = colors.contentSecondary.alpha * contentAlpha),
            textAlign = TextAlign.End,
            modifier = Modifier
                .width(40.dp)
                .padding(end = 12.dp),
        )
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal,
            color = colors.content.copy(alpha = colors.content.alpha * contentAlpha),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(end = 8.dp),
        )
        if (onDownload != null) {
            IconButton(onClick = onDownload, modifier = Modifier.size(40.dp)) {
                Icon(
                    imageVector = ReaderPanelIcons.Download,
                    contentDescription = downloadContentDescription,
                    tint = colors.contentSecondary.copy(alpha = colors.contentSecondary.alpha * contentAlpha),
                    modifier = Modifier.size(20.dp),
                )
            }
        } else if (isDownloaded) {
            Icon(
                imageVector = ReaderPanelIcons.SaveOk,
                contentDescription = downloadedContentDescription,
                tint = colors.contentSecondary.copy(alpha = colors.contentSecondary.alpha * contentAlpha),
                modifier = Modifier
                    .padding(end = 10.dp)
                    .size(18.dp),
            )
        }
        if (onTranslate != null) {
            IconButton(onClick = onTranslate, modifier = Modifier.size(40.dp)) {
                if (translationProgress != null && !isTranslated) {
                    CircularProgressIndicator(
                        progress = { translationProgress },
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = colors.accent.copy(alpha = colors.accent.alpha * contentAlpha),
                    )
                } else {
                    val translateTint = if (isTranslated) colors.accent else colors.contentSecondary
                    Icon(
                        imageVector = ReaderPanelIcons.Translate,
                        contentDescription = translateContentDescription,
                        tint = translateTint.copy(alpha = translateTint.alpha * contentAlpha),
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

@Composable
fun SharedNovelReaderSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    clearContentDescription: String? = null,
    queryTag: String = "novel-search-query",
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.46f),
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.62f),
        ),
        modifier = modifier.heightIn(min = 46.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 46.dp)
                .padding(start = 12.dp, end = 4.dp),
        ) {
            Icon(
                imageVector = ReaderPanelIcons.Search,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(
                    color = MaterialTheme.colorScheme.onSurface,
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                modifier = Modifier
                    .weight(1f)
                    .testTag(queryTag)
                    .tvTextInputFocusEscape()
                    .padding(horizontal = 8.dp),
                decorationBox = { innerTextField ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (value.isEmpty()) {
                            Text(
                                text = placeholder,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.76f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        innerTextField()
                    }
                },
            )
            if (value.isNotEmpty()) {
                IconButton(
                    onClick = { onValueChange("") },
                    modifier = Modifier.size(36.dp).testTag("novel-search-clear"),
                ) {
                    Icon(
                        imageVector = ReaderPanelIcons.TtsClose,
                        contentDescription = clearContentDescription,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}
