package org.skepsun.kototoro.search.ui.compose

import org.skepsun.kototoro.core.model.getContentType
import org.skepsun.kototoro.core.model.looksLikeLocalVideoContent
import org.skepsun.kototoro.parsers.model.ContentType
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import java.util.Locale
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.model.titleResId
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.ui.compose.rememberResolvedSourceTitle
import org.skepsun.kototoro.core.ui.preview.*
import org.skepsun.kototoro.core.ui.theme.isDarkTheme
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentChapter
import org.skepsun.kototoro.parsers.model.ContentRating

/** Android adapters supply source-aware Coil requests, localized values and panorama preview card. */
@Composable
internal fun SearchPreviewCard(
    content: Content,
    isLoading: Boolean,
    hasLoadError: Boolean,
    onClose: () -> Unit,
    onRetry: () -> Unit,
    onRead: () -> Unit,
    onOpenDetails: () -> Unit,
    onAddToFavorites: () -> Unit,
    onOpenChapter: (ContentChapter) -> Unit,
    modifier: Modifier = Modifier,
    style: TabletPreviewCardStyle = AppSettings.DEFAULT_TABLET_PREVIEW_CARD_STYLE,
    onShare: (() -> Unit)? = null,
) {
    // The branch picked in this preview; null follows the first chapter's.
    var branch by remember(content.id) { mutableStateOf<String?>(null) }
    val branches = remember(content.chapters) {
        org.skepsun.kototoro.core.ui.preview.tabletPreviewBranches(content.chapters.orEmpty()) { it.branch }
    }
    val groups = remember(content.chapters, branch) { content.resolvePreviewChapters(branch) }
    val count = content.chapters?.size ?: 0
    val firstSection = TabletPreviewSection(
        title = stringResource(if (groups.isSingleGroup) R.string.chapters else R.string.preview_latest_chapters),
        chapters = (if (groups.isSingleGroup) groups.earliest else groups.latest).map { previewChapterData(it) },
        countText = if (count > (if (groups.isSingleGroup) groups.earliest else groups.latest).size)
            stringResource(R.string.chapters_count_info, count) else null,
    )
    val sections = buildList {
        add(firstSection)
        if (!groups.isSingleGroup) add(TabletPreviewSection(
            stringResource(R.string.preview_first_chapters), groups.earliest.map { previewChapterData(it) },
        ))
    }
    val altTitle = remember(content.altTitles, content.title) {
        content.altTitles.firstOrNull { it.isNotBlank() && !it.equals(content.title, ignoreCase = true) }
    }
    val contentRatingLabel = content.contentRating
        ?.takeIf { it != ContentRating.SAFE }
        ?.let { stringResource(it.titleResId) }
    val updatedText = remember(content.chapters) { content.previewUpdatedText() }
    val data = TabletPreviewData(
        id = content.id,
        title = content.title,
        authors = content.previewAuthors(),
        sourceTitle = rememberResolvedSourceTitle(content.source),
        description = remember(content.description) { content.previewDescription() },
        tags = content.tags.map { it.title },
        ratingText = if (content.hasRating) String.format(Locale.getDefault(), "%.1f", content.rating * 10f) else null,
        chapterCountText = if (count > 0) stringResource(R.string.chapters_count_info, count) else null,
        statusLabel = content.state?.let { stringResource(it.titleResId) },
        chapterSections = sections,
        branches = branches,
        selectedBranch = groups.firstChapter?.branch,
        altTitle = altTitle,
        contentRatingLabel = contentRatingLabel,
        chapterCountValue = if (count > 0) count.toString() else null,
        updatedText = updatedText,
    )
    val isVideo = remember(content.source, content.url) {
        content.source.getContentType().let { it == ContentType.VIDEO || it == ContentType.HENTAI_VIDEO } ||
            content.looksLikeLocalVideoContent()
    }
    val labels = TabletPreviewLabels(
        close = stringResource(R.string.close),
        // A video work plays, as its details page's primary action says.
        read = stringResource(if (isVideo) R.string.play else R.string.read),
        details = stringResource(R.string.details),
        addToFavorites = stringResource(R.string.add_to_favourites),
        unavailable = stringResource(R.string.preview_details_unavailable),
        retry = stringResource(R.string.retry),
        about = stringResource(R.string.description),
        showMore = stringResource(R.string.show_more),
        showLess = stringResource(R.string.show_less),
        chaptersCaption = stringResource(R.string.chapters),
        statusCaption = stringResource(R.string.status),
        updatedCaption = stringResource(R.string.updated),
        ratingCaption = stringResource(R.string.rating),
        share = stringResource(R.string.share),
    )
    val request = rememberPreviewCoverRequest(content)
    val isDark = MaterialTheme.colorScheme.isDarkTheme()
    val borderColor = if (isDark) {
        Color.White.copy(alpha = 0.16f)
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.36f)
    }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, borderColor),
        shadowElevation = 10.dp,
    ) {
        TabletPreviewContent(
            data = data,
            labels = labels,
            cover = { imageModifier -> AsyncImage(request, null, contentScale = ContentScale.Crop, modifier = imageModifier) },
            icon = { icon ->
                when (icon) {
                    TabletPreviewIcon.CLOSE -> rememberVectorPainter(Icons.Default.Close)
                    TabletPreviewIcon.PLAY -> painterResource(R.drawable.ic_play)
                    TabletPreviewIcon.FAVOURITE -> painterResource(R.drawable.ic_heart_outline)
                    TabletPreviewIcon.RATING -> painterResource(R.drawable.ic_star_small)
                }
            },
            onClose = onClose,
            onRead = onRead,
            onOpenDetails = onOpenDetails,
            onAddToFavorites = onAddToFavorites,
            onOpenChapter = { id -> content.chapters?.firstOrNull { it.id == id }?.let(onOpenChapter) },
            isLoading = isLoading,
            hasLoadError = hasLoadError,
            onRetry = onRetry,
            onSelectBranch = { branch = it },
            style = style,
            onShare = onShare,
            shareIcon = { painterResource(R.drawable.ic_share) },
        )
    }
}
