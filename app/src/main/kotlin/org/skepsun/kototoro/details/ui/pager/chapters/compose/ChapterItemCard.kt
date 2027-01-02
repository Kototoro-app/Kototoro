package org.skepsun.kototoro.details.ui.pager.chapters.compose

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import org.skepsun.kototoro.R
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import android.text.format.DateUtils
import android.text.format.Formatter
import java.text.NumberFormat
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.ImageRequest
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import org.skepsun.kototoro.core.source.ChapterArtwork
import org.skepsun.kototoro.core.source.ChapterArtworkCodec
import org.skepsun.kototoro.core.ui.buttons.IconButton
import org.skepsun.kototoro.core.ui.progress.CircularProgressIndicator
import org.skepsun.kototoro.core.util.ext.mangaSourceExtra
import org.skepsun.kototoro.core.ui.adaptive.LocalUiPresentationConfig
import org.skepsun.kototoro.core.ui.adaptive.tvFocusable
import org.skepsun.kototoro.core.ui.adaptive.tvHorizontalEdgeGuard
import org.skepsun.kototoro.core.ui.chapters.ChapterCardData
import org.skepsun.kototoro.core.ui.chapters.EPISODE_THUMBNAIL_ASPECT_RATIO
import org.skepsun.kototoro.core.ui.chapters.PAGE_THUMBNAIL_ASPECT_RATIO
import org.skepsun.kototoro.core.ui.chapters.ChapterGridCard as SharedChapterGridCard
import org.skepsun.kototoro.core.ui.chapters.ChapterListCard as SharedChapterListCard
import org.skepsun.kototoro.details.domain.ChapterThumbnailResolver
import org.skepsun.kototoro.details.domain.LocalChapterStats
import org.skepsun.kototoro.details.domain.LocalChapterStatsResolver
import org.skepsun.kototoro.details.ui.model.ChapterListItem
import org.skepsun.kototoro.parsers.model.ContentChapter

/** Android resource and TV-focus adapters for the shared chapter cards. */
@Composable
fun ChapterListCard(
    item: ChapterListItem,
    isSelected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    focusRequester: FocusRequester? = null,
    modifier: Modifier = Modifier,
    /** Shows a download button at the end of the row; null hides it. */
    onDownload: (() -> Unit)? = null,
    /** Shows a translate button at the end of the row; null hides it. */
    onTranslate: (() -> Unit)? = null,
    /** Falls back to the chapter's first page when the source gives it no artwork. */
    showFirstPageThumbnail: Boolean = false,
    context: Context = LocalContext.current,
    isTvPresentation: Boolean = LocalUiPresentationConfig.current.isTv,
    thumbnailResolver: ChapterThumbnailResolver? = null,
    statsResolver: LocalChapterStatsResolver? = null,
    activeBranch: String? = null,
) {
    val artwork = remember(item.chapter.sourceData) {
        ChapterArtworkCodec.decode(item.chapter.sourceData)
    }
    val gridThumbnail = chapterThumbnail(
        item = item,
        artwork = artwork,
        showFirstPage = showFirstPageThumbnail,
        context = context,
        thumbnailResolver = thumbnailResolver,
    )
    SharedChapterListCard(
        item = item.cardData(
            context = context,
            includeVideoDuration = true,
            statsResolver = statsResolver,
            activeBranch = activeBranch,
        ),
        isSelected = isSelected,
        onClick = onClick,
        onLongClick = onLongClick,
        focusRequester = focusRequester,
        modifier = modifier,
        // The row's click target stops before the trailing buttons, so on a television RIGHT steps from
        // the title onto the download / translate buttons instead of leaving the panel.
        focusModifier = if (isTvPresentation) {
            Modifier.tvFocusable(shape = RoundedCornerShape(8.dp), borderWidth = 2.dp, addFocusTarget = false)
        } else {
            Modifier
        },
        thumbnail = gridThumbnail?.let { render -> { render(1f) } },
        thumbnailAspectRatio = chapterThumbnailAspectRatio(item, artwork != null),
        actions = if (onDownload != null || onTranslate != null) {
            {
                // Whatever the row ends with has nothing to its right. Without the guard RIGHT scrolls
                // the tab pager onto the next tab instead of simply stopping at the last button.
                val translateEndsTheRow = onDownload == null
                onTranslate?.let { translate ->
                    IconButton(
                        onClick = translate,
                        modifier = Modifier.size(40.dp)
                            .then(
                                if (isTvPresentation) {
                                    Modifier.tvFocusable(shape = CircleShape, addFocusTarget = false)
                                        .then(if (translateEndsTheRow) Modifier.tvHorizontalEdgeGuard(blockRight = true) else Modifier)
                                } else {
                                    Modifier
                                },
                            ),
                    ) {
                        val progress = item.translationProgress
                        if (progress != null && !item.isTranslated) {
                            // A translation is in flight (or a chapter was left half translated): show how far it got.
                            CircularProgressIndicator(
                                progress = { progress },
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.primary,
                                trackColor = MaterialTheme.colorScheme.surfaceVariant,
                            )
                        } else {
                            Icon(
                                painter = painterResource(R.drawable.ic_translate),
                                contentDescription = stringResource(R.string.translate_chapter),
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                }
                onDownload?.let { download ->
                    IconButton(
                        onClick = download,
                        modifier = Modifier.size(40.dp)
                            .then(
                                if (isTvPresentation) {
                                    Modifier.tvFocusable(shape = CircleShape, addFocusTarget = false)
                                        .tvHorizontalEdgeGuard(blockRight = true)
                                } else {
                                    Modifier
                                },
                            ),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_download),
                            contentDescription = stringResource(R.string.download),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
            }
        } else {
            null
        },
    )
}

@Composable
fun ChapterGridCard(
    item: ChapterListItem,
    isSelected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    focusRequester: FocusRequester? = null,
    modifier: Modifier = Modifier,
    showFirstPageThumbnail: Boolean = false,
    context: Context = LocalContext.current,
    isTvPresentation: Boolean = LocalUiPresentationConfig.current.isTv,
    thumbnailResolver: ChapterThumbnailResolver? = null,
    statsResolver: LocalChapterStatsResolver? = null,
    activeBranch: String? = null,
) {
    val artwork = remember(item.chapter.sourceData) {
        ChapterArtworkCodec.decode(item.chapter.sourceData)
    }
    SharedChapterGridCard(
        item = item.cardData(
            context = context,
            statsResolver = statsResolver,
            activeBranch = activeBranch,
        ),
        isSelected = isSelected,
        onClick = onClick,
        onLongClick = onLongClick,
        focusRequester = focusRequester,
        modifier = modifier,
        focusModifier = if (isTvPresentation) {
            Modifier.tvFocusable(shape = RoundedCornerShape(8.dp), borderWidth = 3.dp, addFocusTarget = false)
        } else {
            Modifier
        },
        thumbnail = chapterThumbnail(
            item = item,
            artwork = artwork,
            showFirstPage = showFirstPageThumbnail,
            context = context,
            thumbnailResolver = thumbnailResolver,
        ),
        thumbnailAspectRatio = chapterThumbnailAspectRatio(item, artwork != null),
        highlightCurrent = true,
    )
}

@Composable
private fun chapterThumbnail(
    item: ChapterListItem,
    artwork: ChapterArtwork?,
    showFirstPage: Boolean,
    context: Context,
    thumbnailResolver: ChapterThumbnailResolver?,
): (@Composable BoxScope.(alpha: Float) -> Unit)? {
    if (artwork == null) {
        return if (showFirstPage) firstPageThumbnail(item.chapter, context, thumbnailResolver) else null
    }
    val thumbnailUrl = artwork.posterUrl
    val request = remember(context, item.chapter.source.name, artwork) {
        val cacheKey = "${item.chapter.source.name}:$thumbnailUrl:${artwork.posterHeaders.hashCode()}"
        ImageRequest.Builder(context)
            .data(thumbnailUrl)
            .mangaSourceExtra(item.chapter.source)
            .httpHeaders(NetworkHeaders.Builder().apply {
                artwork.posterHeaders.forEach { (name, value) -> set(name, value) }
            }.build())
            .memoryCacheKey(cacheKey)
            .diskCacheKey(cacheKey)
            .build()
    }
    return { alpha ->
        val placeholder = chapterThumbnailAsyncPlaceholderColor(
            surfaceVariant = MaterialTheme.colorScheme.surfaceVariant,
            alpha = alpha,
        )?.let { color ->
            remember(color) { ColorPainter(color) }
        }
        AsyncImage(
            model = request,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            alpha = alpha,
            placeholder = placeholder,
            error = placeholder,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

/**
 * Color for Coil's `placeholder` / `error` [ColorPainter] on dimmed chapter thumbnails.
 * Coil applies `AsyncImage(alpha = alpha)` to the painter, so this keeps the un-dimmed 50%
 * `surfaceVariant` base to produce a single `0.5f * alpha` opacity (no `alpha * alpha` squaring).
 */
internal fun chapterThumbnailAsyncPlaceholderColor(surfaceVariant: Color, alpha: Float): Color? =
    if (alpha < 1f) surfaceVariant.copy(alpha = 0.5f) else null

/**
 * Color for the plain waiting [Box] before `ChapterThumbnailResolver` returns a model; because
 * no [AsyncImage] painter multiplies `alpha`, the waiting fill applies `0.5f * alpha` directly
 * to match [chapterThumbnailAsyncPlaceholderColor] rendered through `AsyncImage(alpha = alpha)`.
 */
internal fun chapterThumbnailWaitingPlaceholderColor(surfaceVariant: Color, alpha: Float): Color? =
    if (alpha < 1f) surfaceVariant.copy(alpha = 0.5f * alpha) else null

/** Source artwork keeps its landscape frame; the first-page fallback is portrait. */
private fun chapterThumbnailAspectRatio(item: ChapterListItem, hasArtwork: Boolean): Float {
    val isLocalVideo = item.chapter.source == org.skepsun.kototoro.core.model.LocalVideoSource
    return if (hasArtwork || isLocalVideo) EPISODE_THUMBNAIL_ASPECT_RATIO else PAGE_THUMBNAIL_ASPECT_RATIO
}

@EntryPoint
@InstallIn(SingletonComponent::class)
internal interface ChapterThumbnailEntryPoint {
    val chapterThumbnailResolver: ChapterThumbnailResolver
    val localChapterStatsResolver: LocalChapterStatsResolver
}

/** The chapter's first page, looked up only once the card is composed; null for chapters without pages to show. */
@Composable
private fun firstPageThumbnail(
    chapter: ContentChapter,
    context: Context,
    thumbnailResolver: ChapterThumbnailResolver?,
): (@Composable BoxScope.(alpha: Float) -> Unit)? {
    val resolver = thumbnailResolver ?: remember(context.applicationContext) {
        EntryPointAccessors.fromApplication<ChapterThumbnailEntryPoint>(context.applicationContext)
            .chapterThumbnailResolver
    }
    if (!resolver.supports(chapter)) return null
    return { alpha ->
        val image by produceState<Any?>(null, chapter.id, chapter.url) {
            value = resolver.thumbnail(chapter)
        }
        val surfaceVariant = MaterialTheme.colorScheme.surfaceVariant
        if (image != null) {
            val placeholder = chapterThumbnailAsyncPlaceholderColor(surfaceVariant, alpha)?.let { color ->
                remember(color) { ColorPainter(color) }
            }
            AsyncImage(
                model = image,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alpha = alpha,
                placeholder = placeholder,
                error = placeholder,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            chapterThumbnailWaitingPlaceholderColor(surfaceVariant, alpha)?.let { waitingColor ->
                Box(Modifier.fillMaxSize().background(waitingColor))
            }
        }
    }
}

@Composable
private fun ChapterListItem.cardData(
    context: Context,
    includeVideoDuration: Boolean = false,
    statsResolver: LocalChapterStatsResolver? = null,
    activeBranch: String? = null,
): ChapterCardData {
    val stats = downloadedStats(context, includeVideoDuration, statsResolver)
    val statsText = stats?.let {
        listOfNotNull(
            it.pages?.let { pages -> context.resources.getQuantityString(R.plurals.chapter_pages_count, pages, pages) },
            it.words?.let { words ->
                context.resources.getQuantityString(
                    R.plurals.chapter_words_count,
                    words,
                    NumberFormat.getInstance().format(words),
                )
            },
            it.bytes?.let { bytes -> Formatter.formatShortFileSize(context, bytes) },
            it.durationMillis?.let { DateUtils.formatElapsedTime((it / 1_000L).coerceAtLeast(1L)) },
        ).joinToString(" • ").ifEmpty { null }
    }
    return ChapterCardData(
        title = getTitle(context.resources),
        description = listOfNotNull(descriptionForFilter(activeBranch)?.takeIf(String::isNotBlank), statsText).joinToString(" • ").ifEmpty { null },
        isCurrent = isCurrent,
        isUnread = !isDimmed,
        isBookmarked = isBookmarked,
        isDownloaded = isDownloaded,
        isNew = isNew,
        isTranslated = isTranslated,
    )
}

/** Page count and size of a downloaded chapter, read from local storage once the card is composed (#703). */
@Composable
private fun ChapterListItem.downloadedStats(
    context: Context,
    includeVideoDuration: Boolean,
    statsResolver: LocalChapterStatsResolver?,
): LocalChapterStats? {
    if (!isDownloaded) return null
    val resolver = statsResolver ?: remember(context.applicationContext) {
        EntryPointAccessors.fromApplication<ChapterThumbnailEntryPoint>(context.applicationContext)
            .localChapterStatsResolver
    }
    return androidx.compose.runtime.key(chapter.id, chapter.url, videoStatsUri, includeVideoDuration) {
        produceState<LocalChapterStats?>(null) {
            val stats = resolver.stats(chapter, videoStatsUri)
            value = stats
            if (!includeVideoDuration) return@produceState
            resolver.videoDurationMillis(chapter, videoStatsUri)?.let { duration ->
                value = stats?.copy(durationMillis = duration)
                    ?: LocalChapterStats(pages = null, bytes = null, durationMillis = duration)
            }
        }.value
    }
}
