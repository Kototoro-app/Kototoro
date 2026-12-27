package org.skepsun.kototoro.list.ui.compose

import android.net.Uri
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import org.skepsun.kototoro.core.prefs.CardProgressStyle
import org.skepsun.kototoro.core.prefs.InterfaceStyle
import org.skepsun.kototoro.core.ui.theme.LocalInterfaceStyle
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.util.ext.mangaExtra
import org.skepsun.kototoro.core.ui.compose.ContentSourceIcon
import org.skepsun.kototoro.core.ui.compose.ContentSourceResolvedIcon
import org.skepsun.kototoro.core.ui.compose.CompactContentCoverCornerRadius
import org.skepsun.kototoro.core.ui.compose.CompactContentCoverShape
import org.skepsun.kototoro.core.ui.compose.ContentCoverCornerRadius
import org.skepsun.kototoro.core.ui.compose.ContentCoverShape
import org.skepsun.kototoro.core.ui.compose.DeferredContentCoverBounds
import org.skepsun.kototoro.core.ui.compose.rememberDeferredContentCoverBounds
import org.skepsun.kototoro.core.ui.compose.unclippedBoundsInWindow
import org.skepsun.kototoro.core.model.getLocale
import org.skepsun.kototoro.core.ui.compose.compactPosterCardStyle
import org.skepsun.kototoro.list.domain.ReadingProgress
import org.skepsun.kototoro.list.ui.model.ContentGridModel
import org.skepsun.kototoro.list.ui.model.ContentListModel
import org.skepsun.kototoro.list.ui.model.ContentDetailedListModel
import org.skepsun.kototoro.list.ui.model.ContentCompactListModel
import org.skepsun.kototoro.list.ui.model.secondaryTitleText
import org.skepsun.kototoro.list.ui.model.supportingText
import org.skepsun.kototoro.list.ui.model.buildInfoText
import java.util.Locale
import androidx.compose.foundation.layout.Arrangement
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.observeAsState
import org.skepsun.kototoro.core.ui.compose.CompactPosterCardStyle
import org.skepsun.kototoro.core.ui.adaptive.LocalUiPresentationConfig
import org.skepsun.kototoro.core.ui.adaptive.tvFocusable
import org.skepsun.kototoro.core.model.isNsfw
import org.skepsun.kototoro.core.ui.compose.rememberResolvedSourceTitle
import org.skepsun.kototoro.core.ui.compose.rememberResolvedContentSource
import org.skepsun.kototoro.core.ui.compose.rememberSafePainter
import androidx.compose.animation.ExperimentalSharedTransitionApi
import org.skepsun.kototoro.core.ui.compose.LocalSharedTransitionScope
import org.skepsun.kototoro.core.ui.compose.LocalGlassDetailsMotion
import org.skepsun.kototoro.core.ui.compose.listCoverElement
import org.skepsun.kototoro.core.ui.compose.listCoverOverlayAlpha
import org.skepsun.kototoro.core.ui.compose.returningCover
import org.skepsun.kototoro.core.ui.compose.LocalNavAnimatedVisibilityScope
import org.skepsun.kototoro.core.ui.compose.contentCoverCacheKey
import org.skepsun.kototoro.core.ui.compose.HeroCoverSnapshotStore
import org.skepsun.kototoro.core.image.tvboxSearchCoverModel
import org.skepsun.kototoro.core.prefs.ProgressIndicatorMode.CHAPTERS_LEFT
import org.skepsun.kototoro.core.prefs.ProgressIndicatorMode.CHAPTERS_READ
import org.skepsun.kototoro.core.prefs.ProgressIndicatorMode.NONE
import org.skepsun.kototoro.core.prefs.ProgressIndicatorMode.PERCENT_LEFT
import org.skepsun.kototoro.core.prefs.ProgressIndicatorMode.PERCENT_READ
import java.io.File

data class ContentCardSourceMetadata(
    val originalSource: org.skepsun.kototoro.parsers.model.ContentSource,
    val resolvedSource: org.skepsun.kototoro.parsers.model.ContentSource,
    val languageText: String?,
)

internal fun contentCardSourceMetadata(
    originalSource: org.skepsun.kototoro.parsers.model.ContentSource,
    resolvedSource: org.skepsun.kototoro.parsers.model.ContentSource,
): ContentCardSourceMetadata = ContentCardSourceMetadata(
    originalSource = originalSource,
    resolvedSource = resolvedSource,
    languageText = resolvedSource.getLocale()
        ?.language
        ?.uppercase(Locale.ROOT)
        ?.takeIf(String::isNotBlank),
)

@Composable
private fun rememberContentCardSourceMetadata(
    source: org.skepsun.kototoro.parsers.model.ContentSource,
): ContentCardSourceMetadata {
    val resolvedSource = rememberResolvedContentSource(source)
    return remember(source, resolvedSource.name, resolvedSource.locale, resolvedSource.javaClass.name) {
        contentCardSourceMetadata(source, resolvedSource)
    }
}

/**
 * Card display settings. [badges] only says which badges a card shows; where each one sits is
 * fixed by its kind in core-ui (ContentCardStartGroupBadges), shared with the desktop cards.
 */
@Immutable
data class ContentCardUiPrefs(
    val badges: Set<String>,
    val showExtraInfo: Boolean = false,
    val cardProgressStyle: CardProgressStyle = CardProgressStyle.BOTTOM_BAR,
) {
    fun requiresSourceMetadata(): Boolean = "source" in badges || "language" in badges
}

/** Reads the current [ContentCardUiPrefs] from [AppSettings]. */
fun AppSettings.contentCardUiPrefs(): ContentCardUiPrefs = ContentCardUiPrefs(
    badges = cardBadges,
    showExtraInfo = showExtraInfoOnCards,
    cardProgressStyle = cardProgressStyle,
)

/** The preference keys a [ContentCardUiPrefs] is read from. */
val ContentCardUiPrefKeys = arrayOf(
    AppSettings.KEY_CARD_BADGES,
    AppSettings.KEY_SHOW_EXTRA_INFO_ON_CARDS,
    AppSettings.KEY_CARD_PROGRESS_STYLE,
)

@Composable
fun rememberContentCardUiPrefs(
    settings: AppSettings,
): ContentCardUiPrefs {
    val prefs by settings.observeAsState(*ContentCardUiPrefKeys) { contentCardUiPrefs() }
    return prefs
}

@Composable
fun KototoroContentCard(
    model: ContentListModel,
    isListLayout: Boolean = false,
    isSelected: Boolean = false,
    isHighlighted: Boolean = false,
    selectionModeActive: Boolean = false,
    sharedTransitionEnabled: Boolean = true,
    sharedElementInstanceKey: String? = null,
    cardStyle: CompactPosterCardStyle? = null,
    uiPrefs: ContentCardUiPrefs? = null,
    focusRequester: FocusRequester? = null,
    onFocused: (() -> Unit)? = null,
    onClick: (Rect?) -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (isListLayout) {
        if (model is ContentDetailedListModel) {
            KototoroContentCardDetailedList(
                item = model,
                isSelected = isSelected,
                isHighlighted = isHighlighted,
                sharedTransitionEnabled = sharedTransitionEnabled,
                sharedElementInstanceKey = sharedElementInstanceKey,
                uiPrefs = uiPrefs,
                focusRequester = focusRequester,
                onFocused = onFocused,
                onClick = onClick,
                onLongClick = onLongClick,
                modifier = modifier
            )
        } else if (model is ContentCompactListModel) {
            KototoroContentCardList(
                item = model,
                isSelected = isSelected,
                isHighlighted = isHighlighted,
                sharedTransitionEnabled = sharedTransitionEnabled,
                sharedElementInstanceKey = sharedElementInstanceKey,
                uiPrefs = uiPrefs,
                focusRequester = focusRequester,
                onFocused = onFocused,
                onClick = onClick,
                onLongClick = onLongClick,
                modifier = modifier
            )
        }
    } else {
        if (model is ContentGridModel) {
            KototoroContentCardGrid(
                item = model,
                isSelected = isSelected,
                isHighlighted = isHighlighted,
                sharedTransitionEnabled = sharedTransitionEnabled,
                sharedElementInstanceKey = sharedElementInstanceKey,
                cardStyle = cardStyle,
                uiPrefs = uiPrefs,
                focusRequester = focusRequester,
                onFocused = onFocused,
                onClick = onClick,
                onLongClick = onLongClick,
                modifier = modifier
            )
        }
    }
}

/**
 * Keeps a finished cover (artwork, badges, title, rim) as one texture until something on it changes. Scrolling
 * moves dozens of cards without changing them, and redrawing the many small shapes and texts of each took the
 * render thread longer than a frame from about five columns up. Nothing may be drawn outside the cover's bounds.
 */
private val CachedCoverLayer = Modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }

@OptIn(ExperimentalFoundationApi::class, ExperimentalSharedTransitionApi::class)
@Composable
fun KototoroContentCardGrid(
    item: ContentGridModel,
    isSelected: Boolean = false,
    isHighlighted: Boolean = false,
    showSourceInfo: Boolean = false, // Ignored in favor of new badge settings
    gridScale: Float = 1f,
    sharedTransitionEnabled: Boolean = true,
    sharedElementInstanceKey: String? = null,
    cardStyle: CompactPosterCardStyle? = null,
    compactOverlay: Boolean = false,
    cellContentPadding: PaddingValues = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
    uiPrefs: ContentCardUiPrefs? = null,
    focusRequester: FocusRequester? = null,
    onFocused: (() -> Unit)? = null,
    range: RangeSelectionCover? = null,
    onClick: (Rect?) -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val resolvedUiPrefs = uiPrefs ?: run {
        val settings = remember(context.applicationContext) { AppSettings(context.applicationContext) }
        rememberContentCardUiPrefs(settings)
    }

    val manga = item.manga
    val renderModel = remember(item) { item.toContentCardRenderModel() }
    val sourceMetadata = if (resolvedUiPrefs.requiresSourceMetadata()) {
        rememberContentCardSourceMetadata(manga.source)
    } else {
        null
    }
    val coverRequest = rememberContentCoverRequest(
        context = context,
        coverUrl = item.coverUrl,
        manga = manga,
        allowCrossfade = !sharedTransitionEnabled,
    )
    val posterStyle = cardStyle ?: compactPosterCardStyle(gridScale)
    val coverBounds = rememberDeferredContentCoverBounds()
    val badgeMetrics = remember(posterStyle.itemWidth, posterStyle.posterHeight) {
        contentCardBadgeMetricsFor(posterStyle.itemWidth, posterStyle.posterHeight)
    }
    val sharedTransitionScope = LocalSharedTransitionScope.current
    val animatedVisibilityScope = LocalNavAnimatedVisibilityScope.current
    val glassMotion = LocalGlassDetailsMotion.current
    val sharedKey = remember(item.id, sharedElementInstanceKey) {
        contentListSharedElementKey(item, sharedElementInstanceKey)
    }
    val sharedState = if (sharedTransitionEnabled && sharedTransitionScope != null && animatedVisibilityScope != null) {
        with(sharedTransitionScope) { rememberSharedContentState(sharedKey) }
    } else null

    val isIosStyle = LocalInterfaceStyle.current == InterfaceStyle.IOS
    val cardShape = RoundedCornerShape(posterStyle.cornerRadius)
    val cardRadius = posterStyle.cornerRadius
    val tvFocusModifier = rememberTvContentCardFocusModifier(cardShape, focusRequester, onFocused)
    val rimBorderBrush = rememberCoverRimBorderBrush(isIosStyle)

    val metadataText = if (!compactOverlay && resolvedUiPrefs.showExtraInfo) {
        val infoText = remember(item.manga.state, item.manga.chapters?.size, item.manga.tags,
            item.source, item.useEpisodeCount, renderModel.scoreText, context) { item.buildInfoText(context) }
        remember(infoText, renderModel.subtitle) {
            listOfNotNull(infoText?.takeIf { it.isNotBlank() }, renderModel.subtitle?.takeIf { it.isNotBlank() })
                .joinToString(separator = " · ")
        }
    } else null
    val hasProgressBar = resolvedUiPrefs.cardProgressStyle == CardProgressStyle.BOTTOM_BAR &&
        (renderModel.progress?.let { it.isValid() && it.percent > 0f } == true)
    // On the cover title the bar would touch the last line; lift the title by the bar's height.
    val titleBottomInset = if (compactOverlay && hasProgressBar) ContentCardBottomProgressBarHeight else 0.dp

    ContentPosterCard(
        model = ContentCardPresentation(renderModel.id, renderModel.title, supportingText = metadataText),
        caption = item.recommendationReason,
        onClick = { onClick(coverBounds.currentBounds()) },
        onLongClick = onLongClick,
        modifier = modifier,
        isSelected = isSelected,
        range = range,
        isHighlighted = isHighlighted,
        cellContentPadding = cellContentPadding,
        focusModifier = tvFocusModifier,
        style = posterStyle,
        rimBorderBrush = rimBorderBrush,
        compactOverlay = compactOverlay,
        titleBottomInset = titleBottomInset,
        isFolder = renderModel.folderSize > 0,
        coverModifier = if (sharedTransitionEnabled) {
            CachedCoverLayer.onGloballyPositioned { coordinates ->
                coverBounds.updateCoordinates(coordinates)
            }
        } else CachedCoverLayer,
        coverElementModifier = if (sharedState != null && sharedTransitionScope != null && animatedVisibilityScope != null) {
            with(sharedTransitionScope) {
                listCoverElement(sharedKey, animatedVisibilityScope, cardRadius, state = sharedState)
            }
        } else Modifier,
        overlayModifier = Modifier.listCoverOverlayAlpha(sharedState, sharedKey, glassMotion),
        cover = {
            ContentCardCoverOrFolderCollage(
                context = context,
                renderModel = renderModel,
                coverRequest = coverRequest,
                sharedKey = sharedKey,
                sharedTransitionEnabled = sharedTransitionEnabled,
            )
        },
        overlays = {
            val ringOnTop = compactOverlay && resolvedUiPrefs.cardProgressStyle == CardProgressStyle.CIRCULAR_BADGE
            ContentCardCoverBadges(
                prefs = resolvedUiPrefs,
                item = renderModel,
                sourceMetadata = sourceMetadata,
                metrics = badgeMetrics,
                edgePadding = 5.dp,
                // The bottom-end corner belongs to the title on the cover; the ring joins the end group.
                endFooter = renderModel.progress?.takeIf { ringOnTop }?.let { progress ->
                    {
                        ContentCardReadingProgressIndicator(
                            progress,
                            Modifier.size(badgeMetrics.progressSize),
                            diameter = badgeMetrics.progressSize,
                        )
                    }
                },
            )
        },
        progress = {
            when (resolvedUiPrefs.cardProgressStyle) {
                CardProgressStyle.BOTTOM_BAR -> {
                    if (renderModel.progress != null) {
                        ContentCardBottomProgressBar(
                            progress = renderModel.progress,
                            modifier = Modifier.align(Alignment.BottomCenter),
                        )
                    }
                }
                CardProgressStyle.CIRCULAR_BADGE -> {
                    if (!compactOverlay && range?.active != true) {
                        ContentCardCoverProgressIndicator(
                            progress = renderModel.progress,
                            hasBottomRightBadge = false,
                            metrics = badgeMetrics,
                            modifier = Modifier.align(Alignment.BottomEnd),
                        )
                    }
                }
            }
        },
    )

}

@Composable
fun ContentCardBottomProgressBar(
    progress: ReadingProgress,
    modifier: Modifier = Modifier,
) {
    if (!progress.isValid()) return
    ContentCardBottomProgressBar(progress.percent, modifier, completed = progress.isCompleted())
}

@Composable
fun ContentCardReadingProgressIndicator(
    progress: ReadingProgress,
    modifier: Modifier = Modifier,
    diameter: Dp = Dp.Unspecified,
) {
    if (!progress.isValid()) return
    val label = remember(progress) {
        when (progress.mode) {
            NONE -> ""
            PERCENT_READ -> "${ReadingProgress.percentToString(progress.percent)}%"
            PERCENT_LEFT -> "-${ReadingProgress.percentToString(progress.percentLeft)}%"
            CHAPTERS_READ -> progress.chapters.toString()
            CHAPTERS_LEFT -> "-${progress.chaptersLeft}"
        }
    }
    ContentCardReadingProgressRing(
        percent = progress.percent,
        completed = progress.isCompleted(),
        label = label,
        completedIcon = painterResource(id = R.drawable.ic_check),
        modifier = modifier,
        diameter = diameter,
    )
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalSharedTransitionApi::class)
@Composable
fun KototoroContentCardList(
    item: org.skepsun.kototoro.list.ui.model.ContentCompactListModel,
    isSelected: Boolean = false,
    isHighlighted: Boolean = false,
    sharedTransitionEnabled: Boolean = true,
    sharedElementInstanceKey: String? = null,
    uiPrefs: ContentCardUiPrefs? = null,
    focusRequester: FocusRequester? = null,
    onFocused: (() -> Unit)? = null,
    range: RangeSelectionCover? = null,
    onClick: (Rect?) -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
    showSourceInSubtitle: Boolean = false,
) {
    val context = LocalContext.current
    val resolvedUiPrefs = uiPrefs ?: run {
        val settings = remember(context.applicationContext) { AppSettings(context.applicationContext) }
        rememberContentCardUiPrefs(settings)
    }
    val coverBounds = rememberDeferredContentCoverBounds()
    val coverRequest = rememberContentCoverRequest(
        context = context,
        coverUrl = item.coverUrl,
        manga = item.manga,
        allowCrossfade = !sharedTransitionEnabled,
    )
    val renderModel = remember(item) { item.toContentCardRenderModel() }
    val subtitle = if (showSourceInSubtitle) {
        contentCardSubtitleWithSource(renderModel.subtitle, rememberResolvedSourceTitle(item.manga.source))
    } else {
        renderModel.subtitle
    }
    val sourceMetadata = if (resolvedUiPrefs.requiresSourceMetadata()) {
        rememberContentCardSourceMetadata(item.manga.source)
    } else {
        null
    }
    val badgeMetrics = remember { contentCardBadgeMetricsFor(48.dp) }
    val sharedTransitionScope = LocalSharedTransitionScope.current
    val animatedVisibilityScope = LocalNavAnimatedVisibilityScope.current
    val glassMotion = LocalGlassDetailsMotion.current
    val sharedKey = remember(item.id, sharedElementInstanceKey) {
        contentListSharedElementKey(item, sharedElementInstanceKey)
    }
    val sharedState = if (sharedTransitionEnabled && sharedTransitionScope != null && animatedVisibilityScope != null) {
        with(sharedTransitionScope) { rememberSharedContentState(sharedKey) }
    } else null
    val isIosStyle = LocalInterfaceStyle.current == InterfaceStyle.IOS
    val cardShape = RoundedCornerShape(16.dp)
    val tvFocusModifier = rememberTvContentCardFocusModifier(cardShape, focusRequester, onFocused)
    val rimBorderBrush = rememberCoverRimBorderBrush(isIosStyle)

    ContentCompactCard(
        model = ContentCardPresentation(renderModel.id, renderModel.title, subtitle, renderModel.supportingText),
        onClick = { onClick(coverBounds.currentBounds()) },
        onLongClick = onLongClick,
        modifier = modifier,
        isSelected = isSelected,
        range = range,
        isHighlighted = isHighlighted,
        focusModifier = tvFocusModifier,
        cover = {
            Box(
                modifier = Modifier
                    .size(48.dp, 72.dp)
                    .rangeSelectionCover(range, isSelected, CompactContentCoverShape)
                    .then(
                        if (sharedTransitionEnabled) {
                            Modifier.onGloballyPositioned { coordinates ->
                                coverBounds.updateCoordinates(coordinates)
                            }
                        } else Modifier,
                    )
                    .clip(CompactContentCoverShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .border(
                        width = 0.5.dp,
                        brush = rimBorderBrush,
                        shape = CompactContentCoverShape,
                    )
            ) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .then(
                            if (sharedState != null && sharedTransitionScope != null && animatedVisibilityScope != null) {
                                with(sharedTransitionScope) {
                                    listCoverElement(
                                        sharedKey,
                                        animatedVisibilityScope,
                                        CompactContentCoverCornerRadius,
                                        state = sharedState,
                                    )
                                }
                            } else Modifier,
                        )
                        .clip(CompactContentCoverShape),
                ) {
                    ContentCardCoverOrFolderCollage(
                        context = context,
                        renderModel = renderModel,
                        coverRequest = coverRequest,
                        sharedKey = sharedKey,
                        sharedTransitionEnabled = sharedTransitionEnabled,
                    )
                }
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .listCoverOverlayAlpha(sharedState, sharedKey, glassMotion),
                ) {
                    ContentCardCoverBadges(
                        prefs = resolvedUiPrefs,
                        item = renderModel,
                        sourceMetadata = sourceMetadata,
                        metrics = badgeMetrics,
                        edgePadding = 2.dp,
                    )
                    when (resolvedUiPrefs.cardProgressStyle) {
                        CardProgressStyle.BOTTOM_BAR -> {
                            if (renderModel.progress != null) {
                                ContentCardBottomProgressBar(
                                    progress = renderModel.progress,
                                    modifier = Modifier.align(Alignment.BottomCenter),
                                )
                            }
                        }
                        CardProgressStyle.CIRCULAR_BADGE -> {
                            if (range?.active != true) ContentCardCoverProgressIndicator(
                                progress = renderModel.progress,
                                hasBottomRightBadge = false,
                                metrics = badgeMetrics,
                                modifier = Modifier.align(Alignment.BottomEnd),
                            )
                        }
                    }
                }
            }

        },
        status = {
            ContentCardStatusRow(counter = renderModel.counter, progress = renderModel.progress,
                modifier = Modifier.padding(top = 5.dp))
        },
    )
}

@Composable
fun ContentCardCornerBadges(
    badges: Set<String>,
    item: ContentGridModel,
    sourceMetadata: ContentCardSourceMetadata? = null,
    corner: Alignment,
    cardRadius: androidx.compose.ui.unit.Dp,
    metrics: ContentCardBadgeMetrics = ContentCardBadgeMetrics(),
    attachedToTitleEdge: Boolean = false,
    progressStyle: CardProgressStyle = CardProgressStyle.BOTTOM_BAR,
    modifier: Modifier = Modifier,
) {
    if (badges.isEmpty()) return
    val requiresSource = "source" in badges || "language" in badges
    val effectiveSourceMetadata = if (requiresSource) {
        sourceMetadata ?: rememberContentCardSourceMetadata(item.manga.source)
    } else {
        sourceMetadata
    }
    ContentCardCornerBadges(
        badges = badges,
        item = remember(item) { item.toContentCardRenderModel() },
        sourceMetadata = effectiveSourceMetadata,
        corner = corner,
        cardRadius = cardRadius,
        metrics = metrics,
        attachedToTitleEdge = attachedToTitleEdge,
        progressStyle = progressStyle,
        modifier = modifier,
    )
}

@Composable
private fun ContentCardCornerBadges(
    badges: Set<String>,
    item: ContentCardRenderModel,
    sourceMetadata: ContentCardSourceMetadata?,
    corner: Alignment,
    cardRadius: androidx.compose.ui.unit.Dp,
    metrics: ContentCardBadgeMetrics = ContentCardBadgeMetrics(),
    attachedToTitleEdge: Boolean = false,
    progressStyle: CardProgressStyle = CardProgressStyle.BOTTOM_BAR,
    modifier: Modifier = Modifier,
) {
    if (badges.isEmpty()) return
    val shown = shownCardBadges(badges, item, sourceMetadata, progressStyle, corner.toContentCardCorner())
    val showCounter = "counter" in badges && item.counter > 0
    if (!showCounter && shown.isEmpty()) return
    val isIosStyle = LocalInterfaceStyle.current == InterfaceStyle.IOS
    val ordered = ContentCardBadgeOrder.filter { it in shown }
    ContentCardBadgeGroup(
        isIosStyle = isIosStyle,
        metrics = metrics,
        modifier = modifier,
        counter = if (showCounter) contentCardCounterLabel(item.counter) else null,
        neutral = if (ordered.isEmpty()) null else { color ->
            ordered.forEach { key ->
                ContentCardBadgeCell(metrics) { ContentCardBadgeItem(key, item, sourceMetadata, metrics, color, isIosStyle) }
            }
        },
    )
}

/**
 * Android's cover badges on the shared two-group layout (core-ui ContentCardBadgeGroups): the
 * selected badges that have something to show for [item], placed by kind, with the unread counter
 * leading the end group and the score shown whenever the work has one. [endFooter] stacks under
 * the end group, for the circular progress ring when the title sits on the cover.
 */
@Composable
fun BoxScope.ContentCardCoverBadges(
    prefs: ContentCardUiPrefs,
    item: ContentCardRenderModel,
    sourceMetadata: ContentCardSourceMetadata?,
    metrics: ContentCardBadgeMetrics,
    edgePadding: androidx.compose.ui.unit.Dp,
    endFooter: (@Composable () -> Unit)? = null,
) {
    val isIosStyle = LocalInterfaceStyle.current == InterfaceStyle.IOS
    val shown = remember(prefs, item, sourceMetadata) {
        // The reading status belongs to the end group, so it is judged for the top-end corner.
        shownCardBadges(prefs.badges + "score" + "folder", item, sourceMetadata, prefs.cardProgressStyle, ContentCardCorner.TOP_END)
    }
    ContentCardBadgeGroups(
        shown = shown,
        counter = contentCardCounterLabel(item.counter),
        isIosStyle = isIosStyle,
        metrics = metrics,
        edgePadding = edgePadding,
        endFooter = endFooter,
    ) { key, color ->
        ContentCardBadgeItem(key, item, sourceMetadata, metrics, color, isIosStyle)
    }
}

/** The keys of [badges] that have something to draw for [item]; the unread counter is not one of them. */
private fun shownCardBadges(
    badges: Set<String>,
    item: ContentCardRenderModel,
    sourceMetadata: ContentCardSourceMetadata?,
    progressStyle: CardProgressStyle,
    corner: ContentCardCorner?,
): Set<String> = badges.filterTo(LinkedHashSet()) { key ->
    when (key) {
        "tracker" -> item.metadataTrackingService != null
        "favorite" -> item.isFavorite
        "saved" -> item.isSaved
        "source" -> sourceMetadata?.resolvedSource != null
        "language" -> !sourceMetadata?.languageText.isNullOrBlank()
        "score" -> !item.scoreText.isNullOrBlank()
        "pin" -> item.isPinned
        "folder" -> item.folderSize > 0
        "nsfw" -> item.isNsfw
        "reading_status" -> shouldDrawReadingStatusBadge(
            status = item.readingStatus,
            progressStyle = progressStyle,
            corner = corner ?: ContentCardCorner.TOP_START,
            cornerBadges = badges,
        )
        else -> false
    }
}

/**
 * Share of the round source cell the artwork fills. At 0.8 a square icon with the usual 4dp corners
 * stays inside the circle; at full size the circle cut its corners off.
 */
private const val ContentCardSourceArtworkScale = 0.8f

/** Draws one badge [key] of [item] inside a group; [contentColor] is the group's plate content colour. */
@Composable
private fun ContentCardBadgeItem(
    key: String,
    item: ContentCardRenderModel,
    sourceMetadata: ContentCardSourceMetadata?,
    metrics: ContentCardBadgeMetrics,
    contentColor: Color,
    isIosStyle: Boolean,
) {
    when (key) {
        // Source and tracker icons are drawn bare (ContentCardBareBadges), as tall as a capsule.
        "tracker" -> item.metadataTrackingService?.let { service ->
            Icon(
                painter = rememberSafePainter(service.iconResId),
                contentDescription = service.name,
                tint = Color.Unspecified,
                modifier = Modifier.size(contentCardBadgeHeight(metrics)),
            )
        }
        "favorite" -> Icon(
            painter = painterResource(id = R.drawable.ic_heart_outline),
            contentDescription = "Favourite",
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(metrics.iconSize),
        )
        "saved" -> Icon(
            painter = painterResource(id = R.drawable.ic_storage),
            contentDescription = "Local/Saved",
            // Same theme accent as the heart and pin badges (#560).
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(metrics.iconSize),
        )
        "source" -> sourceMetadata?.resolvedSource?.let { source ->
            // A round cell on the neutral plate with the icon inside it. Artwork is drawn at
            // [ContentCardSourceArtworkScale] of the cell, so a rounded-square app icon keeps its
            // corners inside the circle instead of being cut by it; a source without artwork shows
            // its letter/glyph stand-in at the capsule's icon size. On its own (no capsule beside
            // it) the plate makes it a small round chip that still reads on a busy cover.
            var showsArtwork by remember(source.name) { mutableStateOf(false) }
            val slot = contentCardBadgeHeight(metrics)
            val plate = contentCardBadgeColors(ContentCardBadgeTone.NEUTRAL, isIosStyle).container
            Box(
                modifier = Modifier
                    .size(slot)
                    .clip(CircleShape)
                    .background(plate),
                contentAlignment = Alignment.Center,
            ) {
                ContentSourceResolvedIcon(
                    source = source,
                    contentDescription = source.name,
                    modifier = Modifier.size(if (showsArtwork) slot * ContentCardSourceArtworkScale else metrics.iconSize),
                    onArtworkChange = { showsArtwork = it },
                )
            }
        }
        "language" -> sourceMetadata?.languageText?.let { ContentCardBadgeText(it, contentColor, metrics) }
        "score" -> item.scoreText?.let { ContentCardBadgeText(it, contentColor, metrics) }
        // The NSFW mark is the app's NSFW glyph (the one on the rating filter), sized like the other
        // icon badges and kept in its warning colour. As text, "18+" was the widest item of the
        // capsule and read as a second number beside the unread counter.
        "nsfw" -> Icon(
            painter = painterResource(id = R.drawable.ic_nsfw),
            contentDescription = stringResource(R.string.badge_nsfw),
            tint = contentCardNsfwLabelColor(isIosStyle),
            modifier = Modifier.size(metrics.iconSize),
        )
        "pin" -> Icon(
            painter = painterResource(id = R.drawable.ic_pin),
            contentDescription = stringResource(R.string.pin),
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(metrics.iconSize),
        )
        // A favourites folder: the folder glyph and how many works it holds.
        "folder" -> androidx.compose.foundation.layout.Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(2.dp),
        ) {
            Icon(
                painter = painterResource(id = R.drawable.ic_folder),
                contentDescription = stringResource(R.string.favourites_folder),
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(metrics.iconSize),
            )
            ContentCardBadgeText(item.folderSize.toString(), contentColor, metrics)
        }
        "reading_status" -> item.readingStatus?.let { status ->
            ContentCardReadingStatusBadge(status = status, metrics = metrics)
        }
    }
}

/**
 * The one capsule a hero/feed carousel poster shows, at its top end like the grid's state group:
 * the unread counter, the reading status when selected in [cardBadges], and the NSFW mark, which
 * the carousels have always shown whether selected or not. [withScore] adds the score item.
 */
fun carouselEndBadges(cardBadges: Set<String>, withScore: Boolean = false): Set<String> = buildSet {
    add("counter")
    if ("reading_status" in cardBadges) add("reading_status")
    if (withScore) add("score")
    add("nsfw")
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalSharedTransitionApi::class)
@Composable
fun KototoroContentCardDetailedList(
    item: org.skepsun.kototoro.list.ui.model.ContentDetailedListModel,
    isSelected: Boolean = false,
    isHighlighted: Boolean = false,
    sharedTransitionEnabled: Boolean = true,
    sharedElementInstanceKey: String? = null,
    uiPrefs: ContentCardUiPrefs? = null,
    focusRequester: FocusRequester? = null,
    onFocused: (() -> Unit)? = null,
    range: RangeSelectionCover? = null,
    onClick: (Rect?) -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
    showSourceInSubtitle: Boolean = false,
) {
    val context = LocalContext.current
    val resolvedUiPrefs = uiPrefs ?: run {
        val settings = remember(context.applicationContext) { AppSettings(context.applicationContext) }
        rememberContentCardUiPrefs(settings)
    }
    val coverBounds = rememberDeferredContentCoverBounds()
    val coverRequest = rememberContentCoverRequest(
        context = context,
        coverUrl = item.coverUrl,
        manga = item.manga,
        allowCrossfade = !sharedTransitionEnabled,
    )
    val renderModel = remember(item) { item.toContentCardRenderModel() }
    val subtitle = if (showSourceInSubtitle) {
        contentCardSubtitleWithSource(renderModel.subtitle, rememberResolvedSourceTitle(item.manga.source))
    } else {
        renderModel.subtitle
    }
    val sourceMetadata = if (resolvedUiPrefs.requiresSourceMetadata()) {
        rememberContentCardSourceMetadata(item.manga.source)
    } else {
        null
    }
    val badgeMetrics = remember { contentCardBadgeMetricsFor(80.dp) }
    val sharedTransitionScope = LocalSharedTransitionScope.current
    val animatedVisibilityScope = LocalNavAnimatedVisibilityScope.current
    val glassMotion = LocalGlassDetailsMotion.current
    val sharedKey = remember(item.id, sharedElementInstanceKey) {
        contentListSharedElementKey(item, sharedElementInstanceKey)
    }
    val sharedState = if (sharedTransitionEnabled && sharedTransitionScope != null && animatedVisibilityScope != null) {
        with(sharedTransitionScope) { rememberSharedContentState(sharedKey) }
    } else null
    val isIosStyle = LocalInterfaceStyle.current == InterfaceStyle.IOS
    val cardShape = RoundedCornerShape(16.dp)
    val tvFocusModifier = rememberTvContentCardFocusModifier(cardShape, focusRequester, onFocused)
    val rimBorderBrush = rememberCoverRimBorderBrush(isIosStyle)

    Column(
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    color = when {
                        isSelected && range == null -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f)
                        isHighlighted -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.24f)
                        else -> Color.Transparent
                    },
                    shape = cardShape,
                )
                .then(
                    if (isHighlighted) {
                        Modifier.border(2.dp, MaterialTheme.colorScheme.primary, cardShape)
                    } else {
                        Modifier
                    },
                )
                .then(tvFocusModifier)
                .semantics { selected = isSelected }
                .rangeLongClick(range, onLongClick)
                .combinedClickable(
                    onClick = { onClick(coverBounds.currentBounds()) },
                    onLongClick = onLongClick.takeIf { range == null },
                )
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(80.dp, 120.dp)
                    .rangeSelectionCover(range, isSelected, ContentCoverShape)
                    .then(
                        if (sharedTransitionEnabled) {
                            Modifier.onGloballyPositioned { coordinates ->
                                coverBounds.updateCoordinates(coordinates)
                            }
                        } else Modifier,
                    )
                    .clip(ContentCoverShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .border(
                        width = 0.5.dp,
                        brush = rimBorderBrush,
                        shape = ContentCoverShape,
                    )
            ) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .then(
                            if (sharedState != null && sharedTransitionScope != null && animatedVisibilityScope != null) {
                                with(sharedTransitionScope) {
                                    listCoverElement(sharedKey, animatedVisibilityScope, state = sharedState)
                                }
                            } else Modifier,
                        )
                        .clip(ContentCoverShape),
                ) {
                    ContentCardCoverOrFolderCollage(
                        context = context,
                        renderModel = renderModel,
                        coverRequest = coverRequest,
                        sharedKey = sharedKey,
                        sharedTransitionEnabled = sharedTransitionEnabled,
                    )
                }
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .listCoverOverlayAlpha(sharedState, sharedKey, glassMotion),
                ) {
                    ContentCardCoverBadges(
                        prefs = resolvedUiPrefs,
                        item = renderModel,
                        sourceMetadata = sourceMetadata,
                        metrics = badgeMetrics,
                        edgePadding = 4.dp,
                    )
                    when (resolvedUiPrefs.cardProgressStyle) {
                        CardProgressStyle.BOTTOM_BAR -> {
                            if (renderModel.progress != null) {
                                ContentCardBottomProgressBar(
                                    progress = renderModel.progress,
                                    modifier = Modifier.align(Alignment.BottomCenter),
                                )
                            }
                        }
                        CardProgressStyle.CIRCULAR_BADGE -> {
                            if (range?.active != true) ContentCardCoverProgressIndicator(
                                progress = renderModel.progress,
                                hasBottomRightBadge = false,
                                metrics = badgeMetrics,
                                modifier = Modifier.align(Alignment.BottomEnd),
                            )
                        }
                    }
                }
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 16.dp)
            ) {
                Text(
                    text = renderModel.title,
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.SemiBold,
                        lineHeight = 22.sp,
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle.orEmpty(),
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = FontWeight.Medium,
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
                if (!renderModel.supportingText.isNullOrBlank()) {
                    SupportingText(
                        text = renderModel.supportingText.orEmpty(),
                        maxWrappedLines = 2,
                        modifier = Modifier.padding(top = 3.dp),
                    )
                }
                if (renderModel.authorText.isNotBlank()) {
                    Text(
                        text = renderModel.authorText,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 3.dp)
                    )
                }

                if (renderModel.tagsText.isNotBlank()) {
                    Text(
                        text = renderModel.tagsText,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontSize = 11.5.sp,
                            lineHeight = 15.sp,
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.70f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
                ContentCardStatusRow(
                    counter = renderModel.counter,
                    progress = renderModel.progress,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
        HorizontalDivider(
            modifier = Modifier.padding(start = 112.dp),
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
        )
    }
}

fun ContentListModel.asBadgeModel(
    isFavorite: Boolean = false,
    isSaved: Boolean = false,
): ContentGridModel = ContentGridModel(
    manga = manga,
    override = override,
    subtitle = null,
    counter = counter,
    id = id,
    progress = when (this) {
        is ContentGridModel -> progress
        is ContentDetailedListModel -> progress
        is ContentCompactListModel -> progress
    },
    isFavorite = isFavorite,
    isSaved = isSaved,
    isPinned = isPinned,
    metadataTrackingService = metadataTrackingService,
    scoreText = scoreText,
)

fun hasVisibleCardBadges(
    badges: Set<String>,
    item: ContentCardRenderModel,
    sourceMetadata: ContentCardSourceMetadata? = null,
    progressStyle: CardProgressStyle = CardProgressStyle.BOTTOM_BAR,
    corner: ContentCardCorner = ContentCardCorner.TOP_START,
): Boolean {
    if (badges.isEmpty()) return false
    val resolvedSource = sourceMetadata?.resolvedSource
    val langText = sourceMetadata?.languageText
    return ("tracker" in badges && item.metadataTrackingService != null) ||
        ("favorite" in badges && item.isFavorite) ||
        ("saved" in badges && item.isSaved) ||
        ("source" in badges && resolvedSource != null) ||
        ("language" in badges && !langText.isNullOrBlank()) ||
        ("counter" in badges && item.counter > 0) ||
        ("score" in badges && !item.scoreText.isNullOrBlank()) ||
        ("pin" in badges && item.isPinned) ||
        ("nsfw" in badges && item.isNsfw) ||
        shouldDrawReadingStatusBadge(item.readingStatus, progressStyle, corner, badges)
}

fun hasVisibleCardBadges(
    badges: Set<String>,
    item: ContentListModel,
    sourceMetadata: ContentCardSourceMetadata? = null,
    progressStyle: CardProgressStyle = CardProgressStyle.BOTTOM_BAR,
    corner: ContentCardCorner = ContentCardCorner.TOP_START,
): Boolean = hasVisibleCardBadges(
    badges = badges,
    item = item.toContentCardRenderModel(),
    sourceMetadata = sourceMetadata,
    progressStyle = progressStyle,
    corner = corner,
)

@Composable
fun ContentCardCoverProgressIndicator(
    progress: ReadingProgress?,
    hasBottomRightBadge: Boolean,
    metrics: ContentCardBadgeMetrics = ContentCardBadgeMetrics(),
    modifier: Modifier = Modifier,
) {
    progress ?: return
    val badgeReservedHeight = if (hasBottomRightBadge) {
        with(androidx.compose.ui.platform.LocalDensity.current) { metrics.textSize.toDp() } +
            (metrics.containerVerticalPadding * 2) +
            metrics.progressSpacing
    } else {
        0.dp
    }
    ContentCardReadingProgressIndicator(
        progress = progress,
        modifier = modifier
            .padding(
                end = metrics.progressAnchorInset,
                bottom = metrics.progressAnchorInset + badgeReservedHeight,
            )
            .size(metrics.progressSize),
        diameter = metrics.progressSize,
    )
}

@Composable
fun ContentCardCoverProgressIndicator(
    progress: ReadingProgress?,
    bottomRightBadges: Set<String>,
    metrics: ContentCardBadgeMetrics = ContentCardBadgeMetrics(),
    modifier: Modifier = Modifier,
) = ContentCardCoverProgressIndicator(
    progress = progress,
    hasBottomRightBadge = bottomRightBadges.isNotEmpty(),
    metrics = metrics,
    modifier = modifier,
)

@Composable
fun ContentCardNsfwBadge(
    metrics: ContentCardBadgeMetrics = ContentCardBadgeMetrics(),
    modifier: Modifier = Modifier,
) = ContentCardNsfwBadge(
    label = stringResource(R.string.badge_nsfw),
    isIosStyle = LocalInterfaceStyle.current == InterfaceStyle.IOS,
    metrics = metrics,
    modifier = modifier,
)

@Composable
private fun BoxScope.ContentCardCoverOrFolderCollage(
    context: android.content.Context,
    renderModel: ContentCardRenderModel,
    coverRequest: ImageRequest?,
    sharedKey: String,
    sharedTransitionEnabled: Boolean,
) {
    val retainSnapshot = shouldRetainContentCoverSnapshot(sharedTransitionEnabled)
    if (renderModel.folderSize > 0 && renderModel.folderCoverItems.size > 1) {
        FolderCollageCover(
            count = renderModel.folderCoverItems.size,
            modifier = Modifier.matchParentSize(),
        ) { index ->
            val coverItem = renderModel.folderCoverItems[index]
            val itemRequest = rememberContentCoverRequest(
                context = context,
                coverUrl = coverItem.coverUrl,
                manga = coverItem,
                allowCrossfade = !sharedTransitionEnabled,
            )
            ContentCardCoverImage(
                coverRequest = itemRequest,
                contentDescription = coverItem.title,
                sharedKey = "$sharedKey:folder:$index",
                retainSnapshot = index == 0 && retainSnapshot,
            )
        }
    } else {
        ContentCardCoverImage(
            coverRequest = coverRequest,
            contentDescription = renderModel.title,
            sharedKey = sharedKey,
            retainSnapshot = retainSnapshot,
        )
    }
}

@Composable
private fun BoxScope.ContentCardCoverImage(
    coverRequest: ImageRequest?,
    contentDescription: String,
    sharedKey: String,
    retainSnapshot: Boolean,
) {
    if (coverRequest == null) {
        return
    }
    val onSuccess = remember(retainSnapshot, sharedKey) {
        if (retainSnapshot) {
            { state: coil3.compose.AsyncImagePainter.State.Success ->
                HeroCoverSnapshotStore.put(sharedKey, state.result.image)
            }
        } else {
            null
        }
    }
    AsyncImage(
        model = coverRequest,
        placeholder = returningCover(sharedKey),
        contentDescription = contentDescription,
        contentScale = ContentScale.Crop,
        modifier = Modifier.matchParentSize(),
        onSuccess = onSuccess,
    )
}

internal fun shouldRetainContentCoverSnapshot(sharedTransitionEnabled: Boolean): Boolean =
    sharedTransitionEnabled

@Composable
private fun rememberTvContentCardFocusModifier(
    shape: Shape,
    focusRequester: FocusRequester?,
    onFocused: (() -> Unit)?,
): Modifier {
    if (!LocalUiPresentationConfig.current.isTv) {
        return Modifier
    }
    return Modifier
        .then(focusRequester?.let { Modifier.focusRequester(it) } ?: Modifier)
        .tvFocusable(shape = shape, borderWidth = 3.dp, addFocusTarget = false)
        .onFocusChanged { if (it.isFocused) onFocused?.invoke() }
}

@Composable
internal fun rememberContentCoverRequest(
    context: android.content.Context,
    coverUrl: String?,
    manga: org.skepsun.kototoro.parsers.model.Content,
    allowCrossfade: Boolean = true,
): ImageRequest? {
    return remember(context, coverUrl, manga.id, manga.source, allowCrossfade) {
        buildContentCoverRequest(
            context = context,
            coverUrl = coverUrl,
            manga = manga,
            allowCrossfade = allowCrossfade,
        )
    }
}

private fun buildContentCoverRequest(
    context: android.content.Context,
    coverUrl: String?,
    manga: org.skepsun.kototoro.parsers.model.Content,
    allowCrossfade: Boolean = true,
): ImageRequest? {
    val normalizedUrl = coverUrl?.let(::normalizeCoverUrl)
    val cacheKey = contentCoverCacheKey(manga, normalizedUrl)
    val data = normalizedUrl?.takeUnless {
        isMissingLocalFileCover(it)
    }
    val fallbackTvBoxSearchModel = manga.url
        .takeIf { it.startsWith("tvbox://item/") && coverUrl.isNullOrBlank() }
        ?.let { tvboxSearchCoverModel(manga) }
    if (data.isNullOrBlank()) {
        if (fallbackTvBoxSearchModel != null) {
            val fallbackCacheKey = contentCoverCacheKey(manga, "tvbox-search-cover:${manga.url}")
            return ImageRequest.Builder(context)
                .data(fallbackTvBoxSearchModel)
                .memoryCacheKey(fallbackCacheKey)
                .diskCacheKey(fallbackCacheKey)
                .mangaExtra(manga)
                .crossfade(allowCrossfade)
                .build()
        }
        return null
    }
    return ImageRequest.Builder(context)
        .data(data)
        .memoryCacheKey(cacheKey)
        .diskCacheKey(cacheKey)
        .mangaExtra(manga)
        .crossfade(allowCrossfade)
        .build()
}

private fun normalizeCoverUrl(url: String): String = when {
    url.startsWith("//") -> "https:$url"
    else -> url
}

private fun isMissingLocalFileCover(url: String): Boolean {
    if (!url.startsWith("file://", ignoreCase = true)) {
        return false
    }
    val path = runCatching { Uri.parse(url).path }.getOrNull() ?: return false
    return !File(path).isFile
}
